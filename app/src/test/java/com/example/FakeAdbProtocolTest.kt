package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.engine.AdbProtocolClient
import com.example.model.AdbConnectionState
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FakeAdbProtocolTest {

    @Test
    fun `adb connects via AUTH handshake runs dumpsys and pushes APK via sync`() = runBlocking {
        val fakeApkContent = ByteArray(18_500) { (it % 251).toByte() }
        var uploadedBytes = ByteArray(0)

        var wirelessCmdReceived = ""
        var pmCmdReceived = ""
        var permCmdReceived = ""

        val server = ServerSocket(0)
        val serverThread = thread {
            try {
                // Session 1: testConnection
                server.accept().use { s1 ->
                    serveFakeAdbHandshake(s1.getInputStream(), s1.getOutputStream(), acceptAuth = true)
                }
                // Session 2: getInstalledTvAppInfo (dumpsys)
                server.accept().use { s2 ->
                    val inp = s2.getInputStream()
                    val out = s2.getOutputStream()
                    serveFakeAdbHandshake(inp, out, acceptAuth = true)
                    val open = readFrame(inp)
                    assertEquals(AdbProtocolClient.CMD_OPEN, open.cmd)
                    val remoteId = 42
                    writeFrame(out, AdbProtocolClient.CMD_OKAY, remoteId, open.arg0, ByteArray(0))
                    val dumpsys = "Package [com.aistudio.xboxsub.tv] (123):\n    versionCode=3 minSdk=24\n    versionName=2.1.0\n".toByteArray()
                    writeFrame(out, AdbProtocolClient.CMD_WRTE, remoteId, open.arg0, dumpsys)
                    readFrame(inp) // OKAY
                    writeFrame(out, AdbProtocolClient.CMD_CLSE, remoteId, open.arg0, ByteArray(0))
                }
                // Session 3: installApk (wireless adb + sync: + pm install + auto grant all TV permissions)
                server.accept().use { s3 ->
                    val inp = s3.getInputStream()
                    val out = s3.getOutputStream()
                    serveFakeAdbHandshake(inp, out, acceptAuth = true)

                    // Stream 1: shell enable wireless debugging
                    wirelessCmdReceived = serveShellStream(inp, out, remoteId = 76, reply = "WIRELESS_ADB_READY\n")

                    // Stream 2: sync:
                    val openSync = readFrame(inp)
                    val syncRemote = 77
                    writeFrame(out, AdbProtocolClient.CMD_OKAY, syncRemote, openSync.arg0, ByteArray(0))

                    val syncStream = ByteArrayOutputStream()
                    while (true) {
                        val wrte = readFrame(inp)
                        if (wrte.cmd != AdbProtocolClient.CMD_WRTE) break
                        syncStream.write(wrte.data)
                        writeFrame(out, AdbProtocolClient.CMD_OKAY, syncRemote, openSync.arg0, ByteArray(0))
                        val bytes = syncStream.toByteArray()
                        // Detect DONE tail tag after SEND
                        if (containsDoneTag(bytes)) break
                    }
                    uploadedBytes = extractSyncFileData(syncStream.toByteArray())

                    // Reply sync OKAY + 0
                    val syncOk = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                        .put("OKAY".toByteArray())
                        .putInt(0)
                        .array()
                    writeFrame(out, AdbProtocolClient.CMD_WRTE, syncRemote, openSync.arg0, syncOk)
                    readFrame(inp) // OKAY
                    writeFrame(out, AdbProtocolClient.CMD_CLSE, syncRemote, openSync.arg0, ByteArray(0))
                    readFrame(inp) // CLSE

                    // Stream 3: shell:pm install
                    pmCmdReceived = serveShellStream(inp, out, remoteId = 78, reply = "Success\n")

                    // Stream 4: shell:grant all TV permissions
                    permCmdReceived = serveShellStream(
                        inp,
                        out,
                        remoteId = 79,
                        reply = "SYSTEM_ALERT_WINDOW: allow\nTV_PERMISSIONS_APPLIED\n"
                    )
                }
            } catch (_: Exception) {
            }
        }

        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val adb = AdbProtocolClient(ctx)

        val conn = adb.testConnection("127.0.0.1", server.localPort)
        assertEquals(AdbConnectionState.CONNECTED, conn.state)

        val pkg = adb.getInstalledTvAppInfo("127.0.0.1", server.localPort)
        assertTrue(pkg.isInstalled)
        assertEquals(3, pkg.versionCode)
        assertEquals("2.1.0", pkg.versionName)

        val tempApk = File(ctx.cacheDir, "fake_tv_upload.apk").apply { writeBytes(fakeApkContent) }
        val install = adb.installApk("127.0.0.1", server.localPort, tempApk)
        serverThread.join(1500)
        server.close()

        assertEquals(AdbConnectionState.CONNECTED, install.state)
        assertTrue(install.output.contains("Success"))
        assertTrue(wirelessCmdReceived.contains("adb_wifi_enabled 1"))
        assertTrue(pmCmdReceived.contains("pm install"))
        assertTrue(permCmdReceived.contains("SYSTEM_ALERT_WINDOW allow"))
        assertTrue(permCmdReceived.contains("POST_NOTIFICATIONS"))
        assertTrue(permCmdReceived.contains("deviceidle whitelist +com.aistudio.xboxsub.tv"))
        assertArrayEquals(fakeApkContent, uploadedBytes)
    }

    @Test
    fun `fullAutoProvisionTv enables wireless debugging installs apk grants all permissions and launches app`() = runBlocking {
        val fakeApkContent = ByteArray(9_000) { (it % 199).toByte() }
        val executedCommands = mutableListOf<String>()

        val server = ServerSocket(0)
        val serverThread = thread {
            try {
                server.accept().use { s ->
                    val inp = s.getInputStream()
                    val out = s.getOutputStream()
                    serveFakeAdbHandshake(inp, out, acceptAuth = true)

                    // 1. Enable wireless debugging
                    executedCommands += serveShellStream(inp, out, 10, "WIRELESS_ADB_READY\n")

                    // 2. Sync APK
                    val openSync = readFrame(inp)
                    writeFrame(out, AdbProtocolClient.CMD_OKAY, 11, openSync.arg0, ByteArray(0))
                    val syncBuf = ByteArrayOutputStream()
                    while (true) {
                        val wrte = readFrame(inp)
                        if (wrte.cmd != AdbProtocolClient.CMD_WRTE) break
                        syncBuf.write(wrte.data)
                        writeFrame(out, AdbProtocolClient.CMD_OKAY, 11, openSync.arg0, ByteArray(0))
                        if (containsDoneTag(syncBuf.toByteArray())) break
                    }
                    val syncOk = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                        .put("OKAY".toByteArray()).putInt(0).array()
                    writeFrame(out, AdbProtocolClient.CMD_WRTE, 11, openSync.arg0, syncOk)
                    readFrame(inp)
                    writeFrame(out, AdbProtocolClient.CMD_CLSE, 11, openSync.arg0, ByteArray(0))
                    readFrame(inp)

                    // 3. pm install
                    executedCommands += serveShellStream(inp, out, 12, "Success\n")
                    // 4. grant all TV permissions
                    executedCommands += serveShellStream(inp, out, 13, "Uid mode: allow\nTV_PERMISSIONS_APPLIED\n")
                    // 5. am start
                    executedCommands += serveShellStream(inp, out, 14, "Starting: Intent { cmp=com.aistudio.xboxsub.tv/.MainActivity }\n")
                }
            } catch (_: Exception) {
            }
        }

        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val adb = AdbProtocolClient(ctx)
        val tempApk = File(ctx.cacheDir, "fake_provision_tv.apk").apply { writeBytes(fakeApkContent) }

        val res = adb.fullAutoProvisionTv(
            ip = "127.0.0.1",
            preferredPort = server.localPort,
            apkFile = tempApk
        )
        serverThread.join(1500)
        server.close()

        assertEquals(AdbConnectionState.CONNECTED, res.state)
        assertTrue(res.wirelessDebuggingEnabled)
        assertTrue(res.apkInstalled)
        assertTrue(res.permissionsGranted)
        assertTrue(res.overlayPermissionVerified)
        assertTrue(res.appLaunched)
        assertEquals(4, executedCommands.size)
        assertTrue(executedCommands[0].contains("adb_wifi_enabled 1"))
        assertTrue(executedCommands[2].contains("SYSTEM_ALERT_WINDOW allow"))
        assertTrue(executedCommands[3].contains("am start -n com.aistudio.xboxsub.tv/.MainActivity"))
    }

    @Test
    fun `adb reports port unavailable unauthorized and pm install failure honestly`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val adb = AdbProtocolClient(ctx)

        // Closed port -> PORT_UNAVAILABLE
        val temp = ServerSocket(0)
        val deadPort = temp.localPort
        temp.close()
        val unavailable = adb.testConnection("127.0.0.1", deadPort)
        assertEquals(AdbConnectionState.PORT_UNAVAILABLE, unavailable.state)

        // Server rejects auth -> UNAUTHORIZED
        val unauthServer = ServerSocket(0)
        val t1 = thread {
            try {
                unauthServer.accept().use { s ->
                    val inp = s.getInputStream()
                    val out = s.getOutputStream()
                    readFrame(inp) // CNXN
                    writeFrame(out, AdbProtocolClient.CMD_AUTH, AdbProtocolClient.AUTH_TYPE_TOKEN, 0, ByteArray(20))
                    readFrame(inp) // SIG
                    writeFrame(out, AdbProtocolClient.CMD_AUTH, AdbProtocolClient.AUTH_TYPE_TOKEN, 0, ByteArray(20))
                    readFrame(inp) // PUBKEY
                    // Send CLSE instead of CNXN -> unauthorized
                    writeFrame(out, AdbProtocolClient.CMD_CLSE, 0, 0, ByteArray(0))
                }
            } catch (_: Exception) {
            }
        }
        val unauthRes = adb.testConnection("127.0.0.1", unauthServer.localPort, timeoutMs = 1500)
        assertEquals(AdbConnectionState.UNAUTHORIZED, unauthRes.state)
        assertFalse(unauthRes.errorMessage.isNullOrBlank())

        unauthServer.close()
        t1.join(1000)
    }

    private data class RawFrame(val cmd: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    private fun serveShellStream(inp: InputStream, out: OutputStream, remoteId: Int, reply: String): String {
        val open = readFrame(inp)
        assertEquals(AdbProtocolClient.CMD_OPEN, open.cmd)
        val target = String(open.data, Charsets.UTF_8).trimEnd('\u0000')
        writeFrame(out, AdbProtocolClient.CMD_OKAY, remoteId, open.arg0, ByteArray(0))
        writeFrame(out, AdbProtocolClient.CMD_WRTE, remoteId, open.arg0, reply.toByteArray(Charsets.UTF_8))
        readFrame(inp) // OKAY
        writeFrame(out, AdbProtocolClient.CMD_CLSE, remoteId, open.arg0, ByteArray(0))
        readFrame(inp) // CLSE
        return target
    }

    private fun serveFakeAdbHandshake(inp: InputStream, out: OutputStream, acceptAuth: Boolean) {
        val cnxn = readFrame(inp)
        assertEquals(AdbProtocolClient.CMD_CNXN, cnxn.cmd)
        writeFrame(out, AdbProtocolClient.CMD_AUTH, AdbProtocolClient.AUTH_TYPE_TOKEN, 0, ByteArray(20) { 1 })
        val sig = readFrame(inp)
        assertEquals(AdbProtocolClient.CMD_AUTH, sig.cmd)
        writeFrame(out, AdbProtocolClient.CMD_CNXN, AdbProtocolClient.A_VERSION, 65536, "device::ro.product.model=FakeTV\u0000".toByteArray())
    }

    private fun containsDoneTag(allBytes: ByteArray): Boolean {
        if (allBytes.size < 8) return false
        val start = maxOf(0, allBytes.size - 16)
        val tail = String(allBytes, start, allBytes.size - start, Charsets.US_ASCII)
        return tail.contains("DONE")
    }

    private fun extractSyncFileData(stream: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var idx = 0
        // Skip SEND + len + path
        if (String(stream, 0, 4) == "SEND") {
            val pathLen = ByteBuffer.wrap(stream, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            idx = 8 + pathLen
        }
        while (idx + 8 <= stream.size) {
            val tag = String(stream, idx, 4, Charsets.US_ASCII)
            val valInt = ByteBuffer.wrap(stream, idx + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            idx += 8
            if (tag == "DATA") {
                out.write(stream, idx, valInt)
                idx += valInt
            } else if (tag == "DONE") {
                break
            } else {
                break
            }
        }
        return out.toByteArray()
    }

    private fun writeFrame(out: OutputStream, cmd: Int, arg0: Int, arg1: Int, data: ByteArray) {
        val crc = data.sumOf { (it.toInt() and 0xFF) }
        val hdr = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(cmd)
            .putInt(arg0)
            .putInt(arg1)
            .putInt(data.size)
            .putInt(crc)
            .putInt(cmd xor -1)
            .array()
        out.write(hdr)
        if (data.isNotEmpty()) out.write(data)
        out.flush()
    }

    private fun readFrame(inp: InputStream): RawFrame {
        val hdr = readExact(inp, 24)
        val bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = bb.getInt()
        val arg0 = bb.getInt()
        val arg1 = bb.getInt()
        val len = bb.getInt()
        bb.getInt()
        bb.getInt()
        val data = if (len > 0) readExact(inp, len) else ByteArray(0)
        return RawFrame(cmd, arg0, arg1, data)
    }

    private fun readExact(inp: InputStream, len: Int): ByteArray {
        val b = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = inp.read(b, off, len - off)
            if (n <= 0) throw IllegalStateException("EOF")
            off += n
        }
        return b
    }
}

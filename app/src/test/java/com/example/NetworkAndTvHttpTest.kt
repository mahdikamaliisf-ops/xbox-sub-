package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.engine.NetworkDiscoveryManager
import com.example.engine.TvApkExporter
import com.example.engine.TvHttpClient
import com.example.model.ZoneGroup
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NetworkAndTvHttpTest {

    @Test
    fun `subnet cidr calculator supports non 192_168_1 networks accurately`() {
        val range70 = NetworkDiscoveryManager.computeScanIpRange("192.168.70.21", 24)
        assertEquals(253, range70.size) // 254 minus self
        assertTrue(range70.contains("192.168.70.1"))
        assertTrue(range70.contains("192.168.70.254"))
        assertFalse(range70.contains("192.168.70.21"))
        assertFalse(range70.contains("192.168.1.50"))

        val rangeSlash26 = NetworkDiscoveryManager.computeScanIpRange("10.0.4.130", 26)
        assertEquals(61, rangeSlash26.size)
        assertTrue(rangeSlash26.contains("10.0.4.129"))
        assertTrue(rangeSlash26.contains("10.0.4.190"))
        assertFalse(rangeSlash26.contains("10.0.4.5"))
    }

    @Test
    fun `tv http client communicates cleanly and reports closed port errors`() = runBlocking {
        val server = ServerSocket(0)
        val port = server.localPort
        var closedPort = port
        val th = thread {
            try {
                // Handle /ping and /overlay
                for (i in 0 until 2) {
                    server.accept().use { s ->
                        val br = s.getInputStream().bufferedReader()
                        val reqLine = br.readLine() ?: ""
                        var contentLen = 0
                        while (true) {
                            val line = br.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:", true)) {
                                contentLen = line.substringAfter(":").trim().toInt()
                            }
                        }
                        if (contentLen > 0) {
                            val buf = CharArray(contentLen)
                            br.read(buf)
                        }
                        val respJson = if (reqLine.contains("/ping")) {
                            """{"ok":true,"app":"XboxSub-TV","versionCode":1,"versionName":"1.0","deviceName":"LivingRoom TV","protocolVersion":1}"""
                        } else {
                            """{"ok":true,"group":"SUBTITLE","sequence":9}"""
                        }
                        val out = s.getOutputStream()
                        out.write("HTTP/1.1 200 OK\r\nContent-Length: ${respJson.toByteArray().size}\r\nConnection: close\r\n\r\n".toByteArray())
                        out.write(respJson.toByteArray())
                        out.flush()
                    }
                }
            } catch (_: Exception) {
            }
        }

        val client = TvHttpClient()
        val pingRes = client.ping("127.0.0.1", port)
        assertTrue(pingRes.isSuccess)
        assertEquals("LivingRoom TV", pingRes.getOrNull()?.deviceName)

        val ovRes = client.sendOverlay("127.0.0.1", port, ZoneGroup.SUBTITLE, "سلام دنیا", sequence = 9)
        assertTrue(ovRes.isSuccess)

        server.close()
        th.join(1000)

        // Connection to closed port MUST fail with distinct message
        val failRes = client.ping("127.0.0.1", closedPort, timeoutMs = 400L)
        assertTrue(failRes.isFailure)
        assertTrue(failRes.exceptionOrNull()?.message?.isNotBlank() == true)
    }

    @Test
    fun `bundled XboxSub-TV apk is present in assets and exports with real bytes`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(TvApkExporter.isBundledApkAvailable(ctx))
        val size = TvApkExporter.getBundledApkSize(ctx)
        assertTrue("Expected bundled TV APK > 50KB, was $size", size > 50_000L)

        val extracted = TvApkExporter.extractBundledTvApkToCache(ctx)
        assertTrue(extracted.isSuccess)
        assertEquals(size, extracted.getOrThrow().length())

        val verInfo = TvApkExporter.getBundledTvApkVersionInfo(ctx)
        assertTrue(verInfo.versionCode >= 2)
        assertTrue(verInfo.versionName.isNotBlank())
    }

    @Test
    fun `tv http ping rejects non-XboxSub server and pushZoneSettings sends themePreset`() = runBlocking {
        val server = ServerSocket(0)
        val port = server.localPort
        var capturedSettingsBody = ""
        val th = thread {
            try {
                // Request 1: non-XboxSub JSON server
                server.accept().use { s ->
                    s.getInputStream().bufferedReader().readLine()
                    val body = """{"ok":true}"""
                    val out = s.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(body.toByteArray())
                    out.flush()
                }
                // Request 2: POST /settings
                server.accept().use { s ->
                    val br = s.getInputStream().bufferedReader()
                    var len = 0
                    while (true) {
                        val line = br.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Content-Length:", true)) {
                            len = line.substringAfter(":").trim().toInt()
                        }
                    }
                    val buf = CharArray(len)
                    br.read(buf)
                    capturedSettingsBody = String(buf)
                    val okJson = """{"ok":true}"""
                    val out = s.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: ${okJson.toByteArray().size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(okJson.toByteArray())
                    out.flush()
                }
            } catch (_: Exception) {
            }
        }

        val client = TvHttpClient()
        val ping = client.ping("127.0.0.1", port)
        assertTrue("Non-XboxSub server must be rejected by ping()", ping.isFailure)

        val pushRes = client.pushZoneSettingsToTv(
            ip = "127.0.0.1",
            port = port,
            zones = com.example.model.ZoneConfig.defaults(),
            themePresetId = "cyber_edge"
        )
        assertTrue(pushRes.isSuccess)
        assertTrue(capturedSettingsBody.contains("\"themePreset\":\"cyber_edge\""))

        server.close()
        th.join(1000)
    }
}

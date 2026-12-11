package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.GlossaryEntity
import com.example.engine.DownloadStatus
import com.example.engine.ResumableDownloadManager
import com.example.engine.TranslationEngineManager
import com.example.engine.TranslationResult
import com.example.model.AppSettingsState
import com.example.model.TranslationEngineType
import java.io.File
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadAndTranslationTest {

    @Test
    fun `resumable download completes from partial state with exact checksum`() = runBlocking {
        val payload = """{"version":1,"terms":{"ambush":"کمین دشمن","shield":"سپر دفاعی"},"phrases":{"stay low":"سرپا نشو و پایین بمان!"}}""".toByteArray()
        val expectedSha = ResumableDownloadManager.sha256Of(
            File.createTempFile("hashcheck", ".json").apply {
                writeBytes(payload)
                deleteOnExit()
            }
        )

        val server = ServerSocket(0)
        val serverThread = thread {
            try {
                // Request 1: sends partial header saying Content-Length=payload.size, closes mid-stream
                server.accept().use { s1 ->
                    val req = s1.getInputStream().bufferedReader().readLine()
                    val half = payload.size / 2
                    val out = s1.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(payload, 0, half)
                    out.flush()
                }
                // Request 2: honors Range header -> HTTP 206 remaining bytes
                server.accept().use { s2 ->
                    val reader = s2.getInputStream().bufferedReader()
                    var rangeStart = 0
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Range: bytes=", ignoreCase = true)) {
                            rangeStart = line.substringAfter("bytes=").substringBefore("-").trim().toIntOrNull() ?: 0
                        }
                    }
                    val remaining = payload.size - rangeStart
                    val out = s2.getOutputStream()
                    out.write(
                        "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $rangeStart-${payload.size - 1}/${payload.size}\r\nContent-Length: $remaining\r\nConnection: close\r\n\r\n".toByteArray()
                    )
                    out.write(payload, rangeStart, remaining)
                    out.flush()
                }
            } catch (_: Exception) {
            }
        }

        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val target = File(ctx.cacheDir, "test_resumable_pack.json")
        val dl = ResumableDownloadManager()
        dl.clearDownload(target)

        val url = "http://127.0.0.1:${server.localPort}/pack.json"
        var lastStatus = DownloadStatus.IDLE

        // 1st attempt stops midway -> must save .part cleanly as PAUSED
        val r1 = dl.downloadWithResume("pack", url, target, expectedSha, minExpectedBytes = 10L) {
            lastStatus = it.status
        }
        assertTrue(r1.isFailure)
        assertTrue(dl.getPartialBytes(target) == (payload.size / 2).toLong())

        // 2nd attempt resumes from .part -> completes with 206 and valid SHA-256
        val r2 = dl.downloadWithResume("pack", url, target, expectedSha, minExpectedBytes = 10L) {
            lastStatus = it.status
        }
        assertTrue(r2.isSuccess)
        assertEquals(DownloadStatus.COMPLETED, lastStatus)
        assertEquals(payload.size.toLong(), target.length())

        server.close()
        serverThread.join(1000)
    }

    @Test
    fun `translation offline pack cache glossary name preservation and api error handling`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val manager = TranslationEngineManager(ctx)
        manager.deleteOfflinePack()

        // Write a real offline pack JSON and load it
        manager.offlinePackFile.parentFile?.mkdirs()
        manager.offlinePackFile.writeText(
            """{"terms":{"breach":"نفوذ ناگهانی"},"phrases":{"hold position":"موقعیت خود را حفظ کن"}}"""
        )
        val info = manager.reloadOfflinePackFromDisk()
        assertTrue(info.isPackDownloaded)
        assertEquals(2, info.downloadedTermCount)

        val glossary = listOf(GlossaryEntity(sourceEn = "Cortana", targetFa = "کورتانا", isCharacterOrLocation = true))
        val settings = AppSettingsState(
            translationEngine = TranslationEngineType.OFFLINE_PACK,
            preserveCharacterAndLocationNames = true,
            isGamingGlossaryEnabled = true
        )

        val res1 = manager.translate("Hold position", settings, glossary) as TranslationResult.Success
        assertEquals("موقعیت خود را حفظ کن", res1.translatedText)
        assertFalse(res1.fromCache)

        // Second lookup hits LRU cache
        val resCached = manager.translate("Hold position", settings, glossary) as TranslationResult.Success
        assertTrue(resCached.fromCache)

        // Empty API key reports honest error instead of mock string
        val apiErr = manager.translate(
            "Where are you?",
            settings.copy(translationEngine = TranslationEngineType.USER_OPENAI_API, userApiKey = ""),
            glossary
        )
        assertTrue(apiErr is TranslationResult.Error)

        // Mock OpenAI Server verifies __XSUBN0__ token name protection works end to end
        val mockApi = ServerSocket(0)
        val apiThread = thread {
            mockApi.accept().use { s ->
                val br = s.getInputStream().bufferedReader()
                var len = 0
                while (true) {
                    val line = br.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Content-Length:", true)) {
                        len = line.substringAfter(":").trim().toInt()
                    }
                }
                val bodyChars = CharArray(len)
                br.read(bodyChars)
                val body = String(bodyChars)
                assertTrue(body.contains("__XSUBN0__"))
                val reply = JSONObject().put(
                    "choices",
                    org.json.JSONArray().put(
                        JSONObject().put("message", JSONObject().put("content", "__XSUBN0__ مراقب باش"))
                    )
                ).toString()
                val out = s.getOutputStream()
                out.write("HTTP/1.1 200 OK\r\nContent-Length: ${reply.toByteArray().size}\r\nConnection: close\r\n\r\n".toByteArray())
                out.write(reply.toByteArray())
                out.flush()
            }
        }

        val apiOk = manager.translate(
            "Cortana watch out",
            settings.copy(
                translationEngine = TranslationEngineType.USER_OPENAI_API,
                userApiKey = "sk-test-123",
                userApiEndpoint = "http://127.0.0.1:${mockApi.localPort}/v1/chat/completions"
            ),
            glossary
        )
        assertTrue(apiOk is TranslationResult.Success)
        assertEquals("کورتانا مراقب باش", (apiOk as TranslationResult.Success).translatedText)

        mockApi.close()
        apiThread.join(1000)
    }

    @Test
    fun `empty offline pack url fails cleanly and local json file import succeeds`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val manager = TranslationEngineManager(ctx)
        manager.deleteOfflinePack()

        val emptyUrlRes = manager.downloadOfflinePack("")
        assertTrue(emptyUrlRes.isFailure)

        val tempJson = File(ctx.cacheDir, "user_glossary_import.json")
        tempJson.writeText("""{"terms":{"vanguard":"پیشگام"},"phrases":{"follow the beacon":"فانوس را دنبال کن"}}""")
        val importRes = manager.importOfflinePackFromUri(android.net.Uri.fromFile(tempJson))
        assertTrue(importRes.isSuccess)
        val info = importRes.getOrThrow()
        assertTrue(info.isPackDownloaded)
        assertEquals(2, info.downloadedTermCount)

        val translated = manager.translate(
            "Follow the beacon",
            AppSettingsState(translationEngine = TranslationEngineType.OFFLINE_PACK),
            emptyList()
        ) as TranslationResult.Success
        assertEquals("فانوس را دنبال کن", translated.translatedText)
    }

    @Test
    fun `smart auto translates via online neural endpoint with name preservation and falls back offline`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val mockGtx = ServerSocket(0)
        val serverThread = thread {
            try {
                mockGtx.accept().use { s ->
                    val br = s.getInputStream().bufferedReader()
                    while (true) {
                        val line = br.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    // Google GTX array format: [[["بیایید به سمت قلعه برویم __XSUBN0__","..."]]]
                    val payload = """[[["__XSUBN0__ باید سریع حرکت کنیم", "source", null, null, 1]]]"""
                    val bytes = payload.toByteArray(Charsets.UTF_8)
                    val out = s.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(bytes)
                    out.flush()
                }
            } catch (_: Exception) {
            }
        }

        val manager = TranslationEngineManager(
            context = ctx,
            onlineTranslateEndpointBase = "http://127.0.0.1:${mockGtx.localPort}/translate_a/single"
        )
        manager.deleteOfflinePack()

        val glossary = listOf(GlossaryEntity(sourceEn = "Cortana", targetFa = "کورتانا", isCharacterOrLocation = true))
        val settings = AppSettingsState(
            translationEngine = TranslationEngineType.SMART_AUTO,
            preserveCharacterAndLocationNames = true
        )

        val res = manager.translate("Cortana we must move fast", settings, glossary)
        assertTrue(res is TranslationResult.Success)
        assertEquals("کورتانا باید سریع حرکت کنیم", (res as TranslationResult.Success).translatedText)

        mockGtx.close()
        serverThread.join(1000)

        // When offline/closed endpoint, glossary/core gaming terms still translate cleanly without crashing
        val fallbackManager = TranslationEngineManager(
            context = ctx,
            onlineTranslateEndpointBase = "http://127.0.0.1:1/unreachable"
        )
        val fallbackRes = fallbackManager.translate("Press A to continue", settings, glossary)
        assertTrue(fallbackRes is TranslationResult.Success)
    }

    @Test
    fun `translation prompt engine enforces strict persian rules and strips conversational fillers and skip sentinels`() {
        val glossary = listOf(
            GlossaryEntity(sourceEn = "Cortana", targetFa = "کورتانا", isCharacterOrLocation = true),
            GlossaryEntity(sourceEn = "Halo", targetFa = "Halo", isCharacterOrLocation = true) // Latin-only target must not pollute Persian prompt
        )
        val spec = com.example.engine.TranslationPromptEngine.buildPrompt(
            sourceText = "Continue",
            sourceLanguage = "English",
            targetLanguage = "Persian",
            gamingGlossaryEnabled = true,
            customGlossary = glossary,
            preservePlaceholderTokens = true
        )

        assertTrue(spec.systemInstruction.contains("100% pure Persian script ONLY"))
        assertTrue(spec.systemInstruction.contains("ZERO English or Latin letters"))
        assertTrue(spec.systemInstruction.contains("conversational Persian"))
        assertTrue(spec.systemInstruction.contains("short menu labels"))
        assertTrue(spec.systemInstruction.contains("Transliterate EVERY proper noun"))
        assertTrue(spec.systemInstruction.contains("SKIP"))
        assertTrue(spec.systemInstruction.contains("Cortana=کورتانا"))
        assertFalse(spec.systemInstruction.contains("Halo=Halo"))
        assertEquals("<subtitle>\nContinue\n</subtitle>", spec.userMessage)

        // Persian & English conversational fillers, markdown, and translator notes are stripped cleanly
        assertEquals(
            "سریع حرکت کن!",
            com.example.engine.TranslationPromptEngine.sanitizeLlmOutput(
                "بفرمایید، ترجمه فارسی: **«سریع حرکت کن!»**\nتوضیح: جمله محاوره‌ای",
                "Persian"
            )
        )
        assertEquals(
            "مراقب پشت سرت باش!",
            com.example.engine.TranslationPromptEngine.sanitizeLlmOutput(
                "Here is the Persian translation:\n```text\nمراقب پشت سرت باش! (Note: literal)\n```",
                "Persian"
            )
        )
        assertEquals(
            "ادامه",
            com.example.engine.TranslationPromptEngine.sanitizeLlmOutput(
                "ترجمه:\n- ادامه (توضیح: دکمه منو)",
                "Persian"
            )
        )

        // SKIP sentinels and LLM apologies/refusals return empty string
        assertEquals("", com.example.engine.TranslationPromptEngine.sanitizeLlmOutput("SKIP", "Persian"))
        assertEquals("", com.example.engine.TranslationPromptEngine.sanitizeLlmOutput("[SKIP]", "Persian"))
        assertEquals("", com.example.engine.TranslationPromptEngine.sanitizeLlmOutput("متنی برای ترجمه وجود ندارد.", "Persian"))
        assertEquals("", com.example.engine.TranslationPromptEngine.sanitizeLlmOutput("I cannot translate this text.", "Persian"))
    }

    @Test
    fun `openai engine strips llm conversational fillers and rejects SKIP responses end to end`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val manager = TranslationEngineManager(ctx)
        val glossary = listOf(GlossaryEntity(sourceEn = "Cortana", targetFa = "کورتانا", isCharacterOrLocation = true))

        val mockServer = ServerSocket(0)
        val replies = listOf(
            "بفرمایید، ترجمه فارسی: **__XSUBN0__ سریع حرکت کن!**\nتوضیح: فرمان نظامی",
            "SKIP"
        )
        val serverThread = thread {
            replies.forEach { contentReply ->
                mockServer.accept().use { s ->
                    val br = s.getInputStream().bufferedReader()
                    var len = 0
                    while (true) {
                        val line = br.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Content-Length:", true)) {
                            len = line.substringAfter(":").trim().toInt()
                        }
                    }
                    val bodyChars = CharArray(len)
                    br.read(bodyChars)
                    val body = String(bodyChars)
                    assertTrue("Expected strict Persian system prompt", body.contains("100% pure Persian script ONLY"))
                    val replyJson = JSONObject().put(
                        "choices",
                        org.json.JSONArray().put(
                            JSONObject().put("message", JSONObject().put("content", contentReply))
                        )
                    ).toString()
                    val bytes = replyJson.toByteArray(Charsets.UTF_8)
                    val out = s.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(bytes)
                    out.flush()
                }
            }
        }

        val apiSettings = AppSettingsState(
            translationEngine = TranslationEngineType.USER_OPENAI_API,
            userApiKey = "sk-test-strict",
            userApiEndpoint = "http://127.0.0.1:${mockServer.localPort}/v1/chat/completions",
            preserveCharacterAndLocationNames = true,
            isGamingGlossaryEnabled = true
        )

        val cleanedRes = manager.translate("Cortana move fast", apiSettings, glossary)
        assertTrue("Expected Success, got $cleanedRes", cleanedRes is TranslationResult.Success)
        assertEquals("کورتانا سریع حرکت کن!", (cleanedRes as TranslationResult.Success).translatedText)

        val skippedRes = manager.translate("xqz random garbled", apiSettings, glossary)
        assertTrue("Expected SKIP to surface as Error (not subtitle text), got $skippedRes", skippedRes is TranslationResult.Error)

        mockServer.close()
        serverThread.join(1000)
    }
}

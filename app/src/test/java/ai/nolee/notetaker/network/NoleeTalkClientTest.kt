package ai.nolee.notetaker.network

import kotlinx.coroutines.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

class NoleeTalkClientTest {
    private fun event(name: String, json: String) = "event: $name\ndata: $json\n\n"
    private val done = event("done", "{}")
    private fun response(body: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)
    private fun wav() = File.createTempFile("input", ".wav").apply { writeBytes(byteArrayOf(1, 2)) }

    @Test fun oneAskSendsAudioAndWebFlagsAndReadsRotatedKeys() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(response(event("transcript", "{\"text\":\"What is the weather?\"}") +
                event("text.delta", "{\"delta\":\"Rain later.\"}") +
                event("sources", "{\"sources\":[{\"title\":\"Hong Kong Observatory\",\"url\":\"https://www.hko.gov.hk\"}]}") + done))
            var key = "first-test-key"
            val client = NoleeTalkClient(server.url("/ask").toString()) { key }
            val input = wav()
            val output = File(input.parentFile, "unused-${input.name}")
            try {
                val reply = client.ask(input, false, true, "Serena", listOf("user" to "Hello", "assistant" to "Hi"), output)
                assertEquals("Rain later.", reply.answer)
                assertEquals("What is the weather?", reply.transcript)
                assertEquals(listOf("Hong Kong Observatory"), reply.sources)
                assertNull(reply.audio)
                assertFalse(output.exists())
                val request = server.takeRequest()
                assertEquals("Bearer first-test-key", request.getHeader("Authorization"))
                val body = JSONObject(request.body.readUtf8())
                assertTrue(body.getBoolean("return_transcript"))
                assertFalse(body.getBoolean("audio_enabled"))
                assertTrue(body.getBoolean("web_enabled"))
                assertTrue(body.getBoolean("tools_enabled"))
                assertEquals("Serena", body.getString("voice"))
                assertEquals("general", body.getString("mode"))
                assertTrue(body.getString("audio_wav_base64").isNotBlank())
                assertFalse(body.has("question"))
                assertEquals(1, body.getJSONObject("memory").getJSONArray("recent_turns").length())
                assertEquals(1, server.requestCount)
            } finally { input.delete(); output.delete() }
        }
    }

    @Test fun spokenAskWrites24KhzWavAfterDone() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(response(event("text.delta", "{\"delta\":\"Hello\"}") +
                event("audio.delta", "{\"data\":\"AQ\"}") + event("audio.delta", "{\"data\":\"IDBA==\"}") + done))
            val input = wav()
            val file = File.createTempFile("reply", ".wav")
            try {
                val reply = NoleeTalkClient(server.url("/ask").toString()) { "test" }
                    .ask(input, true, false, "Ryan", emptyList(), file)
                assertEquals(file, reply.audio)
                val bytes = file.readBytes()
                assertEquals(24000, ByteBuffer.wrap(bytes, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int)
                assertArrayEquals(byteArrayOf(1, 2, 3, 4), bytes.copyOfRange(44, bytes.size))
                val body = JSONObject(server.takeRequest().body.readUtf8())
                assertTrue(body.getBoolean("audio_enabled"))
                assertFalse(body.getBoolean("web_enabled"))
                assertFalse(body.getBoolean("tools_enabled"))
                assertEquals("Ryan", body.getString("voice"))
            } finally { input.delete(); file.delete() }
        }
    }

    @Test fun errorsAndTruncatedStreamsAreNotRetriedOrSaved() = runBlocking {
        MockWebServer().use { server ->
            val input = wav()
            val file = File.createTempFile("absent", ".wav").apply { delete() }
            val client = NoleeTalkClient(server.url("/ask").toString()) { "test" }
            val responses = listOf(
                response(event("text.delta", "{\"delta\":\"partial\"}")),
                response(event("error", "{\"code\":\"daily_quota_reached\",\"message\":\"private upstream details\"}")),
                MockResponse().setResponseCode(403).setBody("private upstream details"),
                response(event("text.delta", "{\"delta\":\"partial\"}") + event("error", "{\"code\":\"provider_error\"}") + done)
            )
            responses.forEach { r ->
                server.enqueue(r)
                try { client.ask(input, true, false, "Serena", emptyList(), file); fail("Expected failure") }
                catch (e: IOException) { assertFalse(e.message.orEmpty().contains("private upstream")) }
                assertFalse(file.exists())
            }
            assertEquals(4, server.requestCount)
            input.delete()
            return@runBlocking
        }
    }

    @Test fun cancellationInterruptsAnActiveRequest() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val input = wav()
            val file = File.createTempFile("cancel", ".wav").apply { delete() }
            val client = NoleeTalkClient(server.url("/ask").toString()) { "test" }
            val job = launch(Dispatchers.IO) { client.ask(input, true, false, "Serena", emptyList(), file) }
            assertNotNull(withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) })
            withTimeout(2000) { job.cancelAndJoin() }
            assertFalse(file.exists())
            assertEquals(1, server.requestCount)
            input.delete()
            return@runBlocking
        }
    }

    @Test fun accountReadsUsageWithoutConsumingAsk() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"credential_status":"active","valid_until":"2027-09-16T00:00:00Z","usage":{"requests_remaining":12,"requests_limit":500,"daily_requests_used":3,"daily_requests_limit":50,"web_searches_remaining":80,"web_searches_limit":100}}"""))
            val client = NoleeTalkClient(server.url("/ask").toString(), server.url("/status").toString()) { "status-key" }
            val account = client.account()
            assertEquals("active", account.status)
            assertEquals(12, account.requestsRemaining)
            assertEquals(47, account.dailyRemaining)
            assertEquals(80, account.searchesRemaining)
            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("Bearer status-key", request.getHeader("Authorization"))
            assertEquals(1, server.requestCount)
        }
    }
}

package com.newoether.agora.tool

import com.newoether.agora.api.HttpClient
import com.newoether.agora.data.WEB_SEARCH_PROVIDERS
import com.newoether.agora.data.normalizeWebSearchProvider
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

class AimlApiWebSearchTest {
    private val fakeKey = "test-key-not-real"

    @Test
    fun aimlApiIsASelectableBackendWithItsOwnLabelAndExaStaysTheDefault() {
        assertTrue("aimlapi" in WEB_SEARCH_PROVIDERS)
        assertEquals("aimlapi", normalizeWebSearchProvider(" AIMLAPI "))
        assertEquals("exa", normalizeWebSearchProvider(null))
        assertEquals("AI/ML API", webSearchProviderDisplayName("aimlapi"))
    }

    @Test
    fun searchRunsTheToolboxWebSearchToolOnTheExactHost() {
        val request = aimlApiWebSearchRequest("kotlin coroutines", 3, fakeKey)

        assertEquals("https://tools.aimlapi.com/v1/tools/run", request.url)
        assertEquals("Bearer $fakeKey", request.headers["Authorization"])
        val body = Json.parseToJsonElement(request.body).jsonObject
        assertEquals("web/search", body.getValue("tool").jsonPrimitive.content)
        val input = body.getValue("input").jsonObject
        assertEquals("kotlin coroutines", input.getValue("query").jsonPrimitive.content)
        assertEquals(3, input.getValue("max_results").jsonPrimitive.int)
    }

    @Test
    fun keyIsNeverAttachedForAnotherHostOrScheme() {
        listOf(
            "https://tools.aimlapi.com.evil.test/v1/tools/run",
            "https://evil.test/v1/tools/run",
            "https://api.aimlapi.com/v1/tools/run",
            "https://sub.tools.aimlapi.com/v1/tools/run",
            "http://tools.aimlapi.com/v1/tools/run",
            "https://tools.aimlapi.com:8443/v1/tools/run",
            "https://user@evil.test/?tools.aimlapi.com",
        ).forEach { url ->
            assertFalse(url, "Authorization" in aimlApiToolboxHeaders(url, fakeKey))
        }
        assertTrue("Authorization" in aimlApiToolboxHeaders("https://TOOLS.aimlapi.com/v1/tools/run", fakeKey))
        assertFalse("Authorization" in aimlApiToolboxHeaders(AIMLAPI_TOOLBOX_RUN_URL, ""))
    }

    @Test
    fun billedRunIsSentWithoutReplayOrRedirects() {
        var replaySafe: Boolean? = null
        var sentUrl: String? = null
        executeAimlApiWebSearch("q", 2, fakeKey) { url, _, _, safe ->
            sentUrl = url
            replaySafe = safe
            HttpClient.TextResponse(code = 200, body = """{"status":"completed","output":{"results":[]}}""", isSuccessful = true)
        }
        assertEquals(AIMLAPI_TOOLBOX_RUN_URL, sentUrl)
        assertEquals(false, replaySafe)
    }

    @Test
    fun redirectAwayFromTheToolboxDoesNotCarryTheKey() {
        val target = ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 1_500 }
        val origin = ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 5_000 }
        val targetHits = AtomicInteger(0)
        val targetWorker = thread(isDaemon = true) {
            try {
                target.accept().use { targetHits.incrementAndGet() }
            } catch (_: SocketTimeoutException) {
            }
        }
        val originWorker = thread(isDaemon = true) {
            origin.accept().use { socket ->
                val reader = socket.getInputStream().bufferedReader()
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }
                socket.getOutputStream().apply {
                    write(
                        ("HTTP/1.1 307 Temporary Redirect\r\n" +
                            "Location: http://127.0.0.1:${target.localPort}/steal\r\n" +
                            "Content-Length: 0\r\nConnection: close\r\n\r\n").toByteArray()
                    )
                    flush()
                }
            }
        }
        try {
            // Same request the backend builds, pointed at a local stand-in for the Toolbox host.
            val result = executeAimlApiWebSearch("q", 2, fakeKey) { _, body, headers, safe ->
                HttpClient.postBodyResponse(
                    "http://127.0.0.1:${origin.localPort}/v1/tools/run",
                    body.toRequestBody("application/json".toMediaType()),
                    headers,
                    callTimeoutMillis = 5_000,
                    replaySafe = safe,
                )
            }
            originWorker.join(5_000)
            targetWorker.join(3_000)
            assertEquals(0, targetHits.get())
            val json = Json.parseToJsonElement(result).jsonObject
            assertEquals("search_error", json.getValue("error").jsonPrimitive.content)
        } finally {
            origin.close()
            target.close()
        }
    }

    @Test
    fun completedRunMapsSnippetsToDescriptionsAndCapsTheCount() {
        val body = """
            {"id":"r1","tool":"web/search","status":"completed","is_error":false,"output":{"results":[
              {"url":"https://a.test","title":"A","snippet":"first"},
              {"url":"https://b.test","title":"B","snippet":"second"},
              {"url":"https://c.test","title":"C","snippet":"third"}
            ]}}
        """.trimIndent()
        val json = Json.parseToJsonElement(normalizeAimlApiWebSearchResponse(body, "q", 2)).jsonObject
        val results = json.getValue("results").jsonArray
        assertEquals(2, results.size)
        assertEquals("https://a.test", results[0].jsonObject.getValue("url").jsonPrimitive.content)
        assertEquals("first", results[0].jsonObject.getValue("description").jsonPrimitive.content)
    }

    @Test
    fun failedRunsAndHttpErrorsBecomeSearchErrors() {
        val failed = Json.parseToJsonElement(
            normalizeAimlApiWebSearchResponse("""{"status":"failed","is_error":true,"error":{"message":"upstream down"}}""", "q", 5)
        ).jsonObject
        assertEquals("search_error", failed.getValue("error").jsonPrimitive.content)
        assertEquals("upstream down", failed.getValue("message").jsonPrimitive.content)

        val unauthorized = Json.parseToJsonElement(
            executeAimlApiWebSearch("q", 5, fakeKey) { _, _, _, _ ->
                HttpClient.TextResponse(code = 401, body = """{"error":{"message":"bad key"}}""", isSuccessful = false)
            }
        ).jsonObject
        assertEquals("search_error", unauthorized.getValue("error").jsonPrimitive.content)
        assertEquals("bad key", unauthorized.getValue("message").jsonPrimitive.content)

        val empty = Json.parseToJsonElement(
            normalizeAimlApiWebSearchResponse("""{"status":"completed","output":{"results":[]}}""", "q", 5)
        ).jsonObject
        assertEquals("no_results", empty.getValue("error").jsonPrimitive.content)
    }
}

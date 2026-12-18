package com.newoether.agora.api.openai

import com.newoether.agora.model.ModelConstants
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class AimlApiProviderTest {
    private val catalog = """
        {"object":"list","data":[
          {"id":"openai/gpt-4o-mini","type":"openai/chat-completions"},
          {"id":"openai/gpt-4o-mini","type":"openai/responses/submit"},
          {"id":"anthropic/claude-x","type":"anthropic/messages"},
          {"id":"google/gemini-3.5-flash","type":"anthropic/messages","translatedFrom":"openai/chat-completions"},
          {"id":"google/gemini-3.5-flash","type":"openai/chat-completions"},
          {"id":"flux/schnell","type":"openai/image-generations"},
          {"id":"veo/3","type":"internal/video-generations/submit"},
          {"id":"","type":"openai/chat-completions"}
        ]}
    """.trimIndent()

    @Test
    fun usesTheAimlApiGatewayAsItsDefaultEndpoint() {
        val provider = AimlApiProvider()
        assertEquals(ModelConstants.PROVIDER_AIMLAPI, provider.name)
        assertEquals("https://api.aimlapi.com/v1", provider.defaultBaseUrl)
    }

    @Test
    fun keepsOnlyChatCompletionsModelsOncePerId() {
        assertEquals(
            listOf("google/gemini-3.5-flash", "openai/gpt-4o-mini"),
            aimlApiChatModelIds(catalog),
        )
    }

    @Test
    fun fetchModelsSendsTheBearerKeyAndFiltersTheCatalog() {
        val server = ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 5_000 }
        val requestLine = AtomicReference<String?>(null)
        val authorization = AtomicReference<String?>(null)
        val worker = thread(isDaemon = true) {
            server.accept().use { socket ->
                val reader = socket.getInputStream().bufferedReader()
                requestLine.set(reader.readLine())
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.lowercase().startsWith("authorization:")) authorization.set(line.substringAfter(':').trim())
                }
                val bytes = catalog.toByteArray()
                socket.getOutputStream().apply {
                    write(
                        ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray()
                    )
                    write(bytes)
                    flush()
                }
            }
        }
        try {
            val models = runBlocking {
                AimlApiProvider().fetchModels("test-key-not-real", "http://127.0.0.1:${server.localPort}/v1/")
            }
            worker.join(5_000)
            assertEquals(listOf("google/gemini-3.5-flash", "openai/gpt-4o-mini"), models)
            assertEquals("GET /v1/models HTTP/1.1", requestLine.get())
            assertEquals("Bearer test-key-not-real", authorization.get())
        } finally {
            server.close()
        }
    }
}

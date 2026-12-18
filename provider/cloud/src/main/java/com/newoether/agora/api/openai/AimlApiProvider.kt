package com.newoether.agora.api.openai

import com.newoether.agora.api.HttpClient
import com.newoether.agora.api.ModelFetchEmptyResultException
import com.newoether.agora.api.decodeModelFetchResponse
import com.newoether.agora.api.openAiAuthHeaders
import com.newoether.agora.api.requireModelFetchBody
import com.newoether.agora.model.ModelConstants as Constants
import com.newoether.agora.util.CloudDebugLog as DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray

/**
 * AI/ML API (aimlapi.com): an OpenAI-compatible gateway with a Bearer key.
 *
 * Its `/models` list mixes chat, image, video, speech and embedding models, and one id can appear
 * once per wire protocol. Only rows typed `openai/chat-completions` speak the chat route this
 * provider calls, so the model picker keeps those ids alone.
 */
class AimlApiProvider : BaseOpenAiProvider() {
    override val name: String = Constants.PROVIDER_AIMLAPI
    override val defaultBaseUrl: String = AIMLAPI_BASE_URL

    override suspend fun fetchModels(apiKey: String, baseUrl: String?): List<String> = withContext(Dispatchers.IO) {
        val effectiveBaseUrl = baseUrl?.trimEnd('/')?.ifBlank { null } ?: defaultBaseUrl
        try {
            val body = HttpClient.fetchModelsResponse("$effectiveBaseUrl/models", openAiAuthHeaders(apiKey))
                .requireModelFetchBody()
            decodeModelFetchResponse { aimlApiChatModelIds(body) }
                .ifEmpty { throw ModelFetchEmptyResultException() }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            DebugLog.e("AgoraAPI", "Failed to fetch $name models exception=${error.javaClass.simpleName}")
            throw error
        }
    }

    companion object {
        const val AIMLAPI_BASE_URL = "https://api.aimlapi.com/v1"
        internal const val CHAT_COMPLETIONS_TYPE = "openai/chat-completions"
    }
}

private val modelListJson = Json { ignoreUnknownKeys = true }

/** Sorted, de-duplicated ids of the rows the chat completions route accepts. */
internal fun aimlApiChatModelIds(body: String): List<String> {
    val root = modelListJson.parseToJsonElement(body) as? JsonObject ?: return emptyList()
    val rows = root["data"]?.jsonArray ?: return emptyList()
    return rows.asSequence()
        .mapNotNull { it as? JsonObject }
        .filter { (it["type"] as? JsonPrimitive)?.content == AimlApiProvider.CHAT_COMPLETIONS_TYPE }
        .mapNotNull { (it["id"] as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) }
        .toSortedSet()
        .toList()
}

package com.newoether.agora.tool

import com.newoether.agora.api.HttpClient
import com.newoether.agora.util.Constants
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * AI/ML API Toolbox runs its `web/search` tool behind `POST /v1/tools/run` with the same Bearer key
 * as the AI/ML API model gateway. The answer wraps the tool output as
 * `{"status":"completed","output":{"results":[{"url","title","snippet"}]}}`.
 */
internal const val AIMLAPI_TOOLBOX_RUN_URL = "https://tools.aimlapi.com/v1/tools/run"
private const val AIMLAPI_TOOLBOX_HOST = "tools.aimlapi.com"
private const val AIMLAPI_WEB_SEARCH_TOOL = "web/search"

internal data class AimlApiToolboxRequest(
    val url: String,
    val body: String,
    val headers: Map<String, String>,
)

internal fun aimlApiWebSearchRequest(query: String, numResults: Int, apiKey: String): AimlApiToolboxRequest =
    AimlApiToolboxRequest(
        url = AIMLAPI_TOOLBOX_RUN_URL,
        body = buildJsonObject {
            put("tool", AIMLAPI_WEB_SEARCH_TOOL)
            putJsonObject("input") {
                put("query", query)
                put("max_results", numResults)
            }
        }.toString(),
        headers = aimlApiToolboxHeaders(AIMLAPI_TOOLBOX_RUN_URL, apiKey),
    )

/** The key is attached only for the exact Toolbox host over HTTPS. */
internal fun aimlApiToolboxHeaders(url: String, apiKey: String): Map<String, String> {
    val parsed = runCatching { java.net.URI(url) }.getOrNull()
    val trusted = parsed?.scheme == "https" && parsed.host.equals(AIMLAPI_TOOLBOX_HOST, ignoreCase = true) &&
        (parsed.port == -1 || parsed.port == 443)
    return if (trusted && apiKey.isNotBlank()) {
        mapOf("Authorization" to "Bearer $apiKey", "Accept" to "application/json")
    } else {
        mapOf("Accept" to "application/json")
    }
}

/** Posts one billed run. Redirects are not followed and a failed run is not replayed. */
internal fun interface AimlApiToolboxPost {
    fun post(url: String, body: String, headers: Map<String, String>, replaySafe: Boolean): HttpClient.TextResponse
}

private val TOOLBOX_JSON = "application/json; charset=utf-8".toMediaType()

private val defaultToolboxPost = AimlApiToolboxPost { url, body, headers, replaySafe ->
    HttpClient.postBodyResponse(
        url,
        body.toRequestBody(TOOLBOX_JSON),
        headers,
        callTimeoutMillis = Constants.NETWORK_TOOL_TIMEOUT_MS,
        replaySafe = replaySafe,
    )
}

internal fun executeAimlApiWebSearch(
    query: String,
    numResults: Int,
    apiKey: String,
    transport: AimlApiToolboxPost = defaultToolboxPost,
): String {
    val request = aimlApiWebSearchRequest(query, numResults, apiKey)
    val response = transport.post(request.url, request.body, request.headers, replaySafe = false)
    if (!response.isSuccessful) {
        return buildJsonObject {
            put("type", "web_search")
            put("query", query)
            put("error", "search_error")
            put("message", aimlApiErrorMessage(response.body) ?: "HTTP ${response.code}")
        }.toString()
    }
    return normalizeAimlApiWebSearchResponse(response.body, query, numResults)
}

internal fun normalizeAimlApiWebSearchResponse(body: String, query: String, numResults: Int): String {
    val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
        ?: return searchError(query, null)
    val status = (root["status"] as? JsonPrimitive)?.content
    val isError = (root["is_error"] as? JsonPrimitive)?.content == "true"
    if (isError || (status != null && status != "completed")) {
        return searchError(query, aimlApiErrorMessage(body) ?: status)
    }
    val results = ((root["output"] as? JsonObject)?.get("results") as? JsonArray)
        ?: return searchError(query, null)
    if (results.isEmpty()) {
        return buildJsonObject { put("type", "web_search"); put("query", query); put("error", "no_results") }.toString()
    }
    return buildJsonObject {
        put("type", "web_search")
        put("query", query)
        put("results", buildJsonArray {
            results.take(numResults).forEach { element ->
                val hit = element as? JsonObject ?: return@forEach
                add(buildJsonObject {
                    put("title", (hit["title"] as? JsonPrimitive)?.content ?: "")
                    put("url", (hit["url"] as? JsonPrimitive)?.content ?: "")
                    put("description", (hit["snippet"] as? JsonPrimitive)?.content ?: "")
                })
            }
        })
    }.toString()
}

private fun searchError(query: String, message: String?): String = buildJsonObject {
    put("type", "web_search")
    put("query", query)
    put("error", "search_error")
    message?.takeIf(String::isNotBlank)?.let { put("message", it) }
}.toString()

private fun aimlApiErrorMessage(body: String): String? {
    val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
    val error = root["error"]
    return when (error) {
        is JsonObject -> (error["message"] as? JsonPrimitive)?.content
        is JsonPrimitive -> error.content
        else -> (root["message"] as? JsonPrimitive)?.content
    }
}

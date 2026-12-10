package com.assistant.job

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

enum class ApiProtocol(val id: String, val label: String) {
    CHAT_COMPLETIONS("chat_completions", "Chat Completions (/chat/completions)"),
    RESPONSES("responses", "Responses (/responses)");

    companion object {
        fun fromId(id: String?): ApiProtocol = values().firstOrNull { it.id == id } ?: CHAT_COMPLETIONS
    }
}

internal object AiEndpointConfig {
    data class RequestOptions(
        val protocol: ApiProtocol = ApiProtocol.CHAT_COMPLETIONS,
        val stream: Boolean = true,
        val maxTokens: Int = 0,
        val reasoningEffort: String = ""
    )

    const val GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta/openai"
    const val GEMINI_DEFAULT_MODEL = "gemini-4-hydrogen"

    val presets = listOf(
        Triple("DeepSeek 官方", StorageManager.DEFAULT_BASE_URL, StorageManager.DEFAULT_MODEL),
        Triple("Gemini 官方", GEMINI_BASE_URL, GEMINI_DEFAULT_MODEL),
        Triple("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
        Triple("阿里通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
        Triple("OneAPI 聚合转接", "https://api.oneapi.pro/v1", "claude-3-5-sonnet")
    )

    fun isGeminiOfficial(url: String): Boolean =
        url.trim().toHttpUrlOrNull()?.host == "generativelanguage.googleapis.com"

    fun baseUrl(value: String): String {
        val trimmed = value.trim().trimEnd('/')
        val url = trimmed.toHttpUrlOrNull() ?: return trimmed
        if (isGeminiOfficial(trimmed) && url.encodedPath.trimEnd('/') in
            listOf("", "/v1beta", "/v1beta/openai", "/v1beta/openai/chat/completions", "/v1beta/openai/models")) {
            return GEMINI_BASE_URL
        }
        return trimmed
    }

    fun model(value: String, baseUrl: String): String =
        if (isGeminiOfficial(baseUrl)) value.trim().removePrefix("models/") else value.trim()

    private fun apiRoot(baseUrl: String): String {
        val normalized = baseUrl(baseUrl).trimEnd('/')
        if (isGeminiOfficial(normalized)) return normalized
        return normalized
            .removeSuffix("/chat/completions")
            .removeSuffix("/responses")
            .trimEnd('/')
    }

    fun modelsEndpoint(baseUrl: String): String = "${apiRoot(baseUrl)}/models"

    fun chatEndpoint(baseUrl: String, protocol: ApiProtocol = ApiProtocol.CHAT_COMPLETIONS): String {
        val root = apiRoot(baseUrl)
        if (isGeminiOfficial(root)) return "$root/chat/completions"
        return when (protocol) {
            ApiProtocol.CHAT_COMPLETIONS -> "$root/chat/completions"
            ApiProtocol.RESPONSES -> "$root/responses"
        }
    }

    fun completionBody(
        body: JSONObject,
        endpoint: String,
        options: RequestOptions = RequestOptions()
    ): JSONObject {
        if (options.protocol == ApiProtocol.RESPONSES && !isGeminiOfficial(endpoint)) {
            return buildResponsesBody(body, endpoint, options)
        }
        return JSONObject(body.toString()).apply {
            put("stream", options.stream)
            if (isGeminiOfficial(endpoint)) {
                put("model", model(getString("model"), endpoint))
                remove("temperature")
            } else {
                if (options.maxTokens > 0) {
                    put("max_tokens", options.maxTokens)
                }
                if (options.reasoningEffort.isNotBlank()) {
                    put("reasoning_effort", options.reasoningEffort)
                }
            }
        }
    }

    private fun buildResponsesBody(body: JSONObject, endpoint: String, options: RequestOptions): JSONObject {
        val instructions = mutableListOf<String>()
        val inputItems = JSONArray()
        val messages = body.optJSONArray("messages")
        if (messages != null) {
            for (i in 0 until messages.length()) {
                val msg = messages.optJSONObject(i) ?: continue
                val role = msg.optString("role", "user")
                val content = msg.optString("content", "")
                if (content.isBlank()) continue
                if (role == "system" || role == "developer") {
                    instructions.add(content)
                } else {
                    inputItems.put(JSONObject().put("role", role).put("content", content))
                }
            }
        }
        return JSONObject().apply {
            if (body.has("model")) {
                put("model", model(body.getString("model"), endpoint))
            }
            put("stream", options.stream)
            if (instructions.isNotEmpty()) {
                put("instructions", instructions.joinToString("\n\n"))
            }
            put("input", inputItems)
            if (body.has("temperature")) {
                put("temperature", body.get("temperature"))
            }
            if (options.maxTokens > 0) {
                put("max_output_tokens", options.maxTokens)
            }
            if (options.reasoningEffort.isNotBlank()) {
                put("reasoning", JSONObject().put("effort", options.reasoningEffort))
            }
        }
    }

    fun models(json: JSONObject, baseUrl: String): List<String> {
        val data = json.optJSONArray("data")
        val models = (0 until (data?.length() ?: 0)).mapNotNull { index ->
            (data?.optJSONObject(index)?.opt("id") as? String)?.let { model(it, baseUrl) }?.takeIf { it.isNotBlank() }
        }.distinct().sorted()
        check(models.isNotEmpty()) { "接口未返回可用模型，请检查接口地址，或手动填写服务商提供的文本模型名称" }
        return models
    }
}

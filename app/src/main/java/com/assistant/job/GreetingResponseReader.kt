package com.assistant.job

import okhttp3.Response
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import org.json.JSONObject

internal object GreetingResponseReader {
    fun read(
        response: Response,
        diagnostics: GenerationDiagnostics? = null,
        allowMissingFinishReason: Boolean = false
    ): String {
        val body = checkNotNull(response.body) { "接口未返回响应正文" }
        val source = object : ForwardingSource(body.source()) {
            override fun read(sink: Buffer, byteCount: Long): Long {
                val count = super.read(sink, byteCount)
                if (count > 0) diagnostics?.received(count)
                return count
            }
        }.buffer()
        if (response.isSuccessful && body.contentType()?.let { it.type == "text" && it.subtype == "event-stream" } == true) {
            diagnostics?.streamStarted()
            return readStream(source, diagnostics, allowMissingFinishReason)
        }
        val raw = source.readUtf8()
        diagnostics?.response(raw)
        check(response.isSuccessful) { "API 响应失败 (${response.code})，请检查接口配置或稍后重试" }
        val json = JSONObject(raw)
        val err = json.opt("error")
        check(err == null || err == JSONObject.NULL) { "接口返回生成错误，可复制错误详情排查" }
        if (json.has("choices")) {
            val choice = json.getJSONArray("choices").getJSONObject(0)
            requireComplete(choice.optString("finish_reason"), allowMissingFinishReason)
            return choice.getJSONObject("message").getString("content").trim().also {
                check(it.isNotBlank()) { "模型未返回有效回复内容" }
            }
        }
        val status = json.optString("status").lowercase()
        if (status == "incomplete") {
            val reason = json.optJSONObject("incomplete_details")?.optString("reason").orEmpty()
            requireComplete(if (reason == "max_output_tokens") "length" else reason, false)
        } else if (status.isNotBlank() && status != "completed") {
            requireComplete(status, false)
        }
        return extractResponsesText(json).trim().also {
            check(it.isNotBlank()) { "模型未返回有效回复内容" }
        }
    }

    private fun extractResponsesText(json: JSONObject): String {
        val direct = json.opt("output_text") as? String
        if (!direct.isNullOrBlank()) return direct
        val output = json.optJSONArray("output") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until output.length()) {
            val item = output.optJSONObject(i) ?: continue
            val contents = item.optJSONArray("content") ?: continue
            for (j in 0 until contents.length()) {
                val part = contents.optJSONObject(j) ?: continue
                val type = part.optString("type")
                if (type == "output_text" || type == "text" || type.isBlank()) {
                    (part.opt("text") as? String)?.let { sb.append(it) }
                }
            }
        }
        return sb.toString()
    }

    private fun readStream(
        source: BufferedSource,
        diagnostics: GenerationDiagnostics?,
        allowMissingFinishReason: Boolean
    ): String {
        val content = StringBuilder()
        val data = StringBuilder()
        var finishReason = ""
        var responsesCompleted = false
        while (true) {
            val line = source.readUtf8Line() ?: break
            if (line.isEmpty()) {
                if (data.isEmpty()) continue
                val event = data.toString()
                data.setLength(0)
                if (event.trim() == "[DONE]") {
                    diagnostics?.streamFinished()
                    if (!responsesCompleted) {
                        requireComplete(finishReason, allowMissingFinishReason)
                    }
                    return content.toString().trim().also {
                        check(it.isNotBlank()) { "模型未返回有效回复内容" }
                    }
                }
                val json = JSONObject(event)
                diagnostics?.streamEvent(json)
                val err = json.opt("error")
                check(err == null || err == JSONObject.NULL) { "接口返回流式生成错误，可复制错误详情排查" }
                val eventType = json.optString("type")
                if (eventType.startsWith("response.")) {
                    when (eventType) {
                        "response.output_text.delta" -> (json.opt("delta") as? String)?.let { content.append(it) }
                        "response.completed" -> {
                            responsesCompleted = true
                            finishReason = "stop"
                            if (content.isEmpty()) {
                                json.optJSONObject("response")?.let { content.append(extractResponsesText(it)) }
                            }
                            diagnostics?.streamFinished()
                        }
                        "response.incomplete" -> {
                            val reason = json.optJSONObject("response")
                                ?.optJSONObject("incomplete_details")?.optString("reason")
                                ?: json.optJSONObject("incomplete_details")?.optString("reason").orEmpty()
                            requireComplete(if (reason == "max_output_tokens") "length" else reason, false)
                        }
                        "response.failed" -> error("接口返回流式生成错误，可复制错误详情排查")
                    }
                    continue
                }
                val choice = json.optJSONArray("choices")?.optJSONObject(0) ?: continue
                if (choice.optInt("index", 0) != 0) continue
                val delta = choice.optJSONObject("delta")
                (delta?.opt("content") as? String)?.let { content.append(it) }
                (choice.opt("finish_reason") as? String)?.takeIf { it.isNotBlank() }?.let {
                    finishReason = it.lowercase()
                    requireComplete(finishReason, allowMissingFinishReason)
                }
            } else if (line == "data" || line.startsWith("data:")) {
                if (data.isNotEmpty()) data.append('\n')
                data.append(line.removePrefix("data").removePrefix(":").removePrefix(" "))
            }
        }
        if (responsesCompleted) {
            return content.toString().trim().also {
                check(it.isNotBlank()) { "模型未返回有效回复内容" }
            }
        }
        error("流式响应中断，未收到完整结束标记，请重试")
    }

    private fun requireComplete(reason: String, allowMissingFinishReason: Boolean = false) {
        val normalized = reason.trim().lowercase()
        check(normalized != "length" && normalized != "max_output_tokens") { "模型输出被截断，请重试或更换支持更长输出的模型" }
        if (allowMissingFinishReason && normalized.isBlank()) return
        check(normalized == "stop") { "模型未正常完成回复，请重试或检查模型配置" }
    }
}

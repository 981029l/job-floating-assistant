package com.assistant.job

import org.json.JSONArray
import org.json.JSONObject

internal data class GreetingInput(
    val model: String,
    val prompt: String,
    val mode: GenerationMode,
    val jdText: String,
    val resume: String,
    val chatHistory: String = "",
    val latestMessage: String = "",
    val screenText: String = "",
    val resumeStatus: String = "",
    val elapsedTime: String = ""
)

internal object GreetingRequestBuilder {
    private val templateFields = mapOf(
        "jdText" to "job_description",
        "resume" to "candidate.resume",
        "chatHistory" to "conversation.history",
        "latestMessage" to "conversation.latest_message",
        "screenText" to "conversation.screen_text",
        "resumeStatus" to "conversation.resume_status",
        "elapsedTime" to "conversation.elapsed_time"
    )

    fun match(input: GreetingInput): JSONObject = request(
        input.model,
        GreetingRules.matchPrompt + "\n\n" + GreetingRules.grounding(input.jdText),
        JobMatch.source(input)
    )

    fun build(input: GreetingInput, match: JobMatch): JSONObject {
        val instructions = templateFields.entries.fold(input.prompt) { text, (placeholder, field) ->
            text.replace("{{$placeholder}}", "（读取 user JSON 的 $field 字段）")
        } + "\n\n" + GreetingRules.grounding(input.jdText) + "\n\n" + GreetingRules.writeFromMatch

        val inputs = JSONObject().apply {
            put("job_description", input.jdText)
            put("candidate", JSONObject().apply {
                put("resume", input.resume)
            })
            put("job_match", match.forInput(input))
            put("conversation", JSONObject().apply {
                put("mode", input.mode.tabTitle)
                put("history", input.chatHistory)
                put("latest_message", input.latestMessage)
                put("screen_text", if (input.screenText.trim() == input.jdText.trim()) "" else input.screenText)
                put("resume_status", input.resumeStatus)
                put("elapsed_time", input.elapsedTime)
            })
        }

        return request(input.model, instructions, inputs)
    }

    fun direct(input: GreetingInput): JSONObject {
        require(input.jdText.isNotBlank()) { "未确认当前岗位 JD，请打开岗位详情页读取，或粘贴完整 JD 后再生成" }
        require(input.resume.isNotBlank()) { "请先录入完整简历，才能根据真实经历匹配岗位" }
        val instructions = templateFields.entries.fold(input.prompt) { text, (placeholder, field) ->
            text.replace("{{$placeholder}}", "（读取 user JSON 的 $field 字段）")
        } + "\n\n" + GreetingRules.grounding(input.jdText) + "\n\n" +
            "【快速直出模式】严格以 candidate.resume 为唯一事实依据，优先对齐 job_description 的核心职责与技术栈；未在简历体现的能力不编造，不输出“简历未体现/没有体现”等内部核对词。"

        val inputs = JSONObject().apply {
            put("job_description", input.jdText)
            put("candidate", JSONObject().apply {
                put("resume", input.resume)
            })
            put("conversation", JSONObject().apply {
                put("mode", input.mode.tabTitle)
                put("history", input.chatHistory)
                put("latest_message", input.latestMessage)
                put("screen_text", if (input.screenText.trim() == input.jdText.trim()) "" else input.screenText)
                put("resume_status", input.resumeStatus)
                put("elapsed_time", input.elapsedTime)
            })
        }

        return request(input.model, instructions, inputs)
    }

    private fun request(model: String, instructions: String, inputs: JSONObject): JSONObject =
        JSONObject().apply {
            put("model", model)
            put("stream", true)
            put("temperature", 0.3)
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", instructions))
                put(JSONObject().put("role", "user").put("content", inputs.toString()))
            })
        }
}

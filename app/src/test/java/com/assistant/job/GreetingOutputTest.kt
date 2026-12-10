package com.assistant.job

import org.junit.Assert.*
import org.junit.Test

class GreetingOutputTest {
    @Suppress("UNCHECKED_CAST")
    private fun parse(raw: String): List<GreetingOption> {
        val parser = DeepSeekClient::class.java.getDeclaredMethod("parseOptions", String::class.java, GenerationMode::class.java)
        parser.isAccessible = true
        return parser.invoke(DeepSeekClient, raw, GenerationMode.FIRST_ICEBREAK) as List<GreetingOption>
    }

    @Test fun chosenProjectAndTechnicalClaimsAreNotSilentlyRewritten() {
        val text = "您好，我曾负责企业级AI知识库，具备SSE流式交互经验，并完成相关页面性能优化。"
        assertEquals(text, parse(text).single().text)
    }

    @Test fun bothOptionsRetainTheirOwnEvidence() {
        val first = "您好，我有PC端和小程序开发经验，负责过多端功能交付与联调，希望交流岗位需求。"
        val second = "您好，我有Canvas渲染与性能优化实践，希望进一步交流认知评估产品的前端工作。"
        val options = parse("===风格一===\r\n$first\r\n\r\n===风格二===\r\n$second")
        assertEquals(listOf(first, second), options.map { it.text })
    }

    @Test fun personalizedGreetingAvoidsDuplicatePrefix() {
        val addressed = "李女士您好，我有多年跨端和全栈开发经验。"
        val plain = "我有多年跨端和全栈开发经验。"
        val options = parse("===风格一===\n$addressed\n===风格二===\n$plain")
        assertEquals(addressed, options[0].text)
        assertEquals("您好，$plain", options[1].text)
    }

    @Test fun splitsTwoOptionsEvenWhenFirstHeaderIsOmittedOrSeparatedByBlankLine() {
        val first = "您好，我有多年Shopify独立站开发与Node.js接口落地经验。"
        val second = "您好，我做过Dawn主题二次开发与Core Web Vitals性能优化。"

        val missingFirstHeader = parse("$first\n\n===风格二===\n$second")
        assertEquals(listOf(first, second), missingFirstHeader.map { it.text })

        val blankLineOnly = parse("$first\n\n$second")
        assertEquals(listOf(first, second), blankLineOnly.map { it.text })
    }
}

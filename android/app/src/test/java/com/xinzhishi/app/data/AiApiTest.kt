package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class AiApiTest {
    @Test
    fun chatEndpointAddsV1ForBareHost() {
        assertEquals("https://api.deepseek.com/v1/chat/completions", AiApi.chatEndpoint("https://api.deepseek.com"))
        assertEquals("https://api.openai.com/v1/chat/completions", AiApi.chatEndpoint("https://api.openai.com/v1/"))
        assertEquals("https://openrouter.ai/api/v1/chat/completions", AiApi.chatEndpoint("https://openrouter.ai/api/v1"))
        assertEquals("https://example.com/chat/completions", AiApi.chatEndpoint("https://example.com/chat/completions"))
    }

    @Test
    fun modelCandidatesTryModelsAndV1Models() {
        assertEquals(
            listOf("https://api.deepseek.com/models", "https://api.deepseek.com/v1/models"),
            AiApi.modelEndpointCandidates("https://api.deepseek.com"),
        )
        assertEquals(
            listOf("https://api.openai.com/v1/models"),
            AiApi.modelEndpointCandidates("https://api.openai.com/v1/chat/completions"),
        )
        assertEquals(
            listOf("http://10.0.2.2:18080/v1/models"),
            AiApi.modelEndpointCandidates("http://10.0.2.2:18080/v1"),
        )
    }
}

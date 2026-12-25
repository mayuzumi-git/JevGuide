package io.github.nisaka520.jevguide

import org.junit.Assert.*
import org.junit.Test

class VertexTest {
    @Test fun routes() {
        assertEquals("https://aiplatform.googleapis.com/v1/publishers/google/models/gemini-test:generateContent",
            Vertex.endpoint(Vertex.base("", "global"), "gemini-test"))
        val standard = Vertex.base("example-123", "global")
        assertEquals(Vertex.BASE + "/projects/example-123/locations/global", standard)
        assertTrue(Vertex.accepts(standard))
        assertTrue(Vertex.accepts(Vertex.base("example-123", "us-central1")))
        assertFalse(Vertex.accepts("https://aiplatform.googleapis.com.evil.example/v1"))
        assertTrue(runCatching { Vertex.endpoint(standard, "abc?key=x") }.isFailure)
        assertTrue(runCatching { Vertex.base("abc/other", "global") }.isFailure)
    }

    @Test fun multimodal() {
        val messages = listOf(mapOf("role" to "system", "content" to "rule"),
            mapOf("role" to "user", "content" to listOf(mapOf("type" to "text", "text" to "hello"),
                mapOf("type" to "image_url", "image_url" to mapOf("url" to "data:image/jpeg;base64,YQ==")))))
        val root = Json.parse(Vertex.payload(messages, 100, 0.1, true, "LOW"))
        assertEquals("rule", Json.at(root, "systemInstruction.parts.0.text"))
        assertEquals("hello", Json.at(root, "contents.0.parts.0.text"))
        assertEquals("YQ==", Json.at(root, "contents.0.parts.1.inlineData.data"))
        assertEquals("LOW", Json.at(root, "generationConfig.thinkingConfig.thinkingLevel"))
        assertEquals("application/json", Json.at(root, "generationConfig.responseMimeType"))
    }

    @Test fun response() {
        val body = """{"candidates":[{"finishReason":"STOP","content":{"parts":[{"thought":true,"text":"skip"},{"text":"你好"},{"text":"呀"}]}}]}"""
        assertEquals(ChatResult.Ok("你好呀"), Vertex.parse(body))
        assertTrue(Vertex.parse(body.replace("STOP", "MAX_TOKENS")) is ChatResult.Err)
        assertTrue(Vertex.parse("{}") is ChatResult.Err)
    }

    @Test fun judgment() {
        val raw = """{"intent":"邀约见面或请客","intentP":0.9,"emotions":{"高兴":0.7,"平静":0.3},"urgency":1,"style":"建议正常交流","styleP":0.8,"advice":"先问清楚细节再答复","needReply":1,"risk":0.6,"guide":72}"""
        fun read(enabled: Boolean) = Verdicts.parse((GeminiJudge.convert(raw, enabled) as JevResult.Ok).body, "zh")!!
        assertEquals(72, read(true).guidePercent())
        assertEquals("高兴", read(true).emotions.first().first)
        assertNotNull(read(true).riskLine())
        assertNull(read(false).guidePercent())
        assertTrue(GeminiJudge.convert(raw.replace("72", "127"), true) is JevResult.Err)
        assertTrue(GeminiJudge.convert("{}", false) is JevResult.Err)
    }
}

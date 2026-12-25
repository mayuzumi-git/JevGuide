package io.github.nisaka520.jevguide

import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** Native generateContent. Never forward a Google credential to a custom host or redirect. */
object Vertex {
    const val BASE = "https://aiplatform.googleapis.com/v1"
    const val MODEL = "gemini-3.8-flash"
    private val projectId = Regex("[a-z0-9][a-z0-9-]{0,62}")
    private val region = Regex("[a-z][a-z0-9-]{0,39}")
    private val modelId = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}")

    fun base(project: String, location: String): String {
        if (project.isEmpty()) return BASE
        require(projectId.matches(project) && region.matches(location))
        val prefix = if (location == "global") "" else "$location-"
        return "https://${prefix}aiplatform.googleapis.com/v1/projects/$project/locations/$location"
    }

    fun accepts(url: String): Boolean {
        if (url == BASE) return true
        val p = url.substringAfter("/projects/", "").substringBefore("/")
        val loc = url.substringAfter("/locations/", "")
        return projectId.matches(p) && region.matches(loc) && url == base(p, loc)
    }

    fun endpoint(url: String, model: String): String {
        require(accepts(url) && modelId.matches(model))
        return "$url/publishers/google/models/$model:generateContent"
    }

    fun payload(messages: List<Map<String, Any?>>, limit: Int, temp: Double,
                json: Boolean, thinking: String): String {
        val systems = mutableListOf<Map<String, String>>()
        val contents = mutableListOf<Map<String, Any>>()
        for (m in messages) {
            val c = m["content"]
            if (m["role"] == "system") {
                systems.add(mapOf("text" to (c as String)))
                continue
            }
            val parts = if (c is String) listOf(mapOf("text" to c)) else Json.list(c).map {
                when (Json.at(it, "type")) {
                    "text" -> mapOf("text" to Json.str(Json.at(it, "text")))
                    "image_url" -> {
                        val data = Json.str(Json.at(it, "image_url.url"))
                        require(data.startsWith("data:image/jpeg;base64,"))
                        mapOf("inlineData" to mapOf("mimeType" to "image/jpeg", "data" to data.substringAfter(',')))
                    }
                    else -> error("Unsupported part")
                }
            }
            contents.add(mapOf("role" to if (m["role"] == "assistant") "model" else "user", "parts" to parts))
        }
        val config = mutableMapOf<String, Any>("temperature" to temp, "maxOutputTokens" to limit.coerceAtLeast(4096))
        if (json) config["responseMimeType"] = "application/json"
        if (thinking.isNotEmpty()) config["thinkingConfig"] = mapOf("thinkingLevel" to thinking)
        val request = mutableMapOf<String, Any>("contents" to contents, "generationConfig" to config)
        if (systems.isNotEmpty()) request["systemInstruction"] = mapOf("parts" to systems)
        return Json.write(request)
    }

    fun parse(body: String): ChatResult {
        val root = Json.parse(body)
        val end = Json.str(Json.at(root, "candidates.0.finishReason"))
        if (end.isNotBlank() && end != "STOP") return ChatResult.Err("Vertex 输出未完成（${end.take(32)}）")
        val answer = Json.list(Json.at(root, "candidates.0.content.parts"))
            .filter { Json.at(it, "thought") != true }
            .joinToString("") { Json.str(Json.at(it, "text")) }.trim()
        return if (answer.isEmpty()) ChatResult.Err("Vertex 未返回文本，请检查内容过滤或模型设置")
            else ChatResult.Ok(answer)
    }

    fun call(url: String, key: String, model: String, messages: List<Map<String, Any?>>,
             timeout: Int, limit: Int, temp: Double, json: Boolean = false, thinking: String = ""): ChatResult {
        if (key.isBlank()) return ChatResult.Err("请先保存 Vertex AI 密钥")
        return try {
            val conn = URL(endpoint(url, model)).openConnection() as HttpsURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 15000
                conn.readTimeout = timeout.coerceAtLeast(60000)
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.setRequestProperty("x-goog-api-key", key)
                conn.outputStream.bufferedWriter(Charsets.UTF_8).use {
                    it.write(payload(messages, limit, temp, json, thinking))
                }
                val code = conn.responseCode
                if (code in 200..299) parse(conn.inputStream.bufferedReader().use { it.readText() })
                else {
                    val reason = when (code) {
                        400 -> "检查密钥、模型参数，尝试将思考强度设为默认"
                        401, 403 -> "检查密钥权限、项目 ID、Vertex AI API 和计费状态"
                        404 -> "检查模型 ID、项目及地区"
                        429 -> "配额或并发受限，请稍后重试"
                        else -> "服务请求失败"
                    }
                    ChatResult.Err("Vertex HTTP $code · $reason")
                }
            } finally { conn.disconnect() }
        } catch (_: IllegalArgumentException) {
            ChatResult.Err("检查 Vertex 地址、模型 ID 和输入格式")
        } catch (e: Exception) {
            ChatResult.Err("Vertex 请求失败（${e.javaClass.simpleName}）")
        }
    }
}

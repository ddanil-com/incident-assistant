package com.incident

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

@Serializable
private data class AnthropicMessage(val role: String, val content: String)

@Serializable
private data class AnthropicRequest(
    val model: String,
    val max_tokens: Int,
    val messages: List<AnthropicMessage>
)

@Serializable
private data class ContentBlock(val type: String, val text: String = "")

@Serializable
private data class AnthropicResponse(val content: List<ContentBlock>)

class LlmClient(private val apiKey: String) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }
    private val mediaType = "application/json".toMediaType()

    fun complete(prompt: String): String {
        val body = json.encodeToString(
            AnthropicRequest(
                model = "claude-sonnet-4-6",
                max_tokens = 1024,
                messages = listOf(AnthropicMessage("user", prompt))
            )
        )

        val request = Request.Builder()
            .url("https://api.anthropic.com/v1/messages")
            .addHeader("x-api-key", apiKey)
            .addHeader("anthropic-version", "2023-06-01")
            .addHeader("content-type", "application/json")
            .post(body.toRequestBody(mediaType))
            .build()

        http.newCall(request).execute().use { response ->
            val responseBody = response.body?.string()
                ?: throw RetryableException("Empty response from Anthropic API")

            when (response.code) {
                401, 403 -> throw AuthException("Invalid API key or unauthorized (${response.code})")
                429 -> throw RetryableException("Rate limit exceeded — slow down requests (429)")
                in 500..599 -> throw RetryableException("Anthropic API server error (${response.code})")
            }

            if (!response.isSuccessful) {
                throw RetryableException("Anthropic API error ${response.code}: $responseBody")
            }

            val parsed = json.decodeFromString<AnthropicResponse>(responseBody)
            return parsed.content.firstOrNull { it.type == "text" }?.text
                ?: throw RetryableException("No text content in Anthropic response")
        }
    }
}

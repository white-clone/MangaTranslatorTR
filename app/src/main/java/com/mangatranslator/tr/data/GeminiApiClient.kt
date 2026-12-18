package com.mangatranslator.tr.data

import com.mangatranslator.tr.model.DEFAULT_GEMINI_MODEL
import com.mangatranslator.tr.model.PageTranslationResult
import com.mangatranslator.tr.model.TranslationSettings
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Google Gemini API istemcisi (İngilizce -> Türkçe).
 * Anahtar Google AI Studio'dan ücretsiz alınabilir.
 */
class GeminiApiClient {

    suspend fun translateMangaPage(
        base64Image: String,
        mediaType: String,
        settings: TranslationSettings,
        previousSummaries: List<String> = emptyList()
    ): PageTranslationResult {
        if (settings.geminiApiKey.isBlank()) {
            throw ApiException("Lütfen Ayarlar bölümünden Gemini API anahtarınızı girin.")
        }
        val model = settings.geminiModel.trim().ifBlank { DEFAULT_GEMINI_MODEL }

        val requestPayload = buildJsonObject {
            putJsonObject("system_instruction") {
                putJsonArray("parts") {
                    addJsonObject { put("text", TranslationPrompt.buildSystemPrompt(settings)) }
                }
            }
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        addJsonObject {
                            putJsonObject("inline_data") {
                                put("mime_type", mediaType)
                                put("data", base64Image)
                            }
                        }
                        addJsonObject { put("text", TranslationPrompt.buildUserText(previousSummaries)) }
                    }
                }
            }
            putJsonObject("generationConfig") {
                put("responseMimeType", "application/json")
            }
        }

        val responseBody = HttpRetry.postJson(
            url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent",
            headers = mapOf("x-goog-api-key" to settings.geminiApiKey.trim()),
            body = requestPayload.toString(),
            serviceName = "Gemini"
        )

        val root = TranslationPrompt.json.parseToJsonElement(responseBody).jsonObject

        val candidates = root["candidates"] as? JsonArray
        val first = candidates?.firstOrNull() as? JsonObject
        if (first == null) {
            val blockReason = ((root["promptFeedback"] as? JsonObject)?.get("blockReason") as? JsonPrimitive)?.contentOrNull
            throw ApiException(
                if (blockReason != null) "Gemini bu sayfayı işlemeyi reddetti ($blockReason)."
                else "Gemini boş yanıt döndürdü. Tekrar deneyin."
            )
        }

        val parts = (first["content"] as? JsonObject)?.get("parts") as? JsonArray
        val rawText = parts.orEmpty()
            .mapNotNull { part ->
                val obj = part as? JsonObject ?: return@mapNotNull null
                val isThought = (obj["thought"] as? JsonPrimitive)?.booleanOrNull ?: false
                if (isThought) null else (obj["text"] as? JsonPrimitive)?.contentOrNull
            }
            .joinToString("")

        if (rawText.isBlank()) {
            val finish = (first["finishReason"] as? JsonPrimitive)?.contentOrNull
            throw ApiException("Gemini çeviri metni döndürmedi (${finish ?: "bilinmiyor"}). Tekrar deneyin.")
        }

        val usage = root["usageMetadata"] as? JsonObject
        val inTokens = (usage?.get("promptTokenCount") as? JsonPrimitive)?.intOrNull ?: 0
        val outTokens = (usage?.get("candidatesTokenCount") as? JsonPrimitive)?.intOrNull ?: 0

        return TranslationPrompt.parseModelOutput(rawText, settings, inTokens, outTokens, model)
    }

    @Suppress("unused")
    private fun JsonPrimitive.safeBool(): Boolean = runCatching { boolean }.getOrDefault(false)
}

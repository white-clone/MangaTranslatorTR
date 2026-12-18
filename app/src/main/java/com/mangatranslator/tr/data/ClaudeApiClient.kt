package com.mangatranslator.tr.data

import com.mangatranslator.tr.model.PageTranslationResult
import com.mangatranslator.tr.model.TranslationSettings
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Anthropic Claude Vision API istemcisi (İngilizce -> Türkçe).
 * Yeniden deneme mantığı HttpRetry içinde tek yerde toplanır.
 */
class ClaudeApiClient {

    suspend fun translateMangaPage(
        base64Image: String,
        mediaType: String,
        settings: TranslationSettings,
        previousSummaries: List<String> = emptyList()
    ): PageTranslationResult {
        if (settings.claudeApiKey.isBlank()) {
            throw ApiException("Lütfen Ayarlar bölümünden Claude API anahtarınızı girin.")
        }

        val requestPayload = buildJsonObject {
            put("model", settings.model)
            put("max_tokens", 16000)
            put("system", TranslationPrompt.buildSystemPrompt(settings))
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        addJsonObject {
                            put("type", "image")
                            putJsonObject("source") {
                                put("type", "base64")
                                put("media_type", mediaType)
                                put("data", base64Image)
                            }
                        }
                        addJsonObject {
                            put("type", "text")
                            put("text", TranslationPrompt.buildUserText(previousSummaries))
                        }
                    }
                }
            }
        }

        val responseBody = HttpRetry.postJson(
            url = "https://api.anthropic.com/v1/messages",
            headers = mapOf(
                "x-api-key" to settings.claudeApiKey.trim(),
                "anthropic-version" to "2023-06-01"
            ),
            body = requestPayload.toString(),
            serviceName = "Claude"
        )

        val root = TranslationPrompt.json.parseToJsonElement(responseBody).jsonObject

        val stopReason = (root["stop_reason"] as? JsonPrimitive)?.contentOrNull
        if (stopReason == "refusal") {
            throw ApiException("Claude bu sayfayı çevirmeyi reddetti. Başka bir sayfa veya servis deneyin.")
        }

        val contentArray = root["content"] as? JsonArray
            ?: throw ApiException("Claude beklenen içeriği döndürmedi.")

        // Yalnızca metin bloklarını al (düşünme blokları atlanır)
        val rawText = contentArray
            .mapNotNull { block ->
                val obj = block as? JsonObject ?: return@mapNotNull null
                if ((obj["type"] as? JsonPrimitive)?.contentOrNull != "text") return@mapNotNull null
                (obj["text"] as? JsonPrimitive)?.contentOrNull
            }
            .joinToString("")

        if (rawText.isBlank() && stopReason == "max_tokens") {
            throw ApiException("Claude yanıtı yarıda kesildi. Tekrar deneyin.")
        }

        val usageObj = root["usage"] as? JsonObject
        val inTokens = (usageObj?.get("input_tokens") as? JsonPrimitive)?.intOrNull ?: 0
        val outTokens = (usageObj?.get("output_tokens") as? JsonPrimitive)?.intOrNull ?: 0

        return TranslationPrompt.parseModelOutput(rawText, settings, inTokens, outTokens, settings.model)
    }
}

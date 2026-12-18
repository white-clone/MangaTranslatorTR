package com.mangatranslator.tr.data

import android.graphics.Bitmap
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.mangatranslator.tr.model.PageTranslationResult
import com.mangatranslator.tr.model.ReadingDirection
import com.mangatranslator.tr.model.TextRegion
import com.mangatranslator.tr.model.TranslationSettings
import kotlinx.coroutines.tasks.await
import java.util.Locale

/**
 * Anahtarsız, ücretsiz çeviri: yazıyı telefonda okur (Google ML Kit)
 * ve telefonun çevrimdışı İngilizce -> Türkçe modeliyle çevirir.
 * İlk kullanımda ~30 MB'lık dil paketi bir kez indirilir.
 * Kalitesi Claude/Gemini'den düşüktür (kelime kelime çeviri).
 */
class OnDeviceTranslator {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val translator by lazy {
        Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(TranslateLanguage.ENGLISH)
                .setTargetLanguage(TranslateLanguage.TURKISH)
                .build()
        )
    }

    suspend fun translateMangaPage(
        bitmap: Bitmap,
        settings: TranslationSettings
    ): PageTranslationResult {
        try {
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
        } catch (e: Exception) {
            throw ApiException(
                "Telefonun Türkçe çeviri paketi indirilemedi. İnternet bağlantısını kontrol edip tekrar deneyin."
            )
        }

        val visionText = try {
            recognizer.process(InputImage.fromBitmap(bitmap, 0)).await()
        } catch (e: Exception) {
            throw ApiException(
                "Sayfadaki yazılar okunamadı. Yazı okuma modeli ilk kurulumda Google Play Hizmetleri üzerinden " +
                    "indiriliyor olabilir; internet açıkken bir dakika bekleyip tekrar deneyin. " +
                    "(${e.message ?: "bilinmeyen hata"})"
            )
        }

        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()

        data class Block(val text: String, val top: Int, val left: Int, val bottom: Int, val right: Int)

        val blocks = visionText.textBlocks.mapNotNull { block ->
            val box = block.boundingBox ?: return@mapNotNull null
            val text = block.lines.joinToString(" ") { it.text }.replace(Regex("\\s+"), " ").trim()
            // Harf içermeyen veya çok kısa parçaları atla (gürültü)
            if (text.count { it.isLetter() } < 2) return@mapNotNull null
            Block(text, box.top, box.left, box.bottom, box.right)
        }

        // Okuma sırası: yukarıdan aşağı; aynı satır bandında manga için sağdan sola
        val band = (h * 0.05f).coerceAtLeast(1f)
        val sorted = blocks.sortedWith(
            compareBy<Block> { (it.top / band).toInt() }
                .thenBy { if (settings.readingDirection == ReadingDirection.RTL) -it.left else it.left }
        )

        val regions = sorted.mapIndexed { idx, b ->
            val translated = try {
                translator.translate(toSentenceCase(b.text)).await()
            } catch (e: Exception) {
                throw ApiException("Telefon içi çeviri başarısız oldu: ${e.message ?: "bilinmeyen hata"}")
            }
            TextRegion(
                order = idx + 1,
                regionType = "speech",
                bbox = listOf(
                    (b.top * 1000f / h).toInt().coerceIn(0, 1000),
                    (b.left * 1000f / w).toInt().coerceIn(0, 1000),
                    (b.bottom * 1000f / h).toInt().coerceIn(0, 1000),
                    (b.right * 1000f / w).toInt().coerceIn(0, 1000)
                ),
                originalEn = b.text,
                translatedTr = translated.trim(),
                renderOnImage = true
            )
        }.filter { it.translatedTr.isNotBlank() && it.bbox[2] > it.bbox[0] && it.bbox[3] > it.bbox[1] }

        return PageTranslationResult(
            pageSummaryTr = "",
            regions = regions,
            inputTokens = 0,
            outputTokens = 0,
            modelUsed = "Telefon içi çeviri"
        )
    }

    /**
     * Mangadaki TAMAMI BÜYÜK HARF metinler çeviriyi bozar;
     * cümle düzenine çevirip "I" zamirini korur.
     */
    private fun toSentenceCase(text: String): String {
        val letters = text.filter { it.isLetter() }
        val mostlyUpper = letters.isNotEmpty() && letters.count { it.isUpperCase() } >= letters.length * 0.7
        if (!mostlyUpper) return text

        val lower = text.lowercase(Locale.ENGLISH)
        val sb = StringBuilder(lower.length)
        var capitalizeNext = true
        for (ch in lower) {
            if (capitalizeNext && ch.isLetter()) {
                sb.append(ch.uppercaseChar())
                capitalizeNext = false
            } else {
                sb.append(ch)
            }
            if (ch == '.' || ch == '!' || ch == '?') capitalizeNext = true
        }
        return sb.toString()
            .replace(Regex("\\bi\\b"), "I")
            .replace(Regex("\\bi'"), "I'")
    }
}

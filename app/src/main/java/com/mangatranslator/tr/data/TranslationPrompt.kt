package com.mangatranslator.tr.data

import com.mangatranslator.tr.model.HonorificsMode
import com.mangatranslator.tr.model.PageTranslationResult
import com.mangatranslator.tr.model.ReadingDirection
import com.mangatranslator.tr.model.SourceLanguage
import com.mangatranslator.tr.model.TextRegion
import com.mangatranslator.tr.model.TranslationSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.roundToInt

/**
 * Claude ve Gemini için ortak çeviri talimatı ve yanıt ayrıştırma.
 * Sabit talimat önce, değişken kısım (önceki sayfa özetleri) sonda gelir.
 */
object TranslationPrompt {

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val validTypes = setOf("speech", "thought", "narration", "shout", "whisper", "sfx", "sign")
    private val validStyles = setOf("normal", "bold", "italic")

    fun buildSystemPrompt(settings: TranslationSettings): String {
        val directionRule = if (settings.readingDirection == ReadingDirection.RTL) {
            "Okuma sırası: Geleneksel Japon mangası gibi SAĞDAN SOLA, YUKARIDAN AŞAĞIYA (RTL)."
        } else {
            "Okuma sırası: Webtoon gibi SOLDAN SAĞA, YUKARIDAN AŞAĞIYA (LTR)."
        }

        val honorificRule = if (settings.honorificsMode == HonorificsMode.PRESERVE) {
            "Onur ekleri: -san, -kun, -chan, -sama, -sensei, -senpai eklerini orijinal metinde geçiyorsa koru."
        } else {
            "Onur ekleri: Japonca onur eklerini doğal Türkçe karşılıklarına uyarla (abi, abla, usta, hocam, efendim)."
        }

        val sfxRule = if (settings.translateSfx) {
            "Ses efektleri (SFX): Tespit et ve doğal Türkçe çizgi roman ses efektlerine çevir (BAM -> GÜM!, WHOOSH -> VUUUŞ, THUMP -> KÜT, GASP -> HIH!)."
        } else {
            "Ses efektleri (SFX): Arka plan ses efektlerini atla; yalnızca konuşma, düşünce, anlatım ve önemli tabelaları çevir."
        }

        val src = settings.sourceLanguage.nameInPrompt
        val verticalNote = if (settings.sourceLanguage == SourceLanguage.EN) "" else
            "\n8. Dikey yazılmış (yukarıdan aşağı) metinleri de eksiksiz oku; her balonu tek bölge olarak ver."

        val base = """
Sen profesyonel bir manga çevirmeni ve editörüsün. Görevin verilen manga sayfasındaki tüm metinleri (kaynak dil: ${src}) tespit edip doğal, akıcı, konuşma diline uygun Türkçeye çevirmektir.

### ÇEVİRİ KURALLARI
1. Doğal Türkçe: Birebir çeviri kokan ifadelerden kaçın; sahnedeki duyguya uygun gerçek Türkçe konuşma dili kullan.
2. Kısalık: Manga balonları dardır. Anlamı kaybetmeden kısa ve vurucu Türkçe cümleler seç.
3. Sen / Siz Tutarlılığı: Karakterlerin yakınlığına ve hiyerarşisine göre 'sen' veya 'siz' hitabını sahne boyunca tutarlı tut.
4. $directionRule
5. $honorificRule
6. $sfxRule
7. Koordinat Hassasiyeti: Her metin bölgesi için bbox değerini [ymin, xmin, ymax, xmax] olarak 0-1000 arası tam sayı ver (görselin yüksekliğine ve genişliğine göre oransal). Kutu balon çizgisini kesmeden yalnızca içindeki metin alanını kapsamalıdır.$verticalNote

### ÇIKTI ŞEMASI (YALNIZCA GEÇERLİ JSON DÖNDÜR, BAŞKA AÇIKLAMA YAZMA)
{
  "page_summary_tr": "Sayfanın sonraki sayfa bağlamı için 1-2 cümlelik Türkçe özeti",
  "regions": [
    {
      "order": 1,
      "region_type": "speech | thought | narration | shout | whisper | sfx | sign",
      "bbox": [ymin, xmin, ymax, xmax],
      "original_en": "Orijinal metin (kaynak dilde)",
      "translated_tr": "Doğal Türkçe çeviri",
      "speaker_hint": "Konuşan kişi ipucu",
      "font_style": "normal | bold | italic"
    }
  ]
}
Sayfada hiç metin yoksa regions listesini boş [] döndür.
        """.trim()

        return if (settings.glossaryText.isNotBlank()) {
            base + "\n\n### KULLANICI SÖZLÜĞÜ VE KARAKTER KILAVUZU (KESİNLİKLE UY)\n" + settings.glossaryText.trim()
        } else {
            base
        }
    }

    fun buildUserText(previousSummaries: List<String>): String = buildString {
        append(
            "Bu manga sayfasındaki tüm metin bölgelerini tespit et ve doğal, akıcı Türkçeye çevir. " +
                "Yalnızca istenen JSON şemasını döndür."
        )
        if (previousSummaries.isNotEmpty()) {
            append("\n\nÖnceki sayfaların kısa özeti (hitap ve bağlam tutarlılığı için):\n")
            previousSummaries.takeLast(3).forEach { summary ->
                append("- ").append(summary.take(500)).append("\n")
            }
        }
    }

    /** Model metin yanıtını temizlenmiş bölge listesine çevirir. */
    fun parseModelOutput(
        rawText: String,
        settings: TranslationSettings,
        inputTokens: Int,
        outputTokens: Int,
        modelUsed: String
    ): PageTranslationResult {
        val element = try {
            json.parseToJsonElement(extractJsonBlock(rawText))
        } catch (e: Exception) {
            throw ApiException("Çeviri yanıtı okunamadı (beklenen JSON gelmedi). Tekrar deneyin.")
        }

        val rootObj = element as? JsonObject
        val regionsArray: JsonArray = when {
            rootObj != null -> rootObj["regions"] as? JsonArray ?: JsonArray(emptyList())
            element is JsonArray -> element
            else -> JsonArray(emptyList())
        }
        val summary = rootObj?.str("page_summary_tr").orEmpty()

        val regions = regionsArray.mapIndexedNotNull { idx, el ->
            val o = el as? JsonObject ?: return@mapIndexedNotNull null
            val bboxRaw = (o["bbox"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull?.roundToInt() }
                ?: return@mapIndexedNotNull null
            if (bboxRaw.size != 4) return@mapIndexedNotNull null
            val ymin = bboxRaw[0].coerceIn(0, 1000)
            val xmin = bboxRaw[1].coerceIn(0, 1000)
            val ymax = bboxRaw[2].coerceIn(0, 1000)
            val xmax = bboxRaw[3].coerceIn(0, 1000)
            if (ymax <= ymin || xmax <= xmin) return@mapIndexedNotNull null

            val translated = o.str("translated_tr")
            if (translated.isBlank()) return@mapIndexedNotNull null

            val type = o.str("region_type").takeIf { it in validTypes } ?: "speech"
            val style = o.str("font_style").takeIf { it in validStyles } ?: "normal"
            val order = (o["order"] as? JsonPrimitive)?.doubleOrNull?.roundToInt()?.takeIf { it > 0 } ?: (idx + 1)

            TextRegion(
                order = order,
                regionType = type,
                bbox = listOf(ymin, xmin, ymax, xmax),
                originalEn = o.str("original_en"),
                translatedTr = translated,
                speakerHint = o.str("speaker_hint"),
                fontStyle = style,
                renderOnImage = if (type == "sfx") settings.renderSfxOnImage else true
            )
        }.sortedBy { it.order }

        return PageTranslationResult(
            pageSummaryTr = summary,
            regions = regions,
            inputTokens = inputTokens,
            outputTokens = outputTokens,
            modelUsed = modelUsed
        )
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    private fun extractJsonBlock(raw: String): String {
        val trimmed = raw.trim()
        val fenceRegex = Regex("""```(?:json)?\s*([\[{].*?[\]}])\s*```""", RegexOption.DOT_MATCHES_ALL)
        fenceRegex.find(trimmed)?.let { return it.groupValues[1] }

        val start = trimmed.indexOfFirst { it == '{' || it == '[' }
        val end = trimmed.indexOfLast { it == '}' || it == ']' }
        if (start != -1 && end > start) {
            return trimmed.substring(start, end + 1)
        }
        return trimmed
    }

    @Suppress("unused")
    private fun JsonElement.asObjectOrNull(): JsonObject? = this as? JsonObject
}

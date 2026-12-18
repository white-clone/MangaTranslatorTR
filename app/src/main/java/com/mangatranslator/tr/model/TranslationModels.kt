package com.mangatranslator.tr.model

import android.graphics.Bitmap
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Yükleme ve indirme için kesin 5 MB dosya boyutu sınırı. */
const val MAX_IMAGE_BYTES: Long = 5L * 1024L * 1024L
const val MAX_VISION_API_BYTES: Long = 4_500_000L
const val MAX_VISION_DIMENSION: Int = 1568

const val DEFAULT_CLAUDE_MODEL = "claude-sonnet-5-5"
const val DEFAULT_GEMINI_MODEL = "gemini-3.8-flash"

/** Çeviriyi hangi servisin yapacağı. */
enum class TranslationEngine(val code: String, val labelTr: String) {
    GEMINI("gemini", "Gemini"),
    CLAUDE("claude", "Claude"),
    ON_DEVICE("ondevice", "Telefon")
}

/** Mangadaki yazının dili. */
enum class SourceLanguage(val code: String, val labelTr: String, val nameInPrompt: String) {
    AUTO("auto", "Otomatik", "sayfadaki dil (İngilizce, Japonca, Korece veya Çince)"),
    EN("en", "İngilizce", "İngilizce"),
    JA("ja", "Japonca", "Japonca"),
    KO("ko", "Korece", "Korece"),
    ZH("zh", "Çince", "Çince")
}

enum class ReadingDirection(val code: String, val labelTr: String) {
    RTL("rtl", "Sağdan Sola (Manga)"),
    LTR("ltr", "Soldan Sağa (Webtoon)")
}

enum class HonorificsMode(val code: String, val labelTr: String) {
    PRESERVE("preserve", "Onur eklerini koru (-san, -kun)"),
    ADAPT("adapt", "Türkçeye uyarla (abi, usta)")
}

@Serializable
data class TextRegion(
    val order: Int = 1,
    @SerialName("region_type") val regionType: String = "speech",
    val bbox: List<Int> = listOf(0, 0, 0, 0), // [ymin, xmin, ymax, xmax] -> 0..1000
    @SerialName("original_en") val originalEn: String = "",
    @SerialName("translated_tr") val translatedTr: String = "",
    @SerialName("speaker_hint") val speakerHint: String = "",
    @SerialName("font_style") val fontStyle: String = "normal",
    val renderOnImage: Boolean = true
)

data class PageTranslationResult(
    val pageSummaryTr: String,
    val regions: List<TextRegion>,
    val inputTokens: Int,
    val outputTokens: Int,
    val modelUsed: String
)

data class MangaPageItem(
    val id: String,
    val fileName: String,
    val sizeBytes: Long,
    val originalBitmap: Bitmap,
    val translatedBitmap: Bitmap? = null,
    val translationResult: PageTranslationResult? = null
)

data class TranslationSettings(
    val engine: TranslationEngine = TranslationEngine.GEMINI,
    val claudeApiKey: String = "",
    val model: String = DEFAULT_CLAUDE_MODEL,
    val geminiApiKey: String = "",
    val geminiModel: String = DEFAULT_GEMINI_MODEL,
    val sourceLanguage: SourceLanguage = SourceLanguage.EN,
    val useComicFont: Boolean = true,
    val readingDirection: ReadingDirection = ReadingDirection.RTL,
    val honorificsMode: HonorificsMode = HonorificsMode.PRESERVE,
    val translateSfx: Boolean = true,
    val renderSfxOnImage: Boolean = false,
    val glossaryText: String = ""
)

/** Kütüphanede saklanan tek sayfa. Görseller bölüm klasöründe dosya olarak durur. */
@Serializable
data class LibraryPageEntry(
    val fileName: String,
    val originalFile: String,
    val translatedFile: String,
    val summary: String = "",
    val modelUsed: String = "",
    val regions: List<TextRegion> = emptyList()
)

/** Kütüphanede saklanan bölüm (bir veya daha fazla çevrilmiş sayfa). */
@Serializable
data class LibraryChapter(
    val id: String,
    val title: String,
    val createdAt: Long,
    val pages: List<LibraryPageEntry> = emptyList()
)

/** GitHub'da bulunan daha yeni sürüm bilgisi. */
data class UpdateInfo(
    val versionName: String,
    val downloadUrl: String,
    val releaseNotes: String
)

data class AppUiState(
    val settings: TranslationSettings = TranslationSettings(),
    val pages: List<MangaPageItem> = emptyList(),
    val activePageIndex: Int = 0,
    val showTranslatedPreview: Boolean = true,
    val isTranslating: Boolean = false,
    val isSaving: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val availableUpdate: UpdateInfo? = null,
    val libraryChapters: List<LibraryChapter> = emptyList()
) {
    val activePage: MangaPageItem?
        get() = pages.getOrNull(activePageIndex)
}

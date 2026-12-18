package com.mangatranslator.tr.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mangatranslator.tr.data.ClaudeApiClient
import com.mangatranslator.tr.data.GeminiApiClient
import com.mangatranslator.tr.data.ImageProcessor
import com.mangatranslator.tr.data.LibraryStore
import com.mangatranslator.tr.model.LibraryChapter
import com.mangatranslator.tr.model.PageTranslationResult
import com.mangatranslator.tr.data.OnDeviceTranslator
import com.mangatranslator.tr.data.SettingsStore
import com.mangatranslator.tr.data.UpdateChecker
import com.mangatranslator.tr.model.AppUiState
import com.mangatranslator.tr.model.MangaPageItem
import com.mangatranslator.tr.model.TranslationEngine
import com.mangatranslator.tr.model.TranslationSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

class MangaTranslatorViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsStore = SettingsStore(application)
    private val claudeClient = ClaudeApiClient()
    private val geminiClient = GeminiApiClient()
    private val onDeviceTranslator = OnDeviceTranslator()
    val libraryStore = LibraryStore(application)

    /** Tarayıcıda en son açılan adres (ekrana dönünce kaldığı yerden açılır). */
    var lastBrowserUrl: String = "https://www.google.com"

    private val _uiState = MutableStateFlow(
        AppUiState(settings = settingsStore.load())
    )
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    init {
        ImageProcessor.loadFonts(application)
        refreshLibrary()
        // Açılışta GitHub'da yeni sürüm var mı bak
        viewModelScope.launch {
            val update = UpdateChecker.check()
            if (update != null) {
                _uiState.update { it.copy(availableUpdate = update) }
            }
        }
    }

    fun dismissUpdate() {
        _uiState.update { it.copy(availableUpdate = null) }
    }

    // ---------------- Kütüphane ----------------

    fun refreshLibrary() {
        viewModelScope.launch {
            val chapters = runCatching { libraryStore.list() }.getOrDefault(emptyList())
            _uiState.update { it.copy(libraryChapters = chapters) }
        }
    }

    /** Ekrandaki çevrilmiş sayfaları kütüphaneye bölüm olarak kaydeder. */
    fun saveToLibrary(title: String) {
        val pages = _uiState.value.pages
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true, errorMessage = null, statusMessage = "Kütüphaneye kaydediliyor...") }
            try {
                val chapter = libraryStore.save(title, pages)
                val chapters = libraryStore.list()
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        libraryChapters = chapters,
                        statusMessage = "\"${chapter.title}\" kütüphaneye kaydedildi (${chapter.pages.size} sayfa)."
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isSaving = false, statusMessage = null, errorMessage = e.message ?: "Kütüphaneye kaydedilemedi.")
                }
            }
        }
    }

    fun deleteChapter(id: String) {
        viewModelScope.launch {
            libraryStore.delete(id)
            val chapters = libraryStore.list()
            _uiState.update { it.copy(libraryChapters = chapters) }
        }
    }

    /** Kütüphanedeki bölümü düzenlemek için çeviri ekranına geri yükler. */
    fun openChapterForEditing(chapter: LibraryChapter, onDone: () -> Unit) {
        viewModelScope.launch {
            val items = chapter.pages.mapNotNull { entry ->
                val original = libraryStore.loadBitmap(chapter.id, entry.originalFile, maxWidth = 4096)
                    ?: return@mapNotNull null
                val translated = libraryStore.loadBitmap(chapter.id, entry.translatedFile, maxWidth = 4096)
                MangaPageItem(
                    id = UUID.randomUUID().toString(),
                    fileName = entry.fileName,
                    sizeBytes = 0L,
                    originalBitmap = original,
                    translatedBitmap = translated,
                    translationResult = PageTranslationResult(
                        pageSummaryTr = entry.summary,
                        regions = entry.regions,
                        inputTokens = 0,
                        outputTokens = 0,
                        modelUsed = entry.modelUsed
                    )
                )
            }
            _uiState.update {
                it.copy(
                    pages = items,
                    activePageIndex = 0,
                    showTranslatedPreview = true,
                    errorMessage = null,
                    statusMessage = "\"${chapter.title}\" düzenleme için açıldı. Değişiklikten sonra yeniden kaydedebilirsiniz."
                )
            }
            onDone()
        }
    }

    fun updateSettings(newSettings: TranslationSettings) {
        settingsStore.save(newSettings)
        _uiState.update { it.copy(settings = newSettings, errorMessage = null) }
    }

    /** Birden fazla manga sayfasını (her biri ≤ 5 MB) sıraya yükler. */
    fun onImagesSelected(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(errorMessage = null, statusMessage = "Görseller doğrulanıyor...") }
            val loadedItems = mutableListOf<MangaPageItem>()
            val rejectedMessages = mutableListOf<String>()

            for (uri in uris) {
                try {
                    val loaded = ImageProcessor.loadAndValidateImage(getApplication(), uri)
                    loadedItems.add(
                        MangaPageItem(
                            id = UUID.randomUUID().toString(),
                            fileName = loaded.fileName,
                            sizeBytes = loaded.sizeBytes,
                            originalBitmap = loaded.bitmap
                        )
                    )
                } catch (e: Exception) {
                    rejectedMessages.add(e.message ?: "Görsel yüklenemedi.")
                }
            }

            _uiState.update { current ->
                val combined = current.pages + loadedItems
                val newIndex = if (current.pages.isEmpty()) 0 else current.pages.size
                current.copy(
                    pages = combined,
                    activePageIndex = newIndex.coerceIn(0, maxOf(0, combined.lastIndex)),
                    showTranslatedPreview = false,
                    statusMessage = if (loadedItems.isNotEmpty()) {
                        "${loadedItems.size} sayfa yüklendi (her biri ≤ 5 MB)."
                    } else null,
                    errorMessage = if (rejectedMessages.isNotEmpty()) {
                        rejectedMessages.joinToString("\n")
                    } else null
                )
            }
        }
    }

    fun selectPage(index: Int) {
        _uiState.update { state ->
            if (index in state.pages.indices) {
                val target = state.pages[index]
                state.copy(
                    activePageIndex = index,
                    showTranslatedPreview = target.translatedBitmap != null
                )
            } else state
        }
    }

    fun removeActivePage() {
        _uiState.update { state ->
            if (state.pages.isEmpty()) return@update state
            val updated = state.pages.toMutableList().apply { removeAt(state.activePageIndex) }
            state.copy(
                pages = updated,
                activePageIndex = state.activePageIndex.coerceIn(0, maxOf(0, updated.lastIndex)),
                statusMessage = "Sayfa listeden kaldırıldı."
            )
        }
    }

    fun missingKeyMessage(settings: TranslationSettings = _uiState.value.settings): String? = when (settings.engine) {
        TranslationEngine.CLAUDE ->
            if (settings.claudeApiKey.isBlank()) "Çeviri için Ayarlar'dan Claude API anahtarınızı girin." else null
        TranslationEngine.GEMINI ->
            if (settings.geminiApiKey.isBlank()) "Çeviri için Ayarlar'dan Gemini API anahtarınızı girin." else null
        TranslationEngine.ON_DEVICE -> null
    }

    fun engineLabel(settings: TranslationSettings = _uiState.value.settings): String = when (settings.engine) {
        TranslationEngine.CLAUDE -> "Claude (${settings.model})"
        TranslationEngine.GEMINI -> "Gemini (${settings.geminiModel})"
        TranslationEngine.ON_DEVICE -> "Telefon içi çeviri"
    }

    /** Tek bir görseli seçili servisle çevirir (çeviri ekranı ve tarayıcı ortak kullanır). */
    suspend fun translateBitmap(
        bitmap: Bitmap,
        previousSummaries: List<String>,
        settings: TranslationSettings = _uiState.value.settings
    ): PageTranslationResult = when (settings.engine) {
        TranslationEngine.ON_DEVICE -> onDeviceTranslator.translateMangaPage(bitmap, settings)
        TranslationEngine.CLAUDE -> {
            val (b64, mime) = ImageProcessor.encodeForClaudeVision(bitmap)
            claudeClient.translateMangaPage(b64, mime, settings, previousSummaries)
        }
        TranslationEngine.GEMINI -> {
            val (b64, mime) = ImageProcessor.encodeForClaudeVision(bitmap)
            geminiClient.translateMangaPage(b64, mime, settings, previousSummaries)
        }
    }

    /** Aktif sayfayı önceki sayfaların bağlamıyla seçili servis üzerinden Türkçeye çevirir. */
    fun translateActivePage() {
        val state = _uiState.value
        val pageIndex = state.activePageIndex
        val active = state.activePage ?: run {
            _uiState.update { it.copy(errorMessage = "Önce en fazla 5 MB boyutunda bir manga görseli yükleyin.") }
            return
        }
        val settings = state.settings
        missingKeyMessage(settings)?.let { msg ->
            _uiState.update { it.copy(errorMessage = msg) }
            return
        }
        val engineLabel = engineLabel(settings)

        // Önceki çevrilmiş sayfaların özetlerini topla (karakter/hitap tutarlılığı için)
        val priorSummaries = state.pages
            .take(pageIndex)
            .mapNotNull { it.translationResult?.pageSummaryTr?.takeIf { s -> s.isNotBlank() } }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isTranslating = true,
                    errorMessage = null,
                    statusMessage = "$engineLabel \"${active.fileName}\" sayfasını çeviriyor..."
                )
            }
            try {
                val result = translateBitmap(active.originalBitmap, priorSummaries, settings)
                val rendered = ImageProcessor.renderTranslatedBitmap(active.originalBitmap, result.regions, settings.useComicFont)

                _uiState.update { current ->
                    val updatedPages = current.pages.mapIndexed { idx, item ->
                        if (idx == pageIndex) {
                            item.copy(translatedBitmap = rendered, translationResult = result)
                        } else item
                    }
                    current.copy(
                        pages = updatedPages,
                        isTranslating = false,
                        showTranslatedPreview = true,
                        statusMessage = if (result.inputTokens > 0) {
                            "${result.regions.size} metin bölgesi çevrildi " +
                                "(${result.inputTokens} girdi / ${result.outputTokens} çıktı token)."
                        } else {
                            "${result.regions.size} metin bölgesi çevrildi (${result.modelUsed})."
                        },
                        errorMessage = null
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isTranslating = false,
                        statusMessage = null,
                        errorMessage = e.message ?: "Çeviri sırasında hata oluştu."
                    )
                }
            }
        }
    }

    fun updateRegionText(regionOrder: Int, newTurkishText: String) {
        _uiState.update { state ->
            val idx = state.activePageIndex
            val page = state.pages.getOrNull(idx) ?: return@update state
            val res = page.translationResult ?: return@update state
            val updatedRegions = res.regions.map { r ->
                if (r.order == regionOrder) r.copy(translatedTr = newTurkishText) else r
            }
            val updatedPages = state.pages.toMutableList()
            updatedPages[idx] = page.copy(translationResult = res.copy(regions = updatedRegions))
            state.copy(pages = updatedPages)
        }
    }

    fun toggleRegionRender(regionOrder: Int, render: Boolean) {
        _uiState.update { state ->
            val idx = state.activePageIndex
            val page = state.pages.getOrNull(idx) ?: return@update state
            val res = page.translationResult ?: return@update state
            val updatedRegions = res.regions.map { r ->
                if (r.order == regionOrder) r.copy(renderOnImage = render) else r
            }
            val updatedPages = state.pages.toMutableList()
            updatedPages[idx] = page.copy(translationResult = res.copy(regions = updatedRegions))
            state.copy(pages = updatedPages)
        }
    }

    fun rerenderEditedTranslations() {
        val state = _uiState.value
        val idx = state.activePageIndex
        val page = state.pages.getOrNull(idx) ?: return
        val result = page.translationResult ?: return

        viewModelScope.launch {
            val rendered = ImageProcessor.renderTranslatedBitmap(page.originalBitmap, result.regions, state.settings.useComicFont)
            _uiState.update { current ->
                val updatedPages = current.pages.toMutableList()
                if (idx in updatedPages.indices) {
                    updatedPages[idx] = updatedPages[idx].copy(translatedBitmap = rendered)
                }
                current.copy(
                    pages = updatedPages,
                    showTranslatedPreview = true,
                    statusMessage = "Düzenlemeler görsele yeniden uygulandı (API çağrılmadı)."
                )
            }
        }
    }

    fun togglePreviewMode(showTranslated: Boolean) {
        _uiState.update { it.copy(showTranslatedPreview = showTranslated) }
    }

    fun downloadActiveTranslatedImage() {
        val page = _uiState.value.activePage
        val bitmapToSave = page?.translatedBitmap ?: run {
            _uiState.update { it.copy(errorMessage = "İndirilecek çevrilmiş bir görsel yok.") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true, errorMessage = null, statusMessage = "Galeriye kaydediliyor...") }
            try {
                val saved = ImageProcessor.saveTranslatedImageToGallery(
                    context = getApplication(),
                    bitmap = bitmapToSave,
                    originalFileName = page.fileName
                )
                val mb = saved.sizeBytes / (1024.0 * 1024.0)
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        statusMessage = "Galeriye indirildi: Pictures/MangaTranslatorTR/${saved.displayName} (%.2f MB)".format(mb)
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        statusMessage = null,
                        errorMessage = e.message ?: "Görsel galeriye kaydedilemedi."
                    )
                }
            }
        }
    }

    fun prepareShareUri(onReady: (Uri) -> Unit) {
        val page = _uiState.value.activePage
        val bitmap = page?.translatedBitmap ?: return
        viewModelScope.launch {
            try {
                val uri = ImageProcessor.createShareableUri(getApplication(), bitmap, page.fileName)
                onReady(uri)
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = e.message ?: "Paylaşım dosyası hazırlanamadı.") }
            }
        }
    }
}

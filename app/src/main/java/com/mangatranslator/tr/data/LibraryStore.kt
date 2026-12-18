package com.mangatranslator.tr.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.mangatranslator.tr.model.LibraryChapter
import com.mangatranslator.tr.model.LibraryPageEntry
import com.mangatranslator.tr.model.MangaPageItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.UUID

/**
 * Çevrilmiş bölümleri telefonun uygulama alanında saklar:
 * library/<bölüm-id>/meta.json + sayfa görselleri (orijinal ve çevrilmiş).
 * Uygulama silinirse kütüphane de silinir.
 */
class LibraryStore(context: Context) {

    private val root = File(context.filesDir, "library").apply { mkdirs() }
    private val json = TranslationPrompt.json

    suspend fun list(): List<LibraryChapter> = withContext(Dispatchers.IO) {
        root.listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { dir ->
                val meta = File(dir, META)
                if (!meta.exists()) return@mapNotNull null
                runCatching { json.decodeFromString<LibraryChapter>(meta.readText()) }.getOrNull()
            }
            ?.sortedByDescending { it.createdAt }
            .orEmpty()
    }

    /** Çevrilmiş sayfaları yeni bir bölüm olarak kaydeder. */
    suspend fun save(title: String, pages: List<MangaPageItem>): LibraryChapter = withContext(Dispatchers.IO) {
        val translated = pages.filter { it.translatedBitmap != null && it.translationResult != null }
        require(translated.isNotEmpty()) { "Kaydedilecek çevrilmiş sayfa yok." }

        val id = UUID.randomUUID().toString()
        val dir = File(root, id).apply { mkdirs() }
        try {
            val entries = translated.mapIndexed { idx, page ->
                val n = idx + 1
                val originalName = "p${n}_orijinal.jpg"
                val translatedName = "p${n}_ceviri.jpg"
                writeJpeg(page.originalBitmap, File(dir, originalName))
                writeJpeg(page.translatedBitmap!!, File(dir, translatedName))
                val result = page.translationResult!!
                LibraryPageEntry(
                    fileName = page.fileName,
                    originalFile = originalName,
                    translatedFile = translatedName,
                    summary = result.pageSummaryTr,
                    modelUsed = result.modelUsed,
                    regions = result.regions
                )
            }
            val chapter = LibraryChapter(
                id = id,
                title = title.trim().ifBlank { "Bölüm" },
                createdAt = System.currentTimeMillis(),
                pages = entries
            )
            File(dir, META).writeText(json.encodeToString(chapter))
            chapter
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        safeChapterDir(id)?.deleteRecursively()
        Unit
    }

    /** Görseli, telefon belleğini zorlamamak için gerekirse küçülterek okur. */
    suspend fun loadBitmap(chapterId: String, fileName: String, maxWidth: Int = 1600): Bitmap? =
        withContext(Dispatchers.IO) {
            val dir = safeChapterDir(chapterId) ?: return@withContext null
            val file = File(dir, fileName)
            if (!file.exists()) return@withContext null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxWidth) sample *= 2
            BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample }
            )
        }

    /** Bölüm kimliğinin kütüphane klasörü dışına çıkmasını engeller. */
    private fun safeChapterDir(id: String): File? {
        if (id.isBlank() || id.contains('/') || id.contains('\\') || id.contains("..")) return null
        return File(root, id).takeIf { it.isDirectory }
    }

    private fun writeJpeg(bitmap: Bitmap, file: File) {
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
    }

    companion object {
        private const val META = "meta.json"
    }
}

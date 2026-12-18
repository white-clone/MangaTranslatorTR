package com.mangatranslator.tr.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Base64
import androidx.core.content.FileProvider
import com.mangatranslator.tr.model.MAX_IMAGE_BYTES
import com.mangatranslator.tr.model.MAX_VISION_API_BYTES
import com.mangatranslator.tr.model.MAX_VISION_DIMENSION
import com.mangatranslator.tr.model.TextRegion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class LoadedImage(
    val fileName: String,
    val sizeBytes: Long,
    val bitmap: Bitmap
)

data class SavedImageInfo(
    val displayName: String,
    val sizeBytes: Long,
    val uri: Uri
)

/**
 * Android görsel işleme motoru:
 * - Kesin 5 MB yükleme kontrolü (hem metadata hem gerçek akış bayt sayısı)
 * - Claude Vision API için optimize Base64 kodlama (< 4.5 MB)
 * - Balon içi metin temizleme ve Türkçe (tr-TR) karakter uyumlu otomatik dizgi
 * - Kesin ≤ 5 MB galeriye kaydetme (MediaStore) ve paylaşım (FileProvider)
 */
object ImageProcessor {

    private val TURKISH_LOCALE = Locale("tr", "TR")

    // Çizgi roman yazı tipleri (OFL lisanslı, Türkçe harfleri içerir)
    @Volatile private var comicDialogueFont: Typeface? = null
    @Volatile private var comicShoutFont: Typeface? = null

    /** Uygulama açılırken bir kez çağrılır. */
    fun loadFonts(context: Context) {
        if (comicDialogueFont != null) return
        comicDialogueFont = runCatching {
            Typeface.createFromAsset(context.assets, "fonts/PatrickHand-Regular.ttf")
        }.getOrNull()
        comicShoutFont = runCatching {
            Typeface.createFromAsset(context.assets, "fonts/Bangers-Regular.ttf")
        }.getOrNull()
    }

    suspend fun loadAndValidateImage(context: Context, uri: Uri): LoadedImage =
        withContext(Dispatchers.IO) {
            var fileName = "manga_sayfa.png"
            var reportedSize = -1L

            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx != -1) fileName = cursor.getString(nameIdx) ?: fileName
                    if (sizeIdx != -1 && !cursor.isNull(sizeIdx)) {
                        reportedSize = cursor.getLong(sizeIdx)
                    }
                }
            }

            if (reportedSize > MAX_IMAGE_BYTES) {
                val mb = reportedSize / (1024.0 * 1024.0)
                throw IllegalArgumentException(
                    "\"$fileName\" dosyası %.2f MB. En fazla 5 MB boyutunda görsel yüklenebilir.".format(mb)
                )
            }

            val rawBytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    total += read
                    if (total > MAX_IMAGE_BYTES) {
                        throw IllegalArgumentException(
                            "\"$fileName\" 5 MB sınırını aşıyor. Lütfen 5 MB veya daha küçük bir görsel seçin."
                        )
                    }
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            } ?: throw IOException("Görsel dosyası okunamadı.")

            val bitmap = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
                ?: throw IllegalArgumentException("Desteklenmeyen veya bozuk görsel formatı.")

            LoadedImage(
                fileName = fileName,
                sizeBytes = rawBytes.size.toLong(),
                bitmap = bitmap
            )
        }

    suspend fun encodeForClaudeVision(bitmap: Bitmap): Pair<String, String> =
        withContext(Dispatchers.Default) {
            val maxSide = max(bitmap.width, bitmap.height)
            val scaled = if (maxSide > MAX_VISION_DIMENSION) {
                val scale = MAX_VISION_DIMENSION.toFloat() / maxSide.toFloat()
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).roundToInt(),
                    (bitmap.height * scale).roundToInt(),
                    true
                )
            } else {
                bitmap
            }

            val bytes = compressUnderLimit(scaled, maxBytes = MAX_VISION_API_BYTES)
            if (scaled !== bitmap) scaled.recycle()

            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            b64 to "image/jpeg"
        }

    suspend fun renderTranslatedBitmap(
        source: Bitmap,
        regions: List<TextRegion>,
        useComicFont: Boolean = true
    ): Bitmap = withContext(Dispatchers.Default) {
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(output)
        val width = output.width
        val height = output.height

        for (region in regions) {
            if (!region.renderOnImage || region.translatedTr.isBlank()) continue
            if (region.bbox.size != 4) continue

            val ymin = region.bbox[0]
            val xmin = region.bbox[1]
            val ymax = region.bbox[2]
            val xmax = region.bbox[3]

            val x1 = (xmin * width / 1000f).roundToInt().coerceIn(0, width - 1)
            val y1 = (ymin * height / 1000f).roundToInt().coerceIn(0, height - 1)
            val x2 = (xmax * width / 1000f).roundToInt().coerceIn(x1 + 1, width)
            val y2 = (ymax * height / 1000f).roundToInt().coerceIn(y1 + 1, height)

            val bgColor = sampleBorderMedianColor(output, x1, y1, x2, y2)

            // Balon kenar çizgilerini korumak için güvenli iç boşluklu temizleme
            val cleanPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = bgColor
                style = Paint.Style.FILL
            }
            val inset = max(1f, min(x2 - x1, y2 - y1) * 0.03f)
            val cleanRect = RectF(x1 + inset, y1 + inset, x2 - inset, y2 - inset)
            val cornerRadius = min(cleanRect.width(), cleanRect.height()) * 0.20f
            canvas.drawRoundRect(cleanRect, cornerRadius, cornerRadius, cleanPaint)

            drawFittedTurkishText(canvas, cleanRect, region, bgColor, useComicFont)
        }

        output
    }

    /**
     * Çevrilmiş görseli cihazın Galerisine (Pictures/MangaTranslatorTR) ≤ 5 MB olarak kaydeder.
     */
    suspend fun saveTranslatedImageToGallery(
        context: Context,
        bitmap: Bitmap,
        originalFileName: String
    ): SavedImageInfo = withContext(Dispatchers.IO) {
        val baseName = originalFileName.substringBeforeLast(".").ifBlank { "manga_sayfa" }
        val displayName = "${baseName}_tr_${System.currentTimeMillis() / 1000}.jpg"
        val jpegBytes = compressUnderLimit(bitmap, maxBytes = MAX_IMAGE_BYTES)

        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/MangaTranslatorTR"
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Galeriye yeni görsel kaydı oluşturulamadı.")

        try {
            resolver.openOutputStream(uri)?.use { out ->
                out.write(jpegBytes)
                out.flush()
            } ?: throw IOException("Görsel çıktı akışı açılamadı.")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val doneValues = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
            }
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }

        SavedImageInfo(
            displayName = displayName,
            sizeBytes = jpegBytes.size.toLong(),
            uri = uri
        )
    }

    /**
     * Çevrilmiş görseli paylaşım (WhatsApp, Telegram vb.) için önbelleğe yazar ve FileProvider URI döndürür.
     */
    suspend fun createShareableUri(
        context: Context,
        bitmap: Bitmap,
        originalFileName: String
    ): Uri = withContext(Dispatchers.IO) {
        val sharedDir = File(context.cacheDir, "shared").apply { mkdirs() }
        val baseName = originalFileName.substringBeforeLast(".").ifBlank { "manga_sayfa" }
        val outFile = File(sharedDir, "${baseName}_tr.jpg")
        val bytes = compressUnderLimit(bitmap, maxBytes = MAX_IMAGE_BYTES)
        outFile.writeBytes(bytes)
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
    }

    private fun compressUnderLimit(bitmap: Bitmap, maxBytes: Long): ByteArray {
        var current = bitmap
        var shouldRecycle = false
        var quality = 94

        while (true) {
            val stream = ByteArrayOutputStream()
            current.compress(Bitmap.CompressFormat.JPEG, quality, stream)
            val bytes = stream.toByteArray()
            if (bytes.size <= maxBytes) {
                if (shouldRecycle) current.recycle()
                return bytes
            }

            if (quality > 62) {
                quality -= 8
            } else {
                val nextW = max(320, (current.width * 0.85f).roundToInt())
                val nextH = max(320, (current.height * 0.85f).roundToInt())
                val resized = Bitmap.createScaledBitmap(current, nextW, nextH, true)
                if (shouldRecycle) current.recycle()
                current = resized
                shouldRecycle = true
                quality = 86
            }
        }
    }

    private fun sampleBorderMedianColor(
        bitmap: Bitmap,
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int
    ): Int {
        val reds = ArrayList<Int>()
        val greens = ArrayList<Int>()
        val blues = ArrayList<Int>()

        val stepX = max(1, (x2 - x1) / 24)
        val stepY = max(1, (y2 - y1) / 24)

        for (x in x1 until x2 step stepX) {
            for (y in listOf(y1, y2 - 1)) {
                val px = bitmap.getPixel(x, y)
                reds.add(Color.red(px))
                greens.add(Color.green(px))
                blues.add(Color.blue(px))
            }
        }
        for (y in y1 until y2 step stepY) {
            for (x in listOf(x1, x2 - 1)) {
                val px = bitmap.getPixel(x, y)
                reds.add(Color.red(px))
                greens.add(Color.green(px))
                blues.add(Color.blue(px))
            }
        }

        if (reds.isEmpty()) return Color.WHITE
        reds.sort()
        greens.sort()
        blues.sort()
        val mid = reds.size / 2
        return Color.rgb(reds[mid], greens[mid], blues[mid])
    }

    private fun drawFittedTurkishText(
        canvas: Canvas,
        rect: RectF,
        region: TextRegion,
        bgColor: Int,
        useComicFont: Boolean
    ) {
        val padX = max(4f, rect.width() * 0.08f)
        val padY = max(4f, rect.height() * 0.08f)
        val availW = max(16, (rect.width() - 2 * padX).roundToInt())
        val availH = max(16, (rect.height() - 2 * padY).roundToInt())

        val isBold = region.fontStyle == "bold" || region.regionType in setOf("shout", "sfx")
        val isItalic = region.fontStyle == "italic" || region.regionType == "thought"
        val style = when {
            isBold && isItalic -> Typeface.BOLD_ITALIC
            isBold -> Typeface.BOLD
            isItalic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }

        val luminance = 0.299 * Color.red(bgColor) +
            0.587 * Color.green(bgColor) +
            0.114 * Color.blue(bgColor)
        val textColor = if (luminance >= 128.0) Color.rgb(18, 18, 18) else Color.rgb(245, 245, 245)
        val strokeColor = if (luminance >= 128.0) Color.rgb(245, 245, 245) else Color.rgb(18, 18, 18)

        // Türkçe locale ile büyük harf (i -> İ, ı -> I)
        val displayText = if (region.regionType == "shout") {
            region.translatedTr.uppercase(TURKISH_LOCALE)
        } else {
            region.translatedTr
        }

        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            val isLoud = region.regionType in setOf("shout", "sfx")
            val comicBase = if (useComicFont) {
                if (isLoud) comicShoutFont ?: comicDialogueFont else comicDialogueFont
            } else null
            typeface = if (comicBase != null) {
                // Bangers zaten kalın; konuşma yazı tipinde kalın/italik Android tarafından üretilir
                Typeface.create(comicBase, if (isLoud) Typeface.NORMAL else style)
            } else {
                Typeface.create(Typeface.SANS_SERIF, style)
            }
        }

        var low = 10f
        var high = min(64f, max(16f, rect.height() * 0.45f))
        var bestSize = low
        var bestLayout: StaticLayout? = null

        while (high - low >= 0.8f) {
            val mid = (low + high) / 2f
            textPaint.textSize = mid
            val layout = StaticLayout.Builder
                .obtain(displayText, 0, displayText.length, textPaint, availW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setLineSpacing(0f, 1.08f)
                .setIncludePad(false)
                .build()

            if (layout.height <= availH) {
                bestSize = mid
                bestLayout = layout
                low = mid + 0.5f
            } else {
                high = mid - 0.5f
            }
        }

        textPaint.textSize = bestSize
        val finalLayout = bestLayout ?: StaticLayout.Builder
            .obtain(displayText, 0, displayText.length, textPaint, availW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(0f, 1.05f)
            .setIncludePad(false)
            .build()

        canvas.save()
        val translateX = rect.left + padX
        val translateY = rect.top + (rect.height() - finalLayout.height) / 2f
        canvas.translate(translateX, translateY)

        // SFX veya tabela yazılarında arka plandan ayrışması için dış kontur çiz
        if (region.regionType in setOf("sfx", "sign")) {
            val outlinePaint = TextPaint(textPaint).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = max(2f, bestSize * 0.12f)
                color = strokeColor
            }
            val outlineLayout = StaticLayout.Builder
                .obtain(displayText, 0, displayText.length, outlinePaint, availW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setLineSpacing(0f, 1.08f)
                .setIncludePad(false)
                .build()
            outlineLayout.draw(canvas)
        }

        finalLayout.draw(canvas)
        canvas.restore()
    }
}

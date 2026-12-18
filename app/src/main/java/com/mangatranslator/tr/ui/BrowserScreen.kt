package com.mangatranslator.tr.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.mangatranslator.tr.data.HttpRetry
import com.mangatranslator.tr.data.ImageProcessor
import com.mangatranslator.tr.data.TranslationPrompt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.math.min

/** Çevrilmiş görsellerin WebView'e verildiği sahte adres. */
private const val LOCAL_HOST = "mct.local"
private const val MAX_DOWNLOAD_BYTES = 25L * 1024 * 1024

/**
 * Uygulama içi tarayıcı: manga sitesinde gezilir, "Sayfayı Çevir" ile
 * sayfadaki büyük görseller indirilir, çevrilir ve sayfada yerinde değiştirilir.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(viewModel: MangaTranslatorViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val translatedImages = remember { ConcurrentHashMap<String, ByteArray>() }

    var addressText by remember { mutableStateOf(viewModel.lastBrowserUrl) }
    var isLoading by remember { mutableStateOf(false) }
    var translateJob by remember { mutableStateOf<Job?>(null) }
    var progressText by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(0f) }

    val webView = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            CookieManager.getInstance().setAcceptCookie(true)
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    val url = request?.url ?: return null
                    if (url.host != LOCAL_HOST) return null
                    val bytes = translatedImages[url.lastPathSegment.orEmpty()] ?: return null
                    return WebResourceResponse("image/jpeg", null, ByteArrayInputStream(bytes))
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    isLoading = true
                    url?.let {
                        addressText = it
                        viewModel.lastBrowserUrl = it
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    isLoading = false
                }
            }
            loadUrl(viewModel.lastBrowserUrl)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            translateJob?.cancel()
            webView.stopLoading()
            webView.destroy()
        }
    }

    BackHandler {
        if (webView.canGoBack()) webView.goBack() else onBack()
    }

    fun openAddress() {
        val raw = addressText.trim()
        if (raw.isEmpty()) return
        val url = when {
            raw.startsWith("http://") || raw.startsWith("https://") -> raw
            raw.contains('.') && !raw.contains(' ') -> "https://$raw"
            else -> "https://www.google.com/search?q=" + java.net.URLEncoder.encode(raw, "UTF-8")
        }
        webView.loadUrl(url)
    }

    fun startTranslation() {
        viewModel.missingKeyMessage()?.let {
            progressText = it
            return
        }
        translateJob = scope.launch {
            val pageUrl = webView.url.orEmpty()
            val userAgent = webView.settings.userAgentString
            progress = 0f
            progressText = "Sayfadaki görseller aranıyor..."
            val targets = collectImages(webView)
            if (targets.isEmpty()) {
                progressText = "Çevrilecek görsel bulunamadı. Sayfayı biraz kaydırıp görsellerin yüklenmesini bekleyin, sonra tekrar deneyin."
                translateJob = null
                return@launch
            }

            val summaries = mutableListOf<String>()
            var done = 0
            var failed = 0
            var firstError: String? = null
            for ((idx, target) in targets.withIndex()) {
                progressText = "${viewModel.engineLabel()} çeviriyor: ${idx + 1} / ${targets.size}"
                progress = idx.toFloat() / targets.size
                try {
                    val original = downloadBitmap(target.second, pageUrl, userAgent)
                    val rendered = translateAndRender(viewModel, original, summaries)
                    val key = "${target.first}.jpg"
                    translatedImages[key] = withContext(Dispatchers.Default) {
                        ByteArrayOutputStream().use { out ->
                            rendered.compress(Bitmap.CompressFormat.JPEG, 90, out)
                            out.toByteArray()
                        }
                    }
                    replaceImage(webView, target.first, "https://$LOCAL_HOST/img/$key")
                    done++
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed++
                    if (firstError == null) firstError = e.message
                }
            }
            progress = 1f
            progressText = buildString {
                append("$done görsel çevrildi")
                if (failed > 0) append(", $failed görsel çevrilemedi (${firstError ?: "bilinmeyen hata"})")
                append(".")
            }
            translateJob = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Uygulamaya dön")
            }
            OutlinedTextField(
                value = addressText,
                onValueChange = { addressText = it },
                singleLine = true,
                placeholder = { Text("Site adresi veya arama") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { openAddress() }),
                textStyle = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { webView.reload() }) {
                if (isLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = "Yenile")
                }
            }
        }

        AndroidView(
            factory = { webView },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        )

        Surface(tonalElevation = 3.dp) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (translateJob != null) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                }
                progressText?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (translateJob == null) {
                        Button(onClick = { startTranslation() }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Translate, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Sayfayı Çevir")
                        }
                    } else {
                        OutlinedButton(
                            onClick = {
                                translateJob?.cancel()
                                translateJob = null
                                progressText = "Çeviri durduruldu."
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Durdur")
                        }
                    }
                }
            }
        }
    }
}

/** Sayfadaki çevrilmemiş büyük görselleri bulur: (kimlik, adres) listesi. */
private suspend fun collectImages(webView: WebView): List<Pair<String, String>> {
    val js = """
        (function(){
          var out=[]; var imgs=document.images;
          for(var i=0;i<imgs.length;i++){
            var im=imgs[i];
            if(im.getAttribute('data-mct-done')) continue;
            var src=im.currentSrc||im.src;
            if(!src||src.indexOf('data:')===0||src.indexOf('https://$LOCAL_HOST/')===0) continue;
            if(im.naturalWidth<300||im.naturalHeight<300) continue;
            var id=im.getAttribute('data-mct-id');
            if(!id){ id='m'+Date.now()+'_'+i; im.setAttribute('data-mct-id',id); }
            out.push({id:id,src:src});
          }
          return JSON.stringify(out);
        })()
    """.trimIndent()
    val raw = evaluate(webView, js)
    return try {
        // evaluateJavascript sonucu tırnaklı bir JSON metni döner
        val inner = (TranslationPrompt.json.parseToJsonElement(raw) as? JsonPrimitive)?.contentOrNull ?: return emptyList()
        (TranslationPrompt.json.parseToJsonElement(inner) as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = (o["id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val src = (o["src"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            if (!src.startsWith("http")) return@mapNotNull null
            id to src
        }
    } catch (_: Exception) {
        emptyList()
    }
}

private suspend fun replaceImage(webView: WebView, id: String, newUrl: String) {
    val safeId = id.replace(Regex("[^A-Za-z0-9_]"), "")
    evaluate(
        webView,
        """
        (function(){
          var el=document.querySelector('[data-mct-id="$safeId"]');
          if(el){ el.removeAttribute('srcset'); el.setAttribute('data-mct-done','1'); el.src='$newUrl'; }
        })()
        """.trimIndent()
    )
}

private suspend fun evaluate(webView: WebView, js: String): String =
    withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            webView.evaluateJavascript(js) { result -> if (cont.isActive) cont.resume(result ?: "null") }
        }
    }

/** Görseli sitenin çerezleri ve yönlendirme bilgisiyle indirir; telefon belleği için küçültür. */
private suspend fun downloadBitmap(src: String, pageUrl: String, userAgent: String): Bitmap =
    withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(src).header("User-Agent", userAgent)
        if (pageUrl.isNotBlank()) builder.header("Referer", pageUrl)
        CookieManager.getInstance().getCookie(src)?.let { builder.header("Cookie", it) }

        val bytes = HttpRetry.client.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Görsel indirilemedi (${resp.code})")
            val body = resp.body ?: throw IllegalStateException("Görsel boş geldi")
            if (body.contentLength() > MAX_DOWNLOAD_BYTES) throw IllegalStateException("Görsel çok büyük")
            body.bytes()
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) throw IllegalStateException("Görsel açılamadı")
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 1200) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IllegalStateException("Görsel açılamadı")
    }

/**
 * Görseli çevirip Türkçe hâlini döndürür. Webtoon gibi çok uzun görseller
 * yazılar okunabilsin diye parçalara bölünüp ayrı ayrı çevrilir.
 */
private suspend fun translateAndRender(
    viewModel: MangaTranslatorViewModel,
    bitmap: Bitmap,
    summaries: MutableList<String>
): Bitmap {
    val w = bitmap.width
    val h = bitmap.height
    val useComic = viewModel.uiState.value.settings.useComicFont

    if (h <= w * 2.2f) {
        val result = viewModel.translateBitmap(bitmap, summaries)
        result.pageSummaryTr.takeIf { it.isNotBlank() }?.let { summaries.add(it) }
        return ImageProcessor.renderTranslatedBitmap(bitmap, result.regions, useComic)
    }

    val segmentHeight = (w * 1.6f).toInt().coerceAtLeast(400)
    val output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(output)
    var top = 0
    while (top < h) {
        val segH = min(segmentHeight, h - top)
        val segment = Bitmap.createBitmap(bitmap, 0, top, w, segH)
        val result = viewModel.translateBitmap(segment, summaries)
        result.pageSummaryTr.takeIf { it.isNotBlank() }?.let { summaries.add(it) }
        val rendered = ImageProcessor.renderTranslatedBitmap(segment, result.regions, useComic)
        canvas.drawBitmap(rendered, 0f, top.toFloat(), null)
        top += segH
    }
    return output
}

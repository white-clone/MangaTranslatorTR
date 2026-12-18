package com.mangatranslator.tr.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import android.net.Uri
import com.mangatranslator.tr.BuildConfig
import com.mangatranslator.tr.model.DEFAULT_GEMINI_MODEL
import com.mangatranslator.tr.model.HonorificsMode
import com.mangatranslator.tr.model.ReadingDirection
import com.mangatranslator.tr.model.SourceLanguage
import com.mangatranslator.tr.model.TranslationEngine
import com.mangatranslator.tr.model.TranslationSettings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MangaTranslatorScreen(
    viewModel: MangaTranslatorViewModel,
    onOpenLibrary: () -> Unit = {},
    onOpenBrowser: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showSaveDialog by remember { mutableStateOf(false) }
    val hasTranslatedPage = state.pages.any { it.translatedBitmap != null }

    // Çoklu görsel seçici (her biri maksimum 5 MB olarak doğrulanır)
    val multiPhotoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 20)
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.onImagesSelected(uris)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Manga Çeviri TR", fontWeight = FontWeight.Bold)
                        Text(
                            "${state.settings.engine.labelTr} • ${state.settings.sourceLanguage.labelTr} → Türkçe",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    if (state.activePage != null) {
                        IconButton(onClick = { viewModel.removeActivePage() }) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "Sayfayı Kaldır")
                        }
                    }
                    IconButton(onClick = onOpenBrowser) {
                        Icon(Icons.Default.Public, contentDescription = "Tarayıcı")
                    }
                    IconButton(onClick = onOpenLibrary) {
                        Icon(Icons.Default.CollectionsBookmark, contentDescription = "Kütüphane")
                    }
                    IconButton(onClick = { showSettingsDialog = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Ayarlar")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Yükleme ve Çevir Butonları
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    onClick = {
                        multiPhotoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Görsel Yükle (≤5 MB)")
                }

                Button(
                    onClick = { viewModel.translateActivePage() },
                    enabled = state.activePage != null && !state.isTranslating,
                    modifier = Modifier.weight(1f)
                ) {
                    if (state.isTranslating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Çevriliyor...")
                    } else {
                        Icon(Icons.Default.Translate, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Türkçeye Çevir")
                    }
                }
            }

            // Çoklu sayfa sekmeleri (bölüm içi geçiş)
            if (state.pages.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    state.pages.forEachIndexed { idx, page ->
                        val badge = if (page.translatedBitmap != null) " ✓" else ""
                        FilterChip(
                            selected = idx == state.activePageIndex,
                            onClick = { viewModel.selectPage(idx) },
                            label = { Text("Sayfa ${idx + 1}$badge") }
                        )
                    }
                }
            }

            if (hasTranslatedPage) {
                OutlinedButton(
                    onClick = { showSaveDialog = true },
                    enabled = !state.isSaving,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.CollectionsBookmark, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Çevrilen Sayfaları Kütüphaneye Kaydet")
                }
            }

            // Hata ve Durum Kartları
            state.errorMessage?.let { err ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = err,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            state.statusMessage?.let { msg ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = msg,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            // 2. Aktif Sayfa Önizleme ve İndirme/Paylaşma
            val activePage = state.activePage
            if (activePage != null) {
                val displayedBitmap = if (state.showTranslatedPreview && activePage.translatedBitmap != null) {
                    activePage.translatedBitmap
                } else {
                    activePage.originalBitmap
                }

                if (activePage.translatedBitmap != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = state.showTranslatedPreview,
                            onClick = { viewModel.togglePreviewMode(true) },
                            label = { Text("Türkçe Çeviri") }
                        )
                        FilterChip(
                            selected = !state.showTranslatedPreview,
                            onClick = { viewModel.togglePreviewMode(false) },
                            label = { Text("Orijinal") }
                        )
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Image(
                        bitmap = displayedBitmap.asImageBitmap(),
                        contentDescription = "Manga sayfası",
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 240.dp, max = 560.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                }

                if (activePage.translatedBitmap != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { viewModel.downloadActiveTranslatedImage() },
                            enabled = !state.isSaving,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(if (state.isSaving) "Kaydediliyor..." else "İndir (≤5 MB)")
                        }

                        OutlinedButton(
                            onClick = {
                                viewModel.prepareShareUri { uri ->
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "image/jpeg"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(
                                        Intent.createChooser(shareIntent, "Çevrilmiş Sayfayı Paylaş")
                                    )
                                }
                            }
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Paylaş")
                        }
                    }
                }

                // 3. Balon Bazlı Redaksiyon Listesi
                activePage.translationResult?.let { result ->
                    if (result.regions.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Balon Çevirileri (${result.regions.size})",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            OutlinedButton(onClick = { viewModel.rerenderEditedTranslations() }) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Görsele Uygula")
                            }
                        }

                        result.regions.forEach { region ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                                )
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            "#${region.order} • ${region.regionType.uppercase()}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text("Görsele bas", style = MaterialTheme.typography.labelSmall)
                                            Checkbox(
                                                checked = region.renderOnImage,
                                                onCheckedChange = {
                                                    viewModel.toggleRegionRender(region.order, it)
                                                }
                                            )
                                        }
                                    }
                                    Text(
                                        "EN: ${region.originalEn}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    OutlinedTextField(
                                        value = region.translatedTr,
                                        onValueChange = { viewModel.updateRegionText(region.order, it) },
                                        label = { Text("Türkçe Çeviri") },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Default.UploadFile,
                            contentDescription = null,
                            modifier = Modifier.size(44.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Tek veya çoklu manga sayfası yükleyin",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "PNG / JPG / WEBP • Sayfa başına en fazla 5 MB",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    if (showSettingsDialog) {
        SettingsDialog(
            initial = state.settings,
            onDismiss = { showSettingsDialog = false },
            onSave = { updated ->
                viewModel.updateSettings(updated)
                showSettingsDialog = false
            }
        )
    }

    if (showSaveDialog) {
        var title by remember {
            mutableStateOf(
                state.pages.firstOrNull()?.fileName?.substringBeforeLast(".").orEmpty().ifBlank { "Yeni bölüm" }
            )
        }
        val translatedCount = state.pages.count { it.translatedBitmap != null }
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("Kütüphaneye Kaydet") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "$translatedCount çevrilmiş sayfa bir bölüm olarak kaydedilecek.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Bölüm adı") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.saveToLibrary(title)
                    showSaveDialog = false
                }) { Text("Kaydet") }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) { Text("İptal") }
            }
        )
    }

    state.availableUpdate?.let { update ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissUpdate() },
            title = { Text("Yeni sürüm var!") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Sürüm ${update.versionName} yayınlandı. Sizdeki sürüm: ${BuildConfig.VERSION_NAME}")
                    if (update.releaseNotes.isNotBlank()) {
                        Text(
                            update.releaseNotes,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(update.downloadUrl))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                    viewModel.dismissUpdate()
                }) { Text("İndir") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissUpdate() }) { Text("Sonra") }
            }
        )
    }
}

@Composable
private fun SettingsDialog(
    initial: TranslationSettings,
    onDismiss: () -> Unit,
    onSave: (TranslationSettings) -> Unit
) {
    var engine by remember { mutableStateOf(initial.engine) }
    var apiKey by remember { mutableStateOf(initial.claudeApiKey) }
    var model by remember { mutableStateOf(initial.model) }
    var geminiKey by remember { mutableStateOf(initial.geminiApiKey) }
    var geminiModel by remember { mutableStateOf(initial.geminiModel) }
    var sourceLanguage by remember { mutableStateOf(initial.sourceLanguage) }
    var useComicFont by remember { mutableStateOf(initial.useComicFont) }
    var direction by remember { mutableStateOf(initial.readingDirection) }
    var honorifics by remember { mutableStateOf(initial.honorificsMode) }
    var translateSfx by remember { mutableStateOf(initial.translateSfx) }
    var renderSfx by remember { mutableStateOf(initial.renderSfxOnImage) }
    var glossary by remember { mutableStateOf(initial.glossaryText) }

    val availableModels = listOf("claude-sonnet-5-5", "claude-opus-5-5", "claude-haiku-5-5")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Çeviri Ayarları") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Çeviri Servisi", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TranslationEngine.entries.forEach { e ->
                        FilterChip(
                            selected = engine == e,
                            onClick = { engine = e },
                            label = { Text(e.labelTr) }
                        )
                    }
                }

                when (engine) {
                    TranslationEngine.GEMINI -> {
                        Text(
                            "Ücretsiz anahtar: aistudio.google.com adresinde Google hesabınızla giriş yapıp \"Get API key\" ile alın.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = geminiKey,
                            onValueChange = { geminiKey = it },
                            label = { Text("Gemini API Anahtarı") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = geminiModel,
                            onValueChange = { geminiModel = it },
                            label = { Text("Gemini Modeli") },
                            placeholder = { Text(DEFAULT_GEMINI_MODEL) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    TranslationEngine.CLAUDE -> {
                        Text(
                            "Ücretli: console.anthropic.com adresinden anahtar alınır, sayfa başına ücret kesilir.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            label = { Text("Claude (Anthropic) API Anahtarı") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Text("Claude Modeli", style = MaterialTheme.typography.labelMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            availableModels.forEach { m ->
                                FilterChip(
                                    selected = model == m,
                                    onClick = { model = m },
                                    label = { Text(m.removePrefix("claude-")) }
                                )
                            }
                        }
                    }

                    TranslationEngine.ON_DEVICE -> {
                        Text(
                            "Anahtar gerekmez, ücretsizdir. İlk kullanımda Türkçe dil paketi (~30 MB) bir kez indirilir. " +
                                "Çeviri kalitesi Gemini ve Claude'a göre daha düşüktür.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Text("Mangadaki Yazının Dili", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SourceLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = sourceLanguage == lang,
                            onClick = { sourceLanguage = lang },
                            label = { Text(lang.labelTr) }
                        )
                    }
                }
                if (engine == TranslationEngine.ON_DEVICE && sourceLanguage == SourceLanguage.AUTO) {
                    Text(
                        "Telefon içi çeviride \"Otomatik\" İngilizce olarak çalışır; dili elle seçin.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Çizgi roman yazı tipi", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = useComicFont, onCheckedChange = { useComicFont = it })
                }

                Text("Okuma Yönü", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ReadingDirection.entries.forEach { d ->
                        FilterChip(
                            selected = direction == d,
                            onClick = { direction = d },
                            label = { Text(if (d == ReadingDirection.RTL) "Sağdan Sola" else "Soldan Sağa") }
                        )
                    }
                }

                Text("Onur Ekleri (-san, -kun)", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    HonorificsMode.entries.forEach { h ->
                        FilterChip(
                            selected = honorifics == h,
                            onClick = { honorifics = h },
                            label = { Text(if (h == HonorificsMode.PRESERVE) "Koru" else "Uyarla") }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Ses efektlerini (SFX) çevir", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = translateSfx, onCheckedChange = { translateSfx = it })
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("SFX'leri görsele de bas", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = renderSfx, onCheckedChange = { renderSfx = it })
                }

                OutlinedTextField(
                    value = glossary,
                    onValueChange = { glossary = it },
                    label = { Text("Terim / Karakter Sözlüğü (İsteğe Bağlı)") },
                    placeholder = { Text("Örn: Kuro = soğukkanlı, 'sen' diye hitap eder") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        TranslationSettings(
                            engine = engine,
                            claudeApiKey = apiKey.trim(),
                            model = model,
                            geminiApiKey = geminiKey.trim(),
                            geminiModel = geminiModel.trim().ifBlank { DEFAULT_GEMINI_MODEL },
                            sourceLanguage = sourceLanguage,
                            useComicFont = useComicFont,
                            readingDirection = direction,
                            honorificsMode = honorifics,
                            translateSfx = translateSfx,
                            renderSfxOnImage = renderSfx,
                            glossaryText = glossary
                        )
                    )
                }
            ) {
                Text("Kaydet")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("İptal")
            }
        }
    )
}

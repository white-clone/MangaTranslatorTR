package com.mangatranslator.tr

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mangatranslator.tr.ui.BrowserScreen
import com.mangatranslator.tr.ui.ChapterReaderScreen
import com.mangatranslator.tr.ui.LibraryScreen
import com.mangatranslator.tr.ui.MangaTranslatorScreen
import com.mangatranslator.tr.ui.MangaTranslatorViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                Surface {
                    val vm: MangaTranslatorViewModel = viewModel()
                    AppRoot(vm)
                }
            }
        }
    }
}

/** Basit ekran geçişi: Çeviri <-> Kütüphane <-> Okuyucu */
@Composable
private fun AppRoot(vm: MangaTranslatorViewModel) {
    var screen by rememberSaveable { mutableStateOf("translate") }
    var readerChapterId by rememberSaveable { mutableStateOf<String?>(null) }
    val state by vm.uiState.collectAsState()

    when (screen) {
        "library" -> {
            BackHandler { screen = "translate" }
            LibraryScreen(
                viewModel = vm,
                onBack = { screen = "translate" },
                onRead = { chapter ->
                    readerChapterId = chapter.id
                    screen = "reader"
                },
                onEdit = { chapter -> vm.openChapterForEditing(chapter) { screen = "translate" } }
            )
        }

        "reader" -> {
            val chapter = state.libraryChapters.firstOrNull { it.id == readerChapterId }
            BackHandler { screen = "library" }
            if (chapter == null) {
                LaunchedEffect(Unit) { screen = "library" }
            } else {
                ChapterReaderScreen(
                    store = vm.libraryStore,
                    chapter = chapter,
                    onBack = { screen = "library" }
                )
            }
        }

        "browser" -> BrowserScreen(
            viewModel = vm,
            onBack = { screen = "translate" }
        )

        else -> MangaTranslatorScreen(
            viewModel = vm,
            onOpenLibrary = {
                vm.refreshLibrary()
                screen = "library"
            },
            onOpenBrowser = { screen = "browser" }
        )
    }
}

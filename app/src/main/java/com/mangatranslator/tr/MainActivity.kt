package com.mangatranslator.tr

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.lifecycle.viewmodel.compose.viewModel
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
                    MangaTranslatorScreen(viewModel = vm)
                }
            }
        }
    }
}

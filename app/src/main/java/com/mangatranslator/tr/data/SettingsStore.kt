package com.mangatranslator.tr.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.mangatranslator.tr.model.DEFAULT_CLAUDE_MODEL
import com.mangatranslator.tr.model.DEFAULT_GEMINI_MODEL
import com.mangatranslator.tr.model.HonorificsMode
import com.mangatranslator.tr.model.ReadingDirection
import com.mangatranslator.tr.model.SourceLanguage
import com.mangatranslator.tr.model.TranslationEngine
import com.mangatranslator.tr.model.TranslationSettings

/**
 * API anahtarlarını ve çeviri ayarlarını cihazda şifreli olarak saklar.
 */
class SettingsStore(context: Context) {

    private val prefs: SharedPreferences = createSecurePreferences(context)

    private fun createSecurePreferences(context: Context): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                "manga_translator_secure_prefs",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Exception) {
            context.getSharedPreferences("manga_translator_fallback_prefs", Context.MODE_PRIVATE)
        }
    }

    fun load(): TranslationSettings {
        val dirCode = prefs.getString("reading_direction", ReadingDirection.RTL.code)
        val honCode = prefs.getString("honorifics_mode", HonorificsMode.PRESERVE.code)
        val engineCode = prefs.getString("engine", TranslationEngine.GEMINI.code)
        val srcCode = prefs.getString("source_language", SourceLanguage.EN.code)
        return TranslationSettings(
            sourceLanguage = SourceLanguage.entries.firstOrNull { it.code == srcCode } ?: SourceLanguage.EN,
            useComicFont = prefs.getBoolean("comic_font", true),
            engine = TranslationEngine.entries.firstOrNull { it.code == engineCode }
                ?: TranslationEngine.GEMINI,
            claudeApiKey = prefs.getString("api_key", "") ?: "",
            model = prefs.getString("model", DEFAULT_CLAUDE_MODEL) ?: DEFAULT_CLAUDE_MODEL,
            geminiApiKey = prefs.getString("gemini_api_key", "") ?: "",
            geminiModel = (prefs.getString("gemini_model", DEFAULT_GEMINI_MODEL) ?: "")
                .ifBlank { DEFAULT_GEMINI_MODEL },
            readingDirection = ReadingDirection.entries.firstOrNull { it.code == dirCode }
                ?: ReadingDirection.RTL,
            honorificsMode = HonorificsMode.entries.firstOrNull { it.code == honCode }
                ?: HonorificsMode.PRESERVE,
            translateSfx = prefs.getBoolean("translate_sfx", true),
            renderSfxOnImage = prefs.getBoolean("render_sfx", false),
            glossaryText = prefs.getString("glossary_text", "") ?: ""
        )
    }

    fun save(settings: TranslationSettings) {
        prefs.edit()
            .putString("engine", settings.engine.code)
            .putString("source_language", settings.sourceLanguage.code)
            .putBoolean("comic_font", settings.useComicFont)
            .putString("api_key", settings.claudeApiKey.trim())
            .putString("model", settings.model)
            .putString("gemini_api_key", settings.geminiApiKey.trim())
            .putString("gemini_model", settings.geminiModel.trim())
            .putString("reading_direction", settings.readingDirection.code)
            .putString("honorifics_mode", settings.honorificsMode.code)
            .putBoolean("translate_sfx", settings.translateSfx)
            .putBoolean("render_sfx", settings.renderSfxOnImage)
            .putString("glossary_text", settings.glossaryText)
            .apply()
    }
}

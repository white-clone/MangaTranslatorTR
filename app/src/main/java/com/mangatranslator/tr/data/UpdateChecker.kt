package com.mangatranslator.tr.data

import com.mangatranslator.tr.BuildConfig
import com.mangatranslator.tr.model.UpdateInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.Request

/**
 * GitHub'daki son yayınlanan sürümü kontrol eder.
 * Daha yeni bir sürüm varsa indirme bağlantısıyla birlikte döndürür.
 * Hata olursa sessizce null döner (uygulamanın açılmasını engellemez).
 */
object UpdateChecker {

    private val LATEST_RELEASE_URL =
        "https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/latest"

    suspend fun check(): UpdateInfo? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(LATEST_RELEASE_URL)
                .header("Accept", "application/vnd.github+json")
                .build()
            HttpRetry.client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val root = TranslationPrompt.json
                    .parseToJsonElement(response.body?.string().orEmpty())
                    .jsonObject

                val tag = (root["tag_name"] as? JsonPrimitive)?.contentOrNull ?: return@withContext null
                val latest = tag.removePrefix("v").removePrefix("V").trim()
                if (!isNewer(latest, BuildConfig.VERSION_NAME)) return@withContext null

                val apkUrl = (root["assets"] as? JsonArray)
                    ?.mapNotNull { it as? JsonObject }
                    ?.firstOrNull { asset ->
                        (asset["name"] as? JsonPrimitive)?.contentOrNull?.endsWith(".apk", ignoreCase = true) == true
                    }
                    ?.let { (it["browser_download_url"] as? JsonPrimitive)?.contentOrNull }

                val pageUrl = (root["html_url"] as? JsonPrimitive)?.contentOrNull
                    ?: "https://github.com/${BuildConfig.GITHUB_REPO}/releases/latest"

                UpdateInfo(
                    versionName = latest,
                    downloadUrl = apkUrl ?: pageUrl,
                    releaseNotes = (root["body"] as? JsonPrimitive)?.contentOrNull.orEmpty().take(800)
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    /** "1.10.0" > "1.9.2" gibi sayısal sürüm karşılaştırması. */
    fun isNewer(candidate: String, current: String): Boolean {
        val a = candidate.split('.', '-').map { it.toIntOrNull() ?: 0 }
        val b = current.split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}

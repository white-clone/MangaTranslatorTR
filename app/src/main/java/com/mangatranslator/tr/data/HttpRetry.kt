package com.mangatranslator.tr.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Kullanıcıya gösterilecek, tekrar denenmeyecek servis hatası. */
class ApiException(message: String) : Exception(message)

/**
 * Tüm yapay zekâ servis çağrıları için tek yeniden deneme noktası.
 * - Ağ kopması / zaman aşımı: üstel bekleme ile yeniden dener.
 * - 429 (çok fazla istek): sunucunun Retry-After süresine uyar, yoksa daha uzun bekler.
 * - 5xx (servis tarafı hata): üstel bekleme ile yeniden dener.
 * - Diğer hatalar: anlaşılır bir mesajla hemen durur.
 */
object HttpRetry {

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun postJson(
        url: String,
        headers: Map<String, String>,
        body: String,
        serviceName: String,
        maxAttempts: Int = 4
    ): String = withContext(Dispatchers.IO) {
        var backoffMs = 2_000L
        var attempt = 0
        while (true) {
            attempt++
            var waitMs = backoffMs
            try {
                val builder = Request.Builder()
                    .url(url)
                    .post(body.toRequestBody(jsonType))
                headers.forEach { (k, v) -> builder.addHeader(k, v) }

                client.newCall(builder.build()).execute().use { response ->
                    val bodyStr = response.body?.string().orEmpty()
                    val code = response.code
                    when {
                        response.isSuccessful -> return@withContext bodyStr

                        code == 429 -> {
                            if (attempt >= maxAttempts) {
                                throw ApiException(
                                    "$serviceName: Kısa sürede çok fazla istek gönderildi veya ücretsiz kota doldu. " +
                                        "Biraz bekleyip tekrar deneyin."
                                )
                            }
                            val retryAfterSec = response.header("Retry-After")?.trim()?.toLongOrNull()
                            waitMs = retryAfterSec?.times(1000L)?.coerceAtMost(60_000L) ?: (backoffMs * 2)
                        }

                        code >= 500 -> {
                            if (attempt >= maxAttempts) {
                                throw ApiException(
                                    "$serviceName şu an yanıt vermiyor ($code). Biraz sonra tekrar deneyin."
                                )
                            }
                            waitMs = backoffMs
                        }

                        code == 401 || code == 403 -> throw ApiException(
                            "$serviceName API anahtarı geçersiz veya yetkisiz. Ayarlar'dan anahtarı kontrol edin."
                        )

                        code == 404 -> throw ApiException(
                            "$serviceName: Model bulunamadı. Ayarlar'daki model adını kontrol edin. (${bodyStr.take(200)})"
                        )

                        else -> throw ApiException(
                            "$serviceName isteği reddetti ($code): ${bodyStr.take(300)}"
                        )
                    }
                }
            } catch (e: IOException) {
                // Bağlantı kurulamadı, koptu veya yanıt okunurken akış kesildi
                if (attempt >= maxAttempts) {
                    throw ApiException(
                        "$serviceName'a bağlanılamadı. İnternet bağlantınızı kontrol edin. (${e.message ?: "ağ hatası"})"
                    )
                }
                waitMs = backoffMs
            }
            delay(waitMs)
            backoffMs *= 2
        }
        "" // derleyici için; döngü yalnızca return veya throw ile biter
    }
}

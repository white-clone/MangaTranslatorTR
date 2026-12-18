# Manga Çeviri TR — Detaylı Android Uygulaması (Claude Vision)

İngilizceden Türkçeye manga çevirisi yapan, **sayfa başına en fazla 5 MB** tekli/çoklu görsel yükleme, cihaz içi Türkçe dizgi ve **en fazla 5 MB** olarak galeriye indirme/paylaşma sunan native Android (Kotlin + Jetpack Compose) uygulaması.

## Android Studio Kurmadan Bulutta Ücretsiz APK Alma (GitHub Actions)
1. Bu klasörün içindeki tüm dosyaları yeni bir GitHub reposuna yükleyin (`.github/workflows/build-apk.yml` dosyası hazır gelir).
2. GitHub'da **Actions → Build Android Debug APK → Run workflow** butonuna tıklayın.
3. İşlem 2–3 dakika içinde bittiğinde **Artifacts** bölümünden `MangaTranslatorTR-debug-apk` dosyasını indirip Android telefonunuza kurun.

## Android Studio ile APK Derleme
1. Klasörü Android Studio'da açın.
2. **Build → Build Bundle(s) / APK(s) → Build APK(s)** yolunu izleyin.
3. Oluşan `app/build/outputs/apk/debug/app-debug.apk` dosyasını telefonunuza kurun.

## Öne Çıkan Detaylar
- **Kesin 5 MB Sınırı:** Hem galeriden seçilen her görselde (metadata + akış bayt kontrolü) hem de galeriye kaydedilen çıktı dosyalarında 5 MB sınırı korunur.
- **Çoklu Sayfa & Bağlam Hafızası:** Birden fazla sayfa yüklenebilir; önceki sayfaların özeti Claude'a iletilerek karakter hitapları (`sen/siz`) korunur.
- **Türkçe Karakter & Locale Desteği:** `Locale("tr", "TR")` büyük harf dönüşümü (`i -> İ`, `ı -> I`), otomatik font boyutlandırma ve SFX dış kontur desteği.
- **Ücretsiz Yerel Redaksiyon:** Her balonun Türkçe çevirisini veya "Görsele bas" seçeneğini uygulama içinde düzenleyip API çağrısı yapmadan yeniden oluşturabilirsiniz.

# APK Atölyesi

HTML/CSS/JS ile yazılmış bir oyunu ya da sayfayı **telefonda, bilgisayarsız** olarak:

- telefona kurulabilen, imzalı (v1+v2+v3) bir **APK**'ya,
- Google Play'e yüklenebilen, yükleme anahtarıyla imzalı bir **AAB**'ye

dönüştüren Android uygulaması.

## Modüller

| Modül | Ne yapar |
|---|---|
| `:shell` | Yalnızca bir WebView içeren küçük şablon uygulama. Release APK ve AAB çıktıları otomatik olarak `app/src/main/assets/shell.apk` ve `shell.aab` olarak kopyalanır. |
| `:core` | Saf Kotlin/JVM. Zip işlemleri, ikili (ARSCLib) ve protobuf manifest düzenleme, apksig ile APK imzalama, BouncyCastle ile JAR (AAB) imzalama, çevrimdışı paketleme, Play API istemcisi. Testleri bulutta çalışır. |
| `:app` | Compose + Material 3 arayüz (Hilt, Room, DataStore). |

## Derleme (GitHub Actions)

`.github/workflows/build.yml` sırasıyla `:shell` → `:core:test` → `:app` derler.
`:core` testleri örnek bir HTML oyundan APK ve AAB üretir, APK'yı `ApkVerifier` ile,
AAB'yi `jarsigner` ve `bundletool validate / build-apks` ile doğrular. Bir test bile başarısız olursa derleme durur.
Uygulama APK'sı "Artifacts" bölümüne yüklenir.

İsteğe bağlı GitHub Secrets (uygulamanın kendi imzası için; yoksa debug anahtarı kullanılır):

- `APK_ATOLYESI_KEYSTORE_BASE64`: keystore dosyasının base64 hâli
- `APK_ATOLYESI_KEYSTORE_PASSWORD`
- `APK_ATOLYESI_KEY_ALIAS`
- `APK_ATOLYESI_KEY_PASSWORD` (depo şifresiyle aynıysa boş bırakılabilir)

## Gizlilik

Uygulama hiçbir veri toplamaz. İnternet yalnızca çevrimdışı paketleme (harici kütüphaneleri indirme)
ve Google Play'e yükleme için kullanılır.

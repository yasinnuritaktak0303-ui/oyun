# Verus Madenci (Android · VerusHash 2.2)

Android telefonun işlemcisiyle **Verus (VRSC)** kazan açık kaynaklı uygulama. Demo modu,
sahte ya da örnek veri yoktur. Ekrandaki her değer şu üç kaynaktan birinden gelir:

| Kaynak | Değerler |
|---|---|
| Madenci (ccminer süreci: stdout + `127.0.0.1:4068` telemetri API'si) | hashrate, kabul/ret edilen share, iş/blok yüksekliği, bağlantı hataları, log |
| Cihaz (`BatteryManager`, `PowerManager.getCurrentThermalStatus`) | batarya sıcaklığı, pil seviyesi, şarj durumu, termal durum, çekirdek sayısı, model |
| Gerçek API'ler (`CapacitorHttp`, CORS yok) | havuz bakiyesi/worker'lar (luckpool, zergpool), ağ hashrate'i/zorluk/blok ödülü (Verus düğümü `api.verus.services`, yedek: `explorer.verus.io`, havuz API'si), VRSC/TRY (CoinGecko) |

Bir değer hiçbir kaynaktan alınamazsa ekranda **"—"** ya da **"API vermiyor"** yazar; yerine uydurma değer konmaz.

> **Google Play notu:** Google Play, cihaz üzerinde kripto para kazan uygulamalara izin vermiyor.
> Bu uygulama APK olarak (örneğin GitHub Releases üzerinden) dağıtılmak üzere tasarlandı.

---

## Proje yapısı

```
verus-madenci/
├── www/index.html                     ← arayüzün tamamı (HTML + CSS + JS, framework yok)
├── capacitor.config.json
├── package.json
├── scripts/build-ccminer.sh           ← ccminer'ı NDK ile arm64-v8a için derler
├── scripts/patches/                   ← (isteğe bağlı) ccminer'a uygulanacak yamalar
├── LICENSE                            ← GPL-3.0 tam metni
└── android/app/src/main/
    ├── AndroidManifest.xml            ← izinler, specialUse ön plan servisi, açılış alıcısı
    ├── jniLibs/arm64-v8a/libccminer.so   ← derleme betiğinin çıktısı (depoda yok)
    └── java/io/verusmadenci/app/
        ├── MainActivity.java          ← MinerPlugin'i kaydeder
        └── miner/
            ├── MinerPlugin.kt         ← Capacitor köprüsü (start/stop/getStats/getLogs + "stats" olayı)
            ├── MinerEngine.kt         ← ccminer süreci, ayrıştırma, koruma, yeniden başlatma, yedek havuz
            ├── MinerService.kt        ← ön plan servisi + PARTIAL_WAKE_LOCK + kalıcı bildirim
            ├── BootReceiver.kt        ← isteğe bağlı açılışta sürdürme (varsayılan kapalı)
            ├── LogParser.kt           ← ccminer çıktısı → olaylar
            ├── CcminerApi.kt          ← ccminer'ın yerel "summary" API istemcisi
            ├── DeviceMonitor.kt       ← sıcaklık, pil, şarj, termal durum
            ├── MinerConfig.kt         ← ayar doğrulama + yerel kalıcı durum
            └── Base58.kt              ← Verus R-adresi base58check doğrulaması
```

## Gereksinimler

- **Node.js 24+** (Capacitor 9 CLI bunu şart koşuyor)
- **JDK 21**
- **Android Studio** (SDK Platform 37, Build-Tools) — `ANDROID_HOME` ayarlı olmalı
- **Android NDK r26 veya üstü** (Android Studio → SDK Manager → SDK Tools → *NDK (Side by side)*)
- Madenci derlemek için: `git curl make perl autoconf automake libtool pkg-config file`
  (Windows'ta WSL2 kullanın)
- Test için **gerçek bir arm64 Android telefon** (Android 8.0+). Emülatörde test etmeyin:
  x86_64 emülatörlerde arm64 binary çalışmaz, çalışsa bile hashrate ve termal veriler anlamsızdır.

## 1) Madenciyi NDK ile derleme

Madenci, ccminer'ın Verus 2.2 ARM fork'udur (varsayılan: `monkins1010/ccminer`, `ARM` dalı).
Betik sırasıyla OpenSSL ve libcurl'ü statik olarak, ardından ccminer'ı `aarch64-linux-android`
için derler ve sonucu `libccminer.so` adıyla `jniLibs/arm64-v8a/` içine koyar.

```bash
export ANDROID_NDK_HOME="$HOME/Android/Sdk/ndk/<sürüm>"   # macOS: ~/Library/Android/sdk/ndk/<sürüm>
./scripts/build-ccminer.sh
```

Değiştirilebilir değişkenler: `MINER_REPO`, `MINER_REF`, `API` (varsayılan 26), `JOBS`,
`OPENSSL_VERSION`, `CURL_VERSION`. Örnek, farklı bir fork:

```bash
MINER_REPO=https://github.com/<kullanıcı>/ccminer.git MINER_REF=<dal> ./scripts/build-ccminer.sh
```

Betik sonunda dosyanın **aarch64**, **PIE** ve `libc++_shared.so`'ya bağımlı olmadığını doğrular,
derlenen commit'i `ccminer-commit.txt` dosyasına yazar.

**Neden `.so` adı?** Android 10+ uygulamanın veri klasöründeki dosyaların çalıştırılmasını (W^X)
engeller. `jniLibs` içindeki dosyalar ise kurulumda `nativeLibraryDir`'e çıkarılır ve oradan
çalıştırılabilir. Bunun için `app/build.gradle` içinde `packaging.jniLibs.useLegacyPackaging = true`
ayarlıdır; `MinerEngine` binary'yi `applicationInfo.nativeLibraryDir/libccminer.so` yolundan
`ProcessBuilder` ile başlatır.

**Derleme hataları:** Fork'lar zamanla değişir; bionic (Android libc) ile uyumsuz bir yer çıkarsa
düzeltmeyi `scripts/patches/*.patch` olarak ekleyin, betik otomatik uygular.

## 2) Capacitor kurulumu

```bash
cd verus-madenci
npm install
npx cap sync android        # www/index.html'i APK varlıklarına kopyalar
```

(`android/` klasörü depoda hazırdır; sıfırdan kurmak isterseniz `npx cap add android` sonrası
bu depodaki `android/app/src/main` dosyalarını ve `app/build.gradle` değişikliklerini uygulayın.)

## 3) APK derleme (debug) ve telefona kurma

```bash
cd android
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Veya Android Studio: `npx cap open android` → *Run* (hedef olarak USB ile bağlı telefonu seçin).

Logcat'te yalnızca uygulama: `adb logcat --pid=$(adb shell pidof io.verusmadenci.app)`

## 4) Release APK imzalama

```bash
# Bir kez: anahtar oluşturun (bu dosyayı ve şifreleri güvenli saklayın, depoya koymayın)
keytool -genkeypair -v -keystore android/verus-madenci.jks -alias verus \
        -keyalg RSA -keysize 4096 -validity 10000

# android/keystore.properties  (.gitignore'da)
cat > android/keystore.properties <<'EOF'
storeFile=verus-madenci.jks
storePassword=********
keyAlias=verus
keyPassword=********
EOF

cd android
./gradlew assembleRelease
"$ANDROID_HOME"/build-tools/<sürüm>/apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
```

APK'yı GitHub Releases'e `verus-madenci.apk` adıyla yüklerseniz, `index.html` tarayıcıda açıldığında
gösterilen indirme bağlantısı (`APK_URL`) doğrudan çalışır. GPL gereği aynı sürüme ccminer kaynak
kodunu (ya da commit bağlantısını) ve yamalarınızı ekleyin.

---

## HTML ↔ MinerPlugin köprüsü

```js
const Miner = Capacitor.Plugins.MinerPlugin;

await Miner.start({
  consentAccepted: true,
  address: 'R…', worker: 'Pixel8', threads: 4,
  primary: { url: 'stratum+tcp://eu.luckpool.net:3956', password: 'x' },
  backup:  { url: 'stratum+tcp://na.luckpool.net:3956', password: 'x' },   // veya null
  protection: { maxTempC: 42, resumeTempC: 38, chargingOnly: true, minBatteryPct: 20 },
  autoStartOnBoot: false,
});
await Miner.stop();
const s = await Miner.getStats({ history: true });   // + son 1 saat, 10 sn'lik kovalar
const { lines } = await Miner.getLogs();             // son 500 satır
Miner.addListener('stats', s => { … });              // saniyede bir
```

`stats` alanları: `running, state (connecting|mining|retrying|error|paused|stopped), hashrate, avg15`
(H/s), `accepted, rejected, temperature, batteryLevel, charging, thermalStatus, thermalName, uptime,
miningTime, pool, poolRole (primary|backup), connFailures, blockHeight, difficulty, pauseReason,
lastError, hashrateSource`.

Ek metotlar: `getDeviceInfo`, `requestNotificationPermission`, `requestCameraPermission`,
`requestBatteryOptimizationExemption`, `updateProtection`, `copyText`, `shareText`.

## Madenci davranışı

- Komut satırı: `libccminer.so -a verus -o <havuz> -u <adres>.<worker> -p <şifre> -t <thread> -R 10 -b 127.0.0.1:4068`
  (tam hali Log ekranında görünür). Telemetri API'si yalnızca `127.0.0.1`'e bağlanır.
  Kullanılan fork `-b` seçeneğini tanımazsa motor bunu algılayıp API'siz yeniden başlatır ve
  hashrate'i log satırlarından okur.
- Süreç çökerse **10 sn** sonra yeniden başlatılır. Bağlantı koparsa ccminer 10 sn aralıkla yeniden dener.
  3 dakika boyunca ne yeni iş ne share gelirse süreç yeniden başlatılır.
- Ana havuza **3 denemede** bağlanılamazsa yedek havuza geçilir; 30 dk sonra ana havuz tekrar denenir.
- **Koruma:** batarya ≥ 42 °C veya termal durum ≥ SEVERE → durur; ≤ 38 °C'de sürer (ayarlanabilir).
  "Sadece şarjdayken kaz" varsayılan açık. Pil alt sınırın altına inince durur (%3 histerezis).
- Ön plan servisi (Android 14+ `specialUse`) + `PARTIAL_WAKE_LOCK`; kalıcı bildirimde hashrate,
  sıcaklık ve **Durdur** butonu.
- Madencilik **yalnızca kullanıcı Başlat'a bastığında** başlar. Açılışta sürdürme varsayılan kapalıdır;
  açıksa bile yalnızca kullanıcı telefonu kapatmadan önce madenciliği açık bıraktıysa, risk onayı
  verildiyse ve bildirim izni varsa çalışır.
- Geliştirici payı yoktur (%0); Ayarlar ekranında açıkça gösterilir.

## Tahmini kazanç hesabı

```
günlük VRSC = (hashrate / ağ hashrate) × (86400 / 60) × PoW blok payı × blok ödülü × (1 − havuz ücreti)
```

- Hashrate: madencinin 15 dk ortalaması.
- Ağ hashrate'i ve zorluk: Verus düğümünün `getmininginfo` yanıtı (yedekler: explorer, havuz API'si).
- PoW blok payı: son 20 bloğun `validationtype` alanından ölçülür; okunamazsa %50 varsayılır ve ekranda yazar.
- Blok ödülü: son PoW bloğunun coinbase çıktılarının toplamı (işlem ücretleri dahil).
- Fiyat: CoinGecko `verus-coin` / TRY.
- Varsayımlar ve her değerin kaynağı ekranda listelenir.

### Bilinen sınırlar

- Havuz API'lerinin alan adları (luckpool `/verus/miner/<adres>`, zergpool `/api/walletEx`)
  havuzlar tarafından belgelenmiş sabit bir şema değildir; ayrıştırıcı farklı adlara karşı esnektir ama
  bir havuz şemasını değiştirirse ilgili alan "API vermiyor" olarak görünür.
- `api.verus.services` herkese açık bir düğüm vekilidir; bir RPC metodunu engellerse tahmin yedek
  kaynaklara düşer, hiçbiri yoksa hesaplanmaz.
- QR okuma, WebView'in `BarcodeDetector` desteğine dayanır (güncel Android System WebView'de vardır).

## Lisans

Bu proje **GPL-3.0-or-later** ile lisanslanmıştır (bkz. `LICENSE`). Uygulamayla birlikte dağıtılan
madenci, GPL-3.0 lisanslı ccminer'ın (tpruvot/ccminer → Verus ARM fork'ları) bir derlemesidir.
APK dağıtırken ccminer'ın tam kaynak kodunu, kullandığınız commit'i (`ccminer-commit.txt`) ve
uyguladığınız yamaları da alıcılara sunmanız gerekir.

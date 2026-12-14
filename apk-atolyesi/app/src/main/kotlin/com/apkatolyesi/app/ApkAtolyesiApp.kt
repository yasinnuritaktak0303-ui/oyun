package com.apkatolyesi.app

import android.app.Application
import com.apkatolyesi.app.data.KeyRepository
import com.apkatolyesi.core.sign.CryptoProviders
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class ApkAtolyesiApp : Application() {

    @Inject
    lateinit var keyRepository: KeyRepository

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        // Android'in yerleşik "BC" sağlayıcısı kaldırılır, güncel BouncyCastle eklenir.
        CryptoProviders.installBouncyCastle()
        super.onCreate()
        // İlk açılışta "APK imza anahtarı" ve "Play yükleme anahtarı" arka planda üretilir.
        appScope.launch { runCatching { keyRepository.ensureKeys() } }
    }
}

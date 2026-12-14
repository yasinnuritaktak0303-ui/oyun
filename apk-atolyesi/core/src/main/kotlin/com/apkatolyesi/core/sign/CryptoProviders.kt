package com.apkatolyesi.core.sign

import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.Security

object CryptoProviders {
    @Volatile
    private var installed = false

    /**
     * Android'in yerleşik, eski ve kısıtlı "BC" sağlayıcısını kaldırır, yerine güncel
     * BouncyCastle sağlayıcısını ekler. Birden çok kez çağrılması güvenlidir.
     */
    @Synchronized
    fun installBouncyCastle() {
        if (installed && Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) is BouncyCastleProvider) return
        Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
        Security.addProvider(BouncyCastleProvider())
        installed = true
    }

    const val BC = BouncyCastleProvider.PROVIDER_NAME
}

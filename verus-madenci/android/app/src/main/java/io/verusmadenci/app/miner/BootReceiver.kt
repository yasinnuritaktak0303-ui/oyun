package io.verusmadenci.app.miner

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationManagerCompat

/**
 * İsteğe bağlı (varsayılan KAPALI) açılışta otomatik başlatma.
 * Yalnızca şu koşulların hepsi sağlanırsa madenciliği başlatır:
 *  - kullanıcı ayarlarda "Telefon açılınca başlat" seçeneğini açmış,
 *  - kullanıcı risk onayını vermiş,
 *  - telefon kapanmadan önce madencilik kullanıcı tarafından açık bırakılmış (Durdur'a basılmamış),
 *  - bildirim izni var (kalıcı bildirim görünmeden madencilik başlamaz).
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val cfg = MinerStore.loadConfig(context) ?: return
        if (!cfg.autoStartOnBoot) return
        if (!MinerStore.hasConsent(context) || !MinerStore.wantRunning(context)) return
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            Log.i("VerusMadenci", "Bildirim izni yok; açılışta otomatik başlatma atlandı.")
            return
        }
        MinerService.start(context)
    }
}

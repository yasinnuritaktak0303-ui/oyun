package io.verusmadenci.app.miner

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.verusmadenci.app.MainActivity
import io.verusmadenci.app.R
import org.json.JSONObject
import java.util.Locale

/**
 * Madenciliği ekran kapalıyken de sürdüren ön plan servisi.
 * Çalıştığı sürece kalıcı bir bildirim gösterir (hashrate, sıcaklık, Durdur butonu);
 * böylece madencilik hiçbir zaman kullanıcıdan gizli çalışmaz.
 */
class MinerService : Service() {

    companion object {
        const val ACTION_START = "io.verusmadenci.app.action.START"
        const val ACTION_STOP = "io.verusmadenci.app.action.STOP"
        private const val CHANNEL_ID = "miner_status"
        private const val NOTIF_ID = 4068

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, MinerService::class.java).setAction(ACTION_START))
        }

        /** Kullanıcı isteğiyle durdurma (uygulama veya bildirim). */
        fun stop(ctx: Context, reason: String) {
            MinerStore.setWantRunning(ctx, false)
            MinerEngine.init(ctx)
            MinerEngine.disable(reason)
            ctx.stopService(Intent(ctx, MinerService::class.java))
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var tickCount = 0
    private var lastState = ""

    private val listener = MinerEngine.Listener { s -> onStats(s) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        MinerEngine.init(this)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // Önce ön plana geç (startForegroundService sözleşmesi), sonra kapan.
            goForeground(buildNotification(null))
            stop(this, "bildirimdeki Durdur butonu")
            return START_NOT_STICKY
        }

        val cfg = MinerStore.loadConfig(this)
        // Onay yoksa, ayar yoksa ya da kullanıcı Durdur demişse asla başlama.
        if (cfg == null || !MinerStore.hasConsent(this) || !MinerStore.wantRunning(this)) {
            goForeground(buildNotification(null))
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        goForeground(buildNotification(null))
        acquireWakeLock()
        MinerEngine.removeListener(listener)
        MinerEngine.addListener(listener)
        MinerEngine.enable(cfg)
        // Sistem servisi öldürürse, kullanıcı hâlâ "çalışsın" istiyorsa yeniden oluşturulsun.
        return START_STICKY
    }

    override fun onDestroy() {
        MinerEngine.removeListener(listener)
        if (MinerStore.wantRunning(this)) {
            // Sistem servisi kapatıyor; madenci süreci servis olmadan çalışmamalı.
            MinerEngine.disable("servis sistem tarafından kapatıldı")
        }
        releaseWakeLock()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- bildirim

    private fun onStats(s: JSONObject) {
        val state = s.optString("state")
        tickCount++
        if (tickCount % 5 == 0 || state != lastState) {
            lastState = state
            if (NotificationManagerCompat.from(this).areNotificationsEnabled()) {
                try {
                    NotificationManagerCompat.from(this).notify(NOTIF_ID, buildNotification(s))
                } catch (_: SecurityException) {
                }
            }
        }
    }

    private fun buildNotification(s: JSONObject?): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, MinerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title: String
        val text: String
        if (s == null) {
            title = "Verus madenciliği başlatılıyor"
            text = "Madenci hazırlanıyor…"
        } else {
            val mhs = s.optDouble("hashrate", 0.0) / 1e6
            val temp = if (s.isNull("temperature")) "—" else String.format(Locale.US, "%.1f°C", s.optDouble("temperature"))
            title = when (s.optString("state")) {
                "mining" -> "Kazıyor"
                "connecting" -> "Havuza bağlanıyor"
                "retrying" -> "Yeniden deneniyor"
                "paused" -> "Duraklatıldı (cihaz koruması)"
                "error" -> "Hata"
                else -> "Durduruldu"
            }
            val extra = if (s.optString("state") == "paused") " · ${s.optString("pauseReason")}" else ""
            text = String.format(Locale.US, "%.2f MH/s · %s · Kabul %d / Ret %d%s",
                mhs, temp, s.optLong("accepted"), s.optLong("rejected"), extra)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_miner)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Durdur", stopIntent)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "Madencilik durumu", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Madencilik çalışırken hashrate, sıcaklık ve Durdur butonunu gösterir."
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun goForeground(n: Notification) {
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIF_ID, n, type)
    }

    private fun stopForegroundCompat() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    // ---------------------------------------------------------------- wake lock

    @Suppress("WakelockTimeout") // Kullanıcı Durdur diyene kadar bilinçli olarak tutulur; onDestroy'da bırakılır.
    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VerusMadenci::Mining").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }
}

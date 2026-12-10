package io.verusmadenci.app.miner

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.getcapacitor.JSArray
import com.getcapacitor.JSObject
import com.getcapacitor.PermissionState
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin
import com.getcapacitor.annotation.Permission
import com.getcapacitor.annotation.PermissionCallback
import org.json.JSONObject

/**
 * HTML ↔ madenci köprüsü.
 *
 * JS: const M = Capacitor.Plugins.MinerPlugin
 *   M.start(config)  M.stop()  M.getStats()  M.getLogs()
 *   M.addListener('stats', s => ...)   // saniyede bir
 */
@CapacitorPlugin(
    name = "MinerPlugin",
    permissions = [
        Permission(alias = "notifications", strings = [Manifest.permission.POST_NOTIFICATIONS]),
        Permission(alias = "camera", strings = [Manifest.permission.CAMERA]),
    ],
)
class MinerPlugin : Plugin() {

    private val statsListener = MinerEngine.Listener { s ->
        try {
            notifyListeners("stats", JSObject(s.toString()))
        } catch (_: Exception) {
        }
    }

    override fun load() {
        MinerEngine.init(context)
        MinerEngine.addListener(statsListener)
    }

    override fun handleOnDestroy() {
        MinerEngine.removeListener(statsListener)
        super.handleOnDestroy()
    }

    // ------------------------------------------------------------- köprü

    @PluginMethod
    fun start(call: PluginCall) {
        if (!call.getBoolean("consentAccepted", false)!!) {
            call.reject("Önce riskleri kabul ettiğinizi onaylamalısınız.")
            return
        }
        val cfg = try {
            MinerConfig.parse(JSONObject(call.data.toString()))
        } catch (e: IllegalArgumentException) {
            call.reject(e.message ?: "Geçersiz ayar")
            return
        }
        if (!MinerEngine.binaryFile(context).exists()) {
            call.reject("Madenci dosyası (libccminer.so) APK içinde yok. README'deki derleme adımlarını uygulayın.")
            return
        }
        MinerStore.setConsent(context, true)
        MinerStore.saveConfig(context, cfg)
        MinerStore.setWantRunning(context, true)
        MinerService.start(context)
        call.resolve(JSObject().put("ok", true).put("threads", cfg.threads))
    }

    @PluginMethod
    fun stop(call: PluginCall) {
        MinerService.stop(context, "kullanıcı uygulamadan durdurdu")
        call.resolve(JSObject().put("ok", true))
    }

    @PluginMethod
    fun getStats(call: PluginCall) {
        val withHistory = call.getBoolean("history", true)!!
        call.resolve(JSObject(MinerEngine.stats(withHistory).toString()))
    }

    @PluginMethod
    fun getLogs(call: PluginCall) {
        val arr = JSArray()
        MinerEngine.logs().forEach { arr.put(it) }
        call.resolve(JSObject().put("lines", arr))
    }

    /** Çalışırken koruma eşiklerini ve açılışta başlatma tercihini anında günceller. */
    @PluginMethod
    fun updateProtection(call: PluginCall) {
        val p = Protection.fromJson(call.getObject("protection"))
        val auto = call.getBoolean("autoStartOnBoot", false)!!
        MinerStore.loadConfig(context)?.let {
            MinerStore.saveConfig(context, it.copy(protection = p, autoStartOnBoot = auto))
        }
        MinerEngine.updateProtection(p, auto)
        call.resolve()
    }

    @PluginMethod
    fun getDeviceInfo(call: PluginCall) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        call.resolve(
            JSObject()
                .put("manufacturer", Build.MANUFACTURER)
                .put("model", Build.MODEL)
                .put("cores", Runtime.getRuntime().availableProcessors())
                .put("abi", Build.SUPPORTED_ABIS.firstOrNull() ?: "")
                .put("arm64", Build.SUPPORTED_64_BIT_ABIS.contains("arm64-v8a"))
                .put("androidVersion", Build.VERSION.RELEASE)
                .put("sdk", Build.VERSION.SDK_INT)
                .put("binaryFound", MinerEngine.binaryFile(context).exists())
                .put("ignoringBatteryOptimizations", pm.isIgnoringBatteryOptimizations(context.packageName))
                .put("notificationsEnabled", NotificationManagerCompat.from(context).areNotificationsEnabled())
                .put("cameraGranted", getPermissionState("camera") == PermissionState.GRANTED)
                .put("thermalSupported", Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                .put("running", MinerEngine.isEnabled()),
        )
    }

    // ------------------------------------------------------------- izinler

    @PluginMethod
    fun requestNotificationPermission(call: PluginCall) {
        if (Build.VERSION.SDK_INT < 33 || getPermissionState("notifications") == PermissionState.GRANTED) {
            call.resolve(JSObject().put("granted", NotificationManagerCompat.from(context).areNotificationsEnabled()))
        } else {
            requestPermissionForAlias("notifications", call, "notificationPermCallback")
        }
    }

    @PermissionCallback
    private fun notificationPermCallback(call: PluginCall) {
        call.resolve(JSObject().put("granted", getPermissionState("notifications") == PermissionState.GRANTED))
    }

    @PluginMethod
    fun requestCameraPermission(call: PluginCall) {
        if (getPermissionState("camera") == PermissionState.GRANTED) {
            call.resolve(JSObject().put("granted", true))
        } else {
            requestPermissionForAlias("camera", call, "cameraPermCallback")
        }
    }

    @PermissionCallback
    private fun cameraPermCallback(call: PluginCall) {
        call.resolve(JSObject().put("granted", getPermissionState("camera") == PermissionState.GRANTED))
    }

    /** Sistem diyaloğunu açar; kullanıcı onaylamazsa hiçbir şey değişmez. */
    @SuppressLint("BatteryLife")
    @PluginMethod
    fun requestBatteryOptimizationExemption(call: PluginCall) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(context.packageName)) {
            call.resolve(JSObject().put("requested", false).put("ignoring", true))
            return
        }
        try {
            val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                .setData(Uri.parse("package:${context.packageName}"))
            activity.startActivity(i)
            call.resolve(JSObject().put("requested", true).put("ignoring", false))
        } catch (e: Exception) {
            activity.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            call.resolve(JSObject().put("requested", true).put("ignoring", false))
        }
    }

    // ------------------------------------------------------------- log yardımcıları

    @PluginMethod
    fun copyText(call: PluginCall) {
        val text = call.getString("text", "")!!
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Verus madenci logu", text))
        call.resolve()
    }

    @PluginMethod
    fun shareText(call: PluginCall) {
        val text = call.getString("text", "")!!
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, call.getString("title", "Verus madenci logu"))
            putExtra(Intent.EXTRA_TEXT, text)
        }
        activity.startActivity(Intent.createChooser(send, "Logu paylaş"))
        call.resolve()
    }
}

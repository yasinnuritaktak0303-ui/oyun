package io.verusmadenci.app.miner

import android.content.Context
import org.json.JSONObject

/** Bir stratum havuz uç noktası. password içinde {worker} yer tutucusu kullanılabilir. */
data class PoolEndpoint(val url: String, val password: String) {
    fun toJson(): JSONObject = JSONObject().put("url", url).put("password", password)

    companion object {
        fun fromJson(o: JSONObject?): PoolEndpoint? {
            if (o == null) return null
            val url = o.optString("url", "").trim()
            if (url.isEmpty()) return null
            return PoolEndpoint(url, o.optString("password", "x").ifBlank { "x" })
        }
    }
}

/** Cihaz koruma eşikleri. Hepsi kullanıcı tarafından ayarlanabilir. */
data class Protection(
    val maxTempC: Double = 42.0,
    val resumeTempC: Double = 38.0,
    val chargingOnly: Boolean = true,
    val minBatteryPct: Int = 20,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("maxTempC", maxTempC)
        .put("resumeTempC", resumeTempC)
        .put("chargingOnly", chargingOnly)
        .put("minBatteryPct", minBatteryPct)

    companion object {
        fun fromJson(o: JSONObject?): Protection {
            if (o == null) return Protection()
            var max = o.optDouble("maxTempC", 42.0)
            var resume = o.optDouble("resumeTempC", 38.0)
            if (max.isNaN() || max < 30 || max > 60) max = 42.0
            if (resume.isNaN() || resume >= max) resume = max - 4
            return Protection(
                maxTempC = max,
                resumeTempC = resume,
                chargingOnly = o.optBoolean("chargingOnly", true),
                minBatteryPct = o.optInt("minBatteryPct", 20).coerceIn(0, 100),
            )
        }
    }
}

data class MinerConfig(
    val address: String,
    val worker: String,
    val threads: Int,
    val primary: PoolEndpoint,
    val backup: PoolEndpoint?,
    val protection: Protection,
    val autoStartOnBoot: Boolean,
) {
    val user: String get() = "$address.$worker"

    fun toJson(): JSONObject = JSONObject()
        .put("address", address)
        .put("worker", worker)
        .put("threads", threads)
        .put("primary", primary.toJson())
        .put("backup", backup?.toJson() ?: JSONObject.NULL)
        .put("protection", protection.toJson())
        .put("autoStartOnBoot", autoStartOnBoot)

    companion object {
        private val ADDRESS_RE = Regex("^R[1-9A-HJ-NP-Za-km-z]{33}$")
        private val WORKER_RE = Regex("[^A-Za-z0-9_-]")
        private val URL_RE = Regex("^stratum\\+(tcp|ssl)://[A-Za-z0-9.-]+:\\d{1,5}$")

        /** Gelen JSON'u doğrular; hatalıysa Türkçe hata mesajıyla IllegalArgumentException fırlatır. */
        fun parse(o: JSONObject): MinerConfig {
            val address = o.optString("address", "").trim()
            require(ADDRESS_RE.matches(address)) { "Geçersiz Verus adresi (R ile başlayan 34 karakter olmalı)." }
            require(Base58.isValidVerusAddress(address)) { "Verus adresinin sağlama toplamı (base58check) hatalı." }

            val worker = WORKER_RE.replace(o.optString("worker", "").trim(), "").take(32).ifEmpty { "android" }
            val cores = Runtime.getRuntime().availableProcessors()
            val threads = o.optInt("threads", maxOf(1, cores / 2)).coerceIn(1, cores)

            val primary = PoolEndpoint.fromJson(o.optJSONObject("primary"))
                ?: throw IllegalArgumentException("Ana havuz adresi gerekli.")
            require(URL_RE.matches(primary.url)) { "Ana havuz adresi stratum+tcp://sunucu:port biçiminde olmalı." }
            val backup = PoolEndpoint.fromJson(o.optJSONObject("backup"))
            if (backup != null) require(URL_RE.matches(backup.url)) { "Yedek havuz adresi stratum+tcp://sunucu:port biçiminde olmalı." }

            return MinerConfig(
                address = address,
                worker = worker,
                threads = threads,
                primary = primary,
                backup = backup,
                protection = Protection.fromJson(o.optJSONObject("protection")),
                autoStartOnBoot = o.optBoolean("autoStartOnBoot", false),
            )
        }
    }
}

/** Servis ve BootReceiver'ın WebView olmadan okuyabilmesi için yerel kalıcı durum. */
object MinerStore {
    private const val PREFS = "miner_engine"
    private const val KEY_CONFIG = "config"
    private const val KEY_WANT_RUNNING = "want_running"
    private const val KEY_CONSENT = "consent"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun saveConfig(ctx: Context, cfg: MinerConfig) {
        prefs(ctx).edit().putString(KEY_CONFIG, cfg.toJson().toString()).apply()
    }

    fun loadConfig(ctx: Context): MinerConfig? {
        val s = prefs(ctx).getString(KEY_CONFIG, null) ?: return null
        return try { MinerConfig.parse(JSONObject(s)) } catch (_: Exception) { null }
    }

    /** Kullanıcı Başlat'a bastı mı (Durdur'a basana kadar true). Açılışta otomatik başlatma bunu kullanır. */
    fun setWantRunning(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean(KEY_WANT_RUNNING, v).apply()
    fun wantRunning(ctx: Context) = prefs(ctx).getBoolean(KEY_WANT_RUNNING, false)

    /** Kullanıcı risk onay ekranını kabul etti mi. Onay yoksa madenci hiçbir koşulda başlamaz. */
    fun setConsent(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean(KEY_CONSENT, v).apply()
    fun hasConsent(ctx: Context) = prefs(ctx).getBoolean(KEY_CONSENT, false)
}

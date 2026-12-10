package io.verusmadenci.app.miner

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * ccminer sürecini yöneten tekil motor.
 *
 * Tüm durum değişiklikleri tek bir "miner-engine" iş parçacığında yapılır; böylece süreç çıkışı,
 * log satırları, saniyelik tik ve eklenti çağrıları arasında yarış durumu oluşmaz.
 */
object MinerEngine {

    enum class State(val js: String) {
        STOPPED("stopped"),
        CONNECTING("connecting"),
        MINING("mining"),
        RETRYING("retrying"),
        ERROR("error"),
        PAUSED("paused"),
    }

    fun interface Listener {
        fun onStats(stats: JSONObject)
    }

    const val BINARY_NAME = "libccminer.so"
    private const val API_PORT = 4068
    private const val RESTART_DELAY_MS = 10_000L
    private const val FAILOVER_AFTER = 3
    private const val PRIMARY_RETRY_MS = 30 * 60_000L
    private const val STALL_MS = 180_000L
    private const val FAILURE_DEDUP_MS = 5_000L
    private const val LOG_CAP = 500
    private const val HISTORY_CAP = 3600
    private const val AVG_WINDOW_S = 900L

    private lateinit var app: Context
    private lateinit var device: DeviceMonitor
    private val api = CcminerApi(API_PORT)

    private val exec = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "miner-engine").apply { isDaemon = true }
    }
    private var ticker: ScheduledFuture<*>? = null
    private val listeners = CopyOnWriteArrayList<Listener>()
    private val logs = ArrayDeque<String>()
    private val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    // ---- yalnızca miner-engine iş parçacığında değişen durum ----
    private var config: MinerConfig? = null
    private var enabled = false
    private var state = State.STOPPED
    private var pauseReason: String? = null
    private var lastError: String? = null

    private var process: Process? = null
    private var procGeneration = 0
    private var procStartedAt = 0L
    private var procHadActivity = false
    private var lastActivityAt = 0L
    private var restartAt = 0L
    private var useApi = true

    private var poolIndex = 0 // 0 = ana, 1 = yedek
    private var connFailures = 0
    private var lastFailureAt = 0L
    private var onBackupSince = 0L

    private var thermalLatch = false
    private var batteryLatch = false

    private var accBase = 0L
    private var rejBase = 0L
    private var accProc = 0L
    private var rejProc = 0L
    private var hashApi: Double? = null
    private var hashShare: Double? = null
    private val threadHash = HashMap<Int, Double>()
    private var difficulty: Double? = null
    private var blockHeight: Long? = null
    private var jobs = 0L

    private var sessionStart = 0L
    private var miningMs = 0L
    private var lastTick = 0L
    private val history = ArrayDeque<Pair<Long, Double>>() // (unix sn, H/s)

    @Volatile private var snapshot: JSONObject = JSONObject().put("running", false).put("state", State.STOPPED.js)

    // ------------------------------------------------------------------ genel API

    fun init(ctx: Context) {
        if (!::app.isInitialized) {
            app = ctx.applicationContext
            device = DeviceMonitor(app)
        }
    }

    fun addListener(l: Listener) = listeners.add(l)
    fun removeListener(l: Listener) = listeners.remove(l)

    fun isEnabled(): Boolean = snapshot.optBoolean("running", false)

    fun binaryFile(ctx: Context) = File(ctx.applicationInfo.nativeLibraryDir, BINARY_NAME)

    /** Kullanıcı Başlat'a bastığında (veya kullanıcı açtıysa açılışta) servis tarafından çağrılır. */
    fun enable(cfg: MinerConfig) = exec.execute {
        val prev = config
        config = cfg
        if (!enabled) {
            enabled = true
            state = State.CONNECTING
            sessionStart = System.currentTimeMillis()
            miningMs = 0; lastTick = 0
            accBase = 0; rejBase = 0; accProc = 0; rejProc = 0
            jobs = 0; difficulty = null; blockHeight = null
            poolIndex = 0; connFailures = 0; restartAt = 0
            thermalLatch = false; batteryLatch = false
            pauseReason = null; lastError = null
            appLog("Madencilik kullanıcı tarafından başlatıldı (${cfg.threads} thread, ${cfg.primary.url}).")
            if (ticker == null) ticker = exec.scheduleWithFixedDelay({ safeTick() }, 0, 1, TimeUnit.SECONDS)
        } else if (prev != null && prev.copy(protection = cfg.protection, autoStartOnBoot = cfg.autoStartOnBoot) != cfg) {
            // Yalnızca madenciyi etkileyen ayarlar (adres, havuz, thread...) değiştiyse yeniden başlat.
            appLog("Ayarlar değişti, madenci yeni ayarlarla yeniden başlatılıyor.")
            poolIndex = 0; connFailures = 0
            stopProcess()
            restartAt = 0
        }
    }

    /** Koruma eşiklerini madenciyi yeniden başlatmadan günceller. */
    fun updateProtection(p: Protection, autoStart: Boolean) = exec.execute {
        config = config?.copy(protection = p, autoStartOnBoot = autoStart)
    }

    fun disable(reason: String) = exec.execute {
        if (!enabled) return@execute
        enabled = false
        stopProcess()
        restartAt = 0
        state = State.STOPPED
        pauseReason = null
        ticker?.cancel(false)
        ticker = null
        appLog("Madencilik durduruldu: $reason")
        emit(buildSnapshot(device.read()))
    }

    /** Anlık istatistik + son 1 saatin 10 sn'lik geçmişi. */
    fun stats(includeHistory: Boolean): JSONObject {
        if (!::app.isInitialized) return snapshot
        return try {
            exec.submit<JSONObject> {
                val s = if (enabled) JSONObject(snapshot.toString()) else buildSnapshot(device.read())
                if (includeHistory) s.put("history", historyJson())
                s
            }.get(3, TimeUnit.SECONDS)
        } catch (_: Exception) {
            snapshot
        }
    }

    fun logs(): List<String> = synchronized(logs) { logs.toList() }

    // ------------------------------------------------------------------ tik

    private fun safeTick() {
        try {
            tick()
        } catch (t: Throwable) {
            appLog("İç hata: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun tick() {
        val now = System.currentTimeMillis()
        val dev = device.read()
        val cfg = config
        if (!enabled || cfg == null) return

        // --- Cihaz koruması ---
        val p = cfg.protection
        val severe = dev.thermalStatus >= DeviceStatus.THERMAL_SEVERE
        val tempKnown = !dev.batteryTempC.isNaN()
        if (severe || (tempKnown && dev.batteryTempC >= p.maxTempC)) {
            thermalLatch = true
        } else if (thermalLatch && (!tempKnown || dev.batteryTempC <= p.resumeTempC)) {
            thermalLatch = false
        }
        if (dev.batteryLevel in 0 until p.minBatteryPct) {
            batteryLatch = true
        } else if (batteryLatch && (dev.batteryLevel < 0 || dev.batteryLevel >= p.minBatteryPct + 3)) {
            batteryLatch = false
        }
        val reasons = mutableListOf<String>()
        if (thermalLatch) {
            reasons += if (severe) "Termal durum ${dev.thermalName}"
            else "Batarya ${fmt1(dev.batteryTempC)}°C (durma ${fmt1(p.maxTempC)}°C, devam ${fmt1(p.resumeTempC)}°C)"
        }
        if (p.chargingOnly && !dev.charging) reasons += "Şarjda değil (\"Sadece şarjdayken kaz\" açık)"
        if (batteryLatch) reasons += "Pil %${dev.batteryLevel} (alt sınır %${p.minBatteryPct})"

        if (reasons.isNotEmpty()) {
            val why = reasons.joinToString("; ")
            if (state != State.PAUSED) {
                appLog("[koruma] Madencilik duraklatıldı: $why")
                stopProcess()
            }
            state = State.PAUSED
            pauseReason = why
            restartAt = 0
        } else {
            if (state == State.PAUSED) {
                appLog("[koruma] Koşullar normale döndü, madencilik sürdürülüyor.")
                pauseReason = null
                state = State.CONNECTING
                restartAt = 0
            }
            if (process == null) {
                if (restartAt == 0L || now >= restartAt) startProcess(cfg, now)
            } else {
                if (poolIndex == 1 && now - onBackupSince > PRIMARY_RETRY_MS) {
                    appLog("Yedek havuzda 30 dk doldu, ana havuz yeniden deneniyor.")
                    poolIndex = 0
                    connFailures = 0
                    stopProcess()
                    restartAt = 0
                } else if (now - lastActivityAt > STALL_MS) {
                    appLog("[izleyici] 3 dakikadır yeni iş veya share yok; madenci yeniden başlatılıyor.")
                    lastError = "Havuzdan 3 dakikadır iş gelmiyor"
                    stopProcess()
                    state = State.RETRYING
                    restartAt = now + RESTART_DELAY_MS
                    registerFailure(now, force = true)
                }
            }
        }

        // --- ccminer telemetri API'si ---
        if (process != null && useApi) {
            val s = api.summary()
            if (s != null) {
                hashApi = s.khs * 1000.0
                s.accepted?.let { accProc = maxOf(accProc, it) }
                s.rejected?.let { rejProc = maxOf(rejProc, it) }
            } else {
                hashApi = null
            }
        }

        if (state == State.MINING && lastTick > 0) miningMs += now - lastTick
        lastTick = now

        val hs = currentHashrate()
        history.addLast((now / 1000) to hs)
        while (history.size > HISTORY_CAP) history.removeFirst()

        emit(buildSnapshot(dev))
    }

    private fun currentHashrate(): Double {
        if (process == null || state == State.PAUSED) return 0.0
        hashApi?.let { if (it > 0) return it }
        hashShare?.let { return it }
        val sum = threadHash.values.sum()
        return if (sum > 0) sum else 0.0
    }

    // ------------------------------------------------------------------ süreç

    private fun currentPool(cfg: MinerConfig): PoolEndpoint =
        if (poolIndex == 1 && cfg.backup != null) cfg.backup else cfg.primary

    private fun startProcess(cfg: MinerConfig, now: Long) {
        val bin = binaryFile(app)
        if (!bin.exists()) {
            state = State.ERROR
            lastError = "Madenci dosyası bulunamadı ($BINARY_NAME). README'deki NDK derleme adımlarını uygulayıp APK'yı yeniden oluşturun."
            appLog(lastError!!)
            restartAt = now + 60_000
            return
        }
        val pool = currentPool(cfg)
        val pass = pool.password.replace("{worker}", cfg.worker)
        val args = mutableListOf(
            bin.absolutePath,
            "-a", "verus",
            "-o", pool.url,
            "-u", cfg.user,
            "-p", pass,
            "-t", cfg.threads.toString(),
            "-R", "10", // bağlantı koparsa ccminer 10 sn sonra yeniden dener
        )
        if (useApi) args += listOf("-b", "127.0.0.1:$API_PORT")
        appLog("ccminer başlatılıyor (${if (poolIndex == 0) "ana" else "yedek"} havuz): ${args.drop(1).joinToString(" ")}")
        try {
            val p = ProcessBuilder(args)
                .redirectErrorStream(true)
                .directory(app.filesDir)
                .start()
            process = p
            val gen = ++procGeneration
            procStartedAt = now
            procHadActivity = false
            lastActivityAt = now
            accProc = 0; rejProc = 0
            hashApi = null; hashShare = null
            threadHash.clear()
            restartAt = 0
            state = State.CONNECTING
            Thread({ readLoop(p, gen) }, "ccminer-stdout").apply { isDaemon = true }.start()
        } catch (e: IOException) {
            state = State.ERROR
            lastError = "Madenci başlatılamadı: ${e.message}. (jniLibs + useLegacyPackaging ayarını kontrol edin.)"
            appLog(lastError!!)
            restartAt = now + RESTART_DELAY_MS
        }
    }

    private fun readLoop(p: Process, gen: Int) {
        try {
            BufferedReader(InputStreamReader(p.inputStream, Charsets.UTF_8)).use { r ->
                while (true) {
                    val line = r.readLine() ?: break
                    exec.execute { onLine(line, gen) }
                }
            }
        } catch (_: IOException) {
            // süreç kapatıldı
        }
        val code = try { p.waitFor() } catch (_: InterruptedException) { -1 }
        exec.execute { onExit(gen, code) }
    }

    /** Süreci bilinçli olarak durdurur; çıkışı "çökme" sayılmaz. */
    private fun stopProcess() {
        val p = process ?: return
        procGeneration++ // eski sürecin satırları/çıkışı artık yok sayılır
        process = null
        accBase += accProc; rejBase += rejProc
        accProc = 0; rejProc = 0
        hashApi = null; hashShare = null
        threadHash.clear()
        p.destroy()
        Thread {
            try {
                if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly()
            } catch (_: InterruptedException) {
                p.destroyForcibly()
            }
        }.start()
    }

    private fun onExit(gen: Int, code: Int) {
        if (gen != procGeneration) return
        process = null
        accBase += accProc; rejBase += rejProc
        accProc = 0; rejProc = 0
        hashApi = null; hashShare = null
        threadHash.clear()
        appLog("ccminer süreci kapandı (çıkış kodu $code).")
        if (!enabled || state == State.PAUSED) return
        val now = System.currentTimeMillis()
        lastError = "Madenci beklenmedik şekilde kapandı (kod $code)"
        state = State.RETRYING
        restartAt = now + RESTART_DELAY_MS
        appLog("10 saniye sonra yeniden başlatılacak.")
        if (!procHadActivity) registerFailure(now, force = true)
    }

    private fun onLine(raw: String, gen: Int) {
        val line = LogParser.clean(raw)
        if (line.isBlank()) return
        addLog(line)
        if (gen != procGeneration) return
        val now = System.currentTimeMillis()
        when (val ev = LogParser.parse(line)) {
            is MinerEvent.Share -> {
                accProc = ev.accepted
                rejProc = (ev.total - ev.accepted).coerceAtLeast(0)
                ev.hashrate?.let { hashShare = it }
                activity(now)
                state = State.MINING
            }
            is MinerEvent.Difficulty -> {
                difficulty = ev.diff
                activity(now)
            }
            is MinerEvent.NewJob -> {
                ev.height?.let { blockHeight = it }
                jobs++
                activity(now)
                state = State.MINING
            }
            is MinerEvent.Connecting -> if (state != State.MINING) state = State.CONNECTING
            is MinerEvent.ConnectionError -> {
                lastError = line.substringAfter("] ", line)
                registerFailure(now, force = false)
            }
            is MinerEvent.ThreadHashrate -> threadHash[ev.thread] = ev.hashrate
            is MinerEvent.OptionError -> {
                if (useApi) {
                    useApi = false
                    appLog("Bu ccminer sürümü bir seçeneği tanımadı; telemetri API'si (-b) kapatılıp yeniden başlatılıyor.")
                    stopProcess()
                    restartAt = 0
                } else {
                    state = State.ERROR
                    lastError = line
                }
            }
            null -> Unit
        }
    }

    private fun activity(now: Long) {
        lastActivityAt = now
        procHadActivity = true
        connFailures = 0
        lastError = null
    }

    private fun registerFailure(now: Long, force: Boolean) {
        if (!force && now - lastFailureAt < FAILURE_DEDUP_MS) return
        lastFailureAt = now
        val cfg = config ?: return
        connFailures++
        appLog("Bağlantı hatası $connFailures/$FAILOVER_AFTER (${currentPool(cfg).url}).")
        if (connFailures < FAILOVER_AFTER) {
            if (state != State.PAUSED) state = State.RETRYING
            return
        }
        when {
            poolIndex == 0 && cfg.backup != null -> {
                appLog("Ana havuza $FAILOVER_AFTER denemede bağlanılamadı; yedek havuza geçiliyor: ${cfg.backup.url}")
                poolIndex = 1
                onBackupSince = now
                connFailures = 0
                stopProcess()
                restartAt = 0
                state = State.RETRYING
            }
            poolIndex == 1 -> {
                appLog("Yedek havuza da bağlanılamadı; ana havuza dönülüyor.")
                poolIndex = 0
                connFailures = 0
                stopProcess()
                restartAt = now + RESTART_DELAY_MS
                state = State.RETRYING
            }
            else -> {
                // Yedek havuz yok: ccminer 10 sn aralıkla denemeyi sürdürür.
                state = State.ERROR
            }
        }
    }

    // ------------------------------------------------------------------ çıktı

    private fun buildSnapshot(dev: DeviceStatus): JSONObject {
        val now = System.currentTimeMillis()
        val cfg = config
        val o = JSONObject()
        o.put("running", enabled)
        o.put("state", state.js)
        o.put("pauseReason", pauseReason ?: JSONObject.NULL)
        o.put("lastError", lastError ?: JSONObject.NULL)
        o.put("hashrate", currentHashrate())
        o.put("avg15", avg15(now))
        o.put("accepted", accBase + accProc)
        o.put("rejected", rejBase + rejProc)
        o.put("temperature", if (dev.batteryTempC.isNaN()) JSONObject.NULL else dev.batteryTempC)
        o.put("batteryLevel", dev.batteryLevel)
        o.put("charging", dev.charging)
        o.put("thermalStatus", dev.thermalStatus)
        o.put("thermalName", dev.thermalName)
        o.put("uptime", if (enabled && sessionStart > 0) (now - sessionStart) / 1000 else 0)
        o.put("miningTime", miningMs / 1000)
        o.put("processUptime", if (process != null) (now - procStartedAt) / 1000 else 0)
        o.put("pool", cfg?.let { if (enabled) currentPool(it).url else it.primary.url } ?: JSONObject.NULL)
        o.put("poolRole", if (poolIndex == 1) "backup" else "primary")
        o.put("connFailures", connFailures)
        o.put("difficulty", difficulty ?: JSONObject.NULL)
        o.put("blockHeight", blockHeight ?: JSONObject.NULL)
        o.put("jobs", jobs)
        o.put("threads", cfg?.threads ?: 0)
        o.put("hashrateSource", when {
            hashApi != null && hashApi!! > 0 -> "ccminer-api"
            hashShare != null -> "share-log"
            threadHash.isNotEmpty() -> "thread-log"
            else -> "none"
        })
        o.put("ts", now)
        return o
    }

    private fun avg15(now: Long): Double {
        val from = now / 1000 - AVG_WINDOW_S
        var sum = 0.0
        var n = 0
        for ((t, h) in history) if (t >= from) { sum += h; n++ }
        return if (n == 0) 0.0 else sum / n
    }

    /** 10 saniyelik kovalar halinde [unixSn, ortalamaH/s] listesi (en fazla 360 nokta). */
    private fun historyJson(): JSONArray {
        val out = JSONArray()
        var bucket = -1L
        var sum = 0.0
        var n = 0
        for ((t, h) in history) {
            val b = t / 10
            if (b != bucket && n > 0) {
                out.put(JSONArray().put(bucket * 10).put(sum / n)); sum = 0.0; n = 0
            }
            bucket = b; sum += h; n++
        }
        if (n > 0) out.put(JSONArray().put(bucket * 10).put(sum / n))
        return out
    }

    private fun emit(s: JSONObject) {
        snapshot = s
        for (l in listeners) {
            try { l.onStats(s) } catch (_: Exception) { }
        }
    }

    private fun addLog(line: String) = synchronized(logs) {
        logs.addLast(line)
        while (logs.size > LOG_CAP) logs.removeFirst()
    }

    private fun appLog(msg: String) = addLog("[${timeFmt.format(Date())}] [uygulama] $msg")

    private fun fmt1(d: Double) = String.format(Locale.US, "%.1f", d)
}

package io.verusmadenci.app.miner

/**
 * ccminer (Verus ARM fork) çıktısını satır satır olaylara çevirir.
 *
 * Örnek ccminer satırları:
 *   [2026-12-10 10:00:00] Starting on stratum+tcp://na.luckpool.net:3956
 *   [2026-12-10 10:00:01] Stratum difficulty set to 1
 *   [2026-12-10 10:00:01] na.luckpool.net:3956 verus block 3712345, diff 1.000
 *   [2026-12-10 10:00:20] accepted: 1/1 (diff 0.051), 6.32 MH/s yes!
 *   [2026-12-10 10:00:40] accepted: 1/2 (diff 0.010), 6.30 MH/s booooo
 *   [2026-12-10 10:01:00] ...stratum_recv_line failed / connection failed, retry after 10 seconds
 */
sealed class MinerEvent {
    /** acc / total: bu süreçteki kümülatif sayılar (ccminer kendi sayar). */
    data class Share(val accepted: Long, val total: Long, val hashrate: Double?, val ok: Boolean) : MinerEvent()
    data class Difficulty(val diff: Double) : MinerEvent()
    data class NewJob(val height: Long?) : MinerEvent()
    data class Connecting(val url: String) : MinerEvent()
    data class ConnectionError(val message: String) : MinerEvent()
    data class ThreadHashrate(val thread: Int, val hashrate: Double) : MinerEvent()
    data class OptionError(val message: String) : MinerEvent()
}

object LogParser {
    private val ANSI = Regex("\u001B\\[[;\\d]*[A-Za-z]")
    private val ACCEPTED = Regex("accepted:\\s*(\\d+)\\s*/\\s*(\\d+)", RegexOption.IGNORE_CASE)
    private val HASHRATE = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*([kKMGT]?)(?:H|h)/s")
    private val DIFF = Regex("Stratum difficulty set to\\s*([0-9.eE+-]+)", RegexOption.IGNORE_CASE)
    private val BLOCK = Regex("\\bblock\\s+(\\d+)", RegexOption.IGNORE_CASE)
    private val NEWJOB = Regex("new job|\\bverus block\\b", RegexOption.IGNORE_CASE)
    private val STARTING = Regex("Starting on\\s+(\\S+)", RegexOption.IGNORE_CASE)
    private val THREAD = Regex("(?:CPU|GPU)\\s*(?:T|#)?\\s*(\\d+)\\s*:.*?([0-9]+(?:\\.[0-9]+)?)\\s*([kKMGT]?)H/s")
    private val CONN_ERR = Regex(
        "stratum_recv_line failed|stratum_send_line failed|stratum_connect|stratum.*(?:timeout|timed out|interrupted|error)|" +
            "connection (?:failed|refused|reset|timed out|interrupted)|couldn'?t connect|could not resolve|" +
            "failed to connect|authentication failed|subscribe failed|retry after|network fail|json_rpc_call failed|curl_easy_perform",
        RegexOption.IGNORE_CASE,
    )
    private val OPTION_ERR = Regex("unrecognized option|invalid option|unknown option", RegexOption.IGNORE_CASE)

    fun clean(line: String): String = ANSI.replace(line, "").trimEnd()

    fun toHs(value: Double, unit: String): Double = value * when (unit.uppercase()) {
        "K" -> 1e3
        "M" -> 1e6
        "G" -> 1e9
        "T" -> 1e12
        else -> 1.0
    }

    fun parse(clean: String): MinerEvent? {
        ACCEPTED.find(clean)?.let { m ->
            val acc = m.groupValues[1].toLong()
            val total = m.groupValues[2].toLong()
            val hr = HASHRATE.find(clean, m.range.last)?.let { toHs(it.groupValues[1].toDouble(), it.groupValues[2]) }
            val ok = !clean.contains("booooo", true) && !clean.contains("rejected", true)
            return MinerEvent.Share(acc, total, hr, ok)
        }
        OPTION_ERR.find(clean)?.let { return MinerEvent.OptionError(clean) }
        DIFF.find(clean)?.let { m -> m.groupValues[1].toDoubleOrNull()?.let { return MinerEvent.Difficulty(it) } }
        if (NEWJOB.containsMatchIn(clean)) {
            return MinerEvent.NewJob(BLOCK.find(clean)?.groupValues?.get(1)?.toLongOrNull())
        }
        STARTING.find(clean)?.let { return MinerEvent.Connecting(it.groupValues[1]) }
        if (CONN_ERR.containsMatchIn(clean)) return MinerEvent.ConnectionError(clean)
        THREAD.find(clean)?.let { m ->
            return MinerEvent.ThreadHashrate(m.groupValues[1].toInt(), toHs(m.groupValues[2].toDouble(), m.groupValues[3]))
        }
        return null
    }
}

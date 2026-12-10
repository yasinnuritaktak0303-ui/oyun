package io.verusmadenci.app.miner

import java.net.InetSocketAddress
import java.net.Socket

/**
 * ccminer'ın yerel telemetri API'si (-b 127.0.0.1:PORT). "summary" komutu şu biçimde yanıt verir:
 *   NAME=ccminer;VER=3.8.3;API=1.9;ALGO=verus;GPUS=4;KHS=6320.11;SOLV=0;ACC=12;REJ=0;ACCMN=0.8;DIFF=0.05;...;UPTIME=900;TS=...|
 * API yalnızca 127.0.0.1'e bağlanır; dışarıya açılmaz.
 */
class CcminerApi(private val port: Int) {
    data class Summary(val khs: Double, val accepted: Long?, val rejected: Long?, val uptime: Long?)

    fun summary(timeoutMs: Int = 400): Summary? = try {
        Socket().use { s ->
            s.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
            s.soTimeout = timeoutMs
            s.getOutputStream().apply { write("summary".toByteArray()); flush() }
            val text = s.getInputStream().readBytes().toString(Charsets.UTF_8)
            parse(text)
        }
    } catch (_: Exception) {
        null
    }

    private fun parse(text: String): Summary? {
        val first = text.substringBefore('|')
        val kv = first.split(';').mapNotNull {
            val i = it.indexOf('=')
            if (i <= 0) null else it.substring(0, i).trim().uppercase() to it.substring(i + 1).trim()
        }.toMap()
        val khs = kv["KHS"]?.toDoubleOrNull() ?: return null
        return Summary(khs, kv["ACC"]?.toLongOrNull(), kv["REJ"]?.toLongOrNull(), kv["UPTIME"]?.toLongOrNull())
    }
}

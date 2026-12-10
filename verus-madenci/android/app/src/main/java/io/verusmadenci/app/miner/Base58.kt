package io.verusmadenci.app.miner

import java.math.BigInteger
import java.security.MessageDigest

/** Verus R-adresleri için base58check doğrulaması (sürüm baytı 60 = 0x3C). */
object Base58 {
    private const val ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    private const val VERUS_PUBKEY_VERSION = 60

    fun decode(s: String): ByteArray? {
        var n = BigInteger.ZERO
        val base = BigInteger.valueOf(58)
        for (c in s) {
            val d = ALPHABET.indexOf(c)
            if (d < 0) return null
            n = n.multiply(base).add(BigInteger.valueOf(d.toLong()))
        }
        var bytes = n.toByteArray()
        if (bytes.size > 1 && bytes[0] == 0.toByte()) bytes = bytes.copyOfRange(1, bytes.size)
        val leading = s.takeWhile { it == '1' }.length
        return ByteArray(leading) + bytes
    }

    fun isValidVerusAddress(addr: String): Boolean {
        val raw = decode(addr) ?: return false
        if (raw.size != 25) return false
        if ((raw[0].toInt() and 0xff) != VERUS_PUBKEY_VERSION) return false
        val sha = MessageDigest.getInstance("SHA-256")
        val h = sha.digest(sha.digest(raw.copyOfRange(0, 21)))
        for (i in 0 until 4) if (h[i] != raw[21 + i]) return false
        return true
    }
}

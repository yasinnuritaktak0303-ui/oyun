package com.apkatolyesi.core.util

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Base64

object Digests {
    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    fun sha256(input: InputStream): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
        return digest.digest()
    }

    fun sha256(file: File): ByteArray = file.inputStream().use { sha256(it) }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    /** Play Console'daki gibi iki nokta ile ayrılmış büyük harfli parmak izi. */
    fun fingerprint(bytes: ByteArray): String = bytes.joinToString(":") { "%02X".format(it.toInt() and 0xFF) }

    fun base64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
}

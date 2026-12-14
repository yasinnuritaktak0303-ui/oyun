package com.apkatolyesi.core.sign

import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.pkcs.EncryptedPrivateKeyInfo
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec

/**
 * Java KeyStore (JKS) okuyucu. Android'de JKS türü bulunmadığı için biçim burada çözülür.
 * Biçim: 0xFEEDFEED, sürüm, kayıt sayısı, kayıtlar ve sonda SHA-1 bütünlük özeti.
 * Özel anahtarlar Sun'ın "KeyProtector" (SHA-1 tabanlı XOR) yöntemiyle korunur.
 */
object JksReader {
    private const val MAGIC = 0xFEEDFEED.toInt()
    private const val TAG_PRIVATE_KEY = 1
    private const val TAG_TRUSTED_CERT = 2
    private const val KEY_PROTECTOR_OID = "1.3.6.1.4.1.42.2.17.1.1"

    class Entry(val alias: String, val privateKey: PrivateKey, val chain: List<X509Certificate>)

    class BadPassword(message: String) : Exception(message)

    fun isJks(bytes: ByteArray): Boolean =
        bytes.size >= 4 && ((bytes[0].toInt() and 0xFF shl 24) or (bytes[1].toInt() and 0xFF shl 16) or
            (bytes[2].toInt() and 0xFF shl 8) or (bytes[3].toInt() and 0xFF)) == MAGIC

    fun read(bytes: ByteArray, storePassword: CharArray, keyPassword: CharArray): List<Entry> {
        verifyIntegrity(bytes, storePassword)
        val input = DataInputStream(ByteArrayInputStream(bytes))
        if (input.readInt() != MAGIC) throw IllegalArgumentException("JKS değil")
        val version = input.readInt()
        require(version == 1 || version == 2) { "Desteklenmeyen JKS sürümü: $version" }
        val count = input.readInt()
        val certificateFactory = CertificateFactory.getInstance("X.509")
        val result = ArrayList<Entry>()
        repeat(count) {
            when (val tag = input.readInt()) {
                TAG_PRIVATE_KEY -> {
                    val alias = input.readUTF()
                    input.readLong() // oluşturulma zamanı
                    val protectedKey = ByteArray(input.readInt()).also { input.readFully(it) }
                    val chainLength = input.readInt()
                    val chain = ArrayList<X509Certificate>(chainLength)
                    repeat(chainLength) {
                        if (version == 2) input.readUTF() // sertifika türü
                        val encoded = ByteArray(input.readInt()).also { input.readFully(it) }
                        chain += certificateFactory.generateCertificate(ByteArrayInputStream(encoded)) as X509Certificate
                    }
                    val keyBytes = recoverKey(protectedKey, keyPassword)
                    val algorithm = chain.firstOrNull()?.publicKey?.algorithm ?: "RSA"
                    val privateKey = KeyFactory.getInstance(algorithm).generatePrivate(PKCS8EncodedKeySpec(keyBytes))
                    result += Entry(alias, privateKey, chain)
                }
                TAG_TRUSTED_CERT -> {
                    input.readUTF()
                    input.readLong()
                    if (version == 2) input.readUTF()
                    val encoded = ByteArray(input.readInt())
                    input.readFully(encoded)
                }
                else -> throw IllegalArgumentException("Bilinmeyen JKS kaydı: $tag")
            }
        }
        if (result.isEmpty()) throw IllegalArgumentException("JKS içinde özel anahtar yok")
        return result
    }

    private fun passwordBytes(password: CharArray): ByteArray {
        val out = ByteArray(password.size * 2)
        for (i in password.indices) {
            out[i * 2] = (password[i].code shr 8).toByte()
            out[i * 2 + 1] = password[i].code.toByte()
        }
        return out
    }

    private fun verifyIntegrity(bytes: ByteArray, password: CharArray) {
        if (bytes.size < 24) throw IllegalArgumentException("JKS dosyası çok kısa")
        val md = MessageDigest.getInstance("SHA-1")
        md.update(passwordBytes(password))
        md.update("Mighty Aphrodite".toByteArray(Charsets.UTF_8))
        md.update(bytes, 0, bytes.size - 20)
        val expected = bytes.copyOfRange(bytes.size - 20, bytes.size)
        if (!MessageDigest.isEqual(md.digest(), expected)) throw BadPassword("Anahtar deposu şifresi yanlış")
    }

    private fun recoverKey(protectedKey: ByteArray, password: CharArray): ByteArray {
        val info = EncryptedPrivateKeyInfo.getInstance(ASN1Primitive.fromByteArray(protectedKey))
        val oid = info.encryptionAlgorithm.algorithm.id
        if (oid != KEY_PROTECTOR_OID) throw IllegalArgumentException("Desteklenmeyen JKS anahtar koruması: $oid")
        val data = info.encryptedData
        val salt = data.copyOfRange(0, 20)
        val encrypted = data.copyOfRange(20, data.size - 20)
        val check = data.copyOfRange(data.size - 20, data.size)
        val pwd = passwordBytes(password)
        val md = MessageDigest.getInstance("SHA-1")
        val xorKey = ByteArray(encrypted.size)
        var digest = salt
        var offset = 0
        while (offset < encrypted.size) {
            md.update(pwd)
            md.update(digest)
            digest = md.digest()
            val n = minOf(digest.size, encrypted.size - offset)
            System.arraycopy(digest, 0, xorKey, offset, n)
            offset += n
        }
        val plain = ByteArray(encrypted.size) { (encrypted[it].toInt() xor xorKey[it].toInt()).toByte() }
        md.update(pwd)
        md.update(plain)
        if (!MessageDigest.isEqual(md.digest(), check)) throw BadPassword("Anahtar şifresi yanlış")
        return plain
    }
}

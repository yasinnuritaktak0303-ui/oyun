package com.apkatolyesi.core.sign

import com.apkatolyesi.core.util.Digests
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Calendar
import java.util.Date
import java.util.TimeZone

/** Bir imza anahtarı: özel anahtar ve sertifika zinciri. */
class SigningKey(
    val alias: String,
    val privateKey: PrivateKey,
    val certificateChain: List<X509Certificate>,
) {
    init {
        require(certificateChain.isNotEmpty()) { "Sertifika zinciri boş" }
    }

    val certificate: X509Certificate get() = certificateChain.first()

    val sha256Fingerprint: String get() = Digests.fingerprint(Digests.sha256(certificate.encoded))

    val sha1Fingerprint: String
        get() = Digests.fingerprint(java.security.MessageDigest.getInstance("SHA-1").digest(certificate.encoded))

    val subject: String get() = certificate.subjectX500Principal.name

    val validUntil: Date get() = certificate.notAfter

    /** Sertifikayı PEM biçiminde döndürür (Play Console'a yükleme anahtarı olarak verilebilir). */
    fun certificatePem(): String = buildString {
        append("-----BEGIN CERTIFICATE-----\n")
        append(Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(certificate.encoded))
        append("\n-----END CERTIFICATE-----\n")
    }

    /** Anahtarı şifreli PKCS12 olarak yazar. */
    fun writePkcs12(out: OutputStream, password: CharArray) {
        CryptoProviders.installBouncyCastle()
        val store = KeyStore.getInstance("PKCS12", CryptoProviders.BC)
        store.load(null, null)
        store.setKeyEntry(alias, privateKey, password, certificateChain.toTypedArray())
        store.store(out, password)
    }

    fun toPkcs12(password: CharArray): ByteArray = ByteArrayOutputStream().also { writePkcs12(it, password) }.toByteArray()
}

object SigningKeys {
    const val VALIDITY_YEARS = 30

    /** RSA 2048, 30 yıl geçerli, kendinden imzalı bir anahtar üretir. */
    fun generate(alias: String, commonName: String, organization: String = "APK Atolyesi"): SigningKey {
        CryptoProviders.installBouncyCastle()
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(2048, SecureRandom())
        val keyPair = generator.generateKeyPair()
        val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        calendar.add(Calendar.DAY_OF_YEAR, -1)
        val notBefore = calendar.time
        calendar.add(Calendar.DAY_OF_YEAR, 1)
        calendar.add(Calendar.YEAR, VALIDITY_YEARS)
        val notAfter = calendar.time
        val name = X500Name("CN=${escape(commonName)}, O=${escape(organization)}, C=TR")
        val serial = BigInteger(64, SecureRandom()).abs().add(BigInteger.ONE)
        val extensionUtils = JcaX509ExtensionUtils()
        val builder = JcaX509v3CertificateBuilder(name, serial, notBefore, notAfter, name, keyPair.public)
            .addExtension(Extension.basicConstraints, false, BasicConstraints(false))
            .addExtension(Extension.subjectKeyIdentifier, false, extensionUtils.createSubjectKeyIdentifier(keyPair.public))
        val signer = JcaContentSignerBuilder("SHA256withRSA").setProvider(CryptoProviders.BC).build(keyPair.private)
        val certificate = JcaX509CertificateConverter().setProvider(CryptoProviders.BC).getCertificate(builder.build(signer))
        certificate.verify(keyPair.public)
        return SigningKey(alias, keyPair.private, listOf(certificate))
    }

    private fun escape(value: String): String =
        value.replace("\\", "\\\\").replace(",", "\\,").replace("+", "\\+").replace("=", "\\=")
            .replace("<", "\\<").replace(">", "\\>").replace(";", "\\;").replace("\"", "\\\"")

    class KeyStoreAliasRequired(val aliases: List<String>) : Exception("Anahtar deposunda birden çok anahtar var")

    class WrongPassword(cause: Throwable?) : Exception("Şifre yanlış", cause)

    class UnsupportedKeyStore(cause: Throwable?) : Exception("Anahtar deposu biçimi tanınmadı", cause)

    /**
     * PKCS12 (.p12/.pfx), JKS (.jks) ya da BKS anahtar deposunu okur.
     * @param keyPassword null ise depo şifresi kullanılır.
     * @param alias null ise depodaki tek anahtar seçilir; birden çoksa [KeyStoreAliasRequired] atılır.
     */
    fun load(bytes: ByteArray, storePassword: CharArray, keyPassword: CharArray? = null, alias: String? = null): SigningKey {
        CryptoProviders.installBouncyCastle()
        if (JksReader.isJks(bytes)) {
            val entries = try {
                JksReader.read(bytes, storePassword, keyPassword ?: storePassword)
            } catch (e: JksReader.BadPassword) {
                throw WrongPassword(e)
            }
            return pick(entries.map { it.alias }, alias) { chosen ->
                val entry = entries.first { it.alias == chosen }
                SigningKey(entry.alias, entry.privateKey, entry.chain)
            }
        }
        var lastError: Throwable? = null
        for (type in listOf("PKCS12", "BKS")) {
            val store = try {
                KeyStore.getInstance(type, CryptoProviders.BC).apply { load(ByteArrayInputStream(bytes), storePassword) }
            } catch (e: java.io.IOException) {
                lastError = e
                val message = (e.message ?: "") + (e.cause?.message ?: "")
                if (message.contains("password", ignoreCase = true) || message.contains("mac", ignoreCase = true)) {
                    if (type == "PKCS12" && looksLikePkcs12(bytes)) throw WrongPassword(e)
                }
                continue
            } catch (e: Exception) {
                lastError = e
                continue
            }
            val aliases = store.aliases().toList().filter { store.isKeyEntry(it) }
            if (aliases.isEmpty()) throw UnsupportedKeyStore(IllegalStateException("Depoda özel anahtar yok"))
            return pick(aliases, alias) { chosen ->
                val key = try {
                    store.getKey(chosen, keyPassword ?: storePassword) as? PrivateKey
                } catch (e: java.security.UnrecoverableKeyException) {
                    throw WrongPassword(e)
                } ?: throw UnsupportedKeyStore(IllegalStateException("Özel anahtar okunamadı"))
                val chain = store.getCertificateChain(chosen)?.map { it as X509Certificate }
                    ?: listOf(store.getCertificate(chosen) as X509Certificate)
                SigningKey(chosen, key, chain)
            }
        }
        throw UnsupportedKeyStore(lastError)
    }

    fun load(input: InputStream, storePassword: CharArray, keyPassword: CharArray? = null, alias: String? = null): SigningKey =
        load(input.readBytes(), storePassword, keyPassword, alias)

    private fun looksLikePkcs12(bytes: ByteArray): Boolean = bytes.size > 4 && bytes[0] == 0x30.toByte()

    private fun pick(aliases: List<String>, requested: String?, open: (String) -> SigningKey): SigningKey {
        val chosen = when {
            requested != null -> aliases.firstOrNull { it.equals(requested, ignoreCase = true) }
                ?: throw KeyStoreAliasRequired(aliases)
            aliases.size == 1 -> aliases.first()
            else -> throw KeyStoreAliasRequired(aliases)
        }
        return open(chosen)
    }
}

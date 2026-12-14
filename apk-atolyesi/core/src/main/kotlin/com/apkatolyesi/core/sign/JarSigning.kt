package com.apkatolyesi.core.sign

import com.apkatolyesi.core.util.Digests
import com.apkatolyesi.core.zip.ZipReader
import org.bouncycastle.cert.jcajce.JcaCertStore
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import java.io.ByteArrayOutputStream
import java.security.cert.X509Certificate

/**
 * jarsigner ile aynı yapıda JAR imzası (v1) üretir: META-INF/MANIFEST.MF, <AD>.SF ve <AD>.RSA.
 * Özetler SHA-256'dır, imza bloğu ek öznitelik içermeyen (jarsigner gibi) ayrık PKCS#7/CMS'dir.
 */
object JarSigning {
    const val MANIFEST_NAME = "META-INF/MANIFEST.MF"
    private const val CREATED_BY = "1.0 (APK Atolyesi)"
    private val CRLF = "\r\n".toByteArray()

    class SignatureFiles(val manifest: ByteArray, val signatureFile: ByteArray, val signatureBlock: ByteArray, val baseName: String) {
        val sfName: String get() = "META-INF/$baseName.SF"
        val blockName: String get() = "META-INF/$baseName.RSA"
    }

    /** Yalnızca META-INF/ altındaki (alt klasörde olmayan) imza dosyalarını tanır. */
    fun isSignatureFile(name: String): Boolean {
        val upper = name.uppercase()
        if (!upper.startsWith("META-INF/")) return false
        val rest = upper.substring("META-INF/".length)
        if (rest.contains('/')) return false
        return rest == "MANIFEST.MF" || rest.endsWith(".SF") || rest.endsWith(".RSA") ||
            rest.endsWith(".EC") || rest.endsWith(".DSA")
    }

    /**
     * @param entryDigests kayıt adı -> açılmış verinin SHA-256 özeti, arşivdeki sırasıyla.
     */
    fun createSignature(entryDigests: List<Pair<String, ByteArray>>, key: SigningKey, alias: String = "UPLOAD"): SignatureFiles {
        CryptoProviders.installBouncyCastle()
        val baseName = alias.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }
            .take(8).ifEmpty { "UPLOAD" }

        // MANIFEST.MF
        val mainSection = section(listOf("Manifest-Version" to "1.0", "Created-By" to CREATED_BY))
        val manifest = ByteArrayOutputStream()
        manifest.write(mainSection)
        val entrySections = ArrayList<Pair<String, ByteArray>>(entryDigests.size)
        for ((name, digest) in entryDigests) {
            val bytes = section(listOf("Name" to name, "SHA-256-Digest" to Digests.base64(digest)))
            entrySections += name to bytes
            manifest.write(bytes)
        }
        val manifestBytes = manifest.toByteArray()

        // .SF
        val sf = ByteArrayOutputStream()
        sf.write(
            section(
                listOf(
                    "Signature-Version" to "1.0",
                    "SHA-256-Digest-Manifest-Main-Attributes" to Digests.base64(Digests.sha256(mainSection)),
                    "SHA-256-Digest-Manifest" to Digests.base64(Digests.sha256(manifestBytes)),
                    "Created-By" to CREATED_BY,
                ),
            ),
        )
        for ((name, bytes) in entrySections) {
            sf.write(section(listOf("Name" to name, "SHA-256-Digest" to Digests.base64(Digests.sha256(bytes)))))
        }
        val sfBytes = sf.toByteArray()

        // .RSA (ayrık PKCS#7 imza)
        val generator = CMSSignedDataGenerator()
        val contentSigner = JcaContentSignerBuilder("SHA256withRSA").setProvider(CryptoProviders.BC).build(key.privateKey)
        val digestProvider = JcaDigestCalculatorProviderBuilder().setProvider(CryptoProviders.BC).build()
        generator.addSignerInfoGenerator(
            JcaSignerInfoGeneratorBuilder(digestProvider).setDirectSignature(true).build(contentSigner, key.certificate),
        )
        generator.addCertificates(JcaCertStore(key.certificateChain))
        val signed = generator.generate(CMSProcessableByteArray(sfBytes), false)
        val block = signed.toASN1Structure().getEncoded("DER")
        return SignatureFiles(manifestBytes, sfBytes, block, baseName)
    }

    /** Manifest bölümü: her öznitelik satırı 72 baytta bölünür, devam satırları boşlukla başlar. */
    private fun section(attributes: List<Pair<String, String>>): ByteArray {
        val out = ByteArrayOutputStream()
        for ((name, value) in attributes) writeAttribute(out, name, value)
        out.write(CRLF)
        return out.toByteArray()
    }

    private fun writeAttribute(out: ByteArrayOutputStream, name: String, value: String) {
        val line = "$name: $value".toByteArray(Charsets.UTF_8)
        var offset = 0
        var first = true
        while (offset < line.size) {
            val limit = if (first) 72 else 71
            var n = minOf(limit, line.size - offset)
            // UTF-8 karakterlerini satır sonunda bölme.
            while (n > 1 && offset + n < line.size && (line[offset + n].toInt() and 0xC0) == 0x80) n--
            if (!first) out.write(' '.code)
            out.write(line, offset, n)
            out.write(CRLF)
            offset += n
            first = false
        }
        if (line.isEmpty()) out.write(CRLF)
    }

    // ---------------------------------------------------------------- doğrulama

    class VerificationResult(val certificate: X509Certificate, val checkedEntries: Int)

    class SignatureInvalid(message: String) : Exception(message)

    /** Arşivin JAR imzasını baştan sona doğrular; sorun varsa [SignatureInvalid] atar. */
    fun verify(reader: ZipReader): VerificationResult {
        CryptoProviders.installBouncyCastle()
        val manifestEntry = reader[MANIFEST_NAME] ?: throw SignatureInvalid("META-INF/MANIFEST.MF bulunamadı")
        val sfEntries = reader.entries.filter { isSignatureFile(it.name) && it.name.uppercase().endsWith(".SF") }
        if (sfEntries.size != 1) throw SignatureInvalid("Tam olarak bir .SF dosyası bekleniyordu, ${sfEntries.size} bulundu")
        val sfEntry = sfEntries.single()
        val base = sfEntry.name.substring(0, sfEntry.name.length - 3)
        val blockEntry = reader.entries.firstOrNull {
            it.name.equals("$base.RSA", ignoreCase = true) || it.name.equals("$base.EC", ignoreCase = true) ||
                it.name.equals("$base.DSA", ignoreCase = true)
        } ?: throw SignatureInvalid("İmza bloğu (.RSA) bulunamadı")

        val manifestBytes = reader.readBytes(manifestEntry)
        val sfBytes = reader.readBytes(sfEntry)
        val blockBytes = reader.readBytes(blockEntry)

        // CMS imzası
        val signedData = CMSSignedData(CMSProcessableByteArray(sfBytes), blockBytes)
        val signers = signedData.signerInfos.signers
        if (signers.isEmpty()) throw SignatureInvalid("İmza bloğunda imzacı yok")
        val signer = signers.first()
        val holder = signedData.certificates.getMatches(null)
            .firstOrNull { signer.sid.match(it) }
            ?: throw SignatureInvalid("İmza sertifikası bulunamadı")
        val certificate = JcaX509CertificateConverter().setProvider(CryptoProviders.BC).getCertificate(holder)
        val ok = signer.verify(JcaSimpleSignerInfoVerifierBuilder().setProvider(CryptoProviders.BC).build(certificate))
        if (!ok) throw SignatureInvalid(".SF dosyasının imzası geçersiz")

        // .SF -> MANIFEST.MF özeti
        val sfMain = parseSections(sfBytes).firstOrNull() ?: throw SignatureInvalid(".SF boş")
        val manifestDigest = sfMain["SHA-256-Digest-Manifest"] ?: throw SignatureInvalid(".SF içinde SHA-256-Digest-Manifest yok")
        if (manifestDigest != Digests.base64(Digests.sha256(manifestBytes))) throw SignatureInvalid("MANIFEST.MF özeti .SF ile uyuşmuyor")

        // MANIFEST.MF -> kayıtlar
        val sections = parseSections(manifestBytes).drop(1)
        val expected = HashMap<String, String>()
        for (section in sections) {
            val name = section["Name"] ?: continue
            val digest = section["SHA-256-Digest"] ?: throw SignatureInvalid("$name için SHA-256 özeti yok")
            expected[name] = digest
        }
        var checked = 0
        for (entry in reader.entries) {
            if (entry.isDirectory || isSignatureFile(entry.name)) continue
            val digest = expected.remove(entry.name) ?: throw SignatureInvalid("İmzalanmamış dosya: ${entry.name}")
            val actual = reader.open(entry).use { Digests.sha256(it) }
            if (Digests.base64(actual) != digest) throw SignatureInvalid("Dosya imzadan sonra değişmiş: ${entry.name}")
            checked++
        }
        if (expected.isNotEmpty()) throw SignatureInvalid("Manifestte olup arşivde olmayan dosya: ${expected.keys.first()}")
        return VerificationResult(certificate, checked)
    }

    /** Manifest biçimindeki veriyi bölümlere ayırır (devam satırları bayt düzeyinde birleştirilir). */
    internal fun parseSections(bytes: ByteArray): List<Map<String, String>> {
        val lines = ArrayList<ByteArray>()
        var start = 0
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i]
            if (b == '\r'.code.toByte() || b == '\n'.code.toByte()) {
                lines += bytes.copyOfRange(start, i)
                if (b == '\r'.code.toByte() && i + 1 < bytes.size && bytes[i + 1] == '\n'.code.toByte()) i++
                start = i + 1
            }
            i++
        }
        if (start < bytes.size) lines += bytes.copyOfRange(start, bytes.size)

        val sections = ArrayList<Map<String, String>>()
        var current = LinkedHashMap<String, String>()
        var pending: ByteArrayOutputStream? = null
        fun flushPending() {
            val p = pending ?: return
            val text = String(p.toByteArray(), Charsets.UTF_8)
            val colon = text.indexOf(": ")
            if (colon > 0) current[text.substring(0, colon)] = text.substring(colon + 2)
            pending = null
        }
        for (line in lines) {
            when {
                line.isEmpty() -> {
                    flushPending()
                    if (current.isNotEmpty()) sections += current
                    current = LinkedHashMap()
                }
                line[0] == ' '.code.toByte() && pending != null -> pending!!.write(line, 1, line.size - 1)
                else -> {
                    flushPending()
                    pending = ByteArrayOutputStream().also { it.write(line) }
                }
            }
        }
        flushPending()
        if (current.isNotEmpty()) sections += current
        return sections
    }
}

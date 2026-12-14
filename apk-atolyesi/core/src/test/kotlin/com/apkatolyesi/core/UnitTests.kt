package com.apkatolyesi.core

import com.apkatolyesi.core.model.PackageNameError
import com.apkatolyesi.core.model.PackageNames
import com.apkatolyesi.core.model.VersionRules
import com.apkatolyesi.core.offline.Downloader
import com.apkatolyesi.core.offline.ExternalResource
import com.apkatolyesi.core.offline.OfflineBundler
import com.apkatolyesi.core.sign.JarSigning
import com.apkatolyesi.core.sign.SigningKeys
import com.apkatolyesi.core.store.PrivacyPolicy
import com.apkatolyesi.core.zip.ZipReader
import com.apkatolyesi.core.zip.ZipWriter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.KeyStore

class PackageNamesTest {
    @Test
    fun validation() {
        assertNull(PackageNames.validate("com.ahmet.varda"))
        assertNull(PackageNames.validate("io.github.oyun_1"))
        assertEquals(PackageNameError.EXAMPLE_PREFIX, PackageNames.validate("com.example.oyun"))
        assertEquals(PackageNameError.EXAMPLE_PREFIX, PackageNames.validate("com.example"))
        assertEquals(PackageNameError.NEEDS_TWO_SEGMENTS, PackageNames.validate("oyun"))
        assertEquals(PackageNameError.SEGMENT_STARTS_WITH_DIGIT, PackageNames.validate("com.1oyun"))
        assertEquals(PackageNameError.EMPTY_SEGMENT, PackageNames.validate("com..oyun"))
        assertEquals(PackageNameError.INVALID_CHARACTER, PackageNames.validate("com.oyun-1"))
        assertEquals(PackageNameError.INVALID_CHARACTER, PackageNames.validate("com.şeker"))
        assertEquals(PackageNameError.RESERVED_WORD, PackageNames.validate("com.class.oyun"))
        assertEquals(PackageNameError.EMPTY, PackageNames.validate(""))
    }

    @Test
    fun suggestion() {
        assertEquals("com.benim.sekeravi", PackageNames.suggest("Şeker Avı"))
        assertEquals("com.ahmet.cilginkus", PackageNames.suggest("Çılgın Kuş!", "Ahmet"))
        assertTrue(PackageNames.isValid(PackageNames.suggest("123")))
        assertTrue(PackageNames.isValid(PackageNames.suggest("class")))
    }

    @Test
    fun versionLimits() {
        assertEquals(2, VersionRules.next(1))
        assertNull(VersionRules.next(VersionRules.MAX_VERSION_CODE))
    }
}

class ZipTest {
    @Test
    fun storedEntriesAreAlignedAndReadable() {
        val file = File(TestSupport.outputDir, "hizalama.zip")
        ZipWriter(file).use { writer ->
            writer.addBytes("a.txt", ZipReader.METHOD_DEFLATED, "merhaba".repeat(100).toByteArray())
            for (i in 1..20) {
                writer.addBytes("res/x$i.png", ZipReader.METHOD_STORED, ByteArray(i * 7) { it.toByte() })
            }
            writer.addBytes("lib/arm64-v8a/libx.so", ZipReader.METHOD_STORED, ByteArray(100), alignment = 16384)
        }
        ZipReader(file).use { reader ->
            assertEquals(22, reader.entries.size)
            for (entry in reader.entries.filter { it.method == ZipReader.METHOD_STORED }) {
                val required = if (entry.name.endsWith(".so")) 16384L else 4L
                assertEquals(entry.name, 0L, entry.dataOffset % required)
            }
            assertEquals("merhaba".repeat(100), String(reader.readBytes(reader["a.txt"]!!)))
            assertArrayEquals(ByteArray(35) { it.toByte() }, reader.readBytes(reader["res/x5.png"]!!))
        }
        java.util.zip.ZipFile(file).use { zip ->
            assertEquals("merhaba".repeat(100), zip.getInputStream(zip.getEntry("a.txt")).readBytes().decodeToString())
        }
    }

    @Test
    fun signatureFileDetection() {
        assertTrue(JarSigning.isSignatureFile("META-INF/MANIFEST.MF"))
        assertTrue(JarSigning.isSignatureFile("META-INF/CERT.SF"))
        assertTrue(JarSigning.isSignatureFile("META-INF/CERT.RSA"))
        assertTrue(JarSigning.isSignatureFile("META-INF/KEY.EC"))
        assertTrue(JarSigning.isSignatureFile("META-INF/KEY.DSA"))
        assertTrue(!JarSigning.isSignatureFile("META-INF/services/x.SF"))
        assertTrue(!JarSigning.isSignatureFile("META-INF/kotlin-stdlib.kotlin_module"))
        assertTrue(!JarSigning.isSignatureFile("assets/META-INF/CERT.SF"))
    }

    @Test
    fun longAndUnicodeNamesInManifestSections() {
        val name = "base/assets/www/" + "çok_uzun_klasör_adı/".repeat(6) + "dosya.js"
        val key = TestSupport.key("upload")
        val signature = JarSigning.createSignature(listOf(name to ByteArray(32) { 1 }), key)
        val sections = JarSigning.parseSections(signature.manifest)
        assertEquals(name, sections[1]["Name"])
        for (line in String(signature.manifest, Charsets.UTF_8).split("\r\n")) {
            assertTrue("Satır 72 baytı aşıyor: $line", line.toByteArray(Charsets.UTF_8).size <= 72)
        }
    }
}

class KeysTest {
    @Test
    fun generatedKeyRoundTripsThroughPkcs12() {
        val key = SigningKeys.generate("apk", "Deneme Geliştirici")
        val validYears = (key.certificate.notAfter.time - key.certificate.notBefore.time) / (365.25 * 24 * 3600 * 1000)
        assertTrue("30 yıl geçerli olmalı: $validYears", validYears >= 29.9)
        assertEquals("RSA", key.privateKey.algorithm)
        val bytes = key.toPkcs12("gizli123".toCharArray())
        val loaded = SigningKeys.load(bytes, "gizli123".toCharArray())
        assertArrayEquals(key.certificate.encoded, loaded.certificate.encoded)
        try {
            SigningKeys.load(bytes, "yanlis".toCharArray())
            fail("Yanlış şifre kabul edilmemeli")
        } catch (e: SigningKeys.WrongPassword) {
            // beklenen
        } catch (e: SigningKeys.UnsupportedKeyStore) {
            // bazı sağlayıcılar yanlış şifrede genel hata verir
        }
        assertTrue(key.certificatePem().startsWith("-----BEGIN CERTIFICATE-----"))
    }

    @Test
    fun jksFromKeytoolFormatIsRead() {
        val key = SigningKeys.generate("benimanahtar", "JKS Deneme")
        val jks = KeyStore.getInstance("JKS")
        jks.load(null, null)
        jks.setKeyEntry("benimanahtar", key.privateKey, "anahtarSifre".toCharArray(), key.certificateChain.toTypedArray())
        val out = ByteArrayOutputStream()
        jks.store(out, "depoSifre".toCharArray())
        val loaded = SigningKeys.load(out.toByteArray(), "depoSifre".toCharArray(), "anahtarSifre".toCharArray())
        assertEquals("benimanahtar", loaded.alias)
        assertArrayEquals(key.privateKey.encoded, loaded.privateKey.encoded)
        try {
            SigningKeys.load(out.toByteArray(), "yanlis".toCharArray())
            fail("Yanlış şifre kabul edilmemeli")
        } catch (e: SigningKeys.WrongPassword) {
            // beklenen
        }
    }
}

class OfflineBundlerTest {
    private val html = """
        <html><head>
        <link rel="stylesheet" href="https://cdn.example.org/lib/stil.css" integrity="sha384-abc" crossorigin="anonymous">
        <link rel="preconnect" href="https://fonts.example.org">
        <script src="https://cdn.example.org/three.min.js"></script>
        <script src='//cdn.example.org/yok.js'></script>
        <script src="js/yerel.js"></script>
        </head><body></body></html>
    """.trimIndent()

    @Test
    fun externalResourcesAreFound() {
        val found = OfflineBundler.findExternalResources(html)
        assertEquals(3, found.size)
        assertEquals(ExternalResource.Kind.STYLESHEET, found.first { it.url.endsWith("stil.css") }.kind)
        assertTrue(found.any { it.url == "https://cdn.example.org/yok.js" })
    }

    @Test
    fun downloadsAreLocalizedAndFailuresReported() {
        val downloader = Downloader { url ->
            when (url) {
                "https://cdn.example.org/lib/stil.css" -> "@font-face{src:url('../font/a.woff2')} body{background:url(data:image/png;base64,AA)}".toByteArray()
                "https://cdn.example.org/font/a.woff2" -> byteArrayOf(1, 2, 3)
                "https://cdn.example.org/three.min.js" -> "var THREE={};".toByteArray()
                else -> throw IOException("HTTP 404")
            }
        }
        val result = OfflineBundler.bundle(html, downloader)
        assertTrue(result.html.contains("src=\"libs/three.min.js\""))
        assertTrue(result.html.contains("href=\"libs/stil.css\""))
        assertTrue(!result.html.contains("integrity"))
        assertTrue(result.html.contains("js/yerel.js"))
        assertTrue(result.html.contains("//cdn.example.org/yok.js"))
        assertEquals(listOf("https://cdn.example.org/yok.js"), result.failed.map { it.first })
        assertTrue(String(result.files.getValue("libs/stil.css")).contains("url(\"a.woff2\")"))
        assertArrayEquals(byteArrayOf(1, 2, 3), result.files.getValue("libs/a.woff2"))
    }
}

class PrivacyPolicyTest {
    @Test
    fun htmlContainsAppDetails() {
        val html = PrivacyPolicy.html(PrivacyPolicy.Info("Şeker <Avı>", "Ahmet", "ahmet@ornek.com", "com.ahmet.seker", true))
        assertTrue(html.contains("Şeker &lt;Avı&gt;"))
        assertTrue(html.contains("mailto:ahmet@ornek.com"))
        assertTrue(html.contains("com.ahmet.seker"))
    }
}

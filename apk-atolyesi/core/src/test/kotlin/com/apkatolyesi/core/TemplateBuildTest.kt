package com.apkatolyesi.core

import com.apkatolyesi.core.build.AabBuilder
import com.apkatolyesi.core.build.ApkBuilder
import com.apkatolyesi.core.build.BuildErrorKind
import com.apkatolyesi.core.build.BuildException
import com.apkatolyesi.core.build.BuildListener
import com.apkatolyesi.core.build.BuildStep
import com.apkatolyesi.core.build.PackagingInput
import com.apkatolyesi.core.manifest.BinaryManifestEditor
import com.apkatolyesi.core.manifest.ProtoManifestEditor
import com.apkatolyesi.core.model.AppSpec
import com.apkatolyesi.core.model.BackBehavior
import com.apkatolyesi.core.model.InMemoryWebContent
import com.apkatolyesi.core.model.Orientation
import com.apkatolyesi.core.model.ShellConfig
import com.apkatolyesi.core.sign.ApkSigning
import com.apkatolyesi.core.sign.JarSigning
import com.apkatolyesi.core.zip.ZipReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.awt.Color
import java.io.File
import java.util.jar.JarFile
import java.util.zip.ZipFile
import javax.imageio.ImageIO

class TemplateBuildTest {
    private val shellPackage = "com.apkatolyesi.shell"

    private fun spec(versionCode: Int = 1, packageName: String = "com.ahmet.varda", name: String = "Varda Oyunu") = AppSpec(
        appName = name,
        packageName = packageName,
        versionCode = versionCode,
        versionName = "1.$versionCode",
        config = ShellConfig(
            orientation = Orientation.LANDSCAPE,
            fullscreen = true,
            keepScreenOn = true,
            statusBarColor = "#112233",
            backBehavior = BackBehavior.CONFIRM_EXIT,
        ),
    )

    private val logger = object : BuildListener {
        val steps = ArrayList<BuildStep>()
        override fun onStepStarted(step: BuildStep) {
            steps += step
            println("[adım] $step")
        }
        override fun onLog(message: String) = println("  $message")
    }

    private fun buildApk(spec: AppSpec, name: String, keyAlias: String = "apk"): File {
        val out = File(TestSupport.outputDir, name)
        val input = PackagingInput(spec, TestSupport.sampleGame(), TestSupport.LetterIcon("V", Color(0x3F51B5)), TestSupport.key(keyAlias))
        ApkBuilder(logger).build(TestSupport.shellApk(), File(TestSupport.outputDir, "work-$name"), out, input)
        return out
    }

    private fun buildAab(spec: AppSpec, name: String): File {
        val out = File(TestSupport.outputDir, name)
        val input = PackagingInput(spec, TestSupport.sampleGame(), TestSupport.LetterIcon("V", Color(0xE91E63)), TestSupport.key("upload"))
        AabBuilder(logger).build(TestSupport.shellAab(), File(TestSupport.outputDir, "work-$name"), out, input)
        return out
    }

    @Test
    fun apkIsBuiltSignedAlignedAndVerified() {
        val apk = buildApk(spec(), "varda.apk")

        val verification = ApkSigning.verify(apk)
        assertTrue("apksig: ${verification.errors}", verification.verified)
        assertTrue("v1 imzası yok", verification.v1)
        assertTrue("v2 imzası yok", verification.v2)
        assertTrue("v3 imzası yok", verification.v3)
        assertTrue("Hizalama hatası: ${ApkBuilder.checkAlignment(apk)}", ApkBuilder.checkAlignment(apk).isEmpty())

        ZipReader(apk).use { zip ->
            val manifest = BinaryManifestEditor.read(zip.readBytes(zip["AndroidManifest.xml"]!!))
            assertEquals("com.ahmet.varda", manifest.packageName)
            assertEquals("Varda Oyunu", manifest.label)
            assertEquals(1, manifest.versionCode)
            assertEquals("1.1", manifest.versionName)
            // Sınıf adları dışında eski paket adı hiçbir yerde kalmamalı.
            val leftovers = manifest.stringValues.filter { it.contains(shellPackage) && !it.contains("@name=$shellPackage.") }
            assertTrue("Eski paket adı kaldı: $leftovers", leftovers.isEmpty())
            assertTrue(
                "Activity sınıf adı korunmalı",
                manifest.stringValues.any { it == "activity@name=$shellPackage.MainActivity" },
            )

            val arsc = zip["resources.arsc"]!!
            assertEquals("resources.arsc sıkıştırılmamış olmalı", ZipReader.METHOD_STORED, arsc.method)
            assertEquals(0L, arsc.dataOffset % 4)
            assertEquals(listOf("com.ahmet.varda"), BinaryManifestEditor.readResourceTablePackages(zip.readBytes(arsc)))

            assertNotNull(zip["assets/www/index.html"])
            assertNotNull(zip["assets/www/js/game.js"])
            assertNotNull(zip["assets/www/css/style.css"])
            val config = String(zip.readBytes(zip["assets/app_config.json"]!!))
            assertTrue(config.contains("\"orientation\": \"landscape\""))
            assertTrue(config.contains("\"backBehavior\": \"confirm\""))
            assertTrue(config.contains("#112233"))

            // Yollar sürüm derlemesinde kısaltılmış olabilir; ikonlar kaynak tablosundan bulunur.
            val iconPaths = BinaryManifestEditor.launcherIconPaths(zip.readBytes(arsc))
            val pngIcons = iconPaths.filterKeys { zip[it] != null }
            assertEquals("5 yoğunlukta ikon olmalı: $iconPaths", 5, pngIcons.size)
            for ((path, dpi) in pngIcons) {
                val image = ImageIO.read(zip.readBytes(zip[path]!!).inputStream())
                val expected = (48 * dpi + 80) / 160
                assertEquals(path, expected, image.width)
                assertEquals(path, expected, image.height)
            }
            assertTrue(zip.entries.any { it.name == "META-INF/CERT.SF" })
        }
        // JDK'nın ZipFile'ı da arşivi sorunsuz açabilmeli.
        ZipFile(apk).use { assertTrue(it.size() > 5) }
    }

    @Test
    fun apkUpdateKeepsSameCertificateAndNewVersion() {
        val first = buildApk(spec(versionCode = 7), "guncelle-1.apk")
        val second = buildApk(spec(versionCode = 8), "guncelle-2.apk")
        val v1 = ApkSigning.verify(first)
        val v2 = ApkSigning.verify(second)
        assertTrue(v1.verified && v2.verified)
        assertTrue("Güncellemede sertifika aynı kalmalı", v1.certificateSha256.first().contentEquals(v2.certificateSha256.first()))
        ZipReader(second).use { zip ->
            val manifest = BinaryManifestEditor.read(zip.readBytes(zip["AndroidManifest.xml"]!!))
            assertEquals(8, manifest.versionCode)
            assertEquals("1.8", manifest.versionName)
        }
    }

    @Test
    fun singleFileHtmlAndTurkishNameWork() {
        val html = "<!DOCTYPE html><html><head><meta charset=utf-8><title>Tek</title></head><body><h1>Merhaba Dünya ğüşıöç</h1></body></html>"
        val out = File(TestSupport.outputDir, "tek-dosya.apk")
        val input = PackagingInput(
            spec(name = "Şeker Avı Çılgın Öğrenci", packageName = "com.ogrenci.sekeravi"),
            InMemoryWebContent(mapOf("index.html" to html.toByteArray())),
            TestSupport.LetterIcon("Ş", Color(0x009688)),
            TestSupport.key("apk"),
        )
        val result = ApkBuilder(logger).build(TestSupport.shellApk(), File(TestSupport.outputDir, "work-tek"), out, input)
        assertEquals("com.ogrenci.sekeravi", result.packageName)
        ZipReader(out).use { zip ->
            val manifest = BinaryManifestEditor.read(zip.readBytes(zip["AndroidManifest.xml"]!!))
            assertEquals("Şeker Avı Çılgın Öğrenci", manifest.label)
        }
        assertTrue(ApkSigning.verify(out).verified)
    }

    @Test
    fun missingIndexHtmlGivesClearError() {
        val input = PackagingInput(
            spec(),
            InMemoryWebContent(mapOf("oyun.html" to "<html></html>".toByteArray())),
            TestSupport.LetterIcon("V", Color.BLUE),
            TestSupport.key("apk"),
        )
        try {
            ApkBuilder().build(TestSupport.shellApk(), File(TestSupport.outputDir, "work-hata"), File(TestSupport.outputDir, "hata.apk"), input)
            fail("Hata bekleniyordu")
        } catch (e: BuildException) {
            assertEquals(BuildStep.REPLACE_WEB_FILES, e.step)
            assertEquals(BuildErrorKind.NO_INDEX_HTML, e.kind)
        }
    }

    @Test
    fun aabIsBuiltSignedAndAcceptedByBundletool() {
        val aab = buildAab(spec(versionCode = 3), "varda.aab")

        ZipReader(aab).use { zip ->
            // Kendi doğrulayıcımız
            val verification = JarSigning.verify(zip)
            assertTrue(verification.checkedEntries > 5)
            assertEquals("META-INF/MANIFEST.MF", zip.entries.first().name)
            assertNotNull(zip["META-INF/UPLOAD.SF"])
            assertNotNull(zip["META-INF/UPLOAD.RSA"])

            val manifestBytes = zip.readBytes(zip["base/manifest/AndroidManifest.xml"]!!)
            val manifest = ProtoManifestEditor.read(manifestBytes)
            assertEquals("com.ahmet.varda", manifest.packageName)
            assertEquals(3, manifest.versionCode)
            assertEquals("1.3", manifest.versionName)
            assertEquals("Varda Oyunu", manifest.label)
            assertTrue(ProtoManifestEditor.versionCodeConsistent(manifestBytes))
            val leftovers = manifest.stringValues.filter { it.contains(shellPackage) && !it.contains("@name=$shellPackage.") }
            assertTrue("Eski paket adı kaldı: $leftovers", leftovers.isEmpty())
            assertEquals(listOf("com.ahmet.varda"), ProtoManifestEditor.readResourceTablePackages(zip.readBytes(zip["base/resources.pb"]!!)))
            assertNotNull(zip["base/assets/www/index.html"])
            assertNotNull(zip["base/assets/app_config.json"])
        }

        // JDK'nın kendi JAR doğrulayıcısı
        JarFile(aab, true).use { jar ->
            var signed = 0
            for (entry in jar.entries()) {
                if (entry.isDirectory || entry.name.startsWith("META-INF/")) continue
                jar.getInputStream(entry).use { it.readBytes() }
                assertNotNull("İmzasız kayıt: ${entry.name}", entry.codeSigners)
                signed++
            }
            assertTrue(signed > 5)
        }

        // jarsigner -verify (JDK aracı)
        val jarsigner = File(System.getProperty("java.home"), "bin/jarsigner")
        if (jarsigner.isFile) {
            val result = TestSupport.run(listOf(jarsigner.absolutePath, "-verify", aab.absolutePath))
            println(result.output)
            assertEquals("jarsigner -verify başarısız: ${result.output}", 0, result.exitCode)
            assertTrue(result.output.contains("jar verified"))
        }

        // bundletool validate
        val validate = TestSupport.bundletool("validate", "--bundle=${aab.absolutePath}")
        println(validate.output)
        assertEquals("bundletool validate başarısız:\n${validate.output}", 0, validate.exitCode)

        // bundletool dump manifest
        val dump = TestSupport.bundletool("dump", "manifest", "--bundle=${aab.absolutePath}")
        println(dump.output)
        assertEquals(0, dump.exitCode)
        assertTrue(dump.output.contains("package=\"com.ahmet.varda\""))
        assertTrue(dump.output.contains("android:versionCode=\"3\""))

        // bundletool build-apks ile APK seti
        val apks = File(TestSupport.outputDir, "varda.apks")
        apks.delete()
        val buildApksArgs = mutableListOf("build-apks", "--bundle=${aab.absolutePath}", "--output=${apks.absolutePath}", "--overwrite")
        // Maven'daki bundletool aapt2 içermez; Android SDK varsa onun aapt2'si kullanılır.
        TestSupport.aapt2()?.let { buildApksArgs += "--aapt2=${it.absolutePath}" }
        val buildApks = TestSupport.bundletool(*buildApksArgs.toTypedArray())
        println(buildApks.output)
        assertEquals("bundletool build-apks başarısız:\n${buildApks.output}", 0, buildApks.exitCode)
        assertTrue(apks.isFile && apks.length() > 0)
        ZipFile(apks).use { set ->
            val names = set.entries().toList().map { it.name }
            println("APK seti: $names")
            val base = names.firstOrNull { it.endsWith(".apk") && it.contains("base") }
            assertNotNull("APK setinde base APK yok", base)
            val baseBytes = set.getInputStream(set.getEntry(base)).use { it.readBytes() }
            val tmp = File(TestSupport.outputDir, "base-from-set.apk").apply { writeBytes(baseBytes) }
            ZipReader(tmp).use { zip ->
                val manifest = BinaryManifestEditor.read(zip.readBytes(zip["AndroidManifest.xml"]!!))
                assertEquals("com.ahmet.varda", manifest.packageName)
                assertEquals(3, manifest.versionCode)
            }
        }
    }

    @Test
    fun aabTamperingIsDetected() {
        val aab = buildAab(spec(versionCode = 4), "bozuk-kaynak.aab")
        val tampered = File(TestSupport.outputDir, "bozuk.aab")
        ZipReader(aab).use { reader ->
            com.apkatolyesi.core.zip.ZipWriter(tampered).use { writer ->
                for (entry in reader.entries) {
                    if (entry.name == "base/assets/www/index.html") {
                        writer.addBytes(entry.name, ZipReader.METHOD_DEFLATED, "<html>değişti</html>".toByteArray())
                    } else {
                        writer.copyRaw(reader, entry)
                    }
                }
            }
        }
        ZipReader(tampered).use { zip ->
            try {
                JarSigning.verify(zip)
                fail("Değiştirilmiş dosya fark edilmeliydi")
            } catch (e: JarSigning.SignatureInvalid) {
                assertTrue(e.message!!.contains("index.html"))
            }
        }
        assertFalse(tampered.length() == 0L)
    }
}

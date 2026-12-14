package com.apkatolyesi.core

import com.apkatolyesi.core.model.DirectoryWebContent
import com.apkatolyesi.core.model.IconRenderer
import com.apkatolyesi.core.sign.SigningKey
import com.apkatolyesi.core.sign.SigningKeys
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

object TestSupport {
    val outputDir: File by lazy {
        File(System.getProperty("apkatolyesi.outputDir") ?: "build/test-output").apply { mkdirs() }
    }

    fun shellApk(): File = requiredFile("apkatolyesi.shellApk", "shell.apk")

    fun shellAab(): File = requiredFile("apkatolyesi.shellAab", "shell.aab")

    private fun requiredFile(property: String, name: String): File {
        val path = System.getProperty(property) ?: error("$property sistem özelliği tanımlı değil")
        val file = File(path)
        check(file.isFile) { "$name bulunamadı: $path. Önce :shell:copyShellApk ve :shell:copyShellAab çalıştırılmalı." }
        return file
    }

    fun sampleGame(): DirectoryWebContent {
        val url = javaClass.classLoader.getResource("sample-game/index.html") ?: error("Örnek oyun bulunamadı")
        return DirectoryWebContent(File(url.toURI()).parentFile)
    }

    /** Masaüstü JVM'de java.awt ile ikon çizer (Android'de Bitmap kullanılır). */
    class LetterIcon(private val letter: String, private val color: Color) : IconRenderer {
        override fun renderPng(sizePx: Int): ByteArray {
            val image = BufferedImage(sizePx, sizePx, BufferedImage.TYPE_INT_ARGB)
            val g = image.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.color = color
            g.fillRoundRect(0, 0, sizePx, sizePx, sizePx / 3, sizePx / 3)
            g.color = Color.WHITE
            g.font = Font(Font.SANS_SERIF, Font.BOLD, (sizePx * 0.6).toInt())
            val metrics = g.fontMetrics
            g.drawString(letter, (sizePx - metrics.stringWidth(letter)) / 2, (sizePx - metrics.height) / 2 + metrics.ascent)
            g.dispose()
            return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
        }
    }

    private val keyCache = HashMap<String, SigningKey>()

    fun key(alias: String): SigningKey = keyCache.getOrPut(alias) { SigningKeys.generate(alias, "Test $alias") }

    class ProcessResult(val exitCode: Int, val output: String)

    fun runJava(classpath: String, mainClass: String, vararg args: String): ProcessResult {
        val java = File(System.getProperty("java.home"), "bin/java").absolutePath
        return run(listOf(java, "-Xmx1g", "-cp", classpath, mainClass, *args))
    }

    fun run(command: List<String>): ProcessResult {
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        if (!process.waitFor(10, TimeUnit.MINUTES)) {
            process.destroyForcibly()
            error("Komut zaman aşımına uğradı: ${command.joinToString(" ")}")
        }
        return ProcessResult(process.exitValue(), output)
    }

    /** Android SDK'daki en yeni build-tools sürümünün aapt2 aracı (yoksa null). */
    fun aapt2(): File? {
        val sdk = listOfNotNull(System.getenv("ANDROID_HOME"), System.getenv("ANDROID_SDK_ROOT"))
            .map(::File).firstOrNull { it.isDirectory } ?: return null
        val versions = File(sdk, "build-tools").listFiles()?.filter { File(it, "aapt2").isFile } ?: return null
        val latest = versions.maxWithOrNull(compareBy<File>(
            { it.name.split('.').getOrNull(0)?.toIntOrNull() ?: 0 },
            { it.name.split('.').getOrNull(1)?.toIntOrNull() ?: 0 },
            { it.name.split('.').getOrNull(2)?.takeWhile(Char::isDigit)?.toIntOrNull() ?: 0 },
        )) ?: return null
        return File(latest, "aapt2")
    }

    fun bundletool(vararg args: String): ProcessResult {
        val classpath = System.getProperty("apkatolyesi.bundletoolClasspath")
        check(!classpath.isNullOrBlank()) { "bundletool sınıf yolu tanımlı değil" }
        return runJava(classpath, "com.android.tools.build.bundletool.BundleToolMain", *args)
    }
}

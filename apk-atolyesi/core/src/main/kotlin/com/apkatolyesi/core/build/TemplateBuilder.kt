package com.apkatolyesi.core.build

import com.apkatolyesi.core.model.AppSpec
import com.apkatolyesi.core.model.IconRenderer
import com.apkatolyesi.core.model.WebContent
import com.apkatolyesi.core.model.WebFile
import com.apkatolyesi.core.sign.JarSigning
import com.apkatolyesi.core.sign.SigningKey
import com.apkatolyesi.core.zip.ZipEntryInfo
import com.apkatolyesi.core.zip.ZipFormatException
import com.apkatolyesi.core.zip.ZipReader
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

/** Bir derleme için gereken her şey. */
class PackagingInput(
    val spec: AppSpec,
    val web: WebContent,
    val icon: IconRenderer,
    val key: SigningKey,
)

/** İptal isteğini sorgulamak için. */
fun interface CancellationCheck {
    fun isCancelled(): Boolean
}

/** APK ve AAB üreticilerinin ortak kısmı: adım yönetimi, hata eşleme, ikon ve web dosyası planlama. */
abstract class TemplateBuilder(
    protected val listener: BuildListener,
    private val cancellation: CancellationCheck,
) {
    protected abstract val steps: List<BuildStep>
    private var stepIndex = 0

    protected fun log(message: String) = listener.onLog(message)

    protected fun checkCancelled(step: BuildStep) {
        if (cancellation.isCancelled()) throw BuildException(step, BuildErrorKind.CANCELLED, "Derleme iptal edildi")
    }

    protected fun stepProgress(fraction: Float) {
        val total = steps.size.coerceAtLeast(1)
        listener.onProgress(((stepIndex + fraction.coerceIn(0f, 1f)) / total).coerceIn(0f, 1f))
    }

    protected fun <T> runStep(step: BuildStep, defaultKind: BuildErrorKind, block: () -> T): T {
        stepIndex = steps.indexOf(step).coerceAtLeast(0)
        checkCancelled(step)
        listener.onStepStarted(step)
        stepProgress(0f)
        val result = try {
            block()
        } catch (e: BuildException) {
            throw e
        } catch (e: OutOfMemoryError) {
            throw BuildException(step, BuildErrorKind.FILE_TOO_LARGE, "Bellek yetersiz: dosyalar çok büyük", e)
        } catch (e: ZipFormatException) {
            throw BuildException(step, BuildErrorKind.TEMPLATE_CORRUPT, e.message ?: "ZIP hatası", e)
        } catch (e: IOException) {
            val message = e.message ?: e.javaClass.simpleName
            val kind = if (message.contains("ENOSPC") || message.contains("No space left", ignoreCase = true)) {
                BuildErrorKind.OUT_OF_SPACE
            } else {
                defaultKind
            }
            throw BuildException(step, kind, message, e)
        } catch (e: Exception) {
            throw BuildException(step, defaultKind, e.message ?: e.javaClass.simpleName, e)
        }
        listener.onStepFinished(step)
        stepProgress(1f)
        return result
    }

    /** www/ içeriğini doğrular ve yazılacak dosyaların listesini döndürür. */
    protected fun planWebFiles(web: WebContent, step: BuildStep): List<WebFile> {
        val files = web.files()
        if (files.none { it.path == "index.html" }) {
            throw BuildException(step, BuildErrorKind.NO_INDEX_HTML, "www klasörünün kökünde index.html yok")
        }
        for (file in files) {
            require(!file.path.startsWith("/") && !file.path.split('/').contains("..")) { "Geçersiz dosya yolu: ${file.path}" }
            if (file.size > MAX_SINGLE_FILE) {
                throw BuildException(step, BuildErrorKind.FILE_TOO_LARGE, "Dosya çok büyük: ${file.path} (${file.size / (1024 * 1024)} MB)")
            }
        }
        val total = files.sumOf { it.size }
        log("Web dosyaları: ${files.size} dosya, toplam ${formatSize(total)}")
        files.take(50).forEach { log("  + www/${it.path} (${formatSize(it.size)})") }
        if (files.size > 50) log("  ... ve ${files.size - 50} dosya daha")
        return files
    }

    /** Şablondaki ic_launcher.png dosyalarını bulup her biri için uygun boyutta ikon üretir. */
    protected fun renderIcons(
        reader: ZipReader,
        prefix: String,
        icon: IconRenderer,
        step: BuildStep,
        tableIcons: Map<String, Int> = emptyMap(),
    ): Map<String, ByteArray> {
        val regex = Regex("^" + Regex.escape(prefix) + "res/mipmap-([a-z]+dpi)(-v\\d+)?/ic_launcher\\.png$")
        val result = LinkedHashMap<String, ByteArray>()
        for (entry in reader.entries) {
            val match = regex.matchEntire(entry.name)
            val density: String
            val size: Int
            if (match != null) {
                density = match.groupValues[1]
                size = ICON_SIZES[density] ?: continue
            } else {
                // Kısaltılmış yollar: yoğunluk kaynak tablosundan gelir (160 dpi = 48 px).
                val dpi = tableIcons[entry.name.removePrefix(prefix)] ?: continue
                if (dpi <= 0 || dpi >= 0xFFFE) continue
                density = "${dpi}dpi"
                size = (48 * dpi + 80) / 160
            }
            val png = icon.renderPng(size)
            if (png.size < 8 || png[1] != 'P'.code.toByte() || png[2] != 'N'.code.toByte() || png[3] != 'G'.code.toByte()) {
                throw BuildException(step, BuildErrorKind.ICON_FAILED, "İkon PNG olarak üretilemedi ($density)")
            }
            result[entry.name] = png
            log("  ikon: ${entry.name} -> ${size}x$size px")
        }
        if (result.isEmpty()) throw BuildException(step, BuildErrorKind.ICON_FAILED, "Şablonda res/mipmap-*/ic_launcher.png bulunamadı")
        return result
    }

    protected fun signatureEntries(reader: ZipReader): List<ZipEntryInfo> =
        reader.entries.filter { JarSigning.isSignatureFile(it.name) }

    /** Okunan bayt sayısını bildiren akış; büyük dosyalarda ilerleme çubuğunu besler. */
    protected inner class ProgressInputStream(
        input: InputStream,
        private val step: BuildStep,
        private val onBytes: (Long) -> Unit,
    ) : FilterInputStream(input) {
        override fun read(): Int {
            val b = super.read()
            if (b >= 0) onBytes(1)
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            checkCancelled(step)
            val n = super.read(b, off, len)
            if (n > 0) onBytes(n.toLong())
            return n
        }
    }

    companion object {
        const val MAX_SINGLE_FILE = 1L shl 30
        val ICON_SIZES = mapOf("mdpi" to 48, "hdpi" to 72, "xhdpi" to 96, "xxhdpi" to 144, "xxxhdpi" to 192)

        private val NO_COMPRESS = setOf(
            "png", "jpg", "jpeg", "gif", "webp", "avif", "mp3", "ogg", "oga", "opus", "m4a", "aac", "flac",
            "wav", "mp4", "m4v", "webm", "mkv", "3gp", "woff2", "zip", "gz", "br", "arsc",
        )

        fun methodFor(path: String): Int {
            val ext = path.substringAfterLast('.', "").lowercase()
            return if (ext in NO_COMPRESS) ZipReader.METHOD_STORED else ZipReader.METHOD_DEFLATED
        }

        fun formatSize(bytes: Long): String = when {
            bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
            bytes >= 1024 -> "%.1f KB".format(bytes / 1024.0)
            else -> "$bytes B"
        }

        fun copyTemplate(template: File, target: File) {
            if (!template.isFile) throw BuildException(BuildStep.PREPARE, BuildErrorKind.TEMPLATE_MISSING, "Şablon bulunamadı: ${template.name}")
            target.parentFile?.mkdirs()
            template.copyTo(target, overwrite = true)
        }
    }
}

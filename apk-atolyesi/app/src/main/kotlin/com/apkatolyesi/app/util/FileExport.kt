package com.apkatolyesi.app.util

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream

object MimeTypes {
    const val APK = "application/vnd.android.package-archive"
    const val AAB = "application/octet-stream"
    const val PNG = "image/png"
    const val HTML = "text/html"
    const val PEM = "application/x-pem-file"

    fun forFile(file: File): String = when (file.extension.lowercase()) {
        "apk" -> APK
        "png" -> PNG
        "html", "htm" -> HTML
        "pem" -> PEM
        else -> AAB
    }
}

/** Dosyaları İndirilenler'e / galeriye kaydetme ve paylaşma yardımcıları. */
object FileExport {

    /** Android 10+ için izin gerekmez. Android 8-9'da WRITE_EXTERNAL_STORAGE izni gerekir. */
    fun needsLegacyPermission(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    suspend fun saveToDownloads(context: Context, file: File, displayName: String = file.name): String =
        file.inputStream().use { saveStreamToDownloads(context, it, displayName, MimeTypes.forFile(file)) }

    suspend fun saveBytesToDownloads(context: Context, bytes: ByteArray, displayName: String, mime: String): String =
        saveStreamToDownloads(context, bytes.inputStream(), displayName, mime)

    private suspend fun saveStreamToDownloads(context: Context, input: InputStream, displayName: String, mime: String): String =
        withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/APK Atolyesi")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("İndirilenler klasörüne kayıt oluşturulamadı")
                try {
                    resolver.openOutputStream(uri)?.use { input.copyTo(it) } ?: throw IOException("Dosya açılamadı")
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                } catch (e: Exception) {
                    resolver.delete(uri, null, null)
                    throw e
                }
                "${Environment.DIRECTORY_DOWNLOADS}/APK Atolyesi/$displayName"
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "APK Atolyesi")
                dir.mkdirs()
                val target = uniqueFile(dir, displayName)
                target.outputStream().use { input.copyTo(it) }
                MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mime), null)
                target.absolutePath
            }
        }

    /** PNG görselini galeriye (Resimler/APK Atolyesi) kaydeder. */
    suspend fun saveImageToGallery(context: Context, png: ByteArray, displayName: String): String = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, MimeTypes.PNG)
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/APK Atolyesi")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Galeriye kayıt oluşturulamadı")
            resolver.openOutputStream(uri)?.use { it.write(png) } ?: throw IOException("Dosya açılamadı")
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            "${Environment.DIRECTORY_PICTURES}/APK Atolyesi/$displayName"
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "APK Atolyesi")
            dir.mkdirs()
            val target = uniqueFile(dir, displayName)
            target.writeBytes(png)
            MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(MimeTypes.PNG), null)
            target.absolutePath
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        var index = 1
        val base = name.substringBeforeLast('.')
        val ext = name.substringAfterLast('.', "")
        while (candidate.exists()) {
            candidate = File(dir, if (ext.isEmpty()) "$base ($index)" else "$base ($index).$ext")
            index++
        }
        return candidate
    }

    fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)

    fun share(context: Context, file: File, chooserTitle: String) {
        val uri = uriFor(context, file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = MimeTypes.forFile(file)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }

    /** Paylaşmak için geçici bir dosya oluşturur (cache/share). */
    fun shareBytes(context: Context, bytes: ByteArray, fileName: String, chooserTitle: String) {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val file = File(dir, fileName)
        file.writeBytes(bytes)
        share(context, file, chooserTitle)
    }
}

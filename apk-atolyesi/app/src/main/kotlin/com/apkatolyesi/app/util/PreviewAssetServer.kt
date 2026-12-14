package com.apkatolyesi.app.util

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URLDecoder

/**
 * Önizlemede, şablon uygulamadaki (shell) varlık sunucusunun aynısını proje klasöründen yapar:
 * https://appassets.androidplatform.net/assets/www/... adresleri www klasöründen sunulur.
 * Böylece önizleme, kurulan uygulama ile aynı köken, aynı MIME türleri ve aynı yaşam döngüsü betiğiyle çalışır.
 */
class PreviewAssetServer(private val wwwDir: File) {

    fun handle(request: WebResourceRequest): WebResourceResponse? {
        val url = request.url
        if (url.host != HOST || (url.scheme != "https" && url.scheme != "http")) return null
        if (request.method != "GET" && request.method != "HEAD") return null
        val file = fileOf(url) ?: return notFound()
        if (!file.isFile) return notFound()
        return try {
            serve(file, request.requestHeaders["Range"] ?: request.requestHeaders["range"])
        } catch (e: IOException) {
            WebResourceResponse("text/plain", "UTF-8", 500, "Internal Error", headers(null), ByteArrayInputStream((e.message ?: "").toByteArray()))
        }
    }

    private fun fileOf(url: Uri): File? {
        val raw = url.encodedPath ?: return null
        if (!raw.startsWith(PREFIX)) return null
        var path = URLDecoder.decode(raw.substring(PREFIX.length).replace("+", "%2B"), "UTF-8")
        if (path.isEmpty() || path.endsWith("/")) path += "index.html"
        if (path.split('/').any { it == ".." || it == "." }) return null
        val file = File(wwwDir, path)
        val root = wwwDir.canonicalPath + File.separator
        return if (file.canonicalPath.startsWith(root)) file else null
    }

    private fun serve(file: File, range: String?): WebResourceResponse {
        val mime = mimeTypeOf(file.name)
        val encoding = if (isText(mime)) "UTF-8" else null
        if (mime == "text/html") {
            val bytes = injectLifecycleScript(file.readText()).toByteArray(Charsets.UTF_8)
            return WebResourceResponse(mime, encoding, 200, "OK", headers(bytes.size.toLong()), ByteArrayInputStream(bytes))
        }
        val length = file.length()
        if (range != null) {
            val match = RANGE.matchEntire(range.trim())
            if (match != null && length > 0) {
                val start = match.groupValues[1].toLongOrNull() ?: 0L
                val end = match.groupValues[2].toLongOrNull()?.coerceAtMost(length - 1) ?: (length - 1)
                if (start in 0..end) {
                    val stream = FileInputStream(file)
                    stream.channel.position(start)
                    val count = end - start + 1
                    val h = headers(count).toMutableMap()
                    h["Content-Range"] = "bytes $start-$end/$length"
                    return WebResourceResponse(mime, encoding, 206, "Partial Content", h, Limited(stream, count))
                }
            }
        }
        return WebResourceResponse(mime, encoding, 200, "OK", headers(length), FileInputStream(file))
    }

    private fun headers(length: Long?): Map<String, String> = buildMap {
        put("Access-Control-Allow-Origin", "*")
        put("Cache-Control", "no-store")
        put("Accept-Ranges", "bytes")
        if (length != null) put("Content-Length", length.toString())
    }

    private fun notFound() = WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", headers(null), ByteArrayInputStream("404".toByteArray()))

    private class Limited(private val source: InputStream, private var remaining: Long) : InputStream() {
        override fun read(): Int {
            if (remaining <= 0) return -1
            val b = source.read()
            if (b >= 0) remaining--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0) return -1
            val n = source.read(b, off, minOf(len.toLong(), remaining).toInt())
            if (n > 0) remaining -= n
            return n
        }

        override fun close() = source.close()
    }

    companion object {
        const val HOST = "appassets.androidplatform.net"
        const val PREFIX = "/assets/www/"
        const val START_URL = "https://$HOST/assets/www/index.html"
        private val RANGE = Regex("bytes=(\\d*)-(\\d*)")

        private val MIME_TYPES = mapOf(
            "html" to "text/html", "htm" to "text/html", "xhtml" to "application/xhtml+xml",
            "js" to "text/javascript", "mjs" to "text/javascript", "cjs" to "text/javascript",
            "css" to "text/css", "json" to "application/json", "map" to "application/json",
            "txt" to "text/plain", "xml" to "application/xml", "csv" to "text/csv",
            "webmanifest" to "application/manifest+json",
            "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "gif" to "image/gif",
            "webp" to "image/webp", "avif" to "image/avif", "svg" to "image/svg+xml", "ico" to "image/x-icon",
            "bmp" to "image/bmp",
            "mp3" to "audio/mpeg", "ogg" to "audio/ogg", "oga" to "audio/ogg", "opus" to "audio/ogg",
            "wav" to "audio/wav", "m4a" to "audio/mp4", "aac" to "audio/aac", "flac" to "audio/flac",
            "mid" to "audio/midi", "midi" to "audio/midi",
            "mp4" to "video/mp4", "m4v" to "video/mp4", "webm" to "video/webm", "ogv" to "video/ogg",
            "woff" to "font/woff", "woff2" to "font/woff2", "ttf" to "font/ttf", "otf" to "font/otf",
            "eot" to "application/vnd.ms-fontobject",
            "wasm" to "application/wasm", "glb" to "model/gltf-binary", "gltf" to "model/gltf+json",
            "bin" to "application/octet-stream", "data" to "application/octet-stream",
        )

        fun mimeTypeOf(path: String): String =
            MIME_TYPES[path.substringAfterLast('.', "").lowercase()] ?: "application/octet-stream"

        fun isText(mime: String): Boolean = mime.startsWith("text/") || mime == "application/json" ||
            mime == "application/xml" || mime == "image/svg+xml" || mime == "application/manifest+json" ||
            mime == "application/xhtml+xml" || mime == "model/gltf+json"

        /** Şablondaki betiğin aynısı: arka plana geçince sesleri duraklatır. */
        const val LIFECYCLE_SCRIPT = "<script>(function(){" +
            "var C=window.AudioContext||window.webkitAudioContext;var list=[];" +
            "if(C){var W=class extends C{constructor(){super(...arguments);list.push(this);}};" +
            "window.AudioContext=W;if(window.webkitAudioContext)window.webkitAudioContext=W;}" +
            "window.__apkPause=function(){list.forEach(function(c){if(c.state==='running'){c.__apkWas=1;c.suspend();}});" +
            "document.querySelectorAll('audio,video').forEach(function(m){if(!m.paused){m.__apkWas=1;m.pause();}});};" +
            "window.__apkResume=function(){list.forEach(function(c){if(c.__apkWas){c.__apkWas=0;c.resume();}});" +
            "document.querySelectorAll('audio,video').forEach(function(m){if(m.__apkWas){m.__apkWas=0;var p=m.play();if(p&&p.catch)p.catch(function(){});}});};" +
            "})();</script>"

        fun injectLifecycleScript(html: String): String {
            for (pattern in listOf("<head[^>]*>", "<html[^>]*>", "<!doctype[^>]*>")) {
                val match = Regex(pattern, RegexOption.IGNORE_CASE).find(html) ?: continue
                return html.replaceRange(match.range.last + 1, match.range.last + 1, LIFECYCLE_SCRIPT)
            }
            return LIFECYCLE_SCRIPT + html
        }
    }
}

package com.apkatolyesi.shell

import android.content.res.AssetManager
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.net.URLDecoder

/**
 * https://appassets.androidplatform.net/assets/... adreslerini APK'nın assets klasöründen sunar.
 * Dosyalar file:// yerine gerçek bir https kökeninden yüklendiği için localStorage, fetch, ES modülleri
 * ve Web Audio sorunsuz çalışır. Ses/video için Range (kısmi içerik) istekleri desteklenir.
 */
class AssetServer(private val assets: AssetManager) {

    fun handle(request: WebResourceRequest): WebResourceResponse? {
        val url = request.url
        if (url.host != HOST || (url.scheme != "https" && url.scheme != "http")) return null
        if (request.method != "GET" && request.method != "HEAD") return null
        val assetPath = assetPathOf(url) ?: return notFound()
        return try {
            serve(assetPath, request.requestHeaders["Range"] ?: request.requestHeaders["range"])
        } catch (e: FileNotFoundException) {
            notFound()
        } catch (e: IOException) {
            error(e.message ?: "IO hatası")
        }
    }

    private fun assetPathOf(url: Uri): String? {
        val raw = url.encodedPath ?: return null
        if (!raw.startsWith(PREFIX)) return null
        var path = URLDecoder.decode(raw.substring(PREFIX.length).replace("+", "%2B"), "UTF-8")
        if (path.isEmpty() || path.endsWith("/")) path += "index.html"
        val segments = path.split('/')
        if (segments.any { it == ".." || it == "." }) return null
        return path
    }

    private fun serve(path: String, range: String?): WebResourceResponse {
        val mime = mimeTypeOf(path)
        val encoding = if (isText(mime)) "UTF-8" else null
        val isHtml = mime == "text/html"
        if (isHtml) {
            // HTML'e, arka plana geçince sesleri durdurmayı sağlayan küçük betik eklenir.
            val html = assets.open(path).use { it.readBytes().toString(Charsets.UTF_8) }
            val bytes = injectLifecycleScript(html).toByteArray(Charsets.UTF_8)
            return WebResourceResponse(mime, encoding, 200, "OK", headers(bytes.size.toLong()), ByteArrayInputStream(bytes))
        }
        val length = assetLength(path)
        if (range != null && length != null) {
            val match = RANGE.matchEntire(range.trim())
            if (match != null) {
                val start = match.groupValues[1].toLongOrNull() ?: 0L
                val end = match.groupValues[2].toLongOrNull()?.coerceAtMost(length - 1) ?: (length - 1)
                if (start in 0..end) {
                    val stream = assets.open(path)
                    skipFully(stream, start)
                    val count = end - start + 1
                    val headers = headers(count).toMutableMap()
                    headers["Content-Range"] = "bytes $start-$end/$length"
                    return WebResourceResponse(mime, encoding, 206, "Partial Content", headers, LimitedInputStream(stream, count))
                }
            }
        }
        return WebResourceResponse(mime, encoding, 200, "OK", headers(length), assets.open(path))
    }

    private fun assetLength(path: String): Long? = try {
        assets.openFd(path).use { it.length }
    } catch (e: IOException) {
        // Sıkıştırılmış dosyalar için uzunluk okunarak bulunur.
        try {
            assets.open(path).use { stream ->
                var total = 0L
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = stream.read(buffer)
                    if (n < 0) break
                    total += n
                }
                total
            }
        } catch (e2: IOException) {
            null
        }
    }

    private fun headers(length: Long?): Map<String, String> {
        val map = HashMap<String, String>()
        map["Access-Control-Allow-Origin"] = "*"
        map["Cache-Control"] = "no-cache"
        map["Accept-Ranges"] = "bytes"
        if (length != null) map["Content-Length"] = length.toString()
        return map
    }

    private fun notFound(): WebResourceResponse =
        WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", headers(null), ByteArrayInputStream("404".toByteArray()))

    private fun error(message: String): WebResourceResponse =
        WebResourceResponse("text/plain", "UTF-8", 500, "Internal Error", headers(null), ByteArrayInputStream(message.toByteArray()))

    private fun skipFully(stream: InputStream, count: Long) {
        var remaining = count
        while (remaining > 0) {
            val skipped = stream.skip(remaining)
            if (skipped <= 0) {
                if (stream.read() < 0) break
                remaining--
            } else {
                remaining -= skipped
            }
        }
    }

    private class LimitedInputStream(private val source: InputStream, private var remaining: Long) : InputStream() {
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
        const val PREFIX = "/assets/"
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

        /** Web Audio ve medya öğelerini izleyen, duraklatma/sürdürme işlevleri tanımlayan betik. */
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
            val head = Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(html)
            if (head != null) return html.replaceRange(head.range.last + 1, head.range.last + 1, LIFECYCLE_SCRIPT)
            val htmlTag = Regex("<html[^>]*>", RegexOption.IGNORE_CASE).find(html)
            if (htmlTag != null) return html.replaceRange(htmlTag.range.last + 1, htmlTag.range.last + 1, LIFECYCLE_SCRIPT)
            val doctype = Regex("<!doctype[^>]*>", RegexOption.IGNORE_CASE).find(html)
            if (doctype != null) return html.replaceRange(doctype.range.last + 1, doctype.range.last + 1, LIFECYCLE_SCRIPT)
            return LIFECYCLE_SCRIPT + html
        }
    }
}

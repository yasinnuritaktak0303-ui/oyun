package com.apkatolyesi.core.offline

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** HTML içindeki harici bir kaynak. */
data class ExternalResource(val url: String, val kind: Kind) {
    enum class Kind { SCRIPT, STYLESHEET, OTHER_LINK }
}

/** Bir adresi indirir. Uygulamada OkHttp, testlerde sahte indirici kullanılır. */
fun interface Downloader {
    @Throws(IOException::class)
    fun download(url: String): ByteArray
}

class OkHttpDownloader(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build(),
    private val maxBytes: Long = 50L * 1024 * 1024,
) : Downloader {
    override fun download(url: String): ByteArray {
        val request = Request.Builder().url(url).header("User-Agent", "ApkAtolyesi/1.0").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body
            val length = body.contentLength()
            if (length > maxBytes) throw IOException("Dosya çok büyük ($length bayt)")
            val bytes = body.bytes()
            if (bytes.size > maxBytes) throw IOException("Dosya çok büyük (${bytes.size} bayt)")
            return bytes
        }
    }
}

/** Çevrimdışı paketlemenin sonucu. */
class OfflineResult(
    val html: String,
    /** www/ klasörüne göre yol -> içerik (ör. "libs/three.min.js"). */
    val files: Map<String, ByteArray>,
    val downloaded: List<String>,
    val failed: List<Pair<String, String>>,
)

/**
 * HTML'deki harici &lt;script src="https://..."&gt; ve &lt;link href="https://..."&gt; kaynaklarını bulur,
 * indirip www/libs/ klasörüne koyar ve bağlantıları yerel yollarla değiştirir.
 * İndirilen CSS dosyalarındaki url(...) bağlantıları (yazı tipleri, görseller) da indirilir.
 */
object OfflineBundler {
    private val SCRIPT_TAG = Regex("<script\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val LINK_TAG = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val SRC_ATTR = Regex("\\bsrc\\s*=\\s*(\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", RegexOption.IGNORE_CASE)
    private val HREF_ATTR = Regex("\\bhref\\s*=\\s*(\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", RegexOption.IGNORE_CASE)
    private val REL_ATTR = Regex("\\brel\\s*=\\s*(\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", RegexOption.IGNORE_CASE)
    private val INTEGRITY_ATTR = Regex("\\s+integrity\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)", RegexOption.IGNORE_CASE)
    private val CSS_URL = Regex("url\\(\\s*(['\"]?)([^'\")]+)\\1\\s*\\)", RegexOption.IGNORE_CASE)
    private val CSS_IMPORT = Regex("@import\\s+(['\"])([^'\"]+)\\1", RegexOption.IGNORE_CASE)
    private const val LIBS_DIR = "libs/"

    fun findExternalResources(html: String): List<ExternalResource> {
        val result = LinkedHashMap<String, ExternalResource>()
        for (tag in SCRIPT_TAG.findAll(html)) {
            val url = attributeValue(SRC_ATTR, tag.value)?.let(::normalizeUrl) ?: continue
            result.putIfAbsent(url, ExternalResource(url, ExternalResource.Kind.SCRIPT))
        }
        for (tag in LINK_TAG.findAll(html)) {
            val url = attributeValue(HREF_ATTR, tag.value)?.let(::normalizeUrl) ?: continue
            val rel = attributeValue(REL_ATTR, tag.value)?.lowercase() ?: ""
            if (rel.contains("canonical") || rel.contains("alternate") || rel.contains("dns-prefetch") || rel.contains("preconnect")) continue
            val kind = if (rel.contains("stylesheet")) ExternalResource.Kind.STYLESHEET else ExternalResource.Kind.OTHER_LINK
            result.putIfAbsent(url, ExternalResource(url, kind))
        }
        return result.values.toList()
    }

    fun bundle(html: String, downloader: Downloader, onProgress: (done: Int, total: Int, url: String) -> Unit = { _, _, _ -> }): OfflineResult {
        val resources = findExternalResources(html)
        val files = LinkedHashMap<String, ByteArray>()
        val localPaths = HashMap<String, String>()
        val downloaded = ArrayList<String>()
        val failed = ArrayList<Pair<String, String>>()
        val usedNames = HashSet<String>()

        resources.forEachIndexed { index, resource ->
            onProgress(index, resources.size, resource.url)
            try {
                var bytes = downloader.download(resource.url)
                val local = LIBS_DIR + uniqueName(resource.url, usedNames, if (resource.kind == ExternalResource.Kind.STYLESHEET) "css" else null)
                if (resource.kind == ExternalResource.Kind.STYLESHEET) {
                    bytes = localizeCss(String(bytes, Charsets.UTF_8), resource.url, downloader, files, usedNames, failed)
                        .toByteArray(Charsets.UTF_8)
                }
                files[local] = bytes
                localPaths[resource.url] = local
                downloaded += resource.url
            } catch (e: Exception) {
                failed += resource.url to (e.message ?: e.javaClass.simpleName)
            }
        }
        onProgress(resources.size, resources.size, "")

        var output = SCRIPT_TAG.replace(html) { match -> rewriteTag(match.value, SRC_ATTR, localPaths) }
        output = LINK_TAG.replace(output) { match -> rewriteTag(match.value, HREF_ATTR, localPaths) }
        return OfflineResult(output, files, downloaded, failed)
    }

    private fun localizeCss(
        css: String,
        baseUrl: String,
        downloader: Downloader,
        files: MutableMap<String, ByteArray>,
        usedNames: MutableSet<String>,
        failed: MutableList<Pair<String, String>>,
    ): String {
        val cache = HashMap<String, String>()
        fun localize(reference: String): String? {
            if (reference.startsWith("data:", true) || reference.startsWith("#")) return null
            val absolute = try {
                URI(baseUrl).resolve(reference.trim()).toString()
            } catch (e: Exception) {
                return null
            }
            if (!absolute.startsWith("http://") && !absolute.startsWith("https://")) return null
            cache[absolute]?.let { return it }
            return try {
                val bytes = downloader.download(absolute)
                val name = uniqueName(absolute, usedNames, null)
                files[LIBS_DIR + name] = bytes
                cache[absolute] = name
                name
            } catch (e: Exception) {
                failed += absolute to (e.message ?: e.javaClass.simpleName)
                null
            }
        }
        var result = CSS_URL.replace(css) { m ->
            val local = localize(m.groupValues[2])
            if (local != null) "url(\"$local\")" else m.value
        }
        result = CSS_IMPORT.replace(result) { m ->
            val local = localize(m.groupValues[2])
            if (local != null) "@import \"$local\"" else m.value
        }
        return result
    }

    private fun rewriteTag(tag: String, attribute: Regex, localPaths: Map<String, String>): String {
        val match = attribute.find(tag) ?: return tag
        val raw = match.groupValues[2].ifEmpty { match.groupValues[3] }.ifEmpty { match.groupValues[4] }
        val url = normalizeUrl(raw) ?: return tag
        val local = localPaths[url] ?: return tag
        val attrName = match.value.substringBefore('=').trim()
        val replaced = tag.replaceRange(match.range, "$attrName=\"$local\"")
        return INTEGRITY_ATTR.replace(replaced, "")
    }

    private fun attributeValue(attribute: Regex, tag: String): String? {
        val match = attribute.find(tag) ?: return null
        return match.groupValues[2].ifEmpty { match.groupValues[3] }.ifEmpty { match.groupValues[4] }.trim().ifEmpty { null }
    }

    /** Yalnızca http(s) ve protokolsüz (//) adresleri kabul eder. */
    private fun normalizeUrl(raw: String): String? {
        val value = raw.trim().replace("&amp;", "&")
        return when {
            value.startsWith("https://", true) || value.startsWith("http://", true) -> value
            value.startsWith("//") -> "https:$value"
            else -> null
        }
    }

    private fun uniqueName(url: String, used: MutableSet<String>, forcedExtension: String?): String {
        val path = try {
            URI(url).path ?: ""
        } catch (e: Exception) {
            ""
        }
        var base = path.substringAfterLast('/').ifEmpty { "kaynak" }
        base = base.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
        if (forcedExtension != null && !base.endsWith(".$forcedExtension", ignoreCase = true)) base = "$base.$forcedExtension"
        if (!base.contains('.')) base = "$base.js"
        if (used.add(base)) return base
        val hash = MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).take(4)
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        val candidate = "${hash}_$base"
        used.add(candidate)
        return candidate
    }
}

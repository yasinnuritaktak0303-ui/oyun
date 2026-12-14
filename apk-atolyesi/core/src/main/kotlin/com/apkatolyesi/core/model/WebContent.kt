package com.apkatolyesi.core.model

import java.io.File
import java.io.InputStream

/** Paketlenecek bir web dosyası. [path] www/ klasörüne göre göreli yoldur ("/" ile ayrılır). */
class WebFile(val path: String, val size: Long, private val opener: () -> InputStream) {
    fun open(): InputStream = opener()
}

/** Kullanıcının HTML/CSS/JS dosyaları. */
interface WebContent {
    fun files(): List<WebFile>
}

/** Diskteki bir klasörü www/ içeriği olarak kullanır. */
class DirectoryWebContent(private val root: File) : WebContent {
    override fun files(): List<WebFile> {
        require(root.isDirectory) { "Web klasörü bulunamadı: $root" }
        val rootPath = root.canonicalFile
        return rootPath.walkTopDown()
            .filter { it.isFile }
            .map { file ->
                val relative = file.canonicalFile.relativeTo(rootPath).invariantSeparatorsPath
                WebFile(relative, file.length()) { file.inputStream() }
            }
            .sortedBy { it.path }
            .toList()
    }
}

/** Bellekteki dosyalardan oluşan içerik (testler ve tek dosyalık HTML için). */
class InMemoryWebContent(private val entries: Map<String, ByteArray>) : WebContent {
    override fun files(): List<WebFile> = entries.entries
        .sortedBy { it.key }
        .map { (path, bytes) -> WebFile(path, bytes.size.toLong()) { bytes.inputStream() } }
}

/** Belirtilen piksel boyutunda kare PNG ikon üretir. Android tarafında Bitmap ile uygulanır. */
fun interface IconRenderer {
    fun renderPng(sizePx: Int): ByteArray
}

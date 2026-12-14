package com.apkatolyesi.app.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.apkatolyesi.app.data.db.ProjectDao
import com.apkatolyesi.app.data.db.ProjectEntity
import com.apkatolyesi.core.model.PackageNames
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.charset.Charset
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton

/** www klasöründeki bir dosyanın özeti. */
data class WebFileInfo(val path: String, val size: Long)

class ImportException(val reason: Reason, detail: String? = null) : Exception(detail ?: reason.name) {
    enum class Reason { NOT_HTML, NO_INDEX_HTML, ZIP_CORRUPT, ZIP_UNSAFE_PATH, TOO_LARGE, READ_FAILED }
}

/** Projelerin veritabanı kayıtlarını ve uygulamanın özel klasöründeki dosyalarını yönetir. */
@Singleton
class ProjectRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: ProjectDao,
) {
    private val projectsRoot: File get() = File(context.filesDir, "projects")

    fun observeProjects(): Flow<List<ProjectEntity>> = dao.observeAll()

    fun observeProject(id: Long): Flow<ProjectEntity?> = dao.observe(id)

    suspend fun get(id: Long): ProjectEntity? = dao.get(id)

    fun projectDir(id: Long): File = File(projectsRoot, id.toString())

    fun wwwDir(id: Long): File = File(projectDir(id), "www")

    fun indexFile(id: Long): File = File(wwwDir(id), "index.html")

    fun iconFile(id: Long): File = File(projectDir(id), "icon.png")

    fun outputDir(id: Long): File = File(projectDir(id), "out").apply { mkdirs() }

    fun screenshotsDir(id: Long): File = File(projectDir(id), "screenshots").apply { mkdirs() }

    suspend fun create(name: String, owner: String): Long = withContext(Dispatchers.IO) {
        var packageName = PackageNames.suggest(name, owner.ifBlank { "benim" })
        var suffix = 2
        while (dao.countWithPackage(packageName, -1) > 0) {
            packageName = PackageNames.suggest(name, owner.ifBlank { "benim" }) + suffix
            suffix++
        }
        val colors = listOf(0xFF3949AB, 0xFF00897B, 0xFFE53935, 0xFF8E24AA, 0xFFF4511E, 0xFF43A047, 0xFF1E88E5, 0xFF6D4C41)
        val entity = ProjectEntity(
            name = name,
            packageName = packageName,
            iconColor = colors[(name.hashCode() and 0x7fffffff) % colors.size].toInt(),
            developerName = owner,
        )
        val id = dao.insert(entity)
        val www = wwwDir(id)
        www.mkdirs()
        indexFile(id).writeText(defaultHtml(name))
        id
    }

    suspend fun update(project: ProjectEntity) {
        dao.update(project.copy(updatedAt = System.currentTimeMillis()))
    }

    suspend fun isPackageUsedByAnother(packageName: String, projectId: Long): Boolean =
        dao.countWithPackage(packageName, projectId) > 0

    suspend fun duplicate(id: Long, copySuffix: String): Long = withContext(Dispatchers.IO) {
        val original = dao.get(id) ?: throw IOException("Proje bulunamadı")
        var packageName = original.packageName + "." + PackageNames.slug(copySuffix).ifEmpty { "kopya" }
        var counter = 2
        while (dao.countWithPackage(packageName, -1) > 0 || !PackageNames.isValid(packageName)) {
            packageName = original.packageName + ".kopya" + counter
            counter++
        }
        val newId = dao.insert(
            original.copy(
                id = 0,
                name = "${original.name} ($copySuffix)",
                packageName = packageName,
                versionCode = 1,
                lastBuiltVersionCode = null,
                lastBuildAt = null,
                lastApkPath = null,
                lastAabPath = null,
                createdAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis(),
            ),
        )
        val source = projectDir(id)
        val target = projectDir(newId)
        target.mkdirs()
        File(source, "www").takeIf { it.isDirectory }?.copyRecursively(File(target, "www"), overwrite = true)
        File(source, "icon.png").takeIf { it.isFile }?.copyTo(File(target, "icon.png"), overwrite = true)
        newId
    }

    suspend fun delete(id: Long) = withContext(Dispatchers.IO) {
        dao.delete(id)
        projectDir(id).deleteRecursively()
    }

    suspend fun readIndexHtml(id: Long): String = withContext(Dispatchers.IO) {
        val file = indexFile(id)
        if (file.isFile) file.readText() else ""
    }

    suspend fun writeIndexHtml(id: Long, html: String) = withContext(Dispatchers.IO) {
        wwwDir(id).mkdirs()
        val tmp = File(wwwDir(id), "index.html.tmp")
        tmp.writeText(html)
        val target = indexFile(id)
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
        }
    }

    suspend fun listWebFiles(id: Long): List<WebFileInfo> = withContext(Dispatchers.IO) {
        val root = wwwDir(id)
        if (!root.isDirectory) return@withContext emptyList()
        root.walkTopDown().filter { it.isFile }
            .map { WebFileInfo(it.relativeTo(root).invariantSeparatorsPath, it.length()) }
            .sortedBy { it.path }
            .toList()
    }

    suspend fun writeWebFile(id: Long, relativePath: String, bytes: ByteArray) = withContext(Dispatchers.IO) {
        val root = wwwDir(id).canonicalFile
        val target = File(root, relativePath).canonicalFile
        require(target.path.startsWith(root.path + File.separator)) { "Geçersiz yol: $relativePath" }
        target.parentFile?.mkdirs()
        target.writeBytes(bytes)
    }

    /** Seçilen .html dosyasını tek dosyalık proje olarak içe aktarır (www klasörü temizlenir). */
    suspend fun importHtml(id: Long, uri: Uri) = withContext(Dispatchers.IO) {
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw ImportException(ImportException.Reason.READ_FAILED)
        } catch (e: IOException) {
            throw ImportException(ImportException.Reason.READ_FAILED, e.message)
        }
        if (bytes.size > MAX_HTML_BYTES) throw ImportException(ImportException.Reason.TOO_LARGE)
        val text = String(bytes, Charsets.UTF_8)
        if (!text.contains("<", ignoreCase = true)) throw ImportException(ImportException.Reason.NOT_HTML)
        val www = wwwDir(id)
        www.deleteRecursively()
        www.mkdirs()
        indexFile(id).writeText(text)
    }

    /**
     * .zip dosyasını içe aktarır. index.html bir alt klasördeyse, en üstteki index.html'in bulunduğu klasör
     * www kökü yapılır.
     */
    suspend fun importZip(id: Long, uri: Uri) = withContext(Dispatchers.IO) {
        val staging = File(context.cacheDir, "import-$id-${System.nanoTime()}")
        staging.deleteRecursively()
        staging.mkdirs()
        try {
            try {
                extractZip(uri, staging, Charsets.UTF_8)
            } catch (e: IllegalArgumentException) {
                // Türkçe karakterli eski ZIP'ler UTF-8 değilse.
                staging.deleteRecursively()
                staging.mkdirs()
                extractZip(uri, staging, Charset.forName("IBM437"))
            }
            val index = staging.walkTopDown()
                .filter { it.isFile && it.name.equals("index.html", ignoreCase = true) }
                .filter { file -> file.relativeTo(staging).invariantSeparatorsPath.split('/').none { it == "__MACOSX" } }
                .minByOrNull { it.relativeTo(staging).invariantSeparatorsPath.count { c -> c == '/' } }
                ?: throw ImportException(ImportException.Reason.NO_INDEX_HTML)
            val root = index.parentFile ?: staging
            if (index.name != "index.html") index.renameTo(File(root, "index.html"))
            val www = wwwDir(id)
            www.deleteRecursively()
            www.parentFile?.mkdirs()
            if (!root.renameTo(www)) {
                root.copyRecursively(www, overwrite = true)
            }
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun extractZip(uri: Uri, target: File, charset: Charset) {
        val canonicalTarget = target.canonicalFile
        var total = 0L
        val input = context.contentResolver.openInputStream(uri) ?: throw ImportException(ImportException.Reason.READ_FAILED)
        try {
            ZipInputStream(input.buffered(), charset).use { zip ->
                var any = false
                while (true) {
                    val entry = try {
                        zip.nextEntry
                    } catch (e: java.util.zip.ZipException) {
                        throw ImportException(ImportException.Reason.ZIP_CORRUPT, e.message)
                    } ?: break
                    any = true
                    val name = entry.name.replace('\\', '/')
                    if (name.startsWith("__MACOSX/") || name.endsWith("/.DS_Store") || name == ".DS_Store") continue
                    val out = File(canonicalTarget, name).canonicalFile
                    if (out != canonicalTarget && !out.path.startsWith(canonicalTarget.path + File.separator)) {
                        throw ImportException(ImportException.Reason.ZIP_UNSAFE_PATH, name)
                    }
                    if (entry.isDirectory) {
                        out.mkdirs()
                        continue
                    }
                    out.parentFile?.mkdirs()
                    out.outputStream().use { stream ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = zip.read(buffer)
                            if (n < 0) break
                            total += n
                            if (total > MAX_ZIP_BYTES) throw ImportException(ImportException.Reason.TOO_LARGE)
                            stream.write(buffer, 0, n)
                        }
                    }
                }
                if (!any) throw ImportException(ImportException.Reason.ZIP_CORRUPT)
            }
        } catch (e: ImportException) {
            throw e
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: IOException) {
            throw ImportException(ImportException.Reason.ZIP_CORRUPT, e.message)
        }
    }

    suspend fun saveIcon(id: Long, bitmap: Bitmap) = withContext(Dispatchers.IO) {
        val file = iconFile(id)
        file.parentFile?.mkdirs()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        dao.get(id)?.let { dao.update(it.copy(hasCustomIcon = true, updatedAt = System.currentTimeMillis())) }
    }

    suspend fun removeIcon(id: Long) = withContext(Dispatchers.IO) {
        iconFile(id).delete()
        dao.get(id)?.let { dao.update(it.copy(hasCustomIcon = false, updatedAt = System.currentTimeMillis())) }
    }

    companion object {
        const val MAX_HTML_BYTES = 50L * 1024 * 1024
        const val MAX_ZIP_BYTES = 1024L * 1024 * 1024

        fun defaultHtml(title: String): String = """
            |<!DOCTYPE html>
            |<html lang="tr">
            |<head>
            |<meta charset="utf-8">
            |<meta name="viewport" content="width=device-width, initial-scale=1, user-scalable=no">
            |<title>${title.replace("<", "&lt;")}</title>
            |<style>
            |  html, body { margin: 0; height: 100%; background: #101828; color: #fff; font-family: sans-serif; }
            |  body { display: flex; align-items: center; justify-content: center; flex-direction: column; }
            |  button { font-size: 22px; padding: 14px 28px; border: 0; border-radius: 14px; background: #ffb300; }
            |</style>
            |</head>
            |<body>
            |<h1>${title.replace("<", "&lt;")}</h1>
            |<p id="sayac">0</p>
            |<button id="dugme">Dokun!</button>
            |<script>
            |  var sayi = Number(localStorage.getItem('sayi') || 0);
            |  var sayac = document.getElementById('sayac');
            |  sayac.textContent = sayi;
            |  document.getElementById('dugme').addEventListener('click', function () {
            |    sayi++;
            |    sayac.textContent = sayi;
            |    localStorage.setItem('sayi', sayi);
            |  });
            |</script>
            |</body>
            |</html>
            |""".trimMargin()
    }
}

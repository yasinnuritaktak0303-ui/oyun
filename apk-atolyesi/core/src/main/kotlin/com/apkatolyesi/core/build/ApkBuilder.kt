package com.apkatolyesi.core.build

import com.apkatolyesi.core.manifest.BinaryManifestEditor
import com.apkatolyesi.core.manifest.ManifestPatch
import com.apkatolyesi.core.sign.ApkSigning
import com.apkatolyesi.core.util.Digests
import com.apkatolyesi.core.zip.ZipReader
import com.apkatolyesi.core.zip.ZipWriter
import java.io.File

/**
 * Şablon APK'dan (shell.apk) kullanıcının uygulamasını üretir:
 * www değiştirme → manifest → resources.arsc → ikonlar → eski imzayı silme → zipalign → apksig ile v1+v2+v3 imza → doğrulama.
 */
class ApkBuilder(
    listener: BuildListener = BuildListener.NONE,
    cancellation: CancellationCheck = CancellationCheck { false },
) : TemplateBuilder(listener, cancellation) {

    override val steps: List<BuildStep> = APK_STEPS

    fun build(template: File, workDir: File, output: File, input: PackagingInput): BuildOutput {
        val spec = input.spec
        workDir.mkdirs()
        val templateCopy = File(workDir, "template.apk")
        val unsigned = File(workDir, "unsigned-aligned.apk")
        try {
            val opened = runStep(BuildStep.PREPARE, BuildErrorKind.TEMPLATE_CORRUPT) {
                log("Şablon kopyalanıyor: ${template.name} (${formatSize(template.length())})")
                copyTemplate(template, templateCopy)
                val reader = ZipReader(templateCopy)
                try {
                    for (required in listOf(MANIFEST, ARSC)) {
                        if (!reader.contains(required)) {
                            throw BuildException(BuildStep.PREPARE, BuildErrorKind.TEMPLATE_CORRUPT, "Şablonda $required yok")
                        }
                    }
                    log("Şablonda ${reader.entries.size} kayıt bulundu")
                } catch (e: Throwable) {
                    reader.close()
                    throw e
                }
                reader
            }
            opened.use { reader ->
                val webFiles = runStep(BuildStep.REPLACE_WEB_FILES, BuildErrorKind.UNKNOWN) {
                    val removed = reader.entries.count { it.name.startsWith(WWW_PREFIX) }
                    log("Şablondaki $removed www dosyası kaldırılacak")
                    planWebFiles(input.web, BuildStep.REPLACE_WEB_FILES)
                }
                val configJson = spec.config.toJson().toByteArray(Charsets.UTF_8)

                val manifestResult = runStep(BuildStep.PATCH_MANIFEST, BuildErrorKind.MANIFEST_PATCH_FAILED) {
                    val original = reader.readBytes(reader[MANIFEST]!!)
                    val result = BinaryManifestEditor.patch(
                        original,
                        ManifestPatch(spec.packageName, spec.appName, spec.versionCode, spec.versionName),
                    )
                    log("Paket adı: ${result.oldPackage} -> ${spec.packageName}")
                    log("Etiket: ${spec.appName}, sürüm: ${spec.versionName} (${spec.versionCode})")
                    result.replacedValues.forEach { log("  değişti: $it") }
                    result
                }

                val arscBytes = runStep(BuildStep.PATCH_RESOURCES, BuildErrorKind.RESOURCES_PATCH_FAILED) {
                    val original = reader.readBytes(reader[ARSC]!!)
                    val patched = BinaryManifestEditor.patchResourceTable(original, manifestResult.oldPackage, spec.packageName)
                    log("resources.arsc paket adı güncellendi (${formatSize(patched.size.toLong())})")
                    patched
                }

                val icons = runStep(BuildStep.REPLACE_ICONS, BuildErrorKind.ICON_FAILED) {
                    val tableIcons = BinaryManifestEditor.launcherIconPaths(reader.readBytes(reader[ARSC]!!))
                    renderIcons(reader, "", input.icon, BuildStep.REPLACE_ICONS, tableIcons)
                }

                val signatureFiles = runStep(BuildStep.REMOVE_OLD_SIGNATURE, BuildErrorKind.UNKNOWN) {
                    val list = signatureEntries(reader).map { it.name }.toSet()
                    if (list.isEmpty()) log("Şablonda eski imza dosyası yok") else list.forEach { log("  silinecek: $it") }
                    list
                }

                runStep(BuildStep.ALIGN, BuildErrorKind.ALIGNMENT_FAILED) {
                    val totalBytes = reader.entries.sumOf { it.compressedSize } + webFiles.sumOf { it.size }
                    var written = 0L
                    val onBytes: (Long) -> Unit = { n ->
                        written += n
                        if (totalBytes > 0) stepProgress(written.toFloat() / totalBytes)
                    }
                    ZipWriter(unsigned).use { writer ->
                        // AndroidManifest.xml ilk kayıt olsun.
                        writer.addBytes(MANIFEST, ZipReader.METHOD_DEFLATED, manifestResult.bytes)
                        for (entry in reader.entries) {
                            checkCancelled(BuildStep.ALIGN)
                            val name = entry.name
                            when {
                                name == MANIFEST -> Unit
                                name in signatureFiles -> Unit
                                name.startsWith(WWW_PREFIX) -> Unit
                                name == CONFIG -> Unit
                                entry.isDirectory -> Unit
                                name == ARSC -> writer.addBytes(ARSC, ZipReader.METHOD_STORED, arscBytes, alignment = 4)
                                icons.containsKey(name) -> writer.addBytes(name, ZipReader.METHOD_STORED, icons.getValue(name), alignment = 4)
                                else -> {
                                    val alignment = if (name.endsWith(".so")) NATIVE_LIB_ALIGNMENT else 4
                                    writer.copyRaw(reader, entry, alignment)
                                    onBytes(entry.compressedSize)
                                }
                            }
                        }
                        writer.addBytes(CONFIG, ZipReader.METHOD_DEFLATED, configJson)
                        for (file in webFiles) {
                            file.open().use { stream ->
                                writer.addEntry(
                                    WWW_PREFIX + file.path,
                                    methodFor(file.path),
                                    ProgressInputStream(stream, BuildStep.ALIGN, onBytes),
                                    alignment = 4,
                                )
                            }
                        }
                    }
                    val problems = checkAlignment(unsigned)
                    if (problems.isNotEmpty()) {
                        throw BuildException(BuildStep.ALIGN, BuildErrorKind.ALIGNMENT_FAILED, "Hizalanmamış dosyalar: ${problems.take(5)}")
                    }
                    log("Sıkıştırılmamış dosyalar 4 bayta hizalandı (${formatSize(unsigned.length())})")
                }
            }

            runStep(BuildStep.SIGN, BuildErrorKind.SIGNING_FAILED) {
                log("apksig ile v1 + v2 + v3 imzalanıyor (anahtar: ${input.key.alias})")
                output.parentFile?.mkdirs()
                ApkSigning.sign(unsigned, output, input.key)
                log("İmzalı APK: ${output.name} (${formatSize(output.length())})")
            }

            return runStep(BuildStep.VERIFY, BuildErrorKind.VERIFICATION_FAILED) {
                verifyOutput(output, input)
            }
        } finally {
            templateCopy.delete()
            unsigned.delete()
        }
    }

    private fun verifyOutput(apk: File, input: PackagingInput): BuildOutput {
        val spec = input.spec
        val verification = ApkSigning.verify(apk)
        verification.warnings.forEach { log("  uyarı: $it") }
        if (!verification.verified || verification.errors.isNotEmpty()) {
            throw BuildException(
                BuildStep.VERIFY,
                BuildErrorKind.VERIFICATION_FAILED,
                "İmza doğrulanamadı: " + verification.errors.joinToString("; ").ifEmpty { "bilinmeyen hata" },
            )
        }
        if (!verification.v1 || !verification.v2 || !verification.v3) {
            throw BuildException(
                BuildStep.VERIFY,
                BuildErrorKind.VERIFICATION_FAILED,
                "Eksik imza şeması: v1=${verification.v1} v2=${verification.v2} v3=${verification.v3}",
            )
        }
        log("İmza doğrulandı: v1=${verification.v1}, v2=${verification.v2}, v3=${verification.v3}")
        ZipReader(apk).use { reader ->
            val summary = BinaryManifestEditor.read(reader.readBytes(reader[MANIFEST]!!))
            if (summary.packageName != spec.packageName || summary.versionCode != spec.versionCode ||
                summary.versionName != spec.versionName || summary.label != spec.appName
            ) {
                throw BuildException(
                    BuildStep.VERIFY,
                    BuildErrorKind.VERIFICATION_FAILED,
                    "Manifest beklenen değerleri içermiyor: ${summary.packageName} ${summary.versionCode} ${summary.versionName} ${summary.label}",
                )
            }
            if (!reader.contains(WWW_PREFIX + "index.html")) {
                throw BuildException(BuildStep.VERIFY, BuildErrorKind.VERIFICATION_FAILED, "APK içinde www/index.html yok")
            }
            val arscEntry = reader[ARSC]!!
            if (arscEntry.method != ZipReader.METHOD_STORED) {
                throw BuildException(BuildStep.VERIFY, BuildErrorKind.VERIFICATION_FAILED, "resources.arsc sıkıştırılmış")
            }
        }
        val problems = checkAlignment(apk)
        if (problems.isNotEmpty()) {
            throw BuildException(BuildStep.VERIFY, BuildErrorKind.VERIFICATION_FAILED, "İmzadan sonra hizalama bozuk: ${problems.take(5)}")
        }
        val certSha = verification.certificateSha256.firstOrNull() ?: Digests.sha256(input.key.certificate.encoded)
        val fileSha = Digests.hex(Digests.sha256(apk))
        log("SHA-256 (dosya): $fileSha")
        log("SHA-256 (sertifika): ${Digests.fingerprint(certSha)}")
        return BuildOutput(
            file = apk,
            sizeBytes = apk.length(),
            fileSha256 = fileSha,
            certificateSha256 = Digests.fingerprint(certSha),
            packageName = spec.packageName,
            versionCode = spec.versionCode,
            versionName = spec.versionName,
        )
    }

    companion object {
        const val MANIFEST = "AndroidManifest.xml"
        const val ARSC = "resources.arsc"
        const val WWW_PREFIX = "assets/www/"
        const val CONFIG = "assets/app_config.json"
        const val NATIVE_LIB_ALIGNMENT = 16384

        /** Sıkıştırılmamış kayıtların hizalamasını denetler; sorunlu kayıtların adlarını döndürür. */
        fun checkAlignment(apk: File): List<String> = ZipReader(apk).use { reader ->
            reader.entries.filter { it.method == ZipReader.METHOD_STORED && !it.isDirectory }
                .filter { entry ->
                    val required = if (entry.name.endsWith(".so")) 4096L else 4L
                    entry.dataOffset % required != 0L
                }
                .map { it.name }
        }
    }
}

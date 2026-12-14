package com.apkatolyesi.core.build

import com.apkatolyesi.core.manifest.ManifestPatch
import com.apkatolyesi.core.manifest.ProtoManifestEditor
import com.apkatolyesi.core.sign.JarSigning
import com.apkatolyesi.core.util.Digests
import com.apkatolyesi.core.zip.EntryDigestListener
import com.apkatolyesi.core.zip.ZipReader
import com.apkatolyesi.core.zip.ZipWriter
import java.io.File

/**
 * Şablon AAB'den (shell.aab) Google Play'e yüklenecek App Bundle üretir.
 * Manifest protobuf (aapt.pb.XmlNode) biçimindedir; imza "Play yükleme anahtarı" ile jarsigner yapısında atılır.
 */
class AabBuilder(
    listener: BuildListener = BuildListener.NONE,
    cancellation: CancellationCheck = CancellationCheck { false },
) : TemplateBuilder(listener, cancellation) {

    override val steps: List<BuildStep> = AAB_STEPS

    fun build(template: File, workDir: File, output: File, input: PackagingInput): BuildOutput {
        val spec = input.spec
        workDir.mkdirs()
        val templateCopy = File(workDir, "template.aab")
        val unsigned = File(workDir, "unsigned.aab")
        try {
            val opened = runStep(BuildStep.PREPARE, BuildErrorKind.TEMPLATE_CORRUPT) {
                log("Şablon kopyalanıyor: ${template.name} (${formatSize(template.length())})")
                copyTemplate(template, templateCopy)
                val reader = ZipReader(templateCopy)
                try {
                    for (required in listOf(BUNDLE_CONFIG, MANIFEST, RESOURCES_PB)) {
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

            val digests = ArrayList<Pair<String, ByteArray>>()
            opened.use { reader ->
                val webFiles = runStep(BuildStep.REPLACE_WEB_FILES, BuildErrorKind.UNKNOWN) {
                    val removed = reader.entries.count { it.name.startsWith(WWW_PREFIX) }
                    log("Şablondaki $removed www dosyası kaldırılacak")
                    planWebFiles(input.web, BuildStep.REPLACE_WEB_FILES)
                }
                val configJson = spec.config.toJson().toByteArray(Charsets.UTF_8)

                val manifestResult = runStep(BuildStep.PATCH_MANIFEST, BuildErrorKind.MANIFEST_PATCH_FAILED) {
                    val result = ProtoManifestEditor.patch(
                        reader.readBytes(reader[MANIFEST]!!),
                        ManifestPatch(spec.packageName, spec.appName, spec.versionCode, spec.versionName),
                    )
                    log("Paket adı: ${result.oldPackage} -> ${spec.packageName}")
                    log("Etiket: ${spec.appName}, sürüm: ${spec.versionName} (${spec.versionCode})")
                    result.replacedValues.forEach { log("  değişti: $it") }
                    result
                }

                val resourcesPb = runStep(BuildStep.PATCH_RESOURCES, BuildErrorKind.RESOURCES_PATCH_FAILED) {
                    val patched = ProtoManifestEditor.patchResourceTable(
                        reader.readBytes(reader[RESOURCES_PB]!!),
                        manifestResult.oldPackage,
                        spec.packageName,
                    )
                    log("resources.pb package_name güncellendi")
                    patched
                }

                val icons = runStep(BuildStep.REPLACE_ICONS, BuildErrorKind.ICON_FAILED) {
                    renderIcons(reader, MODULE_PREFIX, input.icon, BuildStep.REPLACE_ICONS)
                }

                val signatureFiles = runStep(BuildStep.REMOVE_OLD_SIGNATURE, BuildErrorKind.UNKNOWN) {
                    val list = signatureEntries(reader).map { it.name }.toSet()
                    if (list.isEmpty()) log("Şablonda eski imza dosyası yok") else list.forEach { log("  silinecek: $it") }
                    list
                }

                runStep(BuildStep.WRITE_ARCHIVE, BuildErrorKind.UNKNOWN) {
                    val totalBytes = reader.entries.sumOf { it.compressedSize } + webFiles.sumOf { it.size }
                    var written = 0L
                    val onBytes: (Long) -> Unit = { n ->
                        written += n
                        if (totalBytes > 0) stepProgress(written.toFloat() / totalBytes)
                    }
                    ZipWriter(unsigned, EntryDigestListener { name, sha -> digests += name to sha }).use { writer ->
                        for (entry in reader.entries) {
                            checkCancelled(BuildStep.WRITE_ARCHIVE)
                            val name = entry.name
                            when {
                                entry.isDirectory -> Unit
                                name in signatureFiles -> Unit
                                name.startsWith(WWW_PREFIX) -> Unit
                                name == CONFIG -> Unit
                                name == MANIFEST -> writer.addBytes(name, ZipReader.METHOD_DEFLATED, manifestResult.bytes)
                                name == RESOURCES_PB -> writer.addBytes(name, ZipReader.METHOD_DEFLATED, resourcesPb)
                                icons.containsKey(name) -> writer.addBytes(name, ZipReader.METHOD_STORED, icons.getValue(name))
                                else -> {
                                    writer.copyRaw(reader, entry)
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
                                    ProgressInputStream(stream, BuildStep.WRITE_ARCHIVE, onBytes),
                                )
                            }
                        }
                    }
                    log("İmzasız AAB yazıldı: ${digests.size} dosya (${formatSize(unsigned.length())})")
                }
            }

            runStep(BuildStep.SIGN, BuildErrorKind.SIGNING_FAILED) {
                log("JAR imzası oluşturuluyor (SHA-256, anahtar: ${input.key.alias})")
                val signature = JarSigning.createSignature(digests, input.key, "UPLOAD")
                output.parentFile?.mkdirs()
                output.delete()
                ZipReader(unsigned).use { reader ->
                    ZipWriter(output).use { writer ->
                        writer.addBytes(JarSigning.MANIFEST_NAME, ZipReader.METHOD_DEFLATED, signature.manifest)
                        writer.addBytes(signature.sfName, ZipReader.METHOD_DEFLATED, signature.signatureFile)
                        writer.addBytes(signature.blockName, ZipReader.METHOD_DEFLATED, signature.signatureBlock)
                        var copied = 0
                        for (entry in reader.entries) {
                            checkCancelled(BuildStep.SIGN)
                            writer.copyRaw(reader, entry)
                            copied++
                            stepProgress(copied.toFloat() / reader.entries.size)
                        }
                    }
                }
                log("İmza dosyaları: ${JarSigning.MANIFEST_NAME}, ${signature.sfName}, ${signature.blockName}")
                log("İmzalı AAB: ${output.name} (${formatSize(output.length())})")
            }

            return runStep(BuildStep.VERIFY, BuildErrorKind.VERIFICATION_FAILED) {
                verifyOutput(output, input)
            }
        } finally {
            templateCopy.delete()
            unsigned.delete()
        }
    }

    private fun verifyOutput(aab: File, input: PackagingInput): BuildOutput {
        val spec = input.spec
        ZipReader(aab).use { reader ->
            // Zip yapısı
            for (required in listOf(BUNDLE_CONFIG, MANIFEST, RESOURCES_PB, CONFIG, WWW_PREFIX + "index.html")) {
                if (!reader.contains(required)) {
                    throw BuildException(BuildStep.VERIFY, BuildErrorKind.VERIFICATION_FAILED, "AAB içinde $required yok")
                }
            }
            if (reader.entries.none { it.name.startsWith("base/dex/") }) {
                log("  uyarı: base/dex/ altında dex dosyası bulunamadı")
            }
            log("Zip yapısı geçerli: ${reader.entries.size} kayıt")

            // Manifest
            val manifestBytes = reader.readBytes(reader[MANIFEST]!!)
            val summary = ProtoManifestEditor.read(manifestBytes)
            if (summary.packageName != spec.packageName || summary.versionCode != spec.versionCode ||
                summary.versionName != spec.versionName || summary.label != spec.appName
            ) {
                throw BuildException(
                    BuildStep.VERIFY,
                    BuildErrorKind.VERIFICATION_FAILED,
                    "Manifest beklenen değerleri içermiyor: ${summary.packageName} ${summary.versionCode} ${summary.versionName} ${summary.label}",
                )
            }
            if (!ProtoManifestEditor.versionCodeConsistent(manifestBytes)) {
                throw BuildException(BuildStep.VERIFY, BuildErrorKind.VERIFICATION_FAILED, "versionCode metin ve derlenmiş değerleri uyuşmuyor")
            }
            val packages = ProtoManifestEditor.readResourceTablePackages(reader.readBytes(reader[RESOURCES_PB]!!))
            if (spec.packageName !in packages) {
                throw BuildException(BuildStep.VERIFY, BuildErrorKind.VERIFICATION_FAILED, "resources.pb paket adı güncellenmemiş: $packages")
            }
            log("Manifest doğrulandı: ${summary.packageName} ${summary.versionName} (${summary.versionCode})")

            // İmza
            val verification = try {
                JarSigning.verify(reader)
            } catch (e: JarSigning.SignatureInvalid) {
                throw BuildException(BuildStep.VERIFY, BuildErrorKind.VERIFICATION_FAILED, e.message ?: "İmza geçersiz", e)
            }
            if (!verification.certificate.encoded.contentEquals(input.key.certificate.encoded)) {
                throw BuildException(BuildStep.VERIFY, BuildErrorKind.VERIFICATION_FAILED, "AAB beklenmeyen bir sertifikayla imzalanmış")
            }
            log("JAR imzası doğrulandı: ${verification.checkedEntries} dosya")
        }
        val fileSha = Digests.hex(Digests.sha256(aab))
        val certSha = Digests.fingerprint(Digests.sha256(input.key.certificate.encoded))
        log("SHA-256 (dosya): $fileSha")
        log("SHA-256 (yükleme sertifikası): $certSha")
        return BuildOutput(aab, aab.length(), fileSha, certSha, spec.packageName, spec.versionCode, spec.versionName)
    }

    companion object {
        const val MODULE_PREFIX = "base/"
        const val BUNDLE_CONFIG = "BundleConfig.pb"
        const val MANIFEST = "base/manifest/AndroidManifest.xml"
        const val RESOURCES_PB = "base/resources.pb"
        const val WWW_PREFIX = "base/assets/www/"
        const val CONFIG = "base/assets/app_config.json"
    }
}

package com.apkatolyesi.core.manifest

import com.reandroid.arsc.chunk.TableBlock
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import com.reandroid.arsc.chunk.xml.ResXmlAttribute
import com.reandroid.arsc.chunk.xml.ResXmlElement
import com.reandroid.arsc.value.ValueType
import java.io.ByteArrayInputStream

/** APK içindeki ikili (binary XML) AndroidManifest.xml ve resources.arsc dosyalarını ARSCLib ile düzenler. */
object BinaryManifestEditor {

    class Result(val bytes: ByteArray, val oldPackage: String, val replacedValues: List<String>)

    fun patch(manifestBytes: ByteArray, patch: ManifestPatch): Result {
        val manifest = AndroidManifestBlock.load(ByteArrayInputStream(manifestBytes))
        val oldPackage = manifest.packageName ?: error("Manifestte paket adı yok")
        val replaced = ArrayList<String>()

        // 1) Eski paket adını içeren bütün metin değerlerini değiştir (sınıf adları hariç).
        if (oldPackage != patch.packageName) {
            val elements = ArrayList<ResXmlElement>()
            manifest.manifestElement?.let { root ->
                elements += root
                val iterator = root.recursiveElements()
                while (iterator.hasNext()) {
                    val element = iterator.next() as ResXmlElement
                    if (element !== root) elements += element
                }
            }
            for (element in elements) {
                val elementName = element.name ?: continue
                for (i in 0 until element.attributeCount) {
                    val attribute: ResXmlAttribute = element.getAttributeAt(i)
                    if (attribute.valueType != ValueType.STRING) continue
                    val attributeName = attribute.name ?: continue
                    if (elementName == "manifest" && attributeName == "package") continue
                    if (ManifestRules.isClassReference(elementName, attributeName)) continue
                    val value = attribute.valueAsString ?: continue
                    val updated = ManifestRules.replacePackage(value, oldPackage, patch.packageName)
                    if (updated != value) {
                        attribute.setValueAsString(updated)
                        replaced += "$elementName@$attributeName: $value -> $updated"
                    }
                }
            }
        }

        // 2) Paket adı, etiket ve sürüm bilgileri.
        manifest.packageName = patch.packageName
        manifest.setApplicationLabel(patch.label)
        manifest.versionCode = patch.versionCode
        manifest.versionName = patch.versionName

        manifest.refreshFull()
        return Result(manifest.bytes, oldPackage, replaced)
    }

    fun read(manifestBytes: ByteArray): ManifestSummary {
        val manifest = AndroidManifestBlock.load(ByteArrayInputStream(manifestBytes))
        val strings = ArrayList<String>()
        manifest.manifestElement?.let { root ->
            val all = ArrayList<ResXmlElement>()
            all += root
            val iterator = root.recursiveElements()
            while (iterator.hasNext()) {
                val element = iterator.next() as ResXmlElement
                if (element !== root) all += element
            }
            for (element in all) {
                for (i in 0 until element.attributeCount) {
                    val attribute = element.getAttributeAt(i)
                    if (attribute.valueType == ValueType.STRING) {
                        attribute.valueAsString?.let { strings += "${element.name}@${attribute.name}=$it" }
                    }
                }
            }
        }
        return ManifestSummary(
            packageName = manifest.packageName ?: "",
            label = manifest.applicationLabelString,
            versionCode = manifest.versionCode,
            versionName = manifest.versionName,
            stringValues = strings,
        )
    }

    /** resources.arsc içindeki paket adını günceller. */
    fun patchResourceTable(arscBytes: ByteArray, oldPackage: String, newPackage: String): ByteArray {
        val table = TableBlock.load(ByteArrayInputStream(arscBytes))
        var changed = false
        for (packageBlock in table.listPackages()) {
            if (packageBlock.name == oldPackage) {
                packageBlock.name = newPackage
                changed = true
            }
        }
        if (!changed) {
            // Şablonda tek paket bulunur; adı farklıysa yine de uygulama paketini güncelle.
            table.listPackages().firstOrNull { it.id == 0x7f }?.let {
                it.name = newPackage
                changed = true
            }
        }
        table.refreshFull()
        return table.bytes
    }

    fun readResourceTablePackages(arscBytes: ByteArray): List<String> {
        val table = TableBlock.load(ByteArrayInputStream(arscBytes))
        return table.listPackages().map { it.name }
    }

    /**
     * resources.arsc içinden ic_launcher ikonunun PNG dosya yollarını ve yoğunluklarını (dpi) bulur.
     * Sürüm derlemelerinde AGP dosya yollarını kısaltır (ör. res/mipmap-hdpi/ic_launcher.png -> res/Xy.png),
     * bu yüzden yollar kaynak tablosundan okunur.
     */
    fun launcherIconPaths(arscBytes: ByteArray, iconName: String = "ic_launcher"): Map<String, Int> {
        val table = TableBlock.load(ByteArrayInputStream(arscBytes))
        val result = LinkedHashMap<String, Int>()
        for (packageBlock in table.listPackages()) {
            for (type in listOf("mipmap", "drawable")) {
                val entries = packageBlock.getEntries(type, iconName) ?: continue
                while (entries.hasNext()) {
                    val entry = entries.next() ?: continue
                    if (entry.isNull || entry.isComplex || entry.valueType != ValueType.STRING) continue
                    val path = entry.valueAsString ?: continue
                    if (!path.endsWith(".png")) continue
                    result[path] = entry.resConfig?.densityValue ?: 0
                }
            }
        }
        return result
    }
}

package com.apkatolyesi.core.manifest

import com.android.aapt.Resources

/**
 * AAB içindeki protobuf biçimli (aapt.pb.XmlNode) manifesti ve resources.pb dosyasını düzenler.
 * Sayısal özniteliklerde hem metin değeri (value) hem derlenmiş değer (compiled_item) güncellenir.
 */
object ProtoManifestEditor {

    class Result(val bytes: ByteArray, val oldPackage: String, val replacedValues: List<String>)

    fun patch(manifestBytes: ByteArray, patch: ManifestPatch): Result {
        val root = Resources.XmlNode.parseFrom(manifestBytes)
        require(root.hasElement() && root.element.name == "manifest") { "Kök öğe <manifest> değil" }
        val oldPackage = root.element.attributeList.firstOrNull { it.namespaceUri.isEmpty() && it.name == "package" }?.value
            ?: error("Manifestte paket adı yok")
        val replaced = ArrayList<String>()
        val patched = patchNode(root, parentName = null, oldPackage = oldPackage, patch = patch, replaced = replaced)
        return Result(patched.toByteArray(), oldPackage, replaced)
    }

    private fun patchNode(
        node: Resources.XmlNode,
        parentName: String?,
        oldPackage: String,
        patch: ManifestPatch,
        replaced: MutableList<String>,
    ): Resources.XmlNode {
        if (!node.hasElement()) return node
        val element = node.element.toBuilder()
        val name = element.name
        for (i in 0 until element.attributeCount) {
            val attribute = element.getAttribute(i)
            val updated = patchAttribute(name, parentName, attribute, oldPackage, patch, replaced)
            if (updated !== attribute) element.setAttribute(i, updated)
        }
        if (name == "application" && element.attributeList.none { isAndroidAttr(it, "label", ManifestRules.ATTR_LABEL) }) {
            element.addAttribute(
                Resources.XmlAttribute.newBuilder()
                    .setNamespaceUri(ManifestRules.ANDROID_NS)
                    .setName("label")
                    .setResourceId(ManifestRules.ATTR_LABEL)
                    .setValue(patch.label)
                    .setCompiledItem(stringItem(patch.label)),
            )
        }
        for (i in 0 until element.childCount) {
            element.setChild(i, patchNode(element.getChild(i), name, oldPackage, patch, replaced))
        }
        return node.toBuilder().setElement(element).build()
    }

    private fun patchAttribute(
        elementName: String,
        parentName: String?,
        attribute: Resources.XmlAttribute,
        oldPackage: String,
        patch: ManifestPatch,
        replaced: MutableList<String>,
    ): Resources.XmlAttribute {
        if (elementName == "manifest") {
            when {
                attribute.namespaceUri.isEmpty() && attribute.name == "package" ->
                    return attribute.toBuilder().setValue(patch.packageName).also { b ->
                        if (b.hasCompiledItem() && b.compiledItem.hasStr()) b.setCompiledItem(stringItem(patch.packageName))
                    }.build()
                isAndroidAttr(attribute, "versionCode", ManifestRules.ATTR_VERSION_CODE) ->
                    return attribute.toBuilder()
                        .setValue(patch.versionCode.toString())
                        .setCompiledItem(
                            Resources.Item.newBuilder().setPrim(
                                Resources.Primitive.newBuilder().setIntDecimalValue(patch.versionCode),
                            ),
                        )
                        .build()
                isAndroidAttr(attribute, "versionName", ManifestRules.ATTR_VERSION_NAME) ->
                    return replaceString(attribute, patch.versionName)
            }
        }
        if (elementName == "application" && parentName == "manifest" && isAndroidAttr(attribute, "label", ManifestRules.ATTR_LABEL)) {
            return replaceString(attribute, patch.label)
        }
        if (oldPackage == patch.packageName) return attribute
        if (ManifestRules.isClassReference(elementName, attribute.name)) return attribute
        val value = attribute.value
        val newValue = ManifestRules.replacePackage(value, oldPackage, patch.packageName)
        val compiled = attribute.compiledItem
        val hasCompiledString = attribute.hasCompiledItem() && compiled.hasStr()
        val compiledValue = if (hasCompiledString) compiled.str.value else null
        val newCompiledValue = compiledValue?.let { ManifestRules.replacePackage(it, oldPackage, patch.packageName) }
        if (newValue == value && newCompiledValue == compiledValue) return attribute
        replaced += "$elementName@${attribute.name}: $value -> $newValue"
        val builder = attribute.toBuilder().setValue(newValue)
        if (newCompiledValue != null) builder.setCompiledItem(stringItem(newCompiledValue))
        return builder.build()
    }

    private fun replaceString(attribute: Resources.XmlAttribute, text: String): Resources.XmlAttribute {
        val builder = attribute.toBuilder().setValue(text)
        if (attribute.hasCompiledItem()) {
            // Kaynağa (@string/...) işaret eden bir değer düz metinle değiştirildiğinde derlenmiş değer de metin olur.
            builder.setCompiledItem(stringItem(text))
        }
        return builder.build()
    }

    private fun stringItem(text: String): Resources.Item =
        Resources.Item.newBuilder().setStr(Resources.String.newBuilder().setValue(text)).build()

    private fun isAndroidAttr(attribute: Resources.XmlAttribute, name: String, id: Int): Boolean =
        attribute.name == name && (attribute.namespaceUri == ManifestRules.ANDROID_NS || attribute.resourceId == id)

    fun read(manifestBytes: ByteArray): ManifestSummary {
        val root = Resources.XmlNode.parseFrom(manifestBytes)
        val element = root.element
        val pkg = element.attributeList.firstOrNull { it.namespaceUri.isEmpty() && it.name == "package" }?.value ?: ""
        val versionCodeAttr = element.attributeList.firstOrNull { isAndroidAttr(it, "versionCode", ManifestRules.ATTR_VERSION_CODE) }
        val versionCode = versionCodeAttr?.let {
            if (it.hasCompiledItem() && it.compiledItem.hasPrim()) it.compiledItem.prim.intDecimalValue else it.value.toIntOrNull()
        }
        val versionName = element.attributeList.firstOrNull { isAndroidAttr(it, "versionName", ManifestRules.ATTR_VERSION_NAME) }?.value
        val application = element.childList.firstOrNull { it.hasElement() && it.element.name == "application" }?.element
        val label = application?.attributeList?.firstOrNull { isAndroidAttr(it, "label", ManifestRules.ATTR_LABEL) }?.value
        val strings = ArrayList<String>()
        collectStrings(root, strings)
        return ManifestSummary(pkg, label, versionCode, versionName, strings)
    }

    /** Sürüm kodunun metin ve derlenmiş değerlerinin tutarlı olup olmadığını döndürür. */
    fun versionCodeConsistent(manifestBytes: ByteArray): Boolean {
        val element = Resources.XmlNode.parseFrom(manifestBytes).element
        val attr = element.attributeList.firstOrNull { isAndroidAttr(it, "versionCode", ManifestRules.ATTR_VERSION_CODE) } ?: return false
        if (!attr.hasCompiledItem() || !attr.compiledItem.hasPrim()) return false
        return attr.value.toIntOrNull() == attr.compiledItem.prim.intDecimalValue
    }

    private fun collectStrings(node: Resources.XmlNode, out: MutableList<String>) {
        if (!node.hasElement()) return
        val element = node.element
        for (attribute in element.attributeList) out += "${element.name}@${attribute.name}=${attribute.value}"
        for (child in element.childList) collectStrings(child, out)
    }

    /** resources.pb içindeki package_name alanını günceller. */
    fun patchResourceTable(resourcesPb: ByteArray, oldPackage: String, newPackage: String): ByteArray {
        val table = Resources.ResourceTable.parseFrom(resourcesPb).toBuilder()
        var changed = false
        for (i in 0 until table.packageCount) {
            val pkg = table.getPackage(i)
            if (pkg.packageName == oldPackage || (!changed && i == table.packageCount - 1 && table.packageCount == 1)) {
                table.setPackage(i, pkg.toBuilder().setPackageName(newPackage))
                changed = true
            }
        }
        return table.build().toByteArray()
    }

    fun readResourceTablePackages(resourcesPb: ByteArray): List<String> =
        Resources.ResourceTable.parseFrom(resourcesPb).packageList.map { it.packageName }
}

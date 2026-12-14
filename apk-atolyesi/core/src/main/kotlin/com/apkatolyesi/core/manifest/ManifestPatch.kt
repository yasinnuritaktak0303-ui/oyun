package com.apkatolyesi.core.manifest

/** Manifestte yapılacak değişiklikler. */
data class ManifestPatch(
    val packageName: String,
    val label: String,
    val versionCode: Int,
    val versionName: String,
)

/** Manifestin düzenlemeden sonra okunan özeti (doğrulama için). */
data class ManifestSummary(
    val packageName: String,
    val label: String?,
    val versionCode: Int?,
    val versionName: String?,
    val stringValues: List<String>,
)

internal object ManifestRules {
    const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    const val ATTR_LABEL = 0x01010001
    const val ATTR_NAME = 0x01010003
    const val ATTR_VERSION_CODE = 0x0101021b
    const val ATTR_VERSION_NAME = 0x0101021c

    /** Sınıf adı taşıyan öğeler: bunların android:name değeri dex içindeki sınıfı gösterir, değiştirilmez. */
    private val COMPONENT_ELEMENTS = setOf(
        "application", "activity", "activity-alias", "service", "receiver", "provider", "instrumentation",
    )

    /** Sınıf adı taşıyan ve bu yüzden paket adı değişiminden etkilenmemesi gereken öznitelikler. */
    private val CLASS_ATTRIBUTES = setOf(
        "targetActivity", "backupAgent", "manageSpaceActivity", "appComponentFactory",
        "zygotePreloadName", "parentActivityName",
    )

    fun isClassReference(elementName: String, attributeName: String): Boolean {
        if (attributeName == "name" && elementName in COMPONENT_ELEMENTS) return true
        return attributeName in CLASS_ATTRIBUTES
    }

    /** Eski paket adını yenisiyle değiştirir; yalnızca tam paket adı ya da "eski." ile başlayan parçalar. */
    fun replacePackage(value: String, oldPackage: String, newPackage: String): String {
        if (!value.contains(oldPackage)) return value
        val pattern = Regex("(?<![A-Za-z0-9_])" + Regex.escape(oldPackage) + "(?![A-Za-z0-9_])")
        return pattern.replace(value) { newPackage }
    }
}

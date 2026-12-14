package com.apkatolyesi.core.build

/** Derleme adımları. Arayüz her adımın başlığını strings.xml'den alır. */
enum class BuildStep {
    PREPARE,
    REPLACE_WEB_FILES,
    PATCH_MANIFEST,
    PATCH_RESOURCES,
    REPLACE_ICONS,
    REMOVE_OLD_SIGNATURE,
    ALIGN,
    WRITE_ARCHIVE,
    SIGN,
    VERIFY,
}

val APK_STEPS = listOf(
    BuildStep.PREPARE,
    BuildStep.REPLACE_WEB_FILES,
    BuildStep.PATCH_MANIFEST,
    BuildStep.PATCH_RESOURCES,
    BuildStep.REPLACE_ICONS,
    BuildStep.REMOVE_OLD_SIGNATURE,
    BuildStep.ALIGN,
    BuildStep.SIGN,
    BuildStep.VERIFY,
)

val AAB_STEPS = listOf(
    BuildStep.PREPARE,
    BuildStep.REPLACE_WEB_FILES,
    BuildStep.PATCH_MANIFEST,
    BuildStep.PATCH_RESOURCES,
    BuildStep.REPLACE_ICONS,
    BuildStep.REMOVE_OLD_SIGNATURE,
    BuildStep.WRITE_ARCHIVE,
    BuildStep.SIGN,
    BuildStep.VERIFY,
)

/** Derleme ilerlemesini dinler. Tüm çağrılar derlemeyi yürüten iş parçacığından yapılır. */
interface BuildListener {
    fun onStepStarted(step: BuildStep) {}
    fun onStepFinished(step: BuildStep) {}
    fun onProgress(fraction: Float) {}
    fun onLog(message: String) {}

    companion object {
        val NONE = object : BuildListener {}
    }
}

/** Hata türleri. Arayüz bunları anlaşılır Türkçe metinlere çevirir. */
enum class BuildErrorKind {
    TEMPLATE_MISSING,
    TEMPLATE_CORRUPT,
    NO_INDEX_HTML,
    MANIFEST_PATCH_FAILED,
    RESOURCES_PATCH_FAILED,
    ICON_FAILED,
    ALIGNMENT_FAILED,
    SIGNING_FAILED,
    VERIFICATION_FAILED,
    FILE_TOO_LARGE,
    OUT_OF_SPACE,
    CANCELLED,
    UNKNOWN,
}

class BuildException(
    val step: BuildStep,
    val kind: BuildErrorKind,
    val detail: String,
    cause: Throwable? = null,
) : Exception("[$step/$kind] $detail", cause)

/** Derleme sonucu. */
data class BuildOutput(
    val file: java.io.File,
    val sizeBytes: Long,
    val fileSha256: String,
    val certificateSha256: String,
    val packageName: String,
    val versionCode: Int,
    val versionName: String,
)

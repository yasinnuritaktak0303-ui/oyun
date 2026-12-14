package com.apkatolyesi.app.ui.common

import androidx.annotation.StringRes
import com.apkatolyesi.app.R
import com.apkatolyesi.app.data.Artifact
import com.apkatolyesi.app.data.BuildPrecheckError
import com.apkatolyesi.app.data.ImportException
import com.apkatolyesi.app.data.KeyImportException
import com.apkatolyesi.core.build.BuildErrorKind
import com.apkatolyesi.core.build.BuildStep
import com.apkatolyesi.core.model.PackageNameError
import com.apkatolyesi.core.play.PlayErrorKind
import com.apkatolyesi.core.play.PlayStep

/** Çekirdek modüldeki hata ve adım türlerini Türkçe metin kaynaklarına çevirir. */
object Messages {

    @StringRes
    fun packageError(error: PackageNameError): Int = when (error) {
        PackageNameError.EMPTY -> R.string.pkg_error_empty
        PackageNameError.TOO_LONG -> R.string.pkg_error_too_long
        PackageNameError.NEEDS_TWO_SEGMENTS -> R.string.pkg_error_two_segments
        PackageNameError.EMPTY_SEGMENT -> R.string.pkg_error_empty_segment
        PackageNameError.SEGMENT_STARTS_WITH_DIGIT -> R.string.pkg_error_digit
        PackageNameError.INVALID_CHARACTER -> R.string.pkg_error_invalid_char
        PackageNameError.RESERVED_WORD -> R.string.pkg_error_reserved_word
        PackageNameError.EXAMPLE_PREFIX -> R.string.pkg_error_example
        PackageNameError.RESERVED_PREFIX -> R.string.pkg_error_reserved_prefix
    }

    @StringRes
    fun buildStep(step: BuildStep): Int = when (step) {
        BuildStep.PREPARE -> R.string.step_prepare
        BuildStep.REPLACE_WEB_FILES -> R.string.step_web_files
        BuildStep.PATCH_MANIFEST -> R.string.step_manifest
        BuildStep.PATCH_RESOURCES -> R.string.step_resources
        BuildStep.REPLACE_ICONS -> R.string.step_icons
        BuildStep.REMOVE_OLD_SIGNATURE -> R.string.step_remove_signature
        BuildStep.ALIGN -> R.string.step_align
        BuildStep.WRITE_ARCHIVE -> R.string.step_write_archive
        BuildStep.SIGN -> R.string.step_sign
        BuildStep.VERIFY -> R.string.step_verify
    }

    @StringRes
    fun buildError(kind: BuildErrorKind): Int = when (kind) {
        BuildErrorKind.TEMPLATE_MISSING -> R.string.build_error_template_missing
        BuildErrorKind.TEMPLATE_CORRUPT -> R.string.build_error_template_corrupt
        BuildErrorKind.NO_INDEX_HTML -> R.string.build_error_no_index
        BuildErrorKind.MANIFEST_PATCH_FAILED -> R.string.build_error_manifest
        BuildErrorKind.RESOURCES_PATCH_FAILED -> R.string.build_error_resources
        BuildErrorKind.ICON_FAILED -> R.string.build_error_icon
        BuildErrorKind.ALIGNMENT_FAILED -> R.string.build_error_alignment
        BuildErrorKind.SIGNING_FAILED -> R.string.build_error_signing
        BuildErrorKind.VERIFICATION_FAILED -> R.string.build_error_verification
        BuildErrorKind.FILE_TOO_LARGE -> R.string.build_error_too_large
        BuildErrorKind.OUT_OF_SPACE -> R.string.build_error_no_space
        BuildErrorKind.CANCELLED -> R.string.build_error_cancelled
        BuildErrorKind.UNKNOWN -> R.string.build_error_unknown
    }

    @StringRes
    fun precheck(error: BuildPrecheckError): Int = when (error) {
        is BuildPrecheckError.InvalidPackage -> R.string.precheck_invalid_package
        BuildPrecheckError.EmptyName -> R.string.precheck_empty_name
        BuildPrecheckError.VersionCodeLimit -> R.string.precheck_version_code
        BuildPrecheckError.NoIndexHtml -> R.string.build_error_no_index
        BuildPrecheckError.TemplateMissing -> R.string.build_error_template_missing
    }

    @StringRes
    fun artifact(artifact: Artifact): Int = when (artifact) {
        Artifact.APK -> R.string.artifact_apk
        Artifact.AAB -> R.string.artifact_aab
    }

    @StringRes
    fun importError(reason: ImportException.Reason): Int = when (reason) {
        ImportException.Reason.NOT_HTML -> R.string.import_error_not_html
        ImportException.Reason.NO_INDEX_HTML -> R.string.import_error_no_index
        ImportException.Reason.ZIP_CORRUPT -> R.string.import_error_zip_corrupt
        ImportException.Reason.ZIP_UNSAFE_PATH -> R.string.import_error_zip_unsafe
        ImportException.Reason.TOO_LARGE -> R.string.import_error_too_large
        ImportException.Reason.READ_FAILED -> R.string.import_error_read
    }

    @StringRes
    fun keyImportError(reason: KeyImportException.Reason): Int = when (reason) {
        KeyImportException.Reason.WRONG_PASSWORD -> R.string.key_import_wrong_password
        KeyImportException.Reason.ALIAS_REQUIRED -> R.string.key_import_alias_required
        KeyImportException.Reason.UNSUPPORTED -> R.string.key_import_unsupported
        KeyImportException.Reason.READ_FAILED -> R.string.key_import_read_failed
    }

    @StringRes
    fun playError(kind: PlayErrorKind): Int = when (kind) {
        PlayErrorKind.INVALID_CREDENTIALS -> R.string.play_error_credentials
        PlayErrorKind.PERMISSION_DENIED -> R.string.play_error_permission
        PlayErrorKind.APP_NOT_FOUND -> R.string.play_error_app_not_found
        PlayErrorKind.VERSION_CODE_USED -> R.string.play_error_version_code
        PlayErrorKind.WRONG_SIGNING_KEY -> R.string.play_error_signing_key
        PlayErrorKind.DRAFT_APP_ONLY_DRAFT_RELEASES -> R.string.play_error_draft_app
        PlayErrorKind.PACKAGE_NAME_MISMATCH -> R.string.play_error_package
        PlayErrorKind.API_NOT_ENABLED -> R.string.play_error_api_disabled
        PlayErrorKind.INVALID_BUNDLE -> R.string.play_error_bundle
        PlayErrorKind.QUOTA -> R.string.play_error_quota
        PlayErrorKind.NETWORK -> R.string.play_error_network
        PlayErrorKind.UNKNOWN -> R.string.play_error_unknown
    }

    @StringRes
    fun playStep(step: PlayStep): Int = when (step) {
        PlayStep.AUTH -> R.string.play_step_auth
        PlayStep.EDIT_INSERT -> R.string.play_step_edit
        PlayStep.BUNDLE_UPLOAD -> R.string.play_step_upload
        PlayStep.TRACK_UPDATE -> R.string.play_step_track
        PlayStep.COMMIT -> R.string.play_step_commit
    }
}

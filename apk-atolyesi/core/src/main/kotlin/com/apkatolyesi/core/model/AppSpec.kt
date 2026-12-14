package com.apkatolyesi.core.model

/** Şablon uygulamanın ekran yönü. */
enum class Orientation(val jsonValue: String) {
    LANDSCAPE("landscape"),
    PORTRAIT("portrait"),
    AUTO("auto");

    companion object {
        fun fromJson(value: String?): Orientation = entries.firstOrNull { it.jsonValue == value } ?: AUTO
    }
}

/** Geri tuşuna basıldığında şablon uygulamanın davranışı. */
enum class BackBehavior(val jsonValue: String) {
    NAVIGATE_BACK("back"),
    CONFIRM_EXIT("confirm"),
    DISABLED("disabled");

    companion object {
        fun fromJson(value: String?): BackBehavior = entries.firstOrNull { it.jsonValue == value } ?: NAVIGATE_BACK
    }
}

/** assets/app_config.json dosyasına yazılan, şablonun çalışma zamanı ayarları. */
data class ShellConfig(
    val orientation: Orientation = Orientation.AUTO,
    val fullscreen: Boolean = false,
    val keepScreenOn: Boolean = false,
    val statusBarColor: String = "#000000",
    val backBehavior: BackBehavior = BackBehavior.NAVIGATE_BACK,
) {
    init {
        require(COLOR_REGEX.matches(statusBarColor)) { "Geçersiz renk: $statusBarColor" }
    }

    fun toJson(): String = buildString {
        append("{\n")
        append("  \"orientation\": \"").append(orientation.jsonValue).append("\",\n")
        append("  \"fullscreen\": ").append(fullscreen).append(",\n")
        append("  \"keepScreenOn\": ").append(keepScreenOn).append(",\n")
        append("  \"statusBarColor\": \"").append(statusBarColor).append("\",\n")
        append("  \"backBehavior\": \"").append(backBehavior.jsonValue).append("\"\n")
        append("}\n")
    }

    companion object {
        val COLOR_REGEX = Regex("^#[0-9A-Fa-f]{6}$")
    }
}

/** Derlenecek uygulamanın kimliği ve ayarları. */
data class AppSpec(
    val appName: String,
    val packageName: String,
    val versionCode: Int,
    val versionName: String,
    val config: ShellConfig,
) {
    init {
        require(appName.isNotBlank()) { "Uygulama adı boş olamaz" }
        require(versionCode in 1..VersionRules.MAX_VERSION_CODE) { "Sürüm kodu 1 ile ${VersionRules.MAX_VERSION_CODE} arasında olmalı" }
        require(versionName.isNotBlank()) { "Sürüm adı boş olamaz" }
    }
}

object VersionRules {
    /** Google Play'in kabul ettiği en büyük sürüm kodu. */
    const val MAX_VERSION_CODE = 2_100_000_000

    fun next(current: Int): Int? = if (current >= MAX_VERSION_CODE) null else current + 1
}

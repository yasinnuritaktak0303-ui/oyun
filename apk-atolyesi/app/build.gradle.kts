import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// APK Atölyesi'nin kendi imza anahtarı GitHub Secrets'tan gelir (bkz. .github/workflows/build.yml).
// Secret tanımlı değilse sürüm derlemesi debug anahtarıyla imzalanır.
val releaseKeystorePath: String? = providers.environmentVariable("APK_ATOLYESI_KEYSTORE_PATH").orNull
val releaseKeystorePassword: String? = providers.environmentVariable("APK_ATOLYESI_KEYSTORE_PASSWORD").orNull
val releaseKeyAlias: String? = providers.environmentVariable("APK_ATOLYESI_KEY_ALIAS").orNull
val releaseKeyPassword: String? = providers.environmentVariable("APK_ATOLYESI_KEY_PASSWORD").orNull
val hasReleaseKey = !releaseKeystorePath.isNullOrBlank() && file(releaseKeystorePath!!).isFile &&
    !releaseKeystorePassword.isNullOrBlank() && !releaseKeyAlias.isNullOrBlank()

android {
    namespace = "com.apkatolyesi.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.apkatolyesi.app"
        minSdk = 26
        targetSdk = 36
        versionCode = providers.environmentVariable("APK_ATOLYESI_VERSION_CODE").orNull?.toIntOrNull() ?: 1
        versionName = "1.0.0"
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(releaseKeystorePath!!)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword ?: releaseKeystorePassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = if (hasReleaseKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        // Şablonlar zaten sıkıştırılmış arşivler; yeniden sıkıştırmaya gerek yok.
        noCompress += listOf("apk", "aab")
    }

    packaging {
        resources {
            excludes += listOf(
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE.md",
                "META-INF/LICENSE-notice.md",
                "META-INF/INDEX.LIST",
            )
        }
    }

    lint {
        // ARSCLib, Android çerçevesindeki iki arayüzün (AttributeSet, XmlResourceParser) kopyasını içerir;
        // çalışma zamanında çerçevedeki sürüm kullanıldığı için zararsızdır.
        disable += "DuplicatePlatformClasses"
        abortOnError = false
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
        freeCompilerArgs.addAll(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
        )
    }
}

ksp {
    arg("room.generateKotlin", "true")
}

// Şablon uygulamanın APK ve AAB çıktıları her derlemeden önce assets klasörüne kopyalanır.
tasks.named("preBuild") {
    dependsOn(":shell:copyShellApk", ":shell:copyShellAab")
}

// assets klasörünü okuyabilecek diğer tüm görevler (lint vb.) de kopyalamadan sonra çalışmalı.
tasks.configureEach {
    if (name != "preBuild") mustRunAfter(":shell:copyShellApk", ":shell:copyShellAab")
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.hilt.android)
    implementation(libs.hilt.navigation.compose)
    ksp(libs.hilt.compiler)
    ksp(libs.kotlin.metadata.jvm)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.bouncycastle.bcprov)
    implementation(libs.bouncycastle.bcpkix)
}

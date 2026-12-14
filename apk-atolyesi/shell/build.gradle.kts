import com.android.build.api.artifact.SingleArtifact
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import java.awt.Color
import java.awt.Font
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.apkatolyesi.shell"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.apkatolyesi.shell"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            // Şablon imzasız üretilir; APK Atölyesi her uygulamayı kendi anahtarıyla imzalar.
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        // Dosya yolları kısaltılmasın: APK Atölyesi ikonları res/mipmap-*/ic_launcher.png yolundan bulur.
        noCompress += listOf("png")
    }

    buildFeatures {
        buildConfig = false
        resValues = false
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

/**
 * Şablonun varsayılan ikonlarını derleme sırasında üretir; depoda ikili dosya tutmaya gerek kalmaz.
 * Sadece mipmap-mdpi/hdpi/xhdpi/xxhdpi/xxxhdpi klasörlerinde ic_launcher.png bulunur (adaptive icon yok).
 */
abstract class GenerateShellIconsTask : DefaultTask() {
    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        System.setProperty("java.awt.headless", "true")
        val sizes = mapOf("mdpi" to 48, "hdpi" to 72, "xhdpi" to 96, "xxhdpi" to 144, "xxxhdpi" to 192)
        val root = outputDir.get().asFile
        root.deleteRecursively()
        for ((density, size) in sizes) {
            val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
            val g = image.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.paint = GradientPaint(0f, 0f, Color(0x3949AB), size.toFloat(), size.toFloat(), Color(0x00897B))
            g.fillRoundRect(0, 0, size, size, size / 3, size / 3)
            g.color = Color.WHITE
            g.font = Font(Font.SANS_SERIF, Font.BOLD, (size * 0.55).toInt())
            val metrics = g.fontMetrics
            val text = "A"
            g.drawString(text, (size - metrics.stringWidth(text)) / 2, (size - metrics.height) / 2 + metrics.ascent)
            g.dispose()
            val dir = root.resolve("mipmap-$density").apply { mkdirs() }
            ImageIO.write(image, "png", dir.resolve("ic_launcher.png"))
        }
    }
}

val generateShellIcons = tasks.register<GenerateShellIconsTask>("generateShellIcons") {
    outputDir.set(layout.buildDirectory.dir("generated/shellIcons/res"))
}

val appAssetsDir = rootProject.layout.projectDirectory.dir("app/src/main/assets")

val copyShellApk = tasks.register<Copy>("copyShellApk") {
    group = "apk atolyesi"
    description = ":shell:assembleRelease çıktısını app/src/main/assets/shell.apk olarak kopyalar."
    into(appAssetsDir)
    rename { "shell.apk" }
}

val copyShellAab = tasks.register<Copy>("copyShellAab") {
    group = "apk atolyesi"
    description = ":shell:bundleRelease çıktısını app/src/main/assets/shell.aab olarak kopyalar."
    into(appAssetsDir)
    rename { "shell.aab" }
}

androidComponents {
    onVariants { variant ->
        variant.sources.res?.addGeneratedSourceDirectory(generateShellIcons, GenerateShellIconsTask::outputDir)
    }
    onVariants(selector().withBuildType("release")) { variant ->
        val apkDir = variant.artifacts.get(SingleArtifact.APK)
        val bundle = variant.artifacts.get(SingleArtifact.BUNDLE)
        copyShellApk.configure {
            from(apkDir) { include("*.apk") }
        }
        copyShellAab.configure {
            from(bundle)
        }
    }
}

tasks.matching { it.name == "assembleRelease" }.configureEach { finalizedBy(copyShellApk) }
tasks.matching { it.name == "bundleRelease" }.configureEach { finalizedBy(copyShellAab) }

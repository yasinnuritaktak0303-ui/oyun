import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.protobuf)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

protobuf {
    protoc {
        artifact = libs.protobuf.protoc.get().toString()
    }
    generateProtoTasks {
        all().configureEach {
            builtins {
                named("java") {
                    option("lite")
                }
            }
        }
    }
}

// bundletool yalnızca testlerde, ayrı bir JVM sürecinde çalıştırılır.
// Kendi protobuf ve Guava sürümlerini getirdiği için test sınıf yoluna karıştırılmaz.
val bundletool: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    implementation(libs.arsclib)
    implementation(libs.apksig)
    implementation(libs.bouncycastle.bcprov)
    implementation(libs.bouncycastle.bcpkix)
    implementation(libs.protobuf.javalite)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    bundletool(libs.bundletool)
}

val shellAssetsDir = rootProject.layout.projectDirectory.dir("app/src/main/assets")

tasks.test {
    useJUnit()
    rootProject.findProject(":shell")?.let { shell ->
        mustRunAfter("${shell.path}:copyShellApk", "${shell.path}:copyShellAab")
    }
    val shellApk = shellAssetsDir.file("shell.apk").asFile
    val shellAab = shellAssetsDir.file("shell.aab").asFile
    inputs.files(bundletool).withPropertyName("bundletoolClasspath")
    inputs.files(shellApk).withPropertyName("shellApk")
    inputs.files(shellAab).withPropertyName("shellAab")
    val bundletoolFiles: FileCollection = bundletool
    systemProperty("apkatolyesi.shellApk", shellApk.absolutePath)
    systemProperty("apkatolyesi.shellAab", shellAab.absolutePath)
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf("-Dapkatolyesi.bundletoolClasspath=${bundletoolFiles.asPath}")
    })
    systemProperty("apkatolyesi.outputDir", layout.buildDirectory.dir("test-output").get().asFile.absolutePath)
    systemProperty("java.awt.headless", "true")
    maxHeapSize = "2g"
    testLogging {
        events("passed", "failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showStandardStreams = true
    }
}

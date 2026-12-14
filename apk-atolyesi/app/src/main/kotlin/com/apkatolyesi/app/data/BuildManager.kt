package com.apkatolyesi.app.data

import android.content.Context
import com.apkatolyesi.app.data.db.ProjectEntity
import com.apkatolyesi.app.util.IconFiles
import com.apkatolyesi.core.build.AAB_STEPS
import com.apkatolyesi.core.build.APK_STEPS
import com.apkatolyesi.core.build.AabBuilder
import com.apkatolyesi.core.build.ApkBuilder
import com.apkatolyesi.core.build.BuildErrorKind
import com.apkatolyesi.core.build.BuildException
import com.apkatolyesi.core.build.BuildListener
import com.apkatolyesi.core.build.BuildOutput
import com.apkatolyesi.core.build.BuildStep
import com.apkatolyesi.core.build.CancellationCheck
import com.apkatolyesi.core.build.PackagingInput
import com.apkatolyesi.core.model.AppSpec
import com.apkatolyesi.core.model.DirectoryWebContent
import com.apkatolyesi.core.model.PackageNames
import com.apkatolyesi.core.model.VersionRules
import com.apkatolyesi.core.model.PackageNameError
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

enum class BuildTarget { APK, AAB, BOTH }

enum class Artifact { APK, AAB }

enum class StepStatus { PENDING, RUNNING, DONE, FAILED }

data class StepState(val artifact: Artifact, val step: BuildStep, val status: StepStatus)

/** Derleme öncesi denetimlerde bulunan sorunlar. */
sealed interface BuildPrecheckError {
    data class InvalidPackage(val error: PackageNameError) : BuildPrecheckError
    data object EmptyName : BuildPrecheckError
    data object VersionCodeLimit : BuildPrecheckError
    data object NoIndexHtml : BuildPrecheckError
    data object TemplateMissing : BuildPrecheckError
}

data class BuildFailure(
    val artifact: Artifact?,
    val step: BuildStep?,
    val kind: BuildErrorKind?,
    val precheck: BuildPrecheckError?,
    val detail: String,
)

data class BuildState(
    val projectId: Long = 0,
    val running: Boolean = false,
    val finished: Boolean = false,
    val target: BuildTarget = BuildTarget.APK,
    val steps: List<StepState> = emptyList(),
    val progress: Float = 0f,
    val log: List<String> = emptyList(),
    val failure: BuildFailure? = null,
    val apk: BuildOutput? = null,
    val aab: BuildOutput? = null,
    val versionCode: Int = 0,
)

/**
 * Derlemeleri uygulama ömrü boyunca yaşayan bir kapsamda (ekran döndürmeden etkilenmeden) yürütür.
 * Tüm ağır işler Dispatchers.IO üzerinde, zip işlemleri akış olarak yapılır.
 */
@Singleton
class BuildManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val projects: ProjectRepository,
    private val keys: KeyRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(BuildState())
    val state: StateFlow<BuildState> = _state.asStateFlow()
    private var job: Job? = null
    private val cancelled = AtomicBoolean(false)

    fun start(projectId: Long, target: BuildTarget) {
        if (_state.value.running) return
        cancelled.set(false)
        val steps = buildList {
            if (target != BuildTarget.AAB) APK_STEPS.forEach { add(StepState(Artifact.APK, it, StepStatus.PENDING)) }
            if (target != BuildTarget.APK) AAB_STEPS.forEach { add(StepState(Artifact.AAB, it, StepStatus.PENDING)) }
        }
        _state.value = BuildState(projectId = projectId, running = true, target = target, steps = steps)
        job = scope.launch { runBuild(projectId, target) }
    }

    fun cancel() {
        cancelled.set(true)
    }

    fun reset() {
        if (!_state.value.running) _state.value = BuildState()
    }

    private fun log(message: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date())
        _state.update { s ->
            val lines = if (s.log.size >= MAX_LOG_LINES) s.log.drop(s.log.size - MAX_LOG_LINES + 1) else s.log
            s.copy(log = lines + "[$time] $message")
        }
    }

    private fun setStep(artifact: Artifact, step: BuildStep, status: StepStatus) {
        _state.update { s ->
            s.copy(steps = s.steps.map { if (it.artifact == artifact && it.step == step) it.copy(status = status) else it })
        }
    }

    private fun listenerFor(artifact: Artifact, weightStart: Float, weight: Float) = object : BuildListener {
        override fun onStepStarted(step: BuildStep) {
            setStep(artifact, step, StepStatus.RUNNING)
            log("▶ ${artifact.name}: ${step.name}")
        }

        override fun onStepFinished(step: BuildStep) = setStep(artifact, step, StepStatus.DONE)

        override fun onProgress(fraction: Float) {
            _state.update { it.copy(progress = (weightStart + fraction * weight).coerceIn(0f, 1f)) }
        }

        override fun onLog(message: String) = log(message)
    }

    private suspend fun runBuild(projectId: Long, target: BuildTarget) {
        var currentArtifact: Artifact? = null
        try {
            val project = projects.get(projectId) ?: throw IllegalStateException("Proje bulunamadı")
            precheck(project)?.let { error ->
                fail(BuildFailure(null, null, null, error, ""))
                return
            }
            val versionCode = project.versionCode
            _state.update { it.copy(versionCode = versionCode) }
            log("Proje: ${project.name} (${project.packageName}) sürüm ${project.versionName} / kod $versionCode")

            keys.ensureKeys()
            val spec = AppSpec(project.name.trim(), project.packageName, versionCode, project.versionName.trim(), project.shellConfig())
            val web = DirectoryWebContent(projects.wwwDir(projectId))
            val icon = withContext(Dispatchers.IO) {
                IconFiles.renderer(projects.iconFile(projectId), project.hasCustomIcon, project.name, project.iconColor)
            }
            val outDir = projects.outputDir(projectId)
            val baseName = "${PackageNames.slug(project.name).ifEmpty { "uygulama" }}-${project.versionName.trim().replace(Regex("[^A-Za-z0-9._-]"), "_")}-$versionCode"
            val work = File(context.cacheDir, "build-$projectId").apply { deleteRecursively(); mkdirs() }
            val cancellation = CancellationCheck { cancelled.get() }
            val both = target == BuildTarget.BOTH

            var apkOutput: BuildOutput? = null
            var aabOutput: BuildOutput? = null
            withContext(Dispatchers.IO) {
                if (target != BuildTarget.AAB) {
                    currentArtifact = Artifact.APK
                    val template = copyAsset("shell.apk", File(work, "shell.apk"))
                    val key = keys.load(KeyType.APK_SIGNING)
                    val output = File(outDir, "$baseName.apk")
                    apkOutput = ApkBuilder(listenerFor(Artifact.APK, 0f, if (both) 0.5f else 1f), cancellation)
                        .build(template, File(work, "apk"), output, PackagingInput(spec, web, icon, key))
                    _state.update { it.copy(apk = apkOutput) }
                    log("APK hazır: ${output.name}")
                }
                if (target != BuildTarget.APK) {
                    currentArtifact = Artifact.AAB
                    val template = copyAsset("shell.aab", File(work, "shell.aab"))
                    val key = keys.load(KeyType.PLAY_UPLOAD)
                    val output = File(outDir, "$baseName.aab")
                    aabOutput = AabBuilder(listenerFor(Artifact.AAB, if (both) 0.5f else 0f, if (both) 0.5f else 1f), cancellation)
                        .build(template, File(work, "aab"), output, PackagingInput(spec, web, icon, key))
                    _state.update { it.copy(aab = aabOutput) }
                    log("AAB hazır: ${output.name}")
                }
            }
            work.deleteRecursively()

            // Sürüm kodu her başarılı derlemede 1 artar.
            val latest = projects.get(projectId) ?: project
            projects.update(
                latest.copy(
                    lastBuiltVersionCode = versionCode,
                    versionCode = VersionRules.next(versionCode) ?: versionCode,
                    lastBuildAt = System.currentTimeMillis(),
                    lastApkPath = apkOutput?.file?.absolutePath ?: latest.lastApkPath,
                    lastAabPath = aabOutput?.file?.absolutePath ?: latest.lastAabPath,
                ),
            )
            log("Derleme tamamlandı. Sonraki sürüm kodu: ${VersionRules.next(versionCode) ?: versionCode}")
            _state.update { it.copy(running = false, finished = true, progress = 1f) }
        } catch (e: BuildException) {
            currentArtifact?.let { setStep(it, e.step, StepStatus.FAILED) }
            log("HATA (${e.step}/${e.kind}): ${e.detail}")
            e.cause?.let { log("Neden: ${it.javaClass.simpleName}: ${it.message}") }
            fail(BuildFailure(currentArtifact, e.step, e.kind, null, e.detail))
        } catch (e: TemplateMissingException) {
            fail(BuildFailure(currentArtifact, BuildStep.PREPARE, BuildErrorKind.TEMPLATE_MISSING, BuildPrecheckError.TemplateMissing, e.message ?: ""))
        } catch (e: OutOfMemoryError) {
            log("HATA: bellek yetersiz")
            fail(BuildFailure(currentArtifact, null, BuildErrorKind.FILE_TOO_LARGE, null, "OutOfMemoryError"))
        } catch (e: Exception) {
            log("HATA: ${e.javaClass.simpleName}: ${e.message}")
            fail(BuildFailure(currentArtifact, null, BuildErrorKind.UNKNOWN, null, e.message ?: e.javaClass.simpleName))
        }
    }

    private fun fail(failure: BuildFailure) {
        _state.update { it.copy(running = false, finished = true, failure = failure) }
    }

    private suspend fun precheck(project: ProjectEntity): BuildPrecheckError? = withContext(Dispatchers.IO) {
        if (project.name.isBlank()) return@withContext BuildPrecheckError.EmptyName
        PackageNames.validate(project.packageName)?.let { return@withContext BuildPrecheckError.InvalidPackage(it) }
        if (project.versionCode !in 1..VersionRules.MAX_VERSION_CODE) return@withContext BuildPrecheckError.VersionCodeLimit
        if (!projects.indexFile(project.id).isFile) return@withContext BuildPrecheckError.NoIndexHtml
        null
    }

    private class TemplateMissingException(message: String) : Exception(message)

    private fun copyAsset(name: String, target: File): File {
        target.parentFile?.mkdirs()
        try {
            context.assets.open(name).use { input -> target.outputStream().use { input.copyTo(it, 256 * 1024) } }
        } catch (e: java.io.IOException) {
            throw TemplateMissingException("$name uygulama içinde bulunamadı")
        }
        return target
    }

    private companion object {
        const val MAX_LOG_LINES = 2000
    }
}

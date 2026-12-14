package com.apkatolyesi.core.play

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Yayın kanalı. */
enum class PlayTrack(val apiName: String) {
    INTERNAL("internal"),
    CLOSED("alpha"),
    PRODUCTION("production"),
}

/** Yayın durumu: taslak ya da incelemeye gönder (tamamlandı). */
enum class ReleaseStatus(val apiName: String) {
    DRAFT("draft"),
    COMPLETED("completed"),
}

/** Play API hata türleri; arayüz bunları Türkçe açıklamalara çevirir. */
enum class PlayErrorKind {
    INVALID_CREDENTIALS,
    PERMISSION_DENIED,
    APP_NOT_FOUND,
    VERSION_CODE_USED,
    WRONG_SIGNING_KEY,
    DRAFT_APP_ONLY_DRAFT_RELEASES,
    PACKAGE_NAME_MISMATCH,
    API_NOT_ENABLED,
    INVALID_BUNDLE,
    QUOTA,
    NETWORK,
    UNKNOWN,
}

class PlayApiException(
    val kind: PlayErrorKind,
    val httpCode: Int,
    val apiMessage: String,
    val step: PlayStep?,
) : Exception("[$kind/$httpCode] $apiMessage")

enum class PlayStep { AUTH, EDIT_INSERT, BUNDLE_UPLOAD, TRACK_UPDATE, COMMIT }

interface PlayProgressListener {
    fun onStep(step: PlayStep) {}
    fun onUploadProgress(sent: Long, total: Long) {}
    fun onLog(message: String) {}
}

data class PlayUploadResult(val editId: String, val versionCode: Long, val track: PlayTrack, val status: ReleaseStatus)

/**
 * Google Play Developer API v3 (androidpublisher) istemcisi.
 * Akış: edits.insert → edits.bundles.upload → edits.tracks.update → edits.commit
 */
class PlayPublisher(
    private val account: ServiceAccount,
    private val client: OkHttpClient = defaultClient(),
    private val apiBase: String = "https://androidpublisher.googleapis.com",
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun uploadBundle(
        packageName: String,
        aab: File,
        track: PlayTrack,
        status: ReleaseStatus,
        releaseNotesTr: String,
        listener: PlayProgressListener = object : PlayProgressListener {},
    ): PlayUploadResult {
        listener.onStep(PlayStep.AUTH)
        val token = fetchAccessToken()
        listener.onLog("Erişim anahtarı alındı (${account.clientEmail})")
        val pkg = URLEncoder.encode(packageName, "UTF-8")
        val auth = "Bearer $token"
        var editId: String? = null
        try {
            listener.onStep(PlayStep.EDIT_INSERT)
            val edit = execute(
                PlayStep.EDIT_INSERT,
                Request.Builder().url("$apiBase/androidpublisher/v3/applications/$pkg/edits")
                    .header("Authorization", auth)
                    .post("{}".toRequestBody(JSON_TYPE))
                    .build(),
            )
            editId = edit["id"]?.jsonPrimitive?.content ?: throw PlayApiException(PlayErrorKind.UNKNOWN, 0, "edit id yok", PlayStep.EDIT_INSERT)
            listener.onLog("Düzenleme oluşturuldu: $editId")

            listener.onStep(PlayStep.BUNDLE_UPLOAD)
            val bundle = execute(
                PlayStep.BUNDLE_UPLOAD,
                Request.Builder()
                    .url("$apiBase/upload/androidpublisher/v3/applications/$pkg/edits/$editId/bundles?uploadType=media")
                    .header("Authorization", auth)
                    .post(ProgressFileBody(aab, OCTET_TYPE) { sent, total -> listener.onUploadProgress(sent, total) })
                    .build(),
            )
            val versionCode = bundle["versionCode"]?.jsonPrimitive?.content?.toLongOrNull()
                ?: throw PlayApiException(PlayErrorKind.UNKNOWN, 0, "versionCode dönmedi", PlayStep.BUNDLE_UPLOAD)
            listener.onLog("AAB yüklendi, sürüm kodu: $versionCode")

            listener.onStep(PlayStep.TRACK_UPDATE)
            val release = buildJsonObject {
                put("versionCodes", buildJsonArray { add(JsonPrimitive(versionCode.toString())) })
                put("status", status.apiName)
                if (releaseNotesTr.isNotBlank()) {
                    put(
                        "releaseNotes",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("language", "tr-TR")
                                    put("text", releaseNotesTr.take(500))
                                },
                            )
                        },
                    )
                }
            }
            val trackBody = buildJsonObject {
                put("track", track.apiName)
                put("releases", JsonArray(listOf(release)))
            }
            execute(
                PlayStep.TRACK_UPDATE,
                Request.Builder()
                    .url("$apiBase/androidpublisher/v3/applications/$pkg/edits/$editId/tracks/${track.apiName}")
                    .header("Authorization", auth)
                    .put(trackBody.toString().toRequestBody(JSON_TYPE))
                    .build(),
            )
            listener.onLog("Kanal güncellendi: ${track.apiName} (${status.apiName})")

            listener.onStep(PlayStep.COMMIT)
            execute(
                PlayStep.COMMIT,
                Request.Builder()
                    .url("$apiBase/androidpublisher/v3/applications/$pkg/edits/$editId:commit")
                    .header("Authorization", auth)
                    .post(ByteArray(0).toRequestBody(null))
                    .build(),
            )
            listener.onLog("Değişiklikler onaylandı (commit)")
            return PlayUploadResult(editId, versionCode, track, status)
        } catch (e: PlayApiException) {
            editId?.let { abandonEdit(pkg, it, auth) }
            throw e
        }
    }

    /** Servis hesabı ile OAuth2 erişim anahtarı alır. */
    fun fetchAccessToken(): String {
        val jwt = account.createJwt(SCOPE)
        val request = Request.Builder().url(account.tokenUri)
            .post(
                FormBody.Builder()
                    .add("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer")
                    .add("assertion", jwt)
                    .build(),
            )
            .build()
        val body = execute(PlayStep.AUTH, request)
        return body["access_token"]?.jsonPrimitive?.content
            ?: throw PlayApiException(PlayErrorKind.INVALID_CREDENTIALS, 0, "access_token yok", PlayStep.AUTH)
    }

    private fun abandonEdit(pkg: String, editId: String, auth: String) {
        try {
            client.newCall(
                Request.Builder().url("$apiBase/androidpublisher/v3/applications/$pkg/edits/$editId")
                    .header("Authorization", auth).delete().build(),
            ).execute().close()
        } catch (_: IOException) {
        }
    }

    private fun execute(step: PlayStep, request: Request): JsonObject {
        val response = try {
            client.newCall(request).execute()
        } catch (e: IOException) {
            throw PlayApiException(PlayErrorKind.NETWORK, 0, e.message ?: "Ağ hatası", step)
        }
        response.use {
            val text = it.body.string()
            if (!it.isSuccessful) throw translate(step, it.code, text)
            if (text.isBlank()) return JsonObject(emptyMap())
            return try {
                json.parseToJsonElement(text).jsonObject
            } catch (e: Exception) {
                JsonObject(emptyMap())
            }
        }
    }

    companion object {
        const val SCOPE = "https://www.googleapis.com/auth/androidpublisher"
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        private val OCTET_TYPE = "application/octet-stream".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.MINUTES)
            .writeTimeout(10, TimeUnit.MINUTES)
            .callTimeout(30, TimeUnit.MINUTES)
            .build()

        /** API hata yanıtını türüne göre sınıflandırır. */
        fun translate(step: PlayStep, code: Int, body: String): PlayApiException {
            var message = body
            var reason = ""
            var status = ""
            try {
                val root = Json.parseToJsonElement(body).jsonObject
                val error = root["error"]
                if (error is JsonObject) {
                    message = error["message"]?.jsonPrimitive?.contentOrNull ?: body
                    status = error["status"]?.jsonPrimitive?.contentOrNull ?: ""
                    reason = (error["errors"] as? JsonArray)?.firstOrNull()?.jsonObject?.get("reason")?.jsonPrimitive?.contentOrNull ?: ""
                } else if (error is JsonPrimitive) {
                    // OAuth uç noktası: {"error":"invalid_grant","error_description":"..."}
                    reason = error.content
                    message = root["error_description"]?.jsonPrimitive?.contentOrNull ?: error.content
                }
            } catch (_: Exception) {
            }
            val lower = message.lowercase()
            val kind = when {
                step == PlayStep.AUTH || reason == "invalid_grant" || reason == "invalid_client" || code == 401 -> PlayErrorKind.INVALID_CREDENTIALS
                lower.contains("version code") && (lower.contains("already been used") || lower.contains("already used")) -> PlayErrorKind.VERSION_CODE_USED
                lower.contains("signed with the wrong key") || lower.contains("wrong key") || lower.contains("upload key") -> PlayErrorKind.WRONG_SIGNING_KEY
                lower.contains("only releases with status draft") || lower.contains("draft app") -> PlayErrorKind.DRAFT_APP_ONLY_DRAFT_RELEASES
                lower.contains("package name") && lower.contains("mismatch") -> PlayErrorKind.PACKAGE_NAME_MISMATCH
                lower.contains("has not been used") || lower.contains("is disabled") || reason == "accessNotConfigured" -> PlayErrorKind.API_NOT_ENABLED
                code == 404 || lower.contains("package not found") || lower.contains("no application was found") -> PlayErrorKind.APP_NOT_FOUND
                code == 403 || status == "PERMISSION_DENIED" || lower.contains("does not have permission") -> PlayErrorKind.PERMISSION_DENIED
                code == 429 || status == "RESOURCE_EXHAUSTED" -> PlayErrorKind.QUOTA
                lower.contains("bundle") && (lower.contains("invalid") || lower.contains("malformed")) -> PlayErrorKind.INVALID_BUNDLE
                else -> PlayErrorKind.UNKNOWN
            }
            return PlayApiException(kind, code, message, step)
        }
    }
}

/** Yükleme ilerlemesini bildiren, dosyayı akış olarak gönderen istek gövdesi. */
private class ProgressFileBody(
    private val file: File,
    private val type: MediaType,
    private val onProgress: (Long, Long) -> Unit,
) : RequestBody() {
    override fun contentType(): MediaType = type
    override fun contentLength(): Long = file.length()
    override fun writeTo(sink: BufferedSink) {
        val total = file.length()
        var sent = 0L
        file.source().use { source ->
            val buffer = okio.Buffer()
            while (true) {
                val read = source.read(buffer, 64 * 1024)
                if (read == -1L) break
                sink.write(buffer, read)
                sent += read
                onProgress(sent, total)
            }
        }
    }
}

package com.apkatolyesi.core

import com.apkatolyesi.core.play.PlayApiException
import com.apkatolyesi.core.play.PlayErrorKind
import com.apkatolyesi.core.play.PlayPublisher
import com.apkatolyesi.core.play.PlayStep
import com.apkatolyesi.core.play.PlayTrack
import com.apkatolyesi.core.play.ReleaseStatus
import com.apkatolyesi.core.play.ServiceAccount
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

class PlayPublisherTest {
    private lateinit var server: MockWebServer
    private val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    @Before
    fun start() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun stop() {
        server.close()
    }

    private fun account(): ServiceAccount {
        val pem = "-----BEGIN PRIVATE KEY-----\\n" + Base64.getEncoder().encodeToString(keyPair.private.encoded) + "\\n-----END PRIVATE KEY-----\\n"
        val json = """
            {"type":"service_account","project_id":"deneme","private_key_id":"abc","private_key":"$pem",
             "client_email":"yayinci@deneme.iam.gserviceaccount.com","token_uri":"${server.url("/token")}"}
        """.trimIndent()
        return ServiceAccount.parse(json)
    }

    @Test
    fun jwtIsSignedWithRs256() {
        val jwt = account().createJwt(PlayPublisher.SCOPE, nowSeconds = 1_700_000_000)
        val parts = jwt.split('.')
        assertEquals(3, parts.size)
        val decoder = Base64.getUrlDecoder()
        assertTrue(String(decoder.decode(parts[0])).contains("\"alg\":\"RS256\""))
        val claims = String(decoder.decode(parts[1]))
        assertTrue(claims.contains("androidpublisher"))
        assertTrue(claims.contains("\"exp\":1700003600"))
        val ok = Signature.getInstance("SHA256withRSA").apply {
            initVerify(keyPair.public)
            update("${parts[0]}.${parts[1]}".toByteArray())
        }.verify(decoder.decode(parts[2]))
        assertTrue(ok)
    }

    @Test
    fun fullUploadFlowFollowsInsertUploadTrackCommit() {
        server.enqueue(MockResponse.Builder().body("""{"access_token":"tok","expires_in":3599}""").build())
        server.enqueue(MockResponse.Builder().body("""{"id":"edit123"}""").build())
        server.enqueue(MockResponse.Builder().body("""{"versionCode":5,"sha256":"x"}""").build())
        server.enqueue(MockResponse.Builder().body("""{"track":"internal"}""").build())
        server.enqueue(MockResponse.Builder().body("""{"id":"edit123"}""").build())
        val aab = File(TestSupport.outputDir, "sahte.aab").apply { writeBytes(ByteArray(1000) { 7 }) }
        val publisher = PlayPublisher(account(), apiBase = server.url("/").toString().trimEnd('/'))
        val result = publisher.uploadBundle("com.ahmet.varda", aab, PlayTrack.INTERNAL, ReleaseStatus.DRAFT, "Hata düzeltmeleri")
        assertEquals(5L, result.versionCode)

        val token = server.takeRequest()
        assertTrue(token.body!!.utf8().contains("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer"))
        val insert = server.takeRequest()
        assertEquals("POST", insert.method)
        assertEquals("/androidpublisher/v3/applications/com.ahmet.varda/edits", insert.target)
        assertEquals("Bearer tok", insert.headers["Authorization"])
        val upload = server.takeRequest()
        assertEquals("/upload/androidpublisher/v3/applications/com.ahmet.varda/edits/edit123/bundles?uploadType=media", upload.target)
        assertEquals(1000L, upload.bodySize)
        val track = server.takeRequest()
        assertEquals("PUT", track.method)
        assertEquals("/androidpublisher/v3/applications/com.ahmet.varda/edits/edit123/tracks/internal", track.target)
        val trackBody = track.body!!.utf8()
        assertTrue(trackBody.contains("\"status\":\"draft\""))
        assertTrue(trackBody.contains("\"tr-TR\""))
        assertTrue(trackBody.contains("\"5\""))
        val commit = server.takeRequest()
        assertEquals("/androidpublisher/v3/applications/com.ahmet.varda/edits/edit123:commit", commit.target)
    }

    @Test
    fun errorsAreClassified() {
        fun kind(code: Int, message: String, step: PlayStep = PlayStep.BUNDLE_UPLOAD) =
            PlayPublisher.translate(step, code, """{"error":{"code":$code,"message":"$message","status":"X"}}""").kind
        assertEquals(PlayErrorKind.VERSION_CODE_USED, kind(403, "APK specifies a version code that has already been used."))
        assertEquals(PlayErrorKind.VERSION_CODE_USED, kind(400, "Version code 5 has already been used."))
        assertEquals(PlayErrorKind.PERMISSION_DENIED, kind(403, "The caller does not have permission"))
        assertEquals(PlayErrorKind.APP_NOT_FOUND, kind(404, "Package not found: com.ahmet.varda."))
        assertEquals(PlayErrorKind.WRONG_SIGNING_KEY, kind(403, "The Android App Bundle was signed with the wrong key."))
        assertEquals(PlayErrorKind.DRAFT_APP_ONLY_DRAFT_RELEASES, kind(400, "Only releases with status draft may be created on draft app."))
        assertEquals(
            PlayErrorKind.INVALID_CREDENTIALS,
            PlayPublisher.translate(PlayStep.AUTH, 400, """{"error":"invalid_grant","error_description":"Invalid JWT Signature."}""").kind,
        )
    }

    @Test
    fun failedUploadAbandonsEdit() {
        server.enqueue(MockResponse.Builder().body("""{"access_token":"tok"}""").build())
        server.enqueue(MockResponse.Builder().body("""{"id":"e1"}""").build())
        server.enqueue(MockResponse.Builder().code(403).body("""{"error":{"code":403,"message":"APK specifies a version code that has already been used.","status":"PERMISSION_DENIED"}}""").build())
        server.enqueue(MockResponse.Builder().code(204).build())
        val aab = File(TestSupport.outputDir, "sahte2.aab").apply { writeBytes(ByteArray(10)) }
        try {
            PlayPublisher(account(), apiBase = server.url("/").toString().trimEnd('/'))
                .uploadBundle("com.ahmet.varda", aab, PlayTrack.PRODUCTION, ReleaseStatus.COMPLETED, "")
            fail("Hata bekleniyordu")
        } catch (e: PlayApiException) {
            assertEquals(PlayErrorKind.VERSION_CODE_USED, e.kind)
            assertEquals(PlayStep.BUNDLE_UPLOAD, e.step)
        }
        server.takeRequest(); server.takeRequest(); server.takeRequest()
        assertEquals("DELETE", server.takeRequest().method)
    }
}

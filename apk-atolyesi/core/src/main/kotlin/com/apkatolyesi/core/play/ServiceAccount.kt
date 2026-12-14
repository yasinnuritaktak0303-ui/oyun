package com.apkatolyesi.core.play

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64

/** Google Cloud servis hesabı JSON anahtarı. */
class ServiceAccount private constructor(
    val clientEmail: String,
    val privateKeyId: String,
    val projectId: String,
    val tokenUri: String,
    private val privateKey: PrivateKey,
) {
    /** OAuth2 için RS256 imzalı JWT üretir. */
    fun createJwt(scope: String, nowSeconds: Long = System.currentTimeMillis() / 1000): String {
        val header = """{"alg":"RS256","typ":"JWT","kid":"${jsonEscape(privateKeyId)}"}"""
        val claims = """{"iss":"${jsonEscape(clientEmail)}","scope":"${jsonEscape(scope)}","aud":"${jsonEscape(tokenUri)}","iat":$nowSeconds,"exp":${nowSeconds + 3600}}"""
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val signingInput = encoder.encodeToString(header.toByteArray()) + "." + encoder.encodeToString(claims.toByteArray())
        val signature = Signature.getInstance("SHA256withRSA").apply {
            initSign(privateKey)
            update(signingInput.toByteArray(Charsets.US_ASCII))
        }.sign()
        return signingInput + "." + encoder.encodeToString(signature)
    }

    class InvalidServiceAccount(message: String) : Exception(message)

    companion object {
        const val DEFAULT_TOKEN_URI = "https://oauth2.googleapis.com/token"

        fun parse(json: String): ServiceAccount {
            val obj: JsonObject = try {
                Json.parseToJsonElement(json).jsonObject
            } catch (e: Exception) {
                throw InvalidServiceAccount("Dosya geçerli bir JSON değil")
            }
            fun field(name: String): String? = obj[name]?.jsonPrimitive?.content
            if (field("type") != "service_account") throw InvalidServiceAccount("Bu bir servis hesabı anahtarı değil (type=service_account olmalı)")
            val email = field("client_email") ?: throw InvalidServiceAccount("client_email alanı yok")
            val pem = field("private_key") ?: throw InvalidServiceAccount("private_key alanı yok")
            val key = try {
                val base64 = pem.replace("-----BEGIN PRIVATE KEY-----", "")
                    .replace("-----END PRIVATE KEY-----", "")
                    .replace("\\n", "")
                    .replace(Regex("\\s"), "")
                KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)))
            } catch (e: Exception) {
                throw InvalidServiceAccount("Özel anahtar okunamadı")
            }
            return ServiceAccount(
                clientEmail = email,
                privateKeyId = field("private_key_id") ?: "",
                projectId = field("project_id") ?: "",
                tokenUri = field("token_uri") ?: DEFAULT_TOKEN_URI,
                privateKey = key,
            )
        }

        private fun jsonEscape(text: String): String = buildString {
            for (c in text) {
                when (c) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
                }
            }
        }
    }
}

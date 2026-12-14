package com.apkatolyesi.core.sign

import com.android.apksig.ApkSigner
import com.android.apksig.ApkVerifier
import java.io.File

/** Google'ın apksig kütüphanesiyle APK imzalama (v1 + v2 + v3) ve doğrulama. */
object ApkSigning {
    private const val MIN_CHECKED_SDK = 21

    fun sign(input: File, output: File, key: SigningKey) {
        CryptoProviders.installBouncyCastle()
        val signerConfig = ApkSigner.SignerConfig.Builder("CERT", key.privateKey, key.certificateChain).build()
        output.delete()
        ApkSigner.Builder(listOf(signerConfig))
            .setInputApk(input)
            .setOutputApk(output)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .setV4SigningEnabled(false)
            .setCreatedBy("APK Atolyesi")
            .build()
            .sign()
    }

    class Verification(
        val verified: Boolean,
        val v1: Boolean,
        val v2: Boolean,
        val v3: Boolean,
        val errors: List<String>,
        val warnings: List<String>,
        val certificateSha256: List<ByteArray>,
    )

    fun verify(apk: File): Verification {
        CryptoProviders.installBouncyCastle()
        // minSdk 24 olan APK'larda apksig v1 imzasını normalde denetlemez. v1 imzasının da geçerli olduğundan
        // emin olmak için doğrulama, v1 kullanan eski Android sürümlerini de kapsayacak şekilde yapılır.
        val result = ApkVerifier.Builder(apk).setMinCheckedPlatformVersion(MIN_CHECKED_SDK).build().verify()
        val errors = ArrayList<String>()
        val warnings = ArrayList<String>()
        result.errors.forEach { errors += it.toString() }
        result.warnings.forEach { warnings += it.toString() }
        result.v1SchemeSigners.forEach { s ->
            s.errors.forEach { errors += "v1 ${s.name}: $it" }
            s.warnings.forEach { warnings += "v1 ${s.name}: $it" }
        }
        result.v2SchemeSigners.forEach { s ->
            s.errors.forEach { errors += "v2 #${s.index}: $it" }
            s.warnings.forEach { warnings += "v2 #${s.index}: $it" }
        }
        result.v3SchemeSigners.forEach { s ->
            s.errors.forEach { errors += "v3 #${s.index}: $it" }
            s.warnings.forEach { warnings += "v3 #${s.index}: $it" }
        }
        val certs = result.signerCertificates.map { java.security.MessageDigest.getInstance("SHA-256").digest(it.encoded) }
        return Verification(
            verified = result.isVerified,
            v1 = result.isVerifiedUsingV1Scheme,
            v2 = result.isVerifiedUsingV2Scheme,
            v3 = result.isVerifiedUsingV3Scheme,
            errors = errors,
            warnings = warnings,
            certificateSha256 = certs,
        )
    }
}

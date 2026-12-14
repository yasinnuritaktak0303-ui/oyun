package com.apkatolyesi.app.data

import android.content.Context
import android.net.Uri
import com.apkatolyesi.core.sign.SigningKey
import com.apkatolyesi.core.sign.SigningKeys
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.util.Base64
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/** Uygulamadaki iki ayrı anahtar. */
enum class KeyType(val fileName: String, val alias: String, val commonName: String) {
    APK_SIGNING("apk_imza.p12", "apkimza", "APK Atolyesi APK Imza Anahtari"),
    PLAY_UPLOAD("play_yukleme.p12", "upload", "APK Atolyesi Play Yukleme Anahtari"),
}

data class KeyInfo(
    val type: KeyType,
    val alias: String,
    val subject: String,
    val sha256: String,
    val sha1: String,
    val validUntil: Date,
    val imported: Boolean,
)

class KeyImportException(val reason: Reason, val aliases: List<String> = emptyList()) : Exception(reason.name) {
    enum class Reason { WRONG_PASSWORD, ALIAS_REQUIRED, UNSUPPORTED, READ_FAILED }
}

/**
 * İmza anahtarlarını uygulamanın özel klasöründe PKCS12 olarak saklar.
 * PKCS12 dosyalarının şifresi rastgele üretilir ve Android Keystore ile şifrelenerek tutulur.
 */
@Singleton
class KeyRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val secureStorage: SecureStorage,
) {
    private val mutex = Mutex()
    private val keysDir: File get() = File(context.filesDir, "keys").apply { mkdirs() }
    private val cache = HashMap<KeyType, SigningKey>()
    private val _infos = MutableStateFlow<Map<KeyType, KeyInfo>>(emptyMap())
    val infos: StateFlow<Map<KeyType, KeyInfo>> = _infos.asStateFlow()

    private fun keyFile(type: KeyType) = File(keysDir, type.fileName)
    private fun passwordFile(type: KeyType) = File(keysDir, type.fileName + ".sifre")
    private fun importedMarker(type: KeyType) = File(keysDir, type.fileName + ".ice-aktarildi")

    /** İki anahtar da yoksa üretir. İlk açılışta çağrılır. */
    suspend fun ensureKeys() = withContext(Dispatchers.Default) {
        mutex.withLock {
            for (type in KeyType.entries) {
                if (!keyFile(type).isFile || !passwordFile(type).isFile) {
                    val key = SigningKeys.generate(type.alias, type.commonName)
                    storeInternal(type, key)
                    importedMarker(type).delete()
                }
            }
            refreshInfos()
        }
    }

    suspend fun load(type: KeyType): SigningKey = withContext(Dispatchers.IO) {
        mutex.withLock { loadLocked(type) }
    }

    private fun loadLocked(type: KeyType): SigningKey {
        cache[type]?.let { return it }
        val file = keyFile(type)
        val password = secureStorage.readEncrypted(passwordFile(type)) ?: throw IOException("Anahtar şifresi bulunamadı")
        val chars = String(password, Charsets.UTF_8).toCharArray()
        val key = SigningKeys.load(file.readBytes(), chars)
        cache[type] = key
        return key
    }

    private fun storeInternal(type: KeyType, key: SigningKey) {
        val random = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val password = Base64.getUrlEncoder().withoutPadding().encodeToString(random)
        val bytes = key.toPkcs12(password.toCharArray())
        val tmp = File(keysDir, type.fileName + ".tmp")
        tmp.writeBytes(bytes)
        secureStorage.writeEncrypted(passwordFile(type), password.toByteArray(Charsets.UTF_8))
        val target = keyFile(type)
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
        }
        cache[type] = key
    }

    private fun refreshInfos() {
        val map = HashMap<KeyType, KeyInfo>()
        for (type in KeyType.entries) {
            val key = runCatching { loadLocked(type) }.getOrNull() ?: continue
            map[type] = KeyInfo(
                type = type,
                alias = key.alias,
                subject = key.subject,
                sha256 = key.sha256Fingerprint,
                sha1 = key.sha1Fingerprint,
                validUntil = key.validUntil,
                imported = importedMarker(type).isFile,
            )
        }
        _infos.value = map
    }

    suspend fun refresh() = withContext(Dispatchers.IO) { mutex.withLock { refreshInfos() } }

    /** Anahtarı kullanıcının belirlediği şifreyle PKCS12 (.p12) olarak dışa aktarır. */
    suspend fun export(type: KeyType, password: CharArray, target: Uri) = withContext(Dispatchers.IO) {
        val key = mutex.withLock { loadLocked(type) }
        val bytes = key.toPkcs12(password)
        context.contentResolver.openOutputStream(target, "wt")?.use { it.write(bytes) }
            ?: throw IOException("Dosya yazılamadı")
    }

    /** Yükleme anahtarının sertifikasını .pem olarak dışa aktarır. */
    suspend fun exportCertificatePem(type: KeyType, target: Uri) = withContext(Dispatchers.IO) {
        val key = mutex.withLock { loadLocked(type) }
        context.contentResolver.openOutputStream(target, "wt")?.use { it.write(key.certificatePem().toByteArray()) }
            ?: throw IOException("Dosya yazılamadı")
    }

    /** .p12, .pfx, .jks veya .bks dosyasından anahtar içe aktarır ve seçilen anahtarın yerine koyar. */
    suspend fun import(
        type: KeyType,
        source: Uri,
        storePassword: CharArray,
        keyPassword: CharArray?,
        alias: String?,
    ) = withContext(Dispatchers.IO) {
        val bytes = try {
            context.contentResolver.openInputStream(source)?.use { it.readBytes() }
                ?: throw KeyImportException(KeyImportException.Reason.READ_FAILED)
        } catch (e: IOException) {
            throw KeyImportException(KeyImportException.Reason.READ_FAILED)
        }
        val key = try {
            SigningKeys.load(bytes, storePassword, keyPassword?.takeIf { it.isNotEmpty() }, alias?.takeIf { it.isNotBlank() })
        } catch (e: SigningKeys.WrongPassword) {
            throw KeyImportException(KeyImportException.Reason.WRONG_PASSWORD)
        } catch (e: SigningKeys.KeyStoreAliasRequired) {
            throw KeyImportException(KeyImportException.Reason.ALIAS_REQUIRED, e.aliases)
        } catch (e: SigningKeys.UnsupportedKeyStore) {
            throw KeyImportException(KeyImportException.Reason.UNSUPPORTED)
        } catch (e: Exception) {
            throw KeyImportException(KeyImportException.Reason.UNSUPPORTED)
        }
        mutex.withLock {
            storeInternal(type, SigningKey(type.alias, key.privateKey, key.certificateChain))
            importedMarker(type).writeText(Date().toString())
            refreshInfos()
        }
    }
}

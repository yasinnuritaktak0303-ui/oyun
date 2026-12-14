package com.apkatolyesi.app.data

import android.content.Context
import android.net.Uri
import com.apkatolyesi.core.play.PlayProgressListener
import com.apkatolyesi.core.play.PlayPublisher
import com.apkatolyesi.core.play.PlayTrack
import com.apkatolyesi.core.play.PlayUploadResult
import com.apkatolyesi.core.play.ReleaseStatus
import com.apkatolyesi.core.play.ServiceAccount
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** Google Play servis hesabı anahtarını (Android Keystore ile şifreli) saklar ve yükleme yapar. */
@Singleton
class PlayRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val secureStorage: SecureStorage,
    private val okHttpClient: OkHttpClient,
) {
    private val accountFile: File get() = File(File(context.filesDir, "play").apply { mkdirs() }, "servis_hesabi.bin")

    private val _accountEmail = MutableStateFlow<String?>(null)
    val accountEmail: StateFlow<String?> = _accountEmail.asStateFlow()

    suspend fun refresh() = withContext(Dispatchers.IO) {
        _accountEmail.value = runCatching { loadAccount()?.clientEmail }.getOrNull()
    }

    private fun loadAccount(): ServiceAccount? {
        val bytes = secureStorage.readEncrypted(accountFile) ?: return null
        return ServiceAccount.parse(String(bytes, Charsets.UTF_8))
    }

    /** JSON dosyasını doğrular ve şifreli olarak saklar. Geçersizse [ServiceAccount.InvalidServiceAccount] atar. */
    suspend fun importServiceAccount(uri: Uri): String = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("Dosya okunamadı")
        if (bytes.size > 64 * 1024) throw ServiceAccount.InvalidServiceAccount("Dosya çok büyük")
        val account = ServiceAccount.parse(String(bytes, Charsets.UTF_8))
        secureStorage.writeEncrypted(accountFile, bytes)
        _accountEmail.value = account.clientEmail
        account.clientEmail
    }

    suspend fun removeServiceAccount() = withContext(Dispatchers.IO) {
        accountFile.delete()
        _accountEmail.value = null
    }

    suspend fun upload(
        packageName: String,
        aab: File,
        track: PlayTrack,
        status: ReleaseStatus,
        notes: String,
        listener: PlayProgressListener,
    ): PlayUploadResult = withContext(Dispatchers.IO) {
        val account = loadAccount() ?: throw IllegalStateException("Servis hesabı yok")
        PlayPublisher(account, okHttpClient).uploadBundle(packageName, aab, track, status, notes, listener)
    }
}

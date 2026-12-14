package com.apkatolyesi.app.ui.keys

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.apkatolyesi.app.R
import com.apkatolyesi.app.data.KeyImportException
import com.apkatolyesi.app.data.KeyInfo
import com.apkatolyesi.app.data.KeyRepository
import com.apkatolyesi.app.data.KeyType
import com.apkatolyesi.app.data.SettingsRepository
import com.apkatolyesi.app.ui.common.Messages
import com.apkatolyesi.app.ui.common.UiMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** İçe aktarma sırasında takma ad seçimi gerektiğinde gösterilecek bilgi. */
data class AliasRequest(val type: KeyType, val uri: Uri, val storePassword: String, val keyPassword: String, val aliases: List<String>)

@HiltViewModel
class KeysViewModel @Inject constructor(
    private val keys: KeyRepository,
    private val settings: SettingsRepository,
) : ViewModel() {

    val infos: StateFlow<Map<KeyType, KeyInfo>> = keys.infos

    val backupConfirmed: StateFlow<Boolean> = settings.keyBackupConfirmed
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _aliasRequest = MutableStateFlow<AliasRequest?>(null)
    val aliasRequest: StateFlow<AliasRequest?> = _aliasRequest.asStateFlow()

    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    init {
        viewModelScope.launch {
            keys.ensureKeys()
            keys.refresh()
        }
    }

    fun setBackupConfirmed(value: Boolean) {
        viewModelScope.launch { settings.setKeyBackupConfirmed(value) }
    }

    fun export(type: KeyType, password: CharArray, target: Uri) {
        viewModelScope.launch {
            _busy.value = true
            try {
                keys.export(type, password, target)
                _messages.emit(UiMessage(R.string.key_exported))
                if (keys.infos.value.keys.size == KeyType.entries.size) settings.setKeyBackupConfirmed(true)
            } catch (e: Exception) {
                _messages.emit(UiMessage(R.string.key_export_failed, listOf(e.message ?: e.javaClass.simpleName)))
            } finally {
                password.fill(' ')
                _busy.value = false
            }
        }
    }

    fun exportPem(type: KeyType, target: Uri) {
        viewModelScope.launch {
            try {
                keys.exportCertificatePem(type, target)
                _messages.emit(UiMessage(R.string.key_pem_exported))
            } catch (e: Exception) {
                _messages.emit(UiMessage(R.string.key_export_failed, listOf(e.message ?: e.javaClass.simpleName)))
            }
        }
    }

    fun import(type: KeyType, uri: Uri, storePassword: String, keyPassword: String, alias: String?) {
        viewModelScope.launch {
            _busy.value = true
            _aliasRequest.value = null
            try {
                keys.import(type, uri, storePassword.toCharArray(), keyPassword.toCharArray(), alias)
                _messages.emit(UiMessage(R.string.key_imported))
            } catch (e: KeyImportException) {
                if (e.reason == KeyImportException.Reason.ALIAS_REQUIRED && e.aliases.isNotEmpty()) {
                    _aliasRequest.value = AliasRequest(type, uri, storePassword, keyPassword, e.aliases)
                } else {
                    _messages.emit(UiMessage(Messages.keyImportError(e.reason)))
                }
            } catch (e: Exception) {
                _messages.emit(UiMessage(R.string.key_import_unsupported))
            } finally {
                _busy.value = false
            }
        }
    }

    fun dismissAliasRequest() {
        _aliasRequest.value = null
    }
}

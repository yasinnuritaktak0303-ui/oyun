package com.apkatolyesi.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsRepository @Inject constructor(private val dataStore: DataStore<Preferences>) {

    val onboardingDone: Flow<Boolean> = dataStore.data.map { it[ONBOARDING_DONE] ?: false }

    val defaultDeveloper: Flow<String> = dataStore.data.map { it[DEFAULT_DEVELOPER] ?: "" }

    val keyBackupConfirmed: Flow<Boolean> = dataStore.data.map { it[KEY_BACKUP_CONFIRMED] ?: false }

    suspend fun setOnboardingDone() {
        dataStore.edit { it[ONBOARDING_DONE] = true }
    }

    suspend fun setDefaultDeveloper(name: String) {
        dataStore.edit { it[DEFAULT_DEVELOPER] = name }
    }

    suspend fun setKeyBackupConfirmed(value: Boolean) {
        dataStore.edit { it[KEY_BACKUP_CONFIRMED] = value }
    }

    private companion object {
        val ONBOARDING_DONE = booleanPreferencesKey("tanitim_tamam")
        val DEFAULT_DEVELOPER = stringPreferencesKey("varsayilan_gelistirici")
        val KEY_BACKUP_CONFIRMED = booleanPreferencesKey("anahtar_yedegi_alindi")
    }
}

package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.studioDataStore by preferencesDataStore(name = "voxdub_settings")

data class StudioSettings(
    val colabServerUrl: String = "",
    val defaultTargetLanguageCode: String = "en",
    val enableVisualLipSyncOnColab: Boolean = true,
    val preserveOriginalBgm: Boolean = true
)

class SettingsRepository(private val context: Context) {
    private object Keys {
        val COLAB_SERVER_URL = stringPreferencesKey("colab_server_url")
        val DEFAULT_TARGET_LANG = stringPreferencesKey("default_target_lang")
        val ENABLE_VISUAL_LIP_SYNC = booleanPreferencesKey("enable_visual_lip_sync")
        val PRESERVE_ORIGINAL_BGM = booleanPreferencesKey("preserve_original_bgm")
    }

    val settings: Flow<StudioSettings> = context.studioDataStore.data.map { prefs ->
        StudioSettings(
            colabServerUrl = prefs[Keys.COLAB_SERVER_URL].orEmpty(),
            defaultTargetLanguageCode = prefs[Keys.DEFAULT_TARGET_LANG] ?: "en",
            enableVisualLipSyncOnColab = prefs[Keys.ENABLE_VISUAL_LIP_SYNC] ?: true,
            preserveOriginalBgm = prefs[Keys.PRESERVE_ORIGINAL_BGM] ?: true
        )
    }

    suspend fun updateColabServerUrl(url: String) {
        context.studioDataStore.edit { prefs ->
            prefs[Keys.COLAB_SERVER_URL] = url.trim().trimEnd('/')
        }
    }

    suspend fun updateDefaultTargetLanguage(code: String) {
        context.studioDataStore.edit { prefs ->
            prefs[Keys.DEFAULT_TARGET_LANG] = code
        }
    }

    suspend fun updateColabOptions(enableVisualLipSync: Boolean, preserveOriginalBgm: Boolean) {
        context.studioDataStore.edit { prefs ->
            prefs[Keys.ENABLE_VISUAL_LIP_SYNC] = enableVisualLipSync
            prefs[Keys.PRESERVE_ORIGINAL_BGM] = preserveOriginalBgm
        }
    }
}

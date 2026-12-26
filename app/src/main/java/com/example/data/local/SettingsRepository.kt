package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.NeuralEngineTuning
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.studioDataStore by preferencesDataStore(name = "voxdub_settings")

data class StudioSettings(
    val colabServerUrl: String = "",
    val defaultTargetLanguageCode: String = "en",
    val enableVisualLipSyncOnColab: Boolean = true,
    val preserveOriginalBgm: Boolean = true,
    val neuralTuning: NeuralEngineTuning = NeuralEngineTuning()
)

class SettingsRepository(private val context: Context) {
    private object Keys {
        val COLAB_SERVER_URL = stringPreferencesKey("colab_server_url")
        val DEFAULT_TARGET_LANG = stringPreferencesKey("default_target_lang")
        val ENABLE_VISUAL_LIP_SYNC = booleanPreferencesKey("enable_visual_lip_sync")
        val PRESERVE_ORIGINAL_BGM = booleanPreferencesKey("preserve_original_bgm")
        val TIMBRE_WARMTH = floatPreferencesKey("neural_timbre_warmth")
        val AIR_PRESENCE = floatPreferencesKey("neural_air_presence")
        val BREATH_TEXTURE = floatPreferencesKey("neural_breath_texture")
        val PROSODY_STRENGTH = floatPreferencesKey("neural_prosody_strength")
        val FORMANT_PRESERVE = floatPreferencesKey("neural_formant_preserve")
        val CLONE_DIFFUSION_STEPS = intPreferencesKey("neural_clone_diffusion_steps")
        val F0_CONDITIONING = booleanPreferencesKey("neural_f0_conditioning")
    }

    val settings: Flow<StudioSettings> = context.studioDataStore.data.map { prefs ->
        StudioSettings(
            colabServerUrl = prefs[Keys.COLAB_SERVER_URL].orEmpty(),
            defaultTargetLanguageCode = prefs[Keys.DEFAULT_TARGET_LANG] ?: "en",
            enableVisualLipSyncOnColab = prefs[Keys.ENABLE_VISUAL_LIP_SYNC] ?: true,
            preserveOriginalBgm = prefs[Keys.PRESERVE_ORIGINAL_BGM] ?: true,
            neuralTuning = NeuralEngineTuning(
                timbreWarmth = prefs[Keys.TIMBRE_WARMTH] ?: 0.25f,
                airPresence = prefs[Keys.AIR_PRESENCE] ?: 0.35f,
                breathTexture = prefs[Keys.BREATH_TEXTURE] ?: 0.20f,
                prosodyStrength = prefs[Keys.PROSODY_STRENGTH] ?: 0.80f,
                formantPreserve = prefs[Keys.FORMANT_PRESERVE] ?: 0.85f,
                cloneDiffusionSteps = prefs[Keys.CLONE_DIFFUSION_STEPS] ?: 32,
                f0Conditioning = prefs[Keys.F0_CONDITIONING] ?: true
            )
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

    suspend fun updateNeuralTuning(tuning: NeuralEngineTuning) {
        context.studioDataStore.edit { prefs ->
            prefs[Keys.TIMBRE_WARMTH] = tuning.timbreWarmth.coerceIn(0f, 1f)
            prefs[Keys.AIR_PRESENCE] = tuning.airPresence.coerceIn(0f, 1f)
            prefs[Keys.BREATH_TEXTURE] = tuning.breathTexture.coerceIn(0f, 1f)
            prefs[Keys.PROSODY_STRENGTH] = tuning.prosodyStrength.coerceIn(0f, 1.5f)
            prefs[Keys.FORMANT_PRESERVE] = tuning.formantPreserve.coerceIn(0f, 1f)
            prefs[Keys.CLONE_DIFFUSION_STEPS] = tuning.cloneDiffusionSteps.coerceIn(15, 50)
            prefs[Keys.F0_CONDITIONING] = tuning.f0Conditioning
        }
    }
}

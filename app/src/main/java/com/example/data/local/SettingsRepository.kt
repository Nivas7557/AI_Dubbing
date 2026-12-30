// File: SettingsRepository.kt
// Purpose: Persists user-level studio preferences in Jetpack DataStore, including
// Option 2 GPU worker URL, defaults, neural engine timber tuning, and Audio FX rack settings.
package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.AudioFxRackSettings
import com.example.domain.model.NeuralEngineTuning
import com.example.domain.model.VoiceModulationProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// Singleton Preferences DataStore instance bound to Context.
private val Context.studioDataStore by preferencesDataStore(name = "voxdub_settings")

// Immutable snapshot of persisted global studio preferences.
data class StudioSettings(
    val colabServerUrl: String = "",
    val defaultTargetLanguageCode: String = "en",
    val defaultEngineMode: String = "ON_DEVICE_GEMINI",
    val enableVisualLipSyncOnColab: Boolean = true,
    val preserveOriginalBgm: Boolean = true,
    val neuralTuning: NeuralEngineTuning = NeuralEngineTuning(),
    val audioFxRack: AudioFxRackSettings = AudioFxRackSettings(),
    val modulationProfile: VoiceModulationProfile = VoiceModulationProfile(),
    val activeOfflineModelId: String = "builtin_minor_offline_tts",
    val preferBuiltInMinorEngine: Boolean = true,
    val defaultContourShape: String = "STEADY",
    val gpuCloneEngine: String = "qwen3_telugu_seedvc"
)

// Reads and writes StudioSettings safely using clamped values on DataStore.
class SettingsRepository(private val context: Context) {
    // Strongly typed DataStore preference keys.
    private object Keys {
        val COLAB_SERVER_URL = stringPreferencesKey("colab_server_url")
        val DEFAULT_TARGET_LANG = stringPreferencesKey("default_target_lang")
        val DEFAULT_ENGINE_MODE = stringPreferencesKey("default_engine_mode")
        val ENABLE_VISUAL_LIP_SYNC = booleanPreferencesKey("enable_visual_lip_sync")
        val PRESERVE_ORIGINAL_BGM = booleanPreferencesKey("preserve_original_bgm")
        val TIMBRE_WARMTH = floatPreferencesKey("neural_timbre_warmth")
        val AIR_PRESENCE = floatPreferencesKey("neural_air_presence")
        val BREATH_TEXTURE = floatPreferencesKey("neural_breath_texture")
        val PROSODY_STRENGTH = floatPreferencesKey("neural_prosody_strength")
        val FORMANT_PRESERVE = floatPreferencesKey("neural_formant_preserve")
        val CLONE_DIFFUSION_STEPS = intPreferencesKey("neural_clone_diffusion_steps")
        val F0_CONDITIONING = booleanPreferencesKey("neural_f0_conditioning")
        val FX_ENABLED = booleanPreferencesKey("fx_rack_enabled")
        val FX_NR_ENABLED = booleanPreferencesKey("fx_nr_enabled")
        val FX_NR_STRENGTH = floatPreferencesKey("fx_nr_strength")
        val FX_REVERB_ENABLED = booleanPreferencesKey("fx_reverb_enabled")
        val FX_REVERB_ROOM = floatPreferencesKey("fx_reverb_room")
        val FX_REVERB_WET = floatPreferencesKey("fx_reverb_wet")
        val FX_ECHO_ENABLED = booleanPreferencesKey("fx_echo_enabled")
        val FX_ECHO_DELAY_MS = intPreferencesKey("fx_echo_delay_ms")
        val FX_ECHO_FEEDBACK = floatPreferencesKey("fx_echo_feedback")
        val FX_ECHO_WET = floatPreferencesKey("fx_echo_wet")
        val MOD_PITCH_ST = floatPreferencesKey("mod_pitch_semitones")
        val MOD_SPEED = floatPreferencesKey("mod_speed_multiplier")
        val MOD_INTENSITY = floatPreferencesKey("mod_emotion_intensity")
        val MOD_VALENCE = floatPreferencesKey("mod_valence")
        val MOD_AROUSAL = floatPreferencesKey("mod_arousal")
        val MOD_FORMANT = floatPreferencesKey("mod_formant_depth")
        val MOD_VIBRATO = floatPreferencesKey("mod_vibrato_depth")
        val MOD_BREATH = floatPreferencesKey("mod_breathiness")
        val MOD_WARMTH = floatPreferencesKey("mod_warmth")
        val MOD_AIR = floatPreferencesKey("mod_air_presence")
        val MOD_SWING = floatPreferencesKey("mod_expression_swing")
        val ACTIVE_OFFLINE_MODEL = stringPreferencesKey("active_offline_model_id")
        val PREFER_MINOR_ENGINE = booleanPreferencesKey("prefer_minor_offline_engine")
        val DEFAULT_CONTOUR_SHAPE = stringPreferencesKey("default_contour_shape")
        val GPU_CLONE_ENGINE = stringPreferencesKey("gpu_clone_engine")
    }

    // Reactive Flow mapping raw DataStore entries into a typed StudioSettings object.
    val settings: Flow<StudioSettings> = context.studioDataStore.data.map { prefs ->
        StudioSettings(
            colabServerUrl = prefs[Keys.COLAB_SERVER_URL].orEmpty(),
            defaultTargetLanguageCode = prefs[Keys.DEFAULT_TARGET_LANG] ?: "en",
            defaultEngineMode = prefs[Keys.DEFAULT_ENGINE_MODE] ?: "ON_DEVICE_GEMINI",
            enableVisualLipSyncOnColab = prefs[Keys.ENABLE_VISUAL_LIP_SYNC] ?: true,
            preserveOriginalBgm = prefs[Keys.PRESERVE_ORIGINAL_BGM] ?: true,
            neuralTuning = NeuralEngineTuning(
                timbreWarmth = prefs[Keys.TIMBRE_WARMTH] ?: 0.25f,
                airPresence = prefs[Keys.AIR_PRESENCE] ?: 0.35f,
                breathTexture = prefs[Keys.BREATH_TEXTURE] ?: 0.20f,
                prosodyStrength = prefs[Keys.PROSODY_STRENGTH] ?: 0.80f,
                formantPreserve = prefs[Keys.FORMANT_PRESERVE] ?: 0.85f,
                cloneDiffusionSteps = prefs[Keys.CLONE_DIFFUSION_STEPS] ?: 32,
                f0Conditioning = prefs[Keys.F0_CONDITIONING] ?: false
            ),
            audioFxRack = AudioFxRackSettings(
                enabled = prefs[Keys.FX_ENABLED] ?: true,
                noiseReductionEnabled = prefs[Keys.FX_NR_ENABLED] ?: true,
                noiseReductionStrength = prefs[Keys.FX_NR_STRENGTH] ?: 0.40f,
                reverbEnabled = prefs[Keys.FX_REVERB_ENABLED] ?: false,
                reverbRoomSize = prefs[Keys.FX_REVERB_ROOM] ?: 0.38f,
                reverbWetMix = prefs[Keys.FX_REVERB_WET] ?: 0.20f,
                echoEnabled = prefs[Keys.FX_ECHO_ENABLED] ?: false,
                echoDelayMs = prefs[Keys.FX_ECHO_DELAY_MS] ?: 240,
                echoFeedback = prefs[Keys.FX_ECHO_FEEDBACK] ?: 0.32f,
                echoWetMix = prefs[Keys.FX_ECHO_WET] ?: 0.18f
            ),
            modulationProfile = VoiceModulationProfile(
                pitchSemitones = prefs[Keys.MOD_PITCH_ST] ?: 0f,
                speedMultiplier = prefs[Keys.MOD_SPEED] ?: 1.0f,
                emotionIntensity = prefs[Keys.MOD_INTENSITY] ?: 1.0f,
                valence = prefs[Keys.MOD_VALENCE] ?: 0f,
                arousal = prefs[Keys.MOD_AROUSAL] ?: 0.55f,
                formantDepth = prefs[Keys.MOD_FORMANT] ?: 0f,
                vibratoDepth = prefs[Keys.MOD_VIBRATO] ?: 0f,
                breathiness = prefs[Keys.MOD_BREATH] ?: 0.15f,
                warmth = prefs[Keys.MOD_WARMTH] ?: 0.25f,
                airPresence = prefs[Keys.MOD_AIR] ?: 0.35f,
                expressionSwing = prefs[Keys.MOD_SWING] ?: 0.85f
            ),
            activeOfflineModelId = prefs[Keys.ACTIVE_OFFLINE_MODEL] ?: "builtin_minor_offline_tts",
            preferBuiltInMinorEngine = prefs[Keys.PREFER_MINOR_ENGINE] ?: true,
            defaultContourShape = prefs[Keys.DEFAULT_CONTOUR_SHAPE] ?: "STEADY",
            gpuCloneEngine = prefs[Keys.GPU_CLONE_ENGINE] ?: "qwen3_telugu_seedvc"
        )
    }

    // Saves trimmed tunnel URL with trailing slashes removed for Retrofit baseUrl compatibility.
    suspend fun updateColabServerUrl(url: String) {
        context.studioDataStore.edit { prefs ->
            prefs[Keys.COLAB_SERVER_URL] = url.trim().trimEnd('/')
        }
    }

    // Persists the default ISO language code for newly created dubbing projects.
    suspend fun updateDefaultTargetLanguage(code: String) {
        context.studioDataStore.edit { prefs ->
            prefs[Keys.DEFAULT_TARGET_LANG] = code
        }
    }

    // Persists whether users prefer Option 1 (Phone) or Option 2 (GPU Clone) by default.
    suspend fun updateDefaultEngineMode(modeName: String) {
        context.studioDataStore.edit { prefs ->
            prefs[Keys.DEFAULT_ENGINE_MODE] = modeName
        }
    }

    // Updates remote GPU worker toggles for visual lip-sync and BGM preservation.
    suspend fun updateColabOptions(enableVisualLipSync: Boolean, preserveOriginalBgm: Boolean) {
        context.studioDataStore.edit { prefs ->
            prefs[Keys.ENABLE_VISUAL_LIP_SYNC] = enableVisualLipSync
            prefs[Keys.PRESERVE_ORIGINAL_BGM] = preserveOriginalBgm
        }
    }

    // Clamps and saves neural timber & GPU diffusion tuning parameters.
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

    // Clamps and saves Audio Effects Rack toggles and slider levels.
    suspend fun updateAudioFxRack(fx: AudioFxRackSettings) {
        context.studioDataStore.edit { prefs ->
            prefs[Keys.FX_ENABLED] = fx.enabled
            prefs[Keys.FX_NR_ENABLED] = fx.noiseReductionEnabled
            prefs[Keys.FX_NR_STRENGTH] = fx.noiseReductionStrength.coerceIn(0f, 1f)
            prefs[Keys.FX_REVERB_ENABLED] = fx.reverbEnabled
            prefs[Keys.FX_REVERB_ROOM] = fx.reverbRoomSize.coerceIn(0f, 1f)
            prefs[Keys.FX_REVERB_WET] = fx.reverbWetMix.coerceIn(0f, 0.75f)
            prefs[Keys.FX_ECHO_ENABLED] = fx.echoEnabled
            prefs[Keys.FX_ECHO_DELAY_MS] = fx.echoDelayMs.coerceIn(60, 750)
            prefs[Keys.FX_ECHO_FEEDBACK] = fx.echoFeedback.coerceIn(0f, 0.78f)
            prefs[Keys.FX_ECHO_WET] = fx.echoWetMix.coerceIn(0f, 0.75f)
        }
    }

    // Clamps and saves continuous VoiceModulationProfile parameters.
    suspend fun updateModulationProfile(profile: VoiceModulationProfile) {
        context.studioDataStore.edit { prefs ->
            prefs[Keys.MOD_PITCH_ST] = profile.pitchSemitones.coerceIn(-12f, 12f)
            prefs[Keys.MOD_SPEED] = profile.speedMultiplier.coerceIn(0.60f, 1.60f)
            prefs[Keys.MOD_INTENSITY] = profile.emotionIntensity.coerceIn(0f, 2f)
            prefs[Keys.MOD_VALENCE] = profile.valence.coerceIn(-1f, 1f)
            prefs[Keys.MOD_AROUSAL] = profile.arousal.coerceIn(0f, 1f)
            prefs[Keys.MOD_FORMANT] = profile.formantDepth.coerceIn(-1f, 1f)
            prefs[Keys.MOD_VIBRATO] = profile.vibratoDepth.coerceIn(0f, 1f)
            prefs[Keys.MOD_BREATH] = profile.breathiness.coerceIn(0f, 1f)
            prefs[Keys.MOD_WARMTH] = profile.warmth.coerceIn(0f, 1f)
            prefs[Keys.MOD_AIR] = profile.airPresence.coerceIn(0f, 1f)
            prefs[Keys.MOD_SWING] = profile.expressionSwing.coerceIn(0f, 1.5f)
        }
    }

    // Saves active offline model ID (built-in minor engine, Piper ONNX, or custom file).
    suspend fun updateActiveOfflineModel(modelId: String) {
        context.studioDataStore.edit { prefs ->
            prefs[Keys.ACTIVE_OFFLINE_MODEL] = modelId
        }
    }

    // Toggles whether synthesis defaults to the built-in zero-quota minor offline engine.
    suspend fun updatePreferBuiltInMinorEngine(enabled: Boolean) {
        context.studioDataStore.edit { prefs ->
            prefs[Keys.PREFER_MINOR_ENGINE] = enabled
        }
    }

    // Persists the default pitch modulation curve shape used across voice synthesis & presets.
    suspend fun updateDefaultContourShape(shapeName: String) {
        context.studioDataStore.edit { prefs ->
            prefs[Keys.DEFAULT_CONTOUR_SHAPE] = shapeName
        }
    }

    // Persists the user-selected voice clone engine sent to Colab/Kaggle GPU workers.
    suspend fun updateGpuCloneEngine(engineId: String) {
        context.studioDataStore.edit { prefs ->
            prefs[Keys.GPU_CLONE_ENGINE] = engineId.trim().ifBlank { "qwen3_telugu_seedvc" }
        }
    }
}

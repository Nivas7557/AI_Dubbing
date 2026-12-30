// File: DubModels.kt
// Purpose: Central domain models, enums, presets, and serialization helpers shared across
// UI, ViewModels, Room storage, DSP engines, and Colab GPU API payloads.
package com.example.domain.model

import java.util.Locale

// Available dubbing pipelines: Option 1 (offline-first phone studio) vs Option 2 (free Colab/Kaggle GPU 1:1 cloning).
enum class DubEngineMode(val displayName: String, val subtitle: String, val optionBadge: String) {
    ON_DEVICE_GEMINI(
        displayName = "Option 1 • Offline-First Phone Studio",
        subtitle = "ML Kit Translate + Piper ONNX / Minor TTS offline first • optional Gemini AI & Mic ADR",
        optionBadge = "OPTION 1"
    ),
    COLAB_GPU_PRO(
        displayName = "Option 2 • Free GPU 1:1 Clone (Colab / Kaggle)",
        subtitle = "Demucs vocal split → Qwen3-TTS Telugu / IndicF5 / Seed-VC + MuseTalk v1.5 lip-sync",
        optionBadge = "OPTION 2"
    )
}

// User-selectable cross-lingual voice clone engine executed on the free Colab / Kaggle GPU worker.
enum class CloneEnginePreference(
    val id: String,
    val displayName: String,
    val badge: String,
    val subtitle: String
) {
    QWEN3_TTS_TELUGU(
        id = "qwen3_telugu_seedvc",
        displayName = "Qwen3-TTS 1.7B Telugu",
        badge = "BEST TE",
        subtitle = "viswamaicoe/Qwen3-TTS-12Hz-1.7B-Telugu (x-vector + te2dev) • IndicF5/Seed-VC fallback"
    ),
    INDIC_F5(
        id = "indicf5_seedvc",
        displayName = "AI4Bharat IndicF5",
        badge = "INDIC",
        subtitle = "Zero-shot Indic cloning with Whisper reference • Edge-TTS + Seed-VC fallback"
    ),
    SEED_VC_ONLY(
        id = "seedvc_only",
        displayName = "Edge-TTS + Seed-VC",
        badge = "FAST",
        subtitle = "Language-independent actor timbre clone over clean native Edge-TTS speech"
    );

    companion object {
        fun fromId(id: String): CloneEnginePreference =
            entries.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) } ?: QWEN3_TTS_TELUGU
    }
}

// Gender filter tabs used inside the voice persona dropdown picker.
enum class VoiceGender(val label: String) {
    AUTO("Auto"),
    FEMALE("Female"),
    MALE("Male")
}

// Gemini Neural studio voice personas mapped to API voice names and genders.
enum class StudioVoicePersona(
    val displayName: String,
    val toneLabel: String,
    val apiVoiceName: String,
    val gender: VoiceGender
) {
    AUTO("Auto Match", "Matches speaker gender & pitch", "Charon", VoiceGender.AUTO),
    // Female Studio Voices
    KORE("Kore", "Warm Firm Female", "Kore", VoiceGender.FEMALE),
    AOEDE("Aoede", "Breezy Natural Female", "Aoede", VoiceGender.FEMALE),
    LEDA("Leda", "Bright Youthful Female", "Leda", VoiceGender.FEMALE),
    ZEPHYR("Zephyr", "Clear Expressive Female", "Zephyr", VoiceGender.FEMALE),
    // Male Studio Voices
    CHARON("Charon", "Deep Cinema Male", "Charon", VoiceGender.MALE),
    ORUS("Orus", "Firm Baritone Male", "Orus", VoiceGender.MALE),
    FENRIR("Fenrir", "Intense Dynamic Male", "Fenrir", VoiceGender.MALE),
    PUCK("Puck", "Youthful Upbeat Male", "Puck", VoiceGender.MALE),
    ALGENIB("Algenib", "Gravelly Deep Male", "Algenib", VoiceGender.MALE);

    companion object {
        fun fromRaw(raw: String): StudioVoicePersona? {
            val clean = raw.trim()
            val baseName = clean.substringBefore(" (").trim()
            return entries.firstOrNull {
                it != AUTO && (it.name.equals(clean, ignoreCase = true) ||
                    it.apiVoiceName.equals(clean, ignoreCase = true) ||
                    it.displayName.equals(clean, ignoreCase = true) ||
                    it.name.equals(baseName, ignoreCase = true) ||
                    it.apiVoiceName.equals(baseName, ignoreCase = true) ||
                    it.displayName.equals(baseName, ignoreCase = true))
            }
        }

        fun byGender(gender: VoiceGender): List<StudioVoicePersona> = when (gender) {
            VoiceGender.AUTO -> listOf(AUTO)
            VoiceGender.FEMALE -> entries.filter { it.gender == VoiceGender.FEMALE }
            VoiceGender.MALE -> entries.filter { it.gender == VoiceGender.MALE }
        }
    }
}

// Parsed summary displayed in the friendly QuotaLimitBannerCard when API limits trigger.
data class QuotaLimitInfo(
    val modelName: String,
    val dailyLimit: Int?,
    val retryInLabel: String?,
    val summary: String
)

private val QUOTA_LIMIT_REGEX = Regex("limit:\\s*(\\d+)", RegexOption.IGNORE_CASE)
private val QUOTA_MODEL_REGEX = Regex("model:\\s*([a-zA-Z0-9._-]+)", RegexOption.IGNORE_CASE)
private val QUOTA_RETRY_REGEX = Regex("retry in\\s+([0-9hms.]+)", RegexOption.IGNORE_CASE)

// Detects HTTP 429 / free-tier quota errors and extracts model name, daily limit, and retry ETA.
fun parseQuotaLimitError(rawMessage: String): QuotaLimitInfo? {
    val low = rawMessage.lowercase(Locale.US)
    val isQuota = "quota" in low || "rate limit" in low || "429" in low || "resource_exhausted" in low
    if (!isQuota) return null
    val limit = QUOTA_LIMIT_REGEX.find(rawMessage)?.groupValues?.getOrNull(1)?.toIntOrNull()
    val model = QUOTA_MODEL_REGEX.find(rawMessage)?.groupValues?.getOrNull(1) ?: "Gemini TTS"
    val retryRaw = QUOTA_RETRY_REGEX.find(rawMessage)?.groupValues?.getOrNull(1)
    val retryClean = retryRaw?.substringBefore('.')?.let { raw ->
        if (!raw.endsWith("s") && raw.contains("m")) raw else raw
    }
    val summary = buildString {
        append("Free-tier daily limit reached on $model")
        if (limit != null) append(" ($limit req/day)")
        append(". ")
        if (!retryClean.isNullOrBlank()) {
            append("Resets in ~$retryClean. ")
        }
        append("Use Offline TTS, Record Mic ADR, or switch to Option 2 GPU Clone (unlimited).")
    }
    return QuotaLimitInfo(
        modelName = model,
        dailyLimit = limit,
        retryInLabel = retryClean,
        summary = summary
    )
}

// Lifecycle status badge shown on Home and Dub Console project cards.
enum class ProjectStatus(val label: String) {
    DRAFT("Draft"),
    ANALYZING("Analyzing"),
    SCRIPT_READY("Script Ready"),
    SYNTHESIZING("Synthesizing"),
    READY("Dub Ready"),
    FAILED("Failed")
}

// Classical 9 acting emotions (Navarasa), each grouping 4 nuanced vocal shades (36 total).
enum class RasaCategory(val title: String, val subtitle: String) {
    SHANTA("Shanta", "Calm & Stoic"),
    SHRINGARA("Shringara", "Love & Whisper"),
    HASYA("Hasya", "Joy & Satire"),
    KARUNA("Karuna", "Sorrow & Grief"),
    RAUDRA("Raudra", "Fury & Wrath"),
    VEERA("Veera", "Heroic & Bold"),
    BHAYANAKA("Bhayanaka", "Fear & Panic"),
    BIBHATSA("Bibhatsa", "Scorn & Disgust"),
    ADBHUTA("Adbhuta", "Wonder & Drama")
}

/**
 * 54 Curated Vocal Emotions (6 acting shades per Navarasa) paired with continuous
 * VoiceModulationProfile sliders for unlimited vocal expression during synthesis.
 */
enum class EmotionTag(
    val label: String,
    val rasa: RasaCategory,
    val ttsTag: String?,
    val defaultPitch: Float = 1.0f,
    val defaultEnergy: Float = 0.78f,
    val defaultSpeed: Float = 1.0f
) {
    // 1. Shanta (Calm / Composed)
    NEUTRAL("Neutral", RasaCategory.SHANTA, null, 1.0f, 0.72f, 1.0f),
    SERENE("Serene", RasaCategory.SHANTA, "[calmly]", 0.96f, 0.62f, 0.92f),
    STOIC("Stoic", RasaCategory.SHANTA, "[steadily]", 0.90f, 0.75f, 0.94f),
    MEDITATIVE("Meditative", RasaCategory.SHANTA, "[softly]", 0.88f, 0.50f, 0.84f),
    DEADPAN("Deadpan", RasaCategory.SHANTA, "[flatly]", 0.91f, 0.56f, 0.95f),
    WISE_SAGE("Wise Sage", RasaCategory.SHANTA, "[calmly]", 0.86f, 0.68f, 0.86f),

    // 2. Shringara (Love / Intimacy)
    WHISPER("Whisper", RasaCategory.SHRINGARA, "[whispers]", 0.94f, 0.36f, 0.86f),
    TENDER("Tender", RasaCategory.SHRINGARA, "[warmly]", 0.97f, 0.58f, 0.90f),
    ROMANTIC("Romantic", RasaCategory.SHRINGARA, "[affectionately]", 0.98f, 0.64f, 0.91f),
    YEARNING("Yearning", RasaCategory.SHRINGARA, "[sighs]", 0.95f, 0.54f, 0.86f),
    SEDUCTIVE("Intimate", RasaCategory.SHRINGARA, "[softly]", 0.92f, 0.44f, 0.84f),
    SOOTHING("Soothing", RasaCategory.SHRINGARA, "[gently]", 0.96f, 0.52f, 0.87f),

    // 3. Hasya (Joy / Humor / Satire)
    HAPPY("Upbeat", RasaCategory.HASYA, "[cheerfully]", 1.08f, 0.86f, 1.06f),
    PLAYFUL("Playful", RasaCategory.HASYA, "[playfully]", 1.10f, 0.84f, 1.08f),
    GIGGLING("Giggling", RasaCategory.HASYA, "[laughing]", 1.14f, 0.88f, 1.12f),
    SARCASTIC("Sarcastic", RasaCategory.HASYA, "[sarcastically]", 1.02f, 0.74f, 0.95f),
    TEASING("Teasing", RasaCategory.HASYA, "[playfully]", 1.09f, 0.76f, 1.04f),
    EVIL_LAUGH("Wicked Laugh", RasaCategory.HASYA, "[laughing]", 0.88f, 0.90f, 0.96f),

    // 4. Karuna (Sorrow / Grief)
    SAD("Somber", RasaCategory.KARUNA, "[sadly]", 0.89f, 0.52f, 0.86f),
    HEARTBROKEN("Heartbroken", RasaCategory.KARUNA, "[sorrowfully]", 0.86f, 0.48f, 0.82f),
    WEEPING("Weeping", RasaCategory.KARUNA, "[crying]", 0.94f, 0.44f, 0.80f),
    NOSTALGIC("Nostalgic", RasaCategory.KARUNA, "[wistfully]", 0.93f, 0.55f, 0.88f),
    PLEADING("Pleading", RasaCategory.KARUNA, "[pleadingly]", 1.04f, 0.62f, 0.94f),
    SOBBING("Sobbing", RasaCategory.KARUNA, "[sobbing]", 0.96f, 0.40f, 0.76f),

    // 5. Raudra (Fury / Wrath)
    ANGRY("Fierce", RasaCategory.RAUDRA, "[angrily]", 1.08f, 0.94f, 1.06f),
    RAGE_SHOUT("Rage Shout", RasaCategory.RAUDRA, "[shouting]", 1.20f, 1.00f, 1.14f),
    VENOMOUS("Venomous", RasaCategory.RAUDRA, "[coldly]", 0.92f, 0.86f, 0.92f),
    SNARLING("Snarling", RasaCategory.RAUDRA, "[growling]", 0.84f, 0.92f, 0.96f),
    THREATENING("Threatening", RasaCategory.RAUDRA, "[menacingly]", 0.82f, 0.88f, 0.86f),
    FRUSTRATED("Frustrated", RasaCategory.RAUDRA, "[irritated]", 1.05f, 0.86f, 1.10f),

    // 6. Veera (Heroic / Courage)
    INTENSE("Intense", RasaCategory.VEERA, "[intensely]", 1.06f, 0.92f, 1.04f),
    COMMANDING("Commanding", RasaCategory.VEERA, "[authoritatively]", 0.92f, 0.94f, 0.96f),
    TRIUMPHANT("Triumphant", RasaCategory.VEERA, "[excited]", 1.12f, 0.96f, 1.08f),
    DEFIANT("Defiant", RasaCategory.VEERA, "[firmly]", 1.03f, 0.90f, 0.98f),
    BATTLE_CRY("Battle Cry", RasaCategory.VEERA, "[shouting]", 1.18f, 1.00f, 1.16f),
    TRAILER_DEEP("Trailer Bass", RasaCategory.VEERA, "[dramatically]", 0.78f, 0.94f, 0.84f),

    // 7. Bhayanaka (Fear / Panic)
    TERRIFIED("Terrified", RasaCategory.BHAYANAKA, "[scared]", 1.12f, 0.62f, 1.04f),
    TREMBLING("Trembling", RasaCategory.BHAYANAKA, "[nervously]", 1.03f, 0.48f, 0.88f),
    PANICKED("Panicked", RasaCategory.BHAYANAKA, "[panicking]", 1.18f, 0.88f, 1.22f),
    PARANOID("Paranoid", RasaCategory.BHAYANAKA, "[whispers]", 1.04f, 0.42f, 1.08f),
    STARTLED("Startled", RasaCategory.BHAYANAKA, "[gasps]", 1.16f, 0.78f, 1.18f),
    HAUNTED("Haunted", RasaCategory.BHAYANAKA, "[eerily]", 0.88f, 0.46f, 0.82f),

    // 8. Bibhatsa (Disgust / Scorn)
    DISGUSTED("Disgusted", RasaCategory.BIBHATSA, "[disgusted]", 0.91f, 0.76f, 0.92f),
    MOCKING("Mocking", RasaCategory.BIBHATSA, "[mockingly]", 1.07f, 0.78f, 0.98f),
    BITTER("Bitter", RasaCategory.BIBHATSA, "[bitterly]", 0.88f, 0.74f, 0.90f),
    COLD_SCORN("Cold Scorn", RasaCategory.BIBHATSA, "[scornfully]", 0.90f, 0.70f, 0.88f),
    CYNICAL("Cynical", RasaCategory.BIBHATSA, "[dryly]", 0.93f, 0.66f, 0.94f),
    LOATHING("Loathing", RasaCategory.BIBHATSA, "[sneering]", 0.85f, 0.82f, 0.88f),

    // 9. Adbhuta (Wonder / Drama)
    DRAMATIC("Dramatic", RasaCategory.ADBHUTA, "[dramatically]", 1.04f, 0.88f, 0.94f),
    AWE_STRUCK("Awe-Struck", RasaCategory.ADBHUTA, "[amazed]", 1.09f, 0.76f, 0.90f),
    BREATHLESS("Breathless", RasaCategory.ADBHUTA, "[gasps]", 1.10f, 0.60f, 1.16f),
    MYSTERIOUS("Mysterious", RasaCategory.ADBHUTA, "[mysteriously]", 0.92f, 0.54f, 0.85f),
    SUSPENSE("Suspense", RasaCategory.ADBHUTA, "[tensely]", 0.95f, 0.58f, 0.84f),
    ECSTATIC("Ecstatic", RasaCategory.ADBHUTA, "[ecstatic]", 1.16f, 0.95f, 1.14f);

    companion object {
        fun fromRaw(raw: String): EmotionTag {
            val normalized = raw.trim().uppercase(Locale.US)
            return entries.firstOrNull {
                it.name == normalized || it.label.uppercase(Locale.US) == normalized
            } ?: NEUTRAL
        }

        fun byRasa(rasa: RasaCategory): List<EmotionTag> = entries.filter { it.rasa == rasa }
    }
}

// Supported dubbing output languages with BCP-47 locale tags and ISO codes.
enum class DubLanguage(val displayName: String, val localeTag: String, val isoCode: String) {
    ENGLISH("English", "en-US", "en"),
    TELUGU("Telugu", "te-IN", "te"),
    HINDI("Hindi", "hi-IN", "hi"),
    TAMIL("Tamil", "ta-IN", "ta"),
    KANNADA("Kannada", "kn-IN", "kn"),
    MALAYALAM("Malayalam", "ml-IN", "ml"),
    SPANISH("Spanish", "es-ES", "es"),
    FRENCH("French", "fr-FR", "fr"),
    JAPANESE("Japanese", "ja-JP", "ja");

    companion object {
        fun fromCodeOrName(value: String): DubLanguage {
            return entries.firstOrNull {
                it.isoCode.equals(value, ignoreCase = true) ||
                    it.displayName.equals(value, ignoreCase = true)
            } ?: ENGLISH
        }
    }
}

// Extracted acoustic and video metadata passed into Gemini analysis.
data class VideoTelemetry(
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val fps: Float,
    val hasAudio: Boolean,
    val estimatedPitchHz: Float,
    val voiceProfileLabel: String,
    val detectedPausesCount: Int
)

// Detected spoken-activity burst extracted from the source audio waveform for precise cue alignment.
data class AcousticSpeechWindow(
    val startMs: Long,
    val endMs: Long,
    val avgPitchHz: Float,
    val avgRms: Float,
    val peakRms: Float,
    val tempoHint: String
)

// Normalized waveform bar amplitudes rendered behind the pitch curve editor.
data class SegmentWaveformData(
    val primaryBars: List<Float> = emptyList(),
    val referenceBars: List<Float> = emptyList(),
    val hasDubAudio: Boolean = false
)

// Real-time mixer parameters controlling live pitch, throat depth, BGM volume, and lip offset.
data class ModulationSettings(
    val pitchShift: Float = 1.0f,
    val throatDepth: Float = 0.0f,
    val bgmBalance: Float = 0.35f,
    val lipOffsetMs: Int = 0
)

// Continuous studio voice modulation profile going far beyond discrete emotion presets.
// Persisted in DataStore and applied directly inside the synthesis DSP pipeline.
data class VoiceModulationProfile(
    // Pitch offset in musical semitones (-12..+12 st; 0 = neutral).
    val pitchSemitones: Float = 0f,
    // Master speaking speed multiplier (0.60x..1.60x).
    val speedMultiplier: Float = 1.0f,
    // Scales emotion dynamics, emphasis, and contour depth (0.0..2.0).
    val emotionIntensity: Float = 1.0f,
    // Continuous mood axis: -1.0 (dark/sorrow/gritty) .. 0.0 .. +1.0 (bright/warm/joyful).
    val valence: Float = 0f,
    // Continuous energy axis: 0.0 (calm/whisper) .. 1.0 (shouting/explosive).
    val arousal: Float = 0.55f,
    // Vocal tract thickness / chest formant shift: -1.0 (light/youth) .. +1.0 (deep/baritone).
    val formantDepth: Float = 0f,
    // Expressive vibrato / trembling modulation depth (0.0..1.0).
    val vibratoDepth: Float = 0f,
    // Aspiration / whisper air texture blended into speech envelope (0.0..1.0).
    val breathiness: Float = 0.15f,
    // Low-shelf chest warmth boost (0.0..1.0).
    val warmth: Float = 0.25f,
    // High-shelf crisp clarity / air presence (0.0..1.0).
    val airPresence: Float = 0.35f,
    // Scales intra-word pitch/loudness dynamic swing (0.0..1.5).
    val expressionSwing: Float = 0.85f
) {
    // Converts semitone shift to linear playback/synthesis pitch ratio.
    val pitchRatio: Float
        get() = Math.pow(2.0, pitchSemitones.toDouble() / 12.0).toFloat().coerceIn(0.50f, 2.00f)
}

// One-tap continuous modulation archetypes for fast, high-efficiency voice styling.
enum class ModulationArchetype(
    val displayName: String,
    val profile: VoiceModulationProfile
) {
    NATURAL(
        "Natural",
        VoiceModulationProfile()
    ),
    CINEMA_DEEP(
        "Cinema Deep",
        VoiceModulationProfile(
            pitchSemitones = -2.5f,
            speedMultiplier = 0.92f,
            emotionIntensity = 1.25f,
            valence = -0.25f,
            arousal = 0.60f,
            formantDepth = 0.65f,
            warmth = 0.68f,
            airPresence = 0.28f,
            expressionSwing = 1.0f
        )
    ),
    HEROIC_PUNCH(
        "Heroic Punch",
        VoiceModulationProfile(
            pitchSemitones = -0.8f,
            speedMultiplier = 1.06f,
            emotionIntensity = 1.55f,
            valence = 0.25f,
            arousal = 0.90f,
            formantDepth = 0.35f,
            warmth = 0.45f,
            airPresence = 0.58f,
            expressionSwing = 1.25f
        )
    ),
    INTIMATE_WHISPER(
        "Whisper",
        VoiceModulationProfile(
            pitchSemitones = -1.0f,
            speedMultiplier = 0.84f,
            emotionIntensity = 1.15f,
            valence = 0.10f,
            arousal = 0.20f,
            formantDepth = -0.10f,
            breathiness = 0.78f,
            warmth = 0.42f,
            airPresence = 0.65f,
            expressionSwing = 0.90f
        )
    ),
    DARK_VILLAIN(
        "Dark Villain",
        VoiceModulationProfile(
            pitchSemitones = -4.0f,
            speedMultiplier = 0.86f,
            emotionIntensity = 1.65f,
            valence = -0.78f,
            arousal = 0.72f,
            formantDepth = 0.82f,
            vibratoDepth = 0.16f,
            breathiness = 0.24f,
            warmth = 0.72f,
            airPresence = 0.30f,
            expressionSwing = 1.20f
        )
    ),
    BRIGHT_YOUTH(
        "Bright Youth",
        VoiceModulationProfile(
            pitchSemitones = 2.8f,
            speedMultiplier = 1.10f,
            emotionIntensity = 1.20f,
            valence = 0.70f,
            arousal = 0.78f,
            formantDepth = -0.52f,
            warmth = 0.18f,
            airPresence = 0.62f,
            expressionSwing = 1.10f
        )
    ),
    TRAILER_BASS(
        "Trailer Bass",
        VoiceModulationProfile(
            pitchSemitones = -5.5f,
            speedMultiplier = 0.82f,
            emotionIntensity = 1.70f,
            valence = -0.45f,
            arousal = 0.82f,
            formantDepth = 0.95f,
            warmth = 0.88f,
            airPresence = 0.42f,
            expressionSwing = 1.30f
        )
    ),
    PANIC_TREMOR(
        "Panic Tremor",
        VoiceModulationProfile(
            pitchSemitones = 2.2f,
            speedMultiplier = 1.24f,
            emotionIntensity = 1.80f,
            valence = -0.65f,
            arousal = 0.95f,
            formantDepth = -0.25f,
            vibratoDepth = 0.74f,
            breathiness = 0.42f,
            warmth = 0.18f,
            airPresence = 0.50f,
            expressionSwing = 1.40f
        )
    )
}

// Studio Audio Effects Rack state persisted in DataStore and shared by local DSP & GPU FFmpeg.
data class AudioFxRackSettings(
    val enabled: Boolean = true,
    val noiseReductionEnabled: Boolean = true,
    val noiseReductionStrength: Float = 0.40f,
    val reverbEnabled: Boolean = false,
    val reverbRoomSize: Float = 0.38f,
    val reverbWetMix: Float = 0.20f,
    val echoEnabled: Boolean = false,
    val echoDelayMs: Int = 240,
    val echoFeedback: Float = 0.32f,
    val echoWetMix: Float = 0.18f
) {
    // Counts how many FX modules are currently turned on with non-zero strength/mix.
    val activeModuleCount: Int
        get() = if (!enabled) 0 else {
            (if (noiseReductionEnabled && noiseReductionStrength > 0.02f) 1 else 0) +
                (if (reverbEnabled && reverbWetMix > 0.02f) 1 else 0) +
                (if (echoEnabled && echoWetMix > 0.02f) 1 else 0)
        }
}

// One-tap studio FX rack presets covering dry podcast, cinema room, epic hall, and cave drama.
enum class AudioFxPreset(
    val displayName: String,
    val settings: AudioFxRackSettings
) {
    CLEAN_STUDIO(
        "Clean Studio",
        AudioFxRackSettings(
            enabled = true,
            noiseReductionEnabled = true,
            noiseReductionStrength = 0.45f,
            reverbEnabled = false,
            echoEnabled = false
        )
    ),
    CINEMA_ROOM(
        "Cinema Room",
        AudioFxRackSettings(
            enabled = true,
            noiseReductionEnabled = true,
            noiseReductionStrength = 0.40f,
            reverbEnabled = true,
            reverbRoomSize = 0.38f,
            reverbWetMix = 0.20f,
            echoEnabled = false
        )
    ),
    EPIC_HALL(
        "Epic Hall",
        AudioFxRackSettings(
            enabled = true,
            noiseReductionEnabled = true,
            noiseReductionStrength = 0.35f,
            reverbEnabled = true,
            reverbRoomSize = 0.78f,
            reverbWetMix = 0.36f,
            echoEnabled = true,
            echoDelayMs = 280,
            echoFeedback = 0.28f,
            echoWetMix = 0.16f
        )
    ),
    CAVE_DRAMATIC(
        "Cave / Drama",
        AudioFxRackSettings(
            enabled = true,
            noiseReductionEnabled = true,
            noiseReductionStrength = 0.30f,
            reverbEnabled = true,
            reverbRoomSize = 0.88f,
            reverbWetMix = 0.44f,
            echoEnabled = true,
            echoDelayMs = 420,
            echoFeedback = 0.48f,
            echoWetMix = 0.28f
        )
    ),
    PODCAST_DRY(
        "Podcast Dry",
        AudioFxRackSettings(
            enabled = true,
            noiseReductionEnabled = true,
            noiseReductionStrength = 0.72f,
            reverbEnabled = false,
            echoEnabled = false
        )
    ),
    BYPASS_RAW(
        "Bypass",
        AudioFxRackSettings(
            enabled = false,
            noiseReductionEnabled = false,
            reverbEnabled = false,
            echoEnabled = false
        )
    )
}

enum class NeuralTuningPreset(
    val displayName: String,
    val tuning: NeuralEngineTuning
) {
    NATURAL_CINEMA(
        "Natural Cinema",
        NeuralEngineTuning(
            timbreWarmth = 0.25f,
            airPresence = 0.35f,
            breathTexture = 0.20f,
            prosodyStrength = 0.80f,
            formantPreserve = 0.85f,
            cloneDiffusionSteps = 32,
            f0Conditioning = false
        )
    ),
    WARM_BARITONE(
        "Warm Baritone",
        NeuralEngineTuning(
            timbreWarmth = 0.65f,
            airPresence = 0.22f,
            breathTexture = 0.16f,
            prosodyStrength = 0.75f,
            formantPreserve = 0.90f,
            cloneDiffusionSteps = 35,
            f0Conditioning = false
        )
    ),
    CRISP_NARRATOR(
        "Crisp Narrator",
        NeuralEngineTuning(
            timbreWarmth = 0.15f,
            airPresence = 0.68f,
            breathTexture = 0.12f,
            prosodyStrength = 0.65f,
            formantPreserve = 0.88f,
            cloneDiffusionSteps = 30,
            f0Conditioning = false
        )
    ),
    INTIMATE_WHISPER(
        "Intimate Whisper",
        NeuralEngineTuning(
            timbreWarmth = 0.38f,
            airPresence = 0.52f,
            breathTexture = 0.72f,
            prosodyStrength = 1.05f,
            formantPreserve = 0.85f,
            cloneDiffusionSteps = 36,
            f0Conditioning = false
        )
    ),
    DRAMATIC_ACTION(
        "Dramatic Action",
        NeuralEngineTuning(
            timbreWarmth = 0.42f,
            airPresence = 0.58f,
            breathTexture = 0.28f,
            prosodyStrength = 1.25f,
            formantPreserve = 0.80f,
            cloneDiffusionSteps = 36,
            f0Conditioning = false
        )
    )
}

data class NeuralEngineTuning(
    val timbreWarmth: Float = 0.25f,
    val airPresence: Float = 0.35f,
    val breathTexture: Float = 0.20f,
    val prosodyStrength: Float = 0.80f,
    val formantPreserve: Float = 0.85f,
    val cloneDiffusionSteps: Int = 32,
    val f0Conditioning: Boolean = true
)

enum class WordInflectionEffect(val label: String, val ttsTag: String?) {
    NATURAL("Natural", null),
    LOUD_PEAK("Loud Peak", "[shouting]"),
    FEAR_TREMOR("Fear Tremor", "[scared]"),
    WHISPER_DROP("Whisper", "[whispers]"),
    SLOW_HEAVY("Slow Heavy", "[slowly]");

    companion object {
        fun fromRaw(raw: String): WordInflectionEffect {
            return entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: NATURAL
        }
    }
}

enum class WordContourShape(val label: String, val hint: String) {
    STEADY("Steady", "Same mode & speed across word"),
    LINEAR("Linear", "Straight ramp start -> end"),
    EXPONENTIAL("Exponential", "Accelerating curve shift"),
    S_CURVE("S-Curve", "Smooth cinematic ease"),
    ATTACK_DROP("Punch -> Drop", "1st syllable fast/loud, tail slow"),
    RISE_SWELL("Slow -> Surge", "Slow start surging into peak");

    companion object {
        fun fromRaw(raw: String): WordContourShape =
            entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: STEADY
    }

// Evaluates normalized interpolation progress (0..1) using the chosen curve shape.
    fun eval(tRaw: Float): Float {
        val t = tRaw.coerceIn(0f, 1f)
        return when (this) {
            STEADY -> 0f
            LINEAR -> t
            EXPONENTIAL -> t * t * kotlin.math.sqrt(t.toDouble()).toFloat()
            S_CURVE -> t * t * (3f - 2f * t)
            ATTACK_DROP -> {
                val inv = 1f - t
                1f - inv * inv * inv
            }
            RISE_SWELL -> t * t * t
        }
    }
}

// Per-word keyframe holding start/end pitch, loudness, speed, vocal effect, and interpolation curve.
data class WordInflectionPoint(
    val wordIndex: Int,
    val word: String,
    val pitchMultiplier: Float = 1.0f,
    val endPitchMultiplier: Float = pitchMultiplier,
    val loudness: Float = 0.80f,
    val endLoudness: Float = loudness,
    val startSpeed: Float = 1.0f,
    val endSpeed: Float = startSpeed,
    val effect: WordInflectionEffect = WordInflectionEffect.NATURAL,
    val endEffect: WordInflectionEffect = effect,
    val contourShape: WordContourShape = WordContourShape.STEADY
)

// Generates default word-level inflection keyframes seeded from the segment's emotion and sliders.
fun buildDefaultWordInflections(
    text: String,
    emotion: EmotionTag,
    basePitch: Float,
    baseEnergy: Float,
    baseSpeed: Float = 1.0f
): List<WordInflectionPoint> {
    val words = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    if (words.isEmpty()) return emptyList()
    val defaultEffect = when (emotion.rasa) {
        RasaCategory.RAUDRA, RasaCategory.VEERA ->
            if (baseEnergy >= 0.86f || emotion == EmotionTag.RAGE_SHOUT) WordInflectionEffect.LOUD_PEAK else WordInflectionEffect.NATURAL
        RasaCategory.SHRINGARA ->
            if (emotion == EmotionTag.WHISPER) WordInflectionEffect.WHISPER_DROP else WordInflectionEffect.NATURAL
        RasaCategory.BHAYANAKA -> WordInflectionEffect.FEAR_TREMOR
        RasaCategory.KARUNA, RasaCategory.BIBHATSA ->
            if (emotion == EmotionTag.WEEPING || emotion == EmotionTag.HEARTBROKEN) WordInflectionEffect.FEAR_TREMOR else WordInflectionEffect.SLOW_HEAVY
        RasaCategory.ADBHUTA ->
            if (emotion == EmotionTag.BREATHLESS) WordInflectionEffect.WHISPER_DROP else WordInflectionEffect.SLOW_HEAVY
        else -> WordInflectionEffect.NATURAL
    }
    val clampedPitch = basePitch.coerceIn(0.70f, 1.35f)
    val clampedLoud = baseEnergy.coerceIn(0.20f, 1.0f)
    val clampedSpeed = baseSpeed.coerceIn(0.65f, 1.45f)
    return words.mapIndexed { idx, w ->
        val startEff = if (idx == 0 && (emotion == EmotionTag.INTENSE || emotion == EmotionTag.RAGE_SHOUT)) {
            WordInflectionEffect.LOUD_PEAK
        } else {
            defaultEffect
        }
        WordInflectionPoint(
            wordIndex = idx,
            word = w,
            pitchMultiplier = clampedPitch,
            endPitchMultiplier = clampedPitch,
            loudness = clampedLoud,
            endLoudness = clampedLoud,
            startSpeed = clampedSpeed,
            endSpeed = clampedSpeed,
            effect = startEff,
            endEffect = startEff,
            contourShape = WordContourShape.STEADY
        )
    }
}

// Serializes word inflection keyframes into compact JSON stored in Room.
fun encodeWordInflections(points: List<WordInflectionPoint>): String {
    if (points.isEmpty()) return ""
    val arr = org.json.JSONArray()
    points.forEach { pt ->
        arr.put(org.json.JSONObject().apply {
            put("i", pt.wordIndex)
            put("w", pt.word)
            put("p", pt.pitchMultiplier.toDouble())
            put("ep", pt.endPitchMultiplier.toDouble())
            put("l", pt.loudness.toDouble())
            put("el", pt.endLoudness.toDouble())
            put("ss", pt.startSpeed.toDouble())
            put("es", pt.endSpeed.toDouble())
            put("e", pt.effect.name)
            put("ee", pt.endEffect.name)
            put("cs", pt.contourShape.name)
        })
    }
    return arr.toString()
}

// Parses persisted JSON inflection curves and safely aligns them with current edited text words.
fun decodeWordInflections(
    json: String,
    fallbackText: String,
    fallbackEmotion: EmotionTag,
    fallbackPitch: Float,
    fallbackEnergy: Float,
    fallbackSpeed: Float = 1.0f
): List<WordInflectionPoint> {
    val currentWords = fallbackText.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    if (currentWords.isEmpty()) return emptyList()
    if (json.isBlank()) {
        return buildDefaultWordInflections(fallbackText, fallbackEmotion, fallbackPitch, fallbackEnergy, fallbackSpeed)
    }
    return try {
        val arr = org.json.JSONArray(json)
        val parsed = (0 until arr.length()).map { idx ->
            val obj = arr.getJSONObject(idx)
            val startP = obj.optDouble("p", fallbackPitch.toDouble()).toFloat().coerceIn(0.70f, 1.35f)
            val startL = obj.optDouble("l", fallbackEnergy.toDouble()).toFloat().coerceIn(0.20f, 1.0f)
            val startS = obj.optDouble("ss", fallbackSpeed.toDouble()).toFloat().coerceIn(0.65f, 1.45f)
            val startE = WordInflectionEffect.fromRaw(obj.optString("e", "NATURAL"))
            WordInflectionPoint(
                wordIndex = obj.optInt("i", idx),
                word = obj.optString("w", currentWords.getOrElse(idx) { "" }),
                pitchMultiplier = startP,
                endPitchMultiplier = obj.optDouble("ep", startP.toDouble()).toFloat().coerceIn(0.70f, 1.35f),
                loudness = startL,
                endLoudness = obj.optDouble("el", startL.toDouble()).toFloat().coerceIn(0.20f, 1.0f),
                startSpeed = startS,
                endSpeed = obj.optDouble("es", startS.toDouble()).toFloat().coerceIn(0.65f, 1.45f),
                effect = startE,
                endEffect = WordInflectionEffect.fromRaw(obj.optString("ee", startE.name)),
                contourShape = WordContourShape.fromRaw(obj.optString("cs", "STEADY"))
            )
        }
        currentWords.mapIndexed { idx, word ->
            val existing = parsed.getOrNull(idx)
            if (existing != null) existing.copy(wordIndex = idx, word = word)
            else WordInflectionPoint(
                wordIndex = idx,
                word = word,
                pitchMultiplier = fallbackPitch.coerceIn(0.70f, 1.35f),
                endPitchMultiplier = fallbackPitch.coerceIn(0.70f, 1.35f),
                loudness = fallbackEnergy.coerceIn(0.20f, 1.0f),
                endLoudness = fallbackEnergy.coerceIn(0.20f, 1.0f),
                startSpeed = fallbackSpeed.coerceIn(0.65f, 1.45f),
                endSpeed = fallbackSpeed.coerceIn(0.65f, 1.45f),
                effect = WordInflectionEffect.NATURAL,
                endEffect = WordInflectionEffect.NATURAL,
                contourShape = WordContourShape.STEADY
            )
        }
    } catch (_: Exception) {
        buildDefaultWordInflections(fallbackText, fallbackEmotion, fallbackPitch, fallbackEnergy, fallbackSpeed)
    }
}

// Formats milliseconds as MM:SS.t (e.g. 01:08.4) for timeline cues and player readouts.
fun formatTimestampMs(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val totalSeconds = safe / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    val tenths = (safe % 1000L) / 100L
    return String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
}

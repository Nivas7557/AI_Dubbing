package com.example.domain.model

import java.util.Locale

enum class DubEngineMode(val displayName: String, val subtitle: String) {
    ON_DEVICE_GEMINI(
        displayName = "Built-in Gemini Neural Voice",
        subtitle = "Natural Gemini 3.1 studio actors matched to speaker tone & emotion"
    ),
    COLAB_GPU_PRO(
        displayName = "Linked Free Colab GPU (1:1 Clone)",
        subtitle = "Demucs vocal split + Seed-VC original voice clone + lossless MP4"
    )
}

enum class StudioVoicePersona(
    val displayName: String,
    val toneLabel: String,
    val apiVoiceName: String
) {
    AUTO("Auto Match", "Matches speaker pitch & gender", "Charon"),
    CHARON("Charon", "Deep Cinema Male", "Charon"),
    ORUS("Orus", "Firm Baritone Male", "Orus"),
    FENRIR("Fenrir", "Intense Dynamic Male", "Fenrir"),
    PUCK("Puck", "Youthful Upbeat Male", "Puck"),
    ALGENIB("Algenib", "Gravelly Deep Male", "Algenib"),
    KORE("Kore", "Warm Firm Female", "Kore"),
    AOEDE("Aoede", "Breezy Natural Female", "Aoede"),
    LEDA("Leda", "Bright Youthful Female", "Leda"),
    ZEPHYR("Zephyr", "Clear Expressive Voice", "Zephyr")
}

enum class ProjectStatus(val label: String) {
    DRAFT("Draft"),
    ANALYZING("Analyzing"),
    SCRIPT_READY("Script Ready"),
    SYNTHESIZING("Synthesizing"),
    READY("Dub Ready"),
    FAILED("Failed")
}

enum class EmotionTag(val label: String) {
    NEUTRAL("Neutral"),
    INTENSE("Intense"),
    ANGRY("Fierce"),
    WHISPER("Whisper"),
    HAPPY("Upbeat"),
    SAD("Somber"),
    DRAMATIC("Dramatic");

    companion object {
        fun fromRaw(raw: String): EmotionTag {
            val normalized = raw.trim().uppercase(Locale.US)
            return entries.firstOrNull { it.name == normalized || it.label.uppercase(Locale.US) == normalized }
                ?: NEUTRAL
        }
    }
}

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

data class ModulationSettings(
    val pitchShift: Float = 1.0f,
    val throatDepth: Float = 0.0f,
    val bgmBalance: Float = 0.35f,
    val lipOffsetMs: Int = 0
)

fun formatTimestampMs(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val totalSeconds = safe / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    val tenths = (safe % 1000L) / 100L
    return String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
}

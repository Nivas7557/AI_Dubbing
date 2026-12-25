package com.example.domain.model

import java.util.Locale

enum class DubEngineMode(val displayName: String, val subtitle: String) {
    ON_DEVICE_GEMINI(
        displayName = "Built-in Gemini + DSP",
        subtitle = "Instant lip-timed script, pitch/depth match & BGM mix"
    ),
    COLAB_GPU_PRO(
        displayName = "Linked Free Colab GPU",
        subtitle = "Demucs split + CosyVoice2 clone + MuseTalk crisp lip-sync"
    )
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
    val throatDepth: Float = 0.25f,
    val bgmBalance: Float = 0.30f,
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

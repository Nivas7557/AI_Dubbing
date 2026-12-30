// File: AppContainer.kt
// Purpose: Manual dependency injection container that lazily creates and shares
// repositories, AI services, audio DSP processors, media exporter, and GPU API client.
package com.example.di

import android.content.Context
import com.example.ai.GeminiDubbingService
import com.example.audio.BgmVocalSuppressor
import com.example.audio.MicGuideRecorder
import com.example.audio.OfflineTranslatorService
import com.example.audio.OnDeviceDubSynthesizer
import com.example.audio.OnnxPiperEngine
import com.example.audio.VideoMetadataInspector
import com.example.data.local.DubProjectRepository
import com.example.data.local.SettingsRepository
import com.example.data.local.VoxDubDatabase
import com.example.data.models.OfflineModelManager
import com.example.media.Mp4ExportManager
import com.example.network.ColabWorkerClient

// Holds application-scoped singletons without requiring Hilt/Dagger annotation processing.
class AppContainer(context: Context) {
    // Store applicationContext to prevent leaking Activity references.
    val appContext: Context = context.applicationContext
    // Room database backing projects and dialogue cues.
    private val database by lazy { VoxDubDatabase.getInstance(appContext) }

    // CRUD repository for dubbing projects and cue segments.
    val projectRepository by lazy { DubProjectRepository(database.dubDao()) }
    // DataStore-backed user preferences (Colab URL, neural tuning, audio FX rack).
    val settingsRepository by lazy { SettingsRepository(appContext) }
    // Video/audio telemetry, waveform extractor, and actor reference sampler.
    val metadataInspector by lazy { VideoMetadataInspector(appContext) }
    // On-device Mid-Side / vocal-band BGM isolator that removes original actor voice.
    val bgmVocalSuppressor by lazy { BgmVocalSuppressor(appContext) }
    // Firebase AI Logic Gemini multimodal script & emotion analyzer.
    val geminiDubbingService by lazy { GeminiDubbingService(appContext) }
    // Embedded C++ ONNX Runtime brain executing downloaded Piper .onnx models offline.
    val onnxPiperEngine by lazy { OnnxPiperEngine() }
    // Option 1 local TTS synthesizer with frame-aligned mapping, chunked offline engine & FX rack.
    val onDeviceSynthesizer by lazy { OnDeviceDubSynthesizer(appContext, onnxPiperEngine) }
    // Microphone WAV recorder for per-cue human ADR acting guides.
    val micGuideRecorder by lazy { MicGuideRecorder(appContext) }
    // Media3 Transformer MP4 exporter saving dubbed videos to Movies/VoxDub.
    val mp4ExportManager by lazy { Mp4ExportManager(appContext) }
    // Retrofit/OkHttp client talking to the Option 2 remote GPU cloning worker.
    val colabWorkerClient by lazy { ColabWorkerClient(appContext) }
    // One-time offline model downloader & custom AI engine registry.
    val offlineModelManager by lazy { OfflineModelManager(appContext) }
    // Free zero-quota on-device offline translator powered by Google ML Kit Translate.
    val offlineTranslatorService by lazy { OfflineTranslatorService() }
    // Embedded C++ ONNX Runtime Whisper STT engine transcribing speech bursts offline.
    val whisperOnnxEngine by lazy { com.example.audio.WhisperOnnxEngine() }
}

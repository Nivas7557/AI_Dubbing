package com.example.di

import android.content.Context
import com.example.ai.GeminiDubbingService
import com.example.audio.BgmVocalSuppressor
import com.example.audio.MicGuideRecorder
import com.example.audio.OnDeviceDubSynthesizer
import com.example.audio.VideoMetadataInspector
import com.example.data.local.DubProjectRepository
import com.example.data.local.SettingsRepository
import com.example.data.local.VoxDubDatabase
import com.example.media.Mp4ExportManager
import com.example.network.ColabWorkerClient

class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    private val database by lazy { VoxDubDatabase.getInstance(appContext) }

    val projectRepository by lazy { DubProjectRepository(database.dubDao()) }
    val settingsRepository by lazy { SettingsRepository(appContext) }
    val metadataInspector by lazy { VideoMetadataInspector(appContext) }
    val bgmVocalSuppressor by lazy { BgmVocalSuppressor(appContext) }
    val geminiDubbingService by lazy { GeminiDubbingService(appContext) }
    val onDeviceSynthesizer by lazy { OnDeviceDubSynthesizer(appContext) }
    val micGuideRecorder by lazy { MicGuideRecorder(appContext) }
    val mp4ExportManager by lazy { Mp4ExportManager(appContext) }
    val colabWorkerClient by lazy { ColabWorkerClient(appContext) }
}

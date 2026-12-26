// File: Mp4ExportManager.kt
// Purpose: Uses Media3 Transformer to mux video frames with synthesized dubbed audio
// and isolated clean BGM, then saves the final MP4 into Movies/VoxDub via MediaStore.
package com.example.media

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed interface ExportState {
    data class Progress(val percent: Int, val stage: String) : ExportState
    data class Success(val galleryUri: Uri, val localPath: String) : ExportState
    data class Error(val message: String) : ExportState
}

/**
 * Combines the original video frames (or Colab lip-synced video) with the AI-dubbed audio
 * track and user-configured BGM balance using Media3 Transformer, then saves to Movies/VoxDub.
 */
class Mp4ExportManager(private val context: Context) {

    @OptIn(UnstableApi::class)
    fun exportDubbedMp4(
        title: String,
        originalVideoUri: String,
        dubbedAudioPath: String?,
        colabVideoPath: String?,
        bgmBalance: Float,
        isolatedBgmPath: String? = null
    ): Flow<ExportState> = channelFlow {
        send(ExportState.Progress(5, "Preparing Media3 composition..."))

        val safeTitle = title.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(32).ifBlank { "VoxDub" }
        val fileName = "${safeTitle}_dubbed_${System.currentTimeMillis()}.mp4"
        val tempOutFile = File(context.cacheDir, fileName)
        if (tempOutFile.exists()) tempOutFile.delete()

        val colabFile = colabVideoPath?.let { File(it) }?.takeIf { it.exists() }
        if (colabFile != null) {
            send(ExportState.Progress(60, "Finalizing Colab lip-synced MP4..."))
            val savedUri = saveFileToMoviesGallery(colabFile, fileName)
            send(ExportState.Success(savedUri, colabFile.absolutePath))
            return@channelFlow
        }

        val dubFile = dubbedAudioPath?.let { File(it) }?.takeIf { it.exists() }
            ?: run {
                send(ExportState.Error("Generate or synthesize a dubbed audio track before exporting."))
                return@channelFlow
            }

        val videoUri = if (originalVideoUri.startsWith("/")) {
            Uri.fromFile(File(originalVideoUri))
        } else {
            Uri.parse(originalVideoUri)
        }

        // Video only — NEVER mix the original actor's dialogue into the dubbed export
        val videoItem = EditedMediaItem.Builder(MediaItem.fromUri(videoUri)).build()
        val videoSequence = EditedMediaItemSequence.withVideoFrom(listOf(videoItem))

        val dubAudioItem = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(dubFile))).build()
        val dubSequence = EditedMediaItemSequence.withAudioFrom(listOf(dubAudioItem))

        val cleanBgmFile = isolatedBgmPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 1024L }
        val composition = if (bgmBalance > 0.05f && cleanBgmFile != null) {
            val bgmProcessor = ChannelMixingAudioProcessor().apply {
                putChannelMixingMatrix(createScaledMatrix(1, bgmBalance))
                putChannelMixingMatrix(createScaledMatrix(2, bgmBalance))
            }
            val bgmItem = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(cleanBgmFile)))
                .setEffects(Effects(listOf(bgmProcessor), emptyList()))
                .build()
            val bgmSequence = EditedMediaItemSequence.withAudioFrom(listOf(bgmItem))
            Composition.Builder(videoSequence, dubSequence, bgmSequence).build()
        } else {
            Composition.Builder(videoSequence, dubSequence).build()
        }

        send(ExportState.Progress(15, "Transcoding video & dubbed audio..."))

        try {
            runTransformerOnMainLooper(composition, tempOutFile.absolutePath) { pct ->
                trySend(ExportState.Progress(pct.coerceIn(15, 92), "Muxing MP4 ($pct%)..."))
            }
            send(ExportState.Progress(95, "Saving MP4 to Gallery..."))
            val permanentDir = File(context.filesDir, "exports").apply { mkdirs() }
            val permanentCopy = File(permanentDir, fileName)
            tempOutFile.copyTo(permanentCopy, overwrite = true)
            val galleryUri = saveFileToMoviesGallery(permanentCopy, fileName)
            tempOutFile.delete()
            send(ExportState.Success(galleryUri, permanentCopy.absolutePath))
        } catch (e: Exception) {
            tempOutFile.delete()
            send(ExportState.Error(e.localizedMessage ?: "MP4 export failed."))
        }
    }

    // Builds a diagonal channel gain matrix to scale mono or stereo BGM volume cleanly.
    @OptIn(UnstableApi::class)
    private fun createScaledMatrix(channels: Int, gain: Float): ChannelMixingMatrix {
        val matrix = FloatArray(channels * channels)
        for (i in 0 until channels) {
            matrix[i * channels + i] = gain.coerceIn(0f, 1f)
        }
        return ChannelMixingMatrix(channels, channels, matrix)
    }

    // Runs Media3 Transformer on the main looper while polling progress every 200ms.
    @OptIn(UnstableApi::class)
    private suspend fun runTransformerOnMainLooper(
        composition: Composition,
        outputPath: String,
        onProgress: (Int) -> Unit
    ) = withContext(Dispatchers.Main) {
        val progressHolder = ProgressHolder()
        var finished = false
        var transformerRef: Transformer? = null

        val pollJob = launch {
            while (!finished) {
                val t = transformerRef
                if (t != null) {
                    val state = t.getProgress(progressHolder)
                    if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                        onProgress(progressHolder.progress)
                    }
                }
                delay(200L)
            }
        }

        try {
            suspendCancellableCoroutine<Unit> { cont ->
                val transformer = Transformer.Builder(context)
                    .setLooper(Looper.getMainLooper())
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            finished = true
                            if (cont.isActive) cont.resume(Unit)
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            finished = true
                            if (cont.isActive) cont.resumeWithException(exportException)
                        }
                    })
                    .build()
                transformerRef = transformer
                transformer.start(composition, outputPath)
                cont.invokeOnCancellation {
                    finished = true
                    Handler(Looper.getMainLooper()).post { transformer.cancel() }
                }
            }
        } finally {
            finished = true
            pollJob.cancel()
        }
    }

    // Copies the exported MP4 into the device Gallery under Movies/VoxDub using MediaStore.
    private suspend fun saveFileToMoviesGallery(sourceFile: File, displayName: String): Uri =
        withContext(Dispatchers.IO) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(
                        MediaStore.Video.Media.RELATIVE_PATH,
                        "${Environment.DIRECTORY_MOVIES}/VoxDub"
                    )
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }

            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext Uri.fromFile(sourceFile)

            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out)
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        }
}

package com.example.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import com.example.domain.model.VideoTelemetry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val TAG = "VideoMetadataInspector"
private const val MAX_GEMINI_INLINE_BYTES = 15 * 1024 * 1024 // Keep safely under 20MB limit

class VideoMetadataInspector(private val context: Context) {

    suspend fun inspectVideo(uri: Uri): VideoTelemetry = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        var durationMs = 0L
        var width = 1280
        var height = 720
        var fps = 30f
        var hasAudio = false

        try {
            retriever.setDataSource(context, uri)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 1280
            height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 720
            fps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
                ?.toFloatOrNull() ?: readFrameRateFromExtractor(uri)
            hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
                ?.equals("yes", ignoreCase = true) ?: true
        } catch (e: Exception) {
            Log.w(TAG, "Retriever metadata extraction partial failure", e)
        } finally {
            runCatching { retriever.release() }
        }

        val acousticStats = if (hasAudio) analyzeAudioAcoustics(uri) else AcousticStats(135f, 0)
        val profile = classifyVoiceProfile(acousticStats.pitchHz)

        VideoTelemetry(
            durationMs = durationMs.coerceAtLeast(1000L),
            width = width,
            height = height,
            fps = fps.coerceIn(15f, 120f),
            hasAudio = hasAudio,
            estimatedPitchHz = acousticStats.pitchHz,
            voiceProfileLabel = profile,
            detectedPausesCount = acousticStats.pauseCount
        )
    }

    /**
     * Returns either the original video bytes (if <= 15 MB so Gemini sees lip movements & cuts)
     * or a compact 16 kHz mono WAV extracted from the video's audio track (always < 18 MB).
     */
    suspend fun prepareMediaPayloadForGemini(uri: Uri): Pair<ByteArray, String> = withContext(Dispatchers.IO) {
        val rawSize = queryUriSize(uri)
        if (rawSize in 1..MAX_GEMINI_INLINE_BYTES) {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes != null && bytes.size <= MAX_GEMINI_INLINE_BYTES) {
                val mime = context.contentResolver.getType(uri) ?: "video/mp4"
                return@withContext bytes to mime
            }
        }

        // Video is > 15 MB: decode audio track into a compact 16 kHz mono WAV (up to 5.5 mins ~10.5 MB)
        val pcmSamples = decodeAudioSamples(uri, maxDurationMs = 330_000L, targetRate = 16_000)
        val wavBytes = encodeMonoWavBytes(pcmSamples, sampleRate = 16_000)
        if (wavBytes.size <= MAX_GEMINI_INLINE_BYTES) {
            wavBytes to "audio/wav"
        } else {
            // Trim to ~14 MB if extremely long
            val maxSamples = (MAX_GEMINI_INLINE_BYTES - 44) / 2
            val trimmed = pcmSamples.copyOf(minOf(pcmSamples.size, maxSamples))
            encodeMonoWavBytes(trimmed, sampleRate = 16_000) to "audio/wav"
        }
    }

    suspend fun copyUriToAppStorage(uri: Uri, prefix: String = "src_video"): File =
        withContext(Dispatchers.IO) {
            val dir = File(context.filesDir, "videos").apply { mkdirs() }
            val outFile = File(dir, "${prefix}_${System.currentTimeMillis()}.mp4")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            } ?: throw IllegalStateException("Unable to read the selected video file.")
            outFile
        }

    suspend fun copyUriToCacheFile(uri: Uri, prefix: String = "input_video"): File =
        withContext(Dispatchers.IO) {
            val outFile = File(context.cacheDir, "${prefix}_${System.currentTimeMillis()}.mp4")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            } ?: throw IllegalStateException("Unable to open selected video stream.")
            outFile
        }

    private fun queryUriSize(uri: Uri): Long {
        return try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                afd.length
            } ?: -1L
        } catch (_: Exception) {
            -1L
        }
    }

    private fun readFrameRateFromExtractor(uri: Uri): Float {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") && format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                    return format.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat()
                }
            }
            30f
        } catch (_: Exception) {
            30f
        } finally {
            runCatching { extractor.release() }
        }
    }

    private data class AcousticStats(val pitchHz: Float, val pauseCount: Int)

    private fun analyzeAudioAcoustics(uri: Uri): AcousticStats {
        return try {
            val samples = decodeAudioSamples(uri, maxDurationMs = 15_000L, targetRate = 16_000)
            if (samples.isEmpty()) return AcousticStats(135f, 0)

            val sampleRate = 16_000
            val frameSize = 512 // 32ms window
            val hopSize = 256
            val pitches = mutableListOf<Float>()
            var pauseCount = 0
            var silentFramesRun = 0
            var wasSpeaking = false

            var idx = 0
            while (idx + frameSize < samples.size) {
                var energySum = 0.0
                for (i in 0 until frameSize) {
                    val s = samples[idx + i] / 32768.0
                    energySum += s * s
                }
                val rms = sqrt(energySum / frameSize)
                if (rms > 0.025) {
                    if (silentFramesRun >= 16 && wasSpeaking) { // ~250ms pause
                        pauseCount++
                    }
                    silentFramesRun = 0
                    wasSpeaking = true
                    val framePitch = estimateFramePitchAutocorrelation(samples, idx, frameSize, sampleRate)
                    if (framePitch in 75f..320f) {
                        pitches.add(framePitch)
                    }
                } else {
                    silentFramesRun++
                }
                idx += hopSize
            }

            val medianPitch = if (pitches.isNotEmpty()) {
                pitches.sorted()[pitches.size / 2]
            } else {
                135f
            }
            AcousticStats(medianPitch, pauseCount)
        } catch (e: Exception) {
            Log.w(TAG, "Acoustic pitch estimation failed; using neutral baseline", e)
            AcousticStats(135f, 0)
        }
    }

    private fun estimateFramePitchAutocorrelation(
        samples: ShortArray,
        offset: Int,
        frameSize: Int,
        sampleRate: Int
    ): Float {
        val minLag = sampleRate / 320 // ~50
        val maxLag = sampleRate / 75  // ~213
        var bestLag = -1
        var bestCorr = 0.0
        var zeroLagEnergy = 0.0

        for (i in 0 until frameSize) {
            val v = samples[offset + i].toDouble()
            zeroLagEnergy += v * v
        }
        if (zeroLagEnergy <= 1.0) return 0f

        for (lag in minLag..minOf(maxLag, frameSize / 2)) {
            var corr = 0.0
            for (i in 0 until frameSize - lag) {
                corr += samples[offset + i].toDouble() * samples[offset + i + lag].toDouble()
            }
            val normalized = corr / zeroLagEnergy
            if (normalized > bestCorr) {
                bestCorr = normalized
                bestLag = lag
            }
        }
        return if (bestCorr > 0.42 && bestLag > 0) sampleRate.toFloat() / bestLag else 0f
    }

    private fun decodeAudioSamples(
        uri: Uri,
        maxDurationMs: Long,
        targetRate: Int
    ): ShortArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val collected = mutableListOf<Short>()

        try {
            extractor.setDataSource(context, uri, null)
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = fmt
                    break
                }
            }
            if (audioTrackIndex == -1 || audioFormat == null) return ShortArray(0)

            extractor.selectTrack(audioTrackIndex)
            val mime = audioFormat.getString(MediaFormat.KEY_MIME)!!
            val sourceRate = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                44100
            }
            val channels = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else {
                1
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(audioFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val maxUs = maxDurationMs * 1000L
            val step = (sourceRate.toFloat() / targetRate.toFloat()).coerceAtLeast(1f)
            var sampleAccum = 0f

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        val pts = extractor.sampleTime
                        if (sampleSize < 0 || pts > maxUs) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && bufferInfo.size > 0) {
                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                        val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val frameShorts = ShortArray(shortBuf.remaining())
                        shortBuf.get(frameShorts)

                        var i = 0
                        while (i + channels - 1 < frameShorts.size) {
                            var mono = 0
                            for (c in 0 until channels) {
                                mono += frameShorts[i + c].toInt()
                            }
                            mono /= channels
                            sampleAccum += 1f
                            if (sampleAccum >= step) {
                                sampleAccum -= step
                                collected.add(mono.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                            }
                            i += channels
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Audio decode warning", e)
        } finally {
            runCatching { codec?.stop(); codec?.release() }
            runCatching { extractor.release() }
        }
        return collected.toShortArray()
    }

    private fun encodeMonoWavBytes(samples: ShortArray, sampleRate: Int): ByteArray {
        val dataBytes = samples.size * 2
        val baos = ByteArrayOutputStream(44 + dataBytes)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + dataBytes)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1) // PCM
        header.putShort(1) // Mono
        header.putInt(sampleRate)
        header.putInt(sampleRate * 2)
        header.putShort(2)
        header.putShort(16)
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataBytes)
        baos.write(header.array())

        val dataBuf = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) {
            dataBuf.putShort(s)
        }
        baos.write(dataBuf.array())
        return baos.toByteArray()
    }

    private fun classifyVoiceProfile(pitchHz: Float): String {
        val rounded = pitchHz.roundToInt()
        return when {
            pitchHz < 115f -> "Deep Baritone (~$rounded Hz)"
            pitchHz < 148f -> "Commanding Tenor (~$rounded Hz)"
            pitchHz < 190f -> "Warm Mid-Range (~$rounded Hz)"
            pitchHz < 235f -> "Expressive Alto (~$rounded Hz)"
            else -> "Bright Soprano (~$rounded Hz)"
        }
    }
}

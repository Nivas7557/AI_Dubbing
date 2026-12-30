// File: VideoMetadataInspector.kt
// Purpose: Inspects imported video specs, estimates speaker pitch & pauses, copies media
// into app storage, extracts waveforms, prepares Gemini payloads, and captures actor ref WAVs.
package com.example.audio

import android.content.Context
import android.graphics.Bitmap
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import com.example.domain.model.AcousticSpeechWindow
import com.example.domain.model.SegmentWaveformData
import com.example.domain.model.VideoTelemetry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val TAG = "VideoMetadataInspector"
private const val MAX_GEMINI_INLINE_BYTES = 15 * 1024 * 1024 // Keep safely under 20MB limit

// Utility class wrapping MediaMetadataRetriever, MediaExtractor, and MediaCodec helpers.
class VideoMetadataInspector(private val context: Context) {

    // Reads duration, resolution, FPS, audio presence, baseline vocal Hz, and pause count.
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

    // Clean extracted audio payload + detected acoustic speech burst intervals for Gemini dubbing.
    data class GeminiAudioFirstPayload(
        val mediaBytes: ByteArray,
        val mimeType: String,
        val speechWindows: List<AcousticSpeechWindow>,
        val detectedPausesCount: Int
    )

    /**
     * Audio-first extractor: decodes the video's audio track into a crisp 16 kHz mono WAV
     * and scans frame-level RMS energy & fundamental pitch (F0) to locate actual spoken windows.
     * Falls back to raw video bytes only when the video contains no audio track.
     */
    suspend fun prepareAudioFirstPayloadForGemini(
        uri: Uri,
        expectedDurationMs: Long = 0L
    ): GeminiAudioFirstPayload = withContext(Dispatchers.IO) {
        val clipDurationMs = if (expectedDurationMs > 0L) expectedDurationMs else readDurationMs(uri)
        val decodeCapMs = if (clipDurationMs > 0L) minOf(clipDurationMs + 500L, 330_000L) else 330_000L
        val rawPcm = decodeAudioSamples(uri, maxDurationMs = decodeCapMs, targetRate = 16_000)
        val pcmSamples = if (clipDurationMs > 0L && rawPcm.isNotEmpty()) {
            normalizeDecodedDuration(rawPcm, sampleRate = 16_000, expectedDurationMs = clipDurationMs)
        } else {
            rawPcm
        }
        if (pcmSamples.isNotEmpty()) {
            val effectiveDurationMs = if (clipDurationMs > 0L) {
                clipDurationMs
            } else {
                (pcmSamples.size.toLong() * 1000L) / 16_000L
            }
            val speechWindows = detectAcousticSpeechWindows(
                samples = pcmSamples,
                sampleRate = 16_000,
                maxDurationMs = effectiveDurationMs
            )
            val maxSamples = (MAX_GEMINI_INLINE_BYTES - 44) / 2
            val trimmed = if (pcmSamples.size > maxSamples) pcmSamples.copyOf(maxSamples) else pcmSamples
            val wavBytes = encodeMonoWavBytes(trimmed, sampleRate = 16_000)
            val pauseCount = (speechWindows.size - 1).coerceAtLeast(0)
            return@withContext GeminiAudioFirstPayload(
                mediaBytes = wavBytes,
                mimeType = "audio/wav",
                speechWindows = speechWindows,
                detectedPausesCount = pauseCount
            )
        }

        // Silent clip fallback: pass video stream so Gemini can still narrate visible action.
        val rawSize = queryUriSize(uri)
        if (rawSize in 1..MAX_GEMINI_INLINE_BYTES) {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes != null && bytes.size <= MAX_GEMINI_INLINE_BYTES) {
                val mime = context.contentResolver.getType(uri) ?: "video/mp4"
                return@withContext GeminiAudioFirstPayload(bytes, mime, emptyList(), 0)
            }
        }
        GeminiAudioFirstPayload(ByteArray(0), "audio/wav", emptyList(), 0)
    }

    // Extracted 16 kHz mono PCM samples paired with RMS/VAD speech burst windows.
    data class AudioSamplesAndWindows(
        val pcmSamples: ShortArray,
        val sampleRate: Int,
        val speechWindows: List<AcousticSpeechWindow>
    )

    // Extracts 16 kHz mono PCM and detects active speech burst windows for offline Whisper STT.
    suspend fun extractAudioSamplesAndWindows(
        uri: Uri,
        expectedDurationMs: Long = 0L
    ): AudioSamplesAndWindows = withContext(Dispatchers.IO) {
        val clipDurationMs = if (expectedDurationMs > 0L) expectedDurationMs else readDurationMs(uri)
        val decodeCapMs = if (clipDurationMs > 0L) minOf(clipDurationMs + 500L, 330_000L) else 330_000L
        val rawPcm = decodeAudioSamples(uri, maxDurationMs = decodeCapMs, targetRate = 16_000)
        val pcmSamples = if (clipDurationMs > 0L && rawPcm.isNotEmpty()) {
            normalizeDecodedDuration(rawPcm, sampleRate = 16_000, expectedDurationMs = clipDurationMs)
        } else {
            rawPcm
        }
        val effectiveDurationMs = if (clipDurationMs > 0L) {
            clipDurationMs
        } else {
            (pcmSamples.size.toLong() * 1000L) / 16_000L
        }
        val windows = if (pcmSamples.isNotEmpty()) {
            detectAcousticSpeechWindows(
                samples = pcmSamples,
                sampleRate = 16_000,
                maxDurationMs = effectiveDurationMs
            )
        } else {
            emptyList()
        }
        AudioSamplesAndWindows(pcmSamples = pcmSamples, sampleRate = 16_000, speechWindows = windows)
    }

    // Legacy compatibility helper wrapping audio-first extraction as ByteArray/mime Pair.
    suspend fun prepareMediaPayloadForGemini(uri: Uri): Pair<ByteArray, String> {
        val payload = prepareAudioFirstPayloadForGemini(uri)
        return payload.mediaBytes to payload.mimeType
    }

    /**
     * Extracts up to [maxFrames] tiny JPEG video keyframes (~320px, ~10-20KB each) so Gemini
     * can visually verify speaker gender, age, smiling/conversational warmth, and facial expressions.
     */
    suspend fun extractPreviewKeyframes(
        uri: Uri,
        durationMs: Long,
        maxFrames: Int = 3
    ): List<ByteArray> = withContext(Dispatchers.IO) {
        if (maxFrames <= 0 || durationMs <= 0L) return@withContext emptyList()
        val retriever = MediaMetadataRetriever()
        val frames = mutableListOf<ByteArray>()
        try {
            retriever.setDataSource(context, uri)
            val fractions = when (maxFrames) {
                1 -> listOf(0.5)
                2 -> listOf(0.25, 0.72)
                else -> listOf(0.18, 0.50, 0.80)
            }
            for (frac in fractions) {
                val timeUs = (durationMs * frac * 1000.0).toLong().coerceAtLeast(0L)
                val raw = runCatching {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }.getOrNull() ?: continue
                val maxSide = 320
                val scale = (maxSide.toFloat() / maxOf(raw.width, raw.height).coerceAtLeast(1)).coerceAtMost(1f)
                val bmp = if (scale < 0.99f) {
                    Bitmap.createScaledBitmap(
                        raw,
                        (raw.width * scale).roundToInt().coerceAtLeast(1),
                        (raw.height * scale).roundToInt().coerceAtLeast(1),
                        true
                    ).also { if (it != raw) raw.recycle() }
                } else {
                    raw
                }
                val baos = ByteArrayOutputStream(16_384)
                bmp.compress(Bitmap.CompressFormat.JPEG, 64, baos)
                bmp.recycle()
                val bytes = baos.toByteArray()
                if (bytes.isNotEmpty() && bytes.size <= 80_000) {
                    frames.add(bytes)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Keyframe extraction skipped (falling back to audio-only)", e)
        } finally {
            runCatching { retriever.release() }
        }
        frames
    }

    // Scans 16 kHz mono PCM to detect active speech windows strictly bounded inside [0, maxDurationMs].
    private fun detectAcousticSpeechWindows(
        samples: ShortArray,
        sampleRate: Int,
        maxDurationMs: Long = Long.MAX_VALUE
    ): List<AcousticSpeechWindow> {
        if (samples.size < sampleRate / 4) return emptyList()
        val frameSize = 512 // 32 ms
        val hopSize = 256   // 16 ms step (~62.5 frames/sec)
        val totalFrames = ((samples.size - frameSize) / hopSize).coerceAtLeast(0)
        if (totalFrames == 0) return emptyList()

        val frameRms = FloatArray(totalFrames)
        for (f in 0 until totalFrames) {
            val off = f * hopSize
            var sumSq = 0.0
            for (i in 0 until frameSize) {
                val s = samples[off + i] / 32768.0
                sumSq += s * s
            }
            frameRms[f] = sqrt(sumSq / frameSize).toFloat()
        }

        // Adaptive noise floor from 15th percentile RMS so quiet/loud recordings both separate speech cleanly.
        val sortedRms = frameRms.sortedArray()
        val noiseFloor = sortedRms[(sortedRms.size * 15) / 100].coerceIn(0.004f, 0.03f)
        val speechThreshold = (noiseFloor * 2.4f).coerceIn(0.018f, 0.085f)

        val hangoverFrames = 14 // ~224 ms bridge across brief intra-word consonants/pauses
        val rawWindows = mutableListOf<Pair<Int, Int>>()
        var inSpeech = false
        var startFrame = 0
        var silentRun = 0

        for (f in 0 until totalFrames) {
            if (frameRms[f] >= speechThreshold) {
                if (!inSpeech) {
                    inSpeech = true
                    startFrame = (f - 2).coerceAtLeast(0)
                }
                silentRun = 0
            } else if (inSpeech) {
                silentRun++
                if (silentRun >= hangoverFrames) {
                    val endFrame = (f - silentRun + 2).coerceAtLeast(startFrame + 1)
                    rawWindows.add(startFrame to endFrame)
                    inSpeech = false
                    silentRun = 0
                }
            }
        }
        if (inSpeech) {
            rawWindows.add(startFrame to totalFrames)
        }

        // Merge tiny adjacent bursts separated by < 240ms and filter tiny non-speech clicks < 180ms.
        val minGapFrames = 15
        val minDurationFrames = 11
        val merged = mutableListOf<Pair<Int, Int>>()
        for (win in rawWindows) {
            if (merged.isEmpty()) {
                merged.add(win)
            } else {
                val prev = merged.last()
                if (win.first - prev.second < minGapFrames) {
                    merged[merged.lastIndex] = prev.first to win.second
                } else {
                    merged.add(win)
                }
            }
        }

        val safeClipMs = if (maxDurationMs in 1L..3_600_000L) {
            maxDurationMs
        } else {
            ((samples.size.toLong() * 1000L) / sampleRate).coerceAtLeast(1000L)
        }
        return merged.filter { (s, e) -> (e - s) >= minDurationFrames }.mapNotNull { (s, e) ->
            val rawStartMs = ((s.toLong() * hopSize) * 1000L) / sampleRate
            val rawEndMs = ((e.toLong() * hopSize + frameSize) * 1000L) / sampleRate
            if (rawStartMs >= safeClipMs - 200L) return@mapNotNull null
            val startMs = rawStartMs.coerceIn(0L, (safeClipMs - 250L).coerceAtLeast(0L))
            val endMs = rawEndMs.coerceIn(startMs + 250L, safeClipMs)
            if (endMs - startMs < 220L) return@mapNotNull null

            var sumRms = 0f
            var peakRms = 0f
            var voicedCount = 0
            val pitches = mutableListOf<Float>()
            var f = s
            while (f < e) {
                val r = frameRms[f]
                sumRms += r
                if (r > peakRms) peakRms = r
                if (r >= speechThreshold) {
                    voicedCount++
                    if ((f - s) % 2 == 0) {
                        val p = estimateFramePitchAutocorrelation(samples, f * hopSize, frameSize, sampleRate)
                        if (p in 75f..320f) pitches.add(p)
                    }
                }
                f++
            }
            val avgRms = (sumRms / (e - s).coerceAtLeast(1)).coerceIn(0f, 1f)
            val avgPitch = if (pitches.isNotEmpty()) pitches.sorted()[pitches.size / 2] else 140f
            val density = voicedCount.toFloat() / (e - s).coerceAtLeast(1)
            val tempoHint = when {
                peakRms > 0.24f && density > 0.72f -> "intense/fast"
                avgRms < 0.055f -> "soft/intimate"
                density > 0.78f -> "steady/dense"
                else -> "measured/expressive"
            }
            AcousticSpeechWindow(
                startMs = startMs,
                endMs = endMs,
                avgPitchHz = avgPitch,
                avgRms = avgRms,
                peakRms = peakRms,
                tempoHint = tempoHint
            )
        }
    }

    // Copies a user-selected content URI into persistent app storage (filesDir/videos).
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

    // Copies a content URI into temporary cache storage.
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

    // Extracts normalized dubbed & reference waveform bars for the Pitch Curve Editor canvas.
    suspend fun extractSegmentWaveform(
        dubbedAudioPath: String?,
        colabVideoPath: String?,
        originalVideoUriString: String,
        startMs: Long,
        endMs: Long,
        bucketCount: Int = 96
    ): SegmentWaveformData = withContext(Dispatchers.IO) {
        val safeStart = startMs.coerceAtLeast(0L)
        val safeEnd = endMs.coerceAtLeast(safeStart + 250L)

        val dubBars = when {
            !dubbedAudioPath.isNullOrBlank() && File(dubbedAudioPath).exists() ->
                readWavWaveformBars(File(dubbedAudioPath), safeStart, safeEnd, bucketCount)
            !colabVideoPath.isNullOrBlank() && File(colabVideoPath).exists() ->
                decodeVideoAudioWindowBars(Uri.fromFile(File(colabVideoPath)), safeStart, safeEnd, bucketCount)
            else -> emptyList()
        }

        val origUri = File(originalVideoUriString).let { f ->
            if (f.exists()) Uri.fromFile(f) else Uri.parse(originalVideoUriString)
        }
        val origBars = decodeVideoAudioWindowBars(origUri, safeStart, safeEnd, bucketCount)

        val primary = dubBars.ifEmpty { origBars }
        SegmentWaveformData(
            primaryBars = primary,
            referenceBars = origBars,
            hasDubAudio = dubBars.isNotEmpty()
        )
    }

    // Normalized full-track waveform peaks used by the interactive multitrack timeline.
    data class TimelineWaveforms(
        val originalBars: List<Float> = emptyList(),
        val bgmBars: List<Float> = emptyList(),
        val dubBars: List<Float> = emptyList()
    )

    // Extracts full-duration normalized peak envelopes for Original, isolated BGM, and Dubbed audio.
    suspend fun extractTimelineWaveforms(
        originalVideoUriString: String,
        bgmWavPath: String?,
        dubbedAudioPath: String?,
        colabVideoPath: String?,
        durationMs: Long,
        bucketCount: Int = 180
    ): TimelineWaveforms = withContext(Dispatchers.IO) {
        val safeEnd = durationMs.coerceAtLeast(1000L)
        val origUri = File(originalVideoUriString).let { f ->
            if (f.exists()) Uri.fromFile(f) else Uri.parse(originalVideoUriString)
        }
        val origBars = runCatching {
            decodeVideoAudioWindowBars(origUri, 0L, safeEnd, bucketCount)
        }.getOrDefault(emptyList())

        val bgmBars = if (!bgmWavPath.isNullOrBlank() && File(bgmWavPath).exists()) {
            readWavWaveformBars(File(bgmWavPath), 0L, safeEnd, bucketCount)
        } else {
            emptyList()
        }

        val dubBars = when {
            !dubbedAudioPath.isNullOrBlank() && File(dubbedAudioPath).exists() ->
                readWavWaveformBars(File(dubbedAudioPath), 0L, safeEnd, bucketCount)
            !colabVideoPath.isNullOrBlank() && File(colabVideoPath).exists() ->
                runCatching {
                    decodeVideoAudioWindowBars(Uri.fromFile(File(colabVideoPath)), 0L, safeEnd, bucketCount)
                }.getOrDefault(emptyList())
            else -> emptyList()
        }

        TimelineWaveforms(
            originalBars = origBars,
            bgmBars = bgmBars,
            dubBars = dubBars
        )
    }

    // Fast-reads a time slice directly from a 16-bit PCM WAV file into waveform bars.
    private fun readWavWaveformBars(
        wavFile: File,
        startMs: Long,
        endMs: Long,
        bucketCount: Int
    ): List<Float> = try {
        RandomAccessFile(wavFile, "r").use { raf ->
            if (raf.length() <= 44L) return emptyList()
            val header = ByteArray(44)
            raf.readFully(header)
            val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val channels = bb.getShort(22).toInt().coerceAtLeast(1)
            val sampleRate = bb.getInt(24).coerceIn(8000, 96000)
            val bytesPerSample = (bb.getShort(34).toInt().coerceAtLeast(16) / 8) * channels

            val totalDataBytes = (raf.length() - 44L).coerceAtLeast(0L)
            val startByte = ((startMs / 1000.0) * sampleRate * bytesPerSample).toLong()
                .let { it - (it % bytesPerSample) }
                .coerceIn(0L, totalDataBytes)
            val endByte = ((endMs / 1000.0) * sampleRate * bytesPerSample).toLong()
                .let { it - (it % bytesPerSample) }
                .coerceIn(startByte, totalDataBytes)
            val sliceBytes = (endByte - startByte).toInt()
            if (sliceBytes < bytesPerSample * bucketCount) return emptyList()

            raf.seek(44L + startByte)
            val raw = ByteArray(sliceBytes)
            raf.readFully(raw)

            val samples = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val frameCount = samples.remaining() / channels
            val mono = FloatArray(frameCount) { i ->
                var acc = 0f
                for (c in 0 until channels) acc += abs(samples.get().toFloat() / 32768f)
                acc / channels
            }
            bucketizeNormalized(mono, bucketCount)
        }
    } catch (e: Exception) {
        Log.w(TAG, "WAV waveform extraction warning", e)
        emptyList()
    }

    // Decodes a compressed video audio window into normalized amplitude bars via MediaCodec.
    private fun decodeVideoAudioWindowBars(
        uri: Uri,
        startMs: Long,
        endMs: Long,
        bucketCount: Int
    ): List<Float> {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val windowDurationMs = (endMs - startMs).coerceAtLeast(250L)
        val rawMagnitudes = mutableListOf<Float>()

        return try {
            extractor.setDataSource(context, uri, null)
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = fmt
                    break
                }
            }
            if (audioTrackIndex == -1 || audioFormat == null) return emptyList()

            extractor.selectTrack(audioTrackIndex)
            val startUs = startMs * 1000L
            val endUs = endMs * 1000L
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val mime = audioFormat.getString(MediaFormat.KEY_MIME)!!
            var activeRate = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
            } else 44100
            var activeChannels = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else 1
            var activeEncoding = if (audioFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                audioFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
            } else AudioFormat.ENCODING_PCM_16BIT

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(audioFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var decimation = (activeRate / 2000).coerceAtLeast(1)
            var sampleCounter = 0

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(8_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val sz = extractor.readSampleData(inBuf, 0)
                        val pts = extractor.sampleTime
                        if (sz < 0 || pts > endUs + 50_000L) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sz, pts, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 8_000)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val outFmt = codec.outputFormat
                    if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        activeRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                        decimation = (activeRate / 2000).coerceAtLeast(1)
                    }
                    if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        activeChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                    }
                    if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                        activeEncoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    }
                } else if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    val ptsUs = bufferInfo.presentationTimeUs
                    if (outBuf != null && bufferInfo.size > 0 && ptsUs in (startUs - 40_000L)..(endUs + 40_000L)) {
                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                        outBuf.order(ByteOrder.LITTLE_ENDIAN)
                        if (activeEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                            val fb = outBuf.asFloatBuffer()
                            val totalFloats = fb.remaining()
                            var idx = 0
                            while (idx + activeChannels - 1 < totalFloats) {
                                if (sampleCounter % decimation == 0) {
                                    var peak = 0f
                                    for (c in 0 until activeChannels) {
                                        peak = maxOf(peak, abs(fb.get(idx + c)).coerceIn(0f, 1f))
                                    }
                                    rawMagnitudes.add(peak)
                                }
                                sampleCounter++
                                idx += activeChannels
                            }
                        } else {
                            val sb = outBuf.asShortBuffer()
                            val totalShorts = sb.remaining()
                            var idx = 0
                            while (idx + activeChannels - 1 < totalShorts) {
                                if (sampleCounter % decimation == 0) {
                                    var peak = 0f
                                    for (c in 0 until activeChannels) {
                                        peak = maxOf(peak, abs(sb.get(idx + c).toFloat() / 32768f))
                                    }
                                    rawMagnitudes.add(peak)
                                }
                                sampleCounter++
                                idx += activeChannels
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 ||
                        rawMagnitudes.size > ((windowDurationMs * 3L) + 1000L)
                    ) {
                        outputDone = true
                    }
                }
            }
            bucketizeNormalized(rawMagnitudes.toFloatArray(), bucketCount)
        } catch (e: Exception) {
            Log.w(TAG, "Video window waveform warning", e)
            emptyList()
        } finally {
            runCatching { codec?.stop(); codec?.release() }
            runCatching { extractor.release() }
        }
    }

    // Aggregates raw amplitudes into normalized 0.06..1.0 bars blending peak & RMS energy.
    private fun bucketizeNormalized(magnitudes: FloatArray, bucketCount: Int): List<Float> {
        if (magnitudes.isEmpty() || bucketCount <= 0) return emptyList()
        val rawBuckets = FloatArray(bucketCount) { b ->
            val start = ((b.toFloat() / bucketCount) * magnitudes.size).toInt().coerceIn(0, magnitudes.lastIndex)
            val end = (((b + 1).toFloat() / bucketCount) * magnitudes.size).toInt().coerceIn(start + 1, magnitudes.size)
            var peak = 0f
            var sumSq = 0f
            for (i in start until end) {
                val m = magnitudes[i]
                if (m > peak) peak = m
                sumSq += m * m
            }
            val rms = sqrt(sumSq / (end - start).coerceAtLeast(1))
            (0.65f * peak + 0.35f * rms)
        }
        val maxVal = rawBuckets.maxOrNull()?.coerceAtLeast(0.02f) ?: 1f
        return rawBuckets.map { (it / maxVal).coerceIn(0.06f, 1.0f) }
    }

    /**
     * Auto-extracts the cleanest high-energy voiced window (4–10 sec, 24 kHz mono WAV)
     * from the source video for zero-shot 1:1 voice cloning (IndicF5 / Seed-VC).
     */
    suspend fun extractActorReferenceSampleWav(
        projectId: Long,
        videoUriString: String,
        preferredStartMs: Long = 0L,
        preferredEndMs: Long = 0L,
        targetDurationSec: Int = 8
    ): File? = withContext(Dispatchers.IO) {
        try {
            val uri = File(videoUriString).let { f ->
                if (f.exists()) Uri.fromFile(f) else Uri.parse(videoUriString)
            }
            val allSamples = decodeAudioSamples(uri, maxDurationMs = 90_000L, targetRate = 24_000)
            if (allSamples.size < 24_000) return@withContext null

            val sampleRate = 24_000
            val desiredLen = (targetDurationSec.coerceIn(4, 12) * sampleRate).coerceAtMost(allSamples.size)

            val slice: ShortArray = if (preferredEndMs - preferredStartMs >= 2_500L) {
                val s = ((preferredStartMs / 1000.0) * sampleRate).toInt().coerceIn(0, allSamples.size - 1)
                val e = ((preferredEndMs / 1000.0) * sampleRate).toInt().coerceIn(s + 1, allSamples.size)
                val cappedEnd = minOf(e, s + desiredLen)
                allSamples.copyOfRange(s, cappedEnd)
            } else {
                // Scan 1-second windows and pick the most consistently voiced segment (avoiding silence & clipping)
                val step = sampleRate
                var bestStart = 0
                var bestScore = -1.0
                var pos = 0
                while (pos + desiredLen <= allSamples.size) {
                    var sumSq = 0.0
                    var voicedFrames = 0
                    var clipped = 0
                    val checkStep = 4
                    var totalChecked = 0
                    var i = pos
                    while (i < pos + desiredLen) {
                        val norm = allSamples[i] / 32768.0
                        val a = abs(norm)
                        sumSq += norm * norm
                        if (a > 0.035 && a < 0.92) voicedFrames++
                        if (a > 0.97) clipped++
                        totalChecked++
                        i += checkStep
                    }
                    val rms = sqrt(sumSq / totalChecked.coerceAtLeast(1))
                    val voicedRatio = voicedFrames.toDouble() / totalChecked.coerceAtLeast(1)
                    val clipPenalty = (clipped.toDouble() / totalChecked.coerceAtLeast(1)) * 5.0
                    val score = voicedRatio * 2.0 + rms.coerceAtMost(0.35) - clipPenalty
                    if (score > bestScore) {
                        bestScore = score
                        bestStart = pos
                    }
                    pos += step
                }
                allSamples.copyOfRange(bestStart, minOf(bestStart + desiredLen, allSamples.size))
            }

            val refDir = File(context.filesDir, "speaker_refs").apply { mkdirs() }
            val outFile = File(refDir, "actor_ref_${projectId}.wav")
            FileOutputStream(outFile).use { fos ->
                fos.write(encodeMonoWavBytes(slice, sampleRate))
            }
            outFile
        } catch (e: Exception) {
            Log.w(TAG, "Actor reference extraction failed", e)
            null
        }
    }


    // Queries the byte length of a content/file URI without loading it into memory.
    private fun queryUriSize(uri: Uri): Long {
        return try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                afd.length
            } ?: -1L
        } catch (_: Exception) {
            -1L
        }
    }

    // Fallback frame-rate reader when MediaMetadataRetriever omits capture framerate.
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

    // Scans up to 15s of audio to estimate median speaking pitch (Hz) and natural pause count.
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
        val minLag = sampleRate / 340 // ~47
        val maxLag = sampleRate / 78  // ~205

        // Apply a 1-pole high-pass filter (~110 Hz) so soft piano BGM / mic rumble never forces octave halving.
        val hpAlpha = 0.955
        val filtered = DoubleArray(frameSize)
        var prevIn = samples[offset].toDouble()
        var prevOut = 0.0
        var zeroLagEnergy = 0.0
        for (i in 0 until frameSize) {
            val cur = samples[offset + i].toDouble()
            val hp = hpAlpha * (prevOut + cur - prevIn)
            prevIn = cur
            prevOut = hp
            filtered[i] = hp
            zeroLagEnergy += hp * hp
        }
        if (zeroLagEnergy <= 1.0) return 0f

        val upperLag = minOf(maxLag, frameSize / 2)
        val corrByLag = DoubleArray(upperLag + 1)
        var bestLag = -1
        var bestCorr = 0.0

        for (lag in minLag..upperLag) {
            var corr = 0.0
            for (i in 0 until frameSize - lag) {
                corr += filtered[i] * filtered[i + lag]
            }
            val normalized = corr / zeroLagEnergy
            corrByLag[lag] = normalized
            if (normalized > bestCorr) {
                bestCorr = normalized
                bestLag = lag
            }
        }
        if (bestCorr <= 0.40 || bestLag <= 0) return 0f

        // Octave-error guard: if half-lag (double frequency) is nearly as strong, pick the true higher fundamental.
        val halfLagCenter = bestLag / 2
        if (halfLagCenter >= minLag) {
            val searchLo = maxOf(minLag, halfLagCenter - 4)
            val searchHi = minOf(upperLag, halfLagCenter + 4)
            var halfBestLag = halfLagCenter
            var halfBestCorr = 0.0
            for (l in searchLo..searchHi) {
                if (corrByLag[l] > halfBestCorr) {
                    halfBestCorr = corrByLag[l]
                    halfBestLag = l
                }
            }
            if (halfBestCorr >= bestCorr * 0.80 && halfBestCorr >= 0.36) {
                bestLag = halfBestLag
            }
        }
        return sampleRate.toFloat() / bestLag
    }

    private fun readDurationMs(uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Guards against container/decoder sample-rate quirks (e.g. SBR/HE-AAC reporting half rate).
     * If decoded PCM length exceeds or falls short of the true container duration by > 12%,
     * resamples cleanly so timestamps match the actual video timeline 1:1.
     */
    private fun normalizeDecodedDuration(
        samples: ShortArray,
        sampleRate: Int,
        expectedDurationMs: Long
    ): ShortArray {
        val expectedSamples = ((expectedDurationMs / 1000.0) * sampleRate).toInt().coerceAtLeast(1)
        val ratio = samples.size.toDouble() / expectedSamples.toDouble()
        if (ratio in 0.88..1.12) {
            return if (samples.size > expectedSamples) samples.copyOf(expectedSamples) else samples
        }
        Log.w(
            TAG,
            "Decoded audio duration drift detected (decoded=${samples.size}, expected=$expectedSamples, ratio=$ratio); resampling to exact clip duration."
        )
        return ShortArray(expectedSamples) { outIdx ->
            val srcPos = outIdx * ratio
            val i0 = srcPos.toInt().coerceIn(0, samples.lastIndex)
            val i1 = (i0 + 1).coerceIn(0, samples.lastIndex)
            val frac = (srcPos - i0)
            val valInterp = samples[i0] * (1.0 - frac) + samples[i1] * frac
            valInterp.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private fun decodeAudioSamples(
        uri: Uri,
        maxDurationMs: Long,
        targetRate: Int
    ): ShortArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val collected = ArrayList<Short>(minOf((maxDurationMs / 1000L * targetRate).toInt(), 5_280_000).coerceAtLeast(16_000))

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
            var activeRate = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
            } else {
                44100
            }
            var activeChannels = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else {
                1
            }
            var activeEncoding = if (audioFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                audioFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
            } else {
                AudioFormat.ENCODING_PCM_16BIT
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(audioFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val maxUs = maxDurationMs * 1000L
            val maxOutSamples = ((maxDurationMs / 1000.0) * targetRate).toInt().coerceAtLeast(1)
            // Box-filter downsampling accumulator to prevent aliasing & duration drift.
            var step = (activeRate.toDouble() / targetRate.toDouble()).coerceAtLeast(0.25)
            var bucketSum = 0.0
            var bucketCount = 0
            var sampleAccum = 0.0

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
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val outFmt = codec.outputFormat
                    if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        activeRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                        step = (activeRate.toDouble() / targetRate.toDouble()).coerceAtLeast(0.25)
                    }
                    if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        activeChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                    }
                    if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                        activeEncoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    }
                    Log.d(TAG, "Audio decoder format changed: rate=$activeRate Hz, ch=$activeChannels, enc=$activeEncoding")
                } else if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && bufferInfo.size > 0 && collected.size < maxOutSamples) {
                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                        outBuf.order(ByteOrder.LITTLE_ENDIAN)

                        if (activeEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                            val fb = outBuf.asFloatBuffer()
                            val totalFloats = fb.remaining()
                            var i = 0
                            while (i + activeChannels - 1 < totalFloats && collected.size < maxOutSamples) {
                                var mono = 0.0
                                for (c in 0 until activeChannels) {
                                    mono += fb.get(i + c).toDouble() * 32767.0
                                }
                                mono /= activeChannels
                                bucketSum += mono
                                bucketCount++
                                sampleAccum += 1.0
                                while (sampleAccum >= step && collected.size < maxOutSamples) {
                                    sampleAccum -= step
                                    val avg = if (bucketCount > 0) bucketSum / bucketCount else mono
                                    collected.add(avg.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                                    bucketSum = 0.0
                                    bucketCount = 0
                                }
                                i += activeChannels
                            }
                        } else {
                            val sb = outBuf.asShortBuffer()
                            val totalShorts = sb.remaining()
                            var i = 0
                            while (i + activeChannels - 1 < totalShorts && collected.size < maxOutSamples) {
                                var mono = 0.0
                                for (c in 0 until activeChannels) {
                                    mono += sb.get(i + c).toDouble()
                                }
                                mono /= activeChannels
                                bucketSum += mono
                                bucketCount++
                                sampleAccum += 1.0
                                while (sampleAccum >= step && collected.size < maxOutSamples) {
                                    sampleAccum -= step
                                    val avg = if (bucketCount > 0) bucketSum / bucketCount else mono
                                    collected.add(avg.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                                    bucketSum = 0.0
                                    bucketCount = 0
                                }
                                i += activeChannels
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || collected.size >= maxOutSamples) {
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

    // Maps median fundamental frequency (Hz) to a neutral acoustic hint (never forcing gender labels).
    private fun classifyVoiceProfile(pitchHz: Float): String {
        val rounded = pitchHz.roundToInt()
        return when {
            pitchHz < 120f -> "Low Register (~$rounded Hz hint)"
            pitchHz < 165f -> "Mid Register (~$rounded Hz hint)"
            pitchHz < 220f -> "Upper-Mid Register (~$rounded Hz hint)"
            else -> "High Register (~$rounded Hz hint)"
        }
    }
}

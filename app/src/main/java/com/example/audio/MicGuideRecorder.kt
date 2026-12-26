// File: MicGuideRecorder.kt
// Purpose: Records per-cue 24 kHz mono PCM WAV microphone acting guides (ADR takes)
// for zero-quota Option 1 dubbing or driving Seed-VC emotion transfer in Option 2.
package com.example.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "MicGuideRecorder"
private const val ADR_SAMPLE_RATE = 24_000

/**
 * Records raw 24 kHz mono PCM WAV "Acting Guide" (ADR) takes from the device microphone.
 * Recorded guides can:
 *  - Play directly in Option 1 (zero API quota, exact human Navarasa emotions & syllable pacing)
 *  - Drive Plachtaa/Seed-VC in Option 2 for 1:1 actor voice cloning preserving your exact acting.
 */
class MicGuideRecorder(private val context: Context) {

    private val isRecordingFlag = AtomicBoolean(false)
    @Volatile
    private var recorder: AudioRecord? = null
    @Volatile
    private var recordThread: Thread? = null
    @Volatile
    private var activeTargetFile: File? = null
    private val pcmStream = ByteArrayOutputStream()

    // Returns the internal app-storage file path for a cue's ADR WAV guide.
    fun getAdrFile(projectId: Long, segmentId: Long): File {
        val dir = File(context.filesDir, "adr_guides").apply { mkdirs() }
        return File(dir, "adr_p${projectId}_s${segmentId}.wav")
    }

    // Builds a map of segmentId -> absolute WAV path for all existing ADR recordings.
    fun getExistingAdrMap(projectId: Long, segmentIds: List<Long>): Map<Long, String> {
        val map = mutableMapOf<Long, String>()
        segmentIds.forEach { segId ->
            val f = getAdrFile(projectId, segId)
            if (f.exists() && f.length() > 100L) {
                map[segId] = f.absolutePath
            }
        }
        return map
    }

    // Deletes a recorded ADR guide take if present on disk.
    fun deleteAdrTake(projectId: Long, segmentId: Long): Boolean {
        val f = getAdrFile(projectId, segmentId)
        return if (f.exists()) f.delete() else false
    }

    // Starts streaming 16-bit mono PCM audio from the mic on a background thread.
    @SuppressLint("MissingPermission")
    fun startRecording(projectId: Long, segmentId: Long): Result<File> = runCatching {
        if (isRecordingFlag.get()) {
            stopAndSaveSync()
        }
        val minBuf = AudioRecord.getMinBufferSize(
            ADR_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(ADR_SAMPLE_RATE / 4)

        val audioRecord = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            ADR_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2
        )
        check(audioRecord.state == AudioRecord.STATE_INITIALIZED) {
            "Microphone could not be initialized. Check mic permission and retry."
        }

        val target = getAdrFile(projectId, segmentId)
        synchronized(pcmStream) { pcmStream.reset() }
        activeTargetFile = target
        recorder = audioRecord
        isRecordingFlag.set(true)

        audioRecord.startRecording()
        recordThread = Thread {
            val buffer = ByteArray(minBuf)
            try {
                while (isRecordingFlag.get()) {
                    val read = audioRecord.read(buffer, 0, buffer.size)
                    if (read > 0) {
                        synchronized(pcmStream) {
                            pcmStream.write(buffer, 0, read)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "ADR mic read loop stopped", e)
            }
        }.apply {
            name = "VoxDubAdrRecorder"
            start()
        }
        target
    }

    // Stops recording on IO dispatcher and writes captured PCM frames to a WAV file.
    suspend fun stopRecordingAndSave(): File? = withContext(Dispatchers.IO) {
        stopAndSaveSync()
    }

    // Thread-safe shutdown, thread join, and WAV save (ignores accidental <50ms taps).
    private fun stopAndSaveSync(): File? {
        if (!isRecordingFlag.compareAndSet(true, false)) {
            return activeTargetFile?.takeIf { it.exists() && it.length() > 100L }
        }
        val rec = recorder
        recorder = null
        val thread = recordThread
        recordThread = null
        runCatching { rec?.stop() }
        runCatching { thread?.join(1500L) }
        runCatching { rec?.release() }

        val target = activeTargetFile ?: return null
        val pcmBytes = synchronized(pcmStream) {
            pcmStream.toByteArray().also { pcmStream.reset() }
        }
        if (pcmBytes.size < 2400) { // < 50ms
            return null
        }
        return try {
            writeWav(target, pcmBytes, ADR_SAMPLE_RATE)
            target
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write ADR WAV", e)
            null
        }
    }

    // Releases native AudioRecord resources when the owning ViewModel is cleared.
    fun release() {
        isRecordingFlag.set(false)
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
    }

    // Prepends a 44-byte RIFF/WAVE header and writes raw 16-bit mono PCM samples.
    private fun writeWav(file: File, pcmData: ByteArray, sampleRate: Int) {
        val dataBytes = pcmData.size - (pcmData.size % 2)
        FileOutputStream(file).use { fos ->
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
            fos.write(header.array())
            fos.write(pcmData, 0, dataBytes)
        }
    }
}

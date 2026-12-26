package com.example.media

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

enum class ActiveAudioTrack {
    ORIGINAL,
    AI_DUBBED
}

data class PlayerPlaybackState(
    val isPlaying: Boolean = false,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val activeTrack: ActiveAudioTrack = ActiveAudioTrack.AI_DUBBED,
    val hasDubTrack: Boolean = false
)

/**
 * Coordinates synchronized dual-player playback so the user can toggle instantaneously
 * between Original Audio and AI Dubbed Audio, blend BGM volume, adjust live pitch,
 * and fine-tune lip-sync timing offset (-300ms to +300ms).
 */
class VoxDubPlayerController(
    context: Context,
    private val scope: CoroutineScope
) {
    val videoPlayer: ExoPlayer = ExoPlayer.Builder(context.applicationContext).build()
    private val dubAudioPlayer: ExoPlayer = ExoPlayer.Builder(context.applicationContext).build()

    private val _playbackState = MutableStateFlow(PlayerPlaybackState())
    val playbackState: StateFlow<PlayerPlaybackState> = _playbackState.asStateFlow()

    private var bgmBalance: Float = 0.30f
    private var livePitch: Float = 1.0f
    private var lipOffsetMs: Int = 0
    private var hasDubAudio: Boolean = false
    private var currentVideoSource: String? = null
    private var currentDubSource: String? = null
    private var tickerJob: Job? = null

    init {
        videoPlayer.repeatMode = Player.REPEAT_MODE_OFF
        dubAudioPlayer.repeatMode = Player.REPEAT_MODE_OFF
        videoPlayer.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    syncDubAudioToVideo(forceSeek = false)
                    if (hasDubAudio) dubAudioPlayer.play()
                } else {
                    dubAudioPlayer.pause()
                }
                _playbackState.value = _playbackState.value.copy(isPlaying = isPlaying)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    dubAudioPlayer.pause()
                }
                val dur = videoPlayer.duration.coerceAtLeast(0L)
                if (dur > 0L) {
                    _playbackState.value = _playbackState.value.copy(durationMs = dur)
                }
            }
        })
        startPositionTicker()
    }

    fun loadMedia(videoUriString: String, dubbedAudioPath: String?, colabVideoPath: String?) {
        val effectiveVideo = colabVideoPath?.takeIf { File(it).exists() } ?: videoUriString
        val effectiveDub = if (colabVideoPath != null && File(colabVideoPath).exists()) {
            null // Colab video already contains remuxed cloned voice + BGM
        } else {
            dubbedAudioPath?.takeIf { File(it).exists() }
        }

        if (effectiveVideo != currentVideoSource) {
            currentVideoSource = effectiveVideo
            val uri = if (effectiveVideo.startsWith("/")) Uri.fromFile(File(effectiveVideo)) else Uri.parse(effectiveVideo)
            videoPlayer.setMediaItem(MediaItem.fromUri(uri))
            videoPlayer.prepare()
        }

        if (effectiveDub != currentDubSource) {
            currentDubSource = effectiveDub
            if (effectiveDub != null) {
                hasDubAudio = true
                dubAudioPlayer.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(effectiveDub))))
                dubAudioPlayer.prepare()
                _playbackState.value = _playbackState.value.copy(
                    hasDubTrack = true,
                    activeTrack = ActiveAudioTrack.AI_DUBBED
                )
            } else {
                hasDubAudio = false
                dubAudioPlayer.stop()
                dubAudioPlayer.clearMediaItems()
                _playbackState.value = _playbackState.value.copy(
                    hasDubTrack = colabVideoPath != null && File(colabVideoPath).exists(),
                    activeTrack = if (colabVideoPath != null && File(colabVideoPath).exists()) {
                        ActiveAudioTrack.AI_DUBBED
                    } else {
                        ActiveAudioTrack.ORIGINAL
                    }
                )
            }
        }
        applyVolumesAndParams()
    }

    fun setActiveTrack(track: ActiveAudioTrack) {
        _playbackState.value = _playbackState.value.copy(activeTrack = track)
        applyVolumesAndParams()
        if (videoPlayer.isPlaying && hasDubAudio) {
            syncDubAudioToVideo(forceSeek = true)
            dubAudioPlayer.play()
        }
    }

    fun updateModulation(bgmBalance: Float, pitch: Float, lipOffsetMs: Int) {
        this.bgmBalance = bgmBalance.coerceIn(0f, 1f)
        this.livePitch = pitch.coerceIn(0.75f, 1.35f)
        val offsetChanged = this.lipOffsetMs != lipOffsetMs
        this.lipOffsetMs = lipOffsetMs
        applyVolumesAndParams()
        if (offsetChanged && hasDubAudio) {
            syncDubAudioToVideo(forceSeek = true)
        }
    }

    fun togglePlayPause() {
        if (videoPlayer.isPlaying) {
            videoPlayer.pause()
            dubAudioPlayer.pause()
        } else {
            if (videoPlayer.playbackState == Player.STATE_ENDED) {
                seekTo(0L)
            }
            syncDubAudioToVideo(forceSeek = true)
            videoPlayer.play()
            if (hasDubAudio) dubAudioPlayer.play()
        }
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        videoPlayer.seekTo(clamped)
        if (hasDubAudio) {
            val dubTarget = (clamped - lipOffsetMs).coerceAtLeast(0L)
            dubAudioPlayer.seekTo(dubTarget)
        }
        _playbackState.value = _playbackState.value.copy(currentPositionMs = clamped)
    }

    private fun applyVolumesAndParams() {
        val isDub = _playbackState.value.activeTrack == ActiveAudioTrack.AI_DUBBED
        if (hasDubAudio) {
            videoPlayer.volume = if (isDub) bgmBalance else 1.0f
            dubAudioPlayer.volume = if (isDub) 1.0f else 0.0f
            dubAudioPlayer.playbackParameters = if (abs(livePitch - 1.0f) < 0.02f) {
                PlaybackParameters.DEFAULT
            } else {
                PlaybackParameters(1.0f, livePitch)
            }
        } else {
            videoPlayer.volume = 1.0f
        }
    }

    private fun syncDubAudioToVideo(forceSeek: Boolean) {
        if (!hasDubAudio) return
        val expectedDubPos = (videoPlayer.currentPosition - lipOffsetMs).coerceAtLeast(0L)
        val drift = abs(dubAudioPlayer.currentPosition - expectedDubPos)
        if (forceSeek || drift > 85L) {
            dubAudioPlayer.seekTo(expectedDubPos)
        }
    }

    private fun startPositionTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                val pos = videoPlayer.currentPosition.coerceAtLeast(0L)
                val dur = videoPlayer.duration.coerceAtLeast(0L)
                _playbackState.value = _playbackState.value.copy(
                    currentPositionMs = pos,
                    durationMs = if (dur > 0L) dur else _playbackState.value.durationMs
                )
                if (videoPlayer.isPlaying && hasDubAudio) {
                    syncDubAudioToVideo(forceSeek = false)
                }
                delay(80L)
            }
        }
    }

    fun release() {
        tickerJob?.cancel()
        videoPlayer.release()
        dubAudioPlayer.release()
    }
}

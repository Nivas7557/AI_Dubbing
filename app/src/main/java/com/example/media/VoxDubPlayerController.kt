// File: VoxDubPlayerController.kt
// Purpose: Synchronizes 3 ExoPlayer streams (Video, AI Dubbed Voice, Isolated Clean BGM)
// so dubbed previews mute original dialogue completely and allow instant A/B monitoring.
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
    AI_DUBBED,
    DUB_ONLY
}

data class PlayerPlaybackState(
    val isPlaying: Boolean = false,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val activeTrack: ActiveAudioTrack = ActiveAudioTrack.AI_DUBBED,
    val hasDubTrack: Boolean = false,
    val hasCleanBgm: Boolean = false
)

/**
 * Coordinates synchronized 3-stream playback (Video + AI Dubbed Voice + Isolated Clean BGM)
 * so dubbed previews mute the original actor's voice completely (`videoPlayer.volume = 0f`)
 * while letting users blend clean BGM live, preview dry Dub Only, or toggle Original Audio.
 */
class VoxDubPlayerController(
    context: Context,
    private val scope: CoroutineScope
) {
    val videoPlayer: ExoPlayer = ExoPlayer.Builder(context.applicationContext).build()
    private val dubAudioPlayer: ExoPlayer = ExoPlayer.Builder(context.applicationContext).build()
    private val bgmAudioPlayer: ExoPlayer = ExoPlayer.Builder(context.applicationContext).build()

    private val _playbackState = MutableStateFlow(PlayerPlaybackState())
    val playbackState: StateFlow<PlayerPlaybackState> = _playbackState.asStateFlow()

    private var bgmBalance: Float = 0.35f
    private var livePitch: Float = 1.0f
    private var lipOffsetMs: Int = 0
    private var hasDubAudio: Boolean = false
    private var hasBgmAudio: Boolean = false
    private var isColabRemuxed: Boolean = false
    private var currentVideoSource: String? = null
    private var currentDubSource: String? = null
    private var currentBgmSource: String? = null
    private var tickerJob: Job? = null

    init {
        videoPlayer.repeatMode = Player.REPEAT_MODE_OFF
        dubAudioPlayer.repeatMode = Player.REPEAT_MODE_OFF
        bgmAudioPlayer.repeatMode = Player.REPEAT_MODE_OFF
        videoPlayer.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    syncSecondaryTracksToVideo(forceSeek = false)
                    if (hasDubAudio) dubAudioPlayer.play()
                    if (hasBgmAudio) bgmAudioPlayer.play()
                } else {
                    dubAudioPlayer.pause()
                    bgmAudioPlayer.pause()
                }
                _playbackState.value = _playbackState.value.copy(isPlaying = isPlaying)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    dubAudioPlayer.pause()
                    bgmAudioPlayer.pause()
                }
                val dur = videoPlayer.duration.coerceAtLeast(0L)
                if (dur > 0L) {
                    _playbackState.value = _playbackState.value.copy(durationMs = dur)
                }
            }
        })
        startPositionTicker()
    }

    // Loads video, dubbed audio WAV, and optional isolated clean BGM stem into synchronized players.
    fun loadMedia(
        videoUriString: String,
        dubbedAudioPath: String?,
        colabVideoPath: String?,
        isolatedBgmPath: String? = null
    ) {
        val colabExists = colabVideoPath != null && File(colabVideoPath).exists()
        isColabRemuxed = colabExists
        val effectiveVideo = if (colabExists) colabVideoPath!! else videoUriString
        val effectiveDub = if (colabExists) {
            null // Colab video already contains remuxed cloned voice + Demucs BGM
        } else {
            dubbedAudioPath?.takeIf { File(it).exists() }
        }
        val effectiveBgm = if (colabExists) {
            null
        } else {
            isolatedBgmPath?.takeIf { File(it).exists() && File(it).length() > 1024L }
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
                    activeTrack = if (_playbackState.value.activeTrack == ActiveAudioTrack.DUB_ONLY) {
                        ActiveAudioTrack.DUB_ONLY
                    } else {
                        ActiveAudioTrack.AI_DUBBED
                    }
                )
            } else {
                hasDubAudio = false
                dubAudioPlayer.stop()
                dubAudioPlayer.clearMediaItems()
                _playbackState.value = _playbackState.value.copy(
                    hasDubTrack = colabExists,
                    activeTrack = if (colabExists) ActiveAudioTrack.AI_DUBBED else ActiveAudioTrack.ORIGINAL
                )
            }
        }

        if (effectiveBgm != currentBgmSource) {
            currentBgmSource = effectiveBgm
            if (effectiveBgm != null) {
                hasBgmAudio = true
                bgmAudioPlayer.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(effectiveBgm))))
                bgmAudioPlayer.prepare()
                if (videoPlayer.isPlaying) {
                    syncSecondaryTracksToVideo(forceSeek = true)
                    bgmAudioPlayer.play()
                }
            } else {
                hasBgmAudio = false
                bgmAudioPlayer.stop()
                bgmAudioPlayer.clearMediaItems()
            }
            _playbackState.value = _playbackState.value.copy(hasCleanBgm = hasBgmAudio)
        }

        applyVolumesAndParams()
    }

    // Switches live monitor routing between Original, Dub+BGM, and Dub Only.
    fun setActiveTrack(track: ActiveAudioTrack) {
        _playbackState.value = _playbackState.value.copy(activeTrack = track)
        applyVolumesAndParams()
        if (videoPlayer.isPlaying) {
            syncSecondaryTracksToVideo(forceSeek = true)
            if (hasDubAudio) dubAudioPlayer.play()
            if (hasBgmAudio) bgmAudioPlayer.play()
        }
    }

    // Applies real-time BGM mix level, live pitch shift, and lip-sync timing offset.
    fun updateModulation(bgmBalance: Float, pitch: Float, lipOffsetMs: Int) {
        this.bgmBalance = bgmBalance.coerceIn(0f, 1f)
        this.livePitch = pitch.coerceIn(0.75f, 1.35f)
        val offsetChanged = this.lipOffsetMs != lipOffsetMs
        this.lipOffsetMs = lipOffsetMs
        applyVolumesAndParams()
        if (offsetChanged && hasDubAudio) {
            syncSecondaryTracksToVideo(forceSeek = true)
        }
    }

    // Toggles synchronized play/pause across video, dubbed voice, and clean BGM players.
    fun togglePlayPause() {
        if (videoPlayer.isPlaying) {
            videoPlayer.pause()
            dubAudioPlayer.pause()
            bgmAudioPlayer.pause()
        } else {
            if (videoPlayer.playbackState == Player.STATE_ENDED) {
                seekTo(0L)
            }
            syncSecondaryTracksToVideo(forceSeek = true)
            videoPlayer.play()
            if (hasDubAudio) dubAudioPlayer.play()
            if (hasBgmAudio) bgmAudioPlayer.play()
        }
    }

    // Seeks video, dubbed voice (adjusted by lipOffsetMs), and clean BGM together.
    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        videoPlayer.seekTo(clamped)
        if (hasDubAudio) {
            val dubTarget = (clamped - lipOffsetMs).coerceAtLeast(0L)
            dubAudioPlayer.seekTo(dubTarget)
        }
        if (hasBgmAudio) {
            bgmAudioPlayer.seekTo(clamped)
        }
        _playbackState.value = _playbackState.value.copy(currentPositionMs = clamped)
    }

    private fun applyVolumesAndParams() {
        val track = _playbackState.value.activeTrack
        when {
            hasDubAudio -> {
                when (track) {
                    ActiveAudioTrack.ORIGINAL -> {
                        videoPlayer.volume = 1.0f
                        dubAudioPlayer.volume = 0.0f
                        bgmAudioPlayer.volume = 0.0f
                    }
                    ActiveAudioTrack.AI_DUBBED -> {
                        // NEVER bleed original actor's voice into dubbed preview!
                        videoPlayer.volume = 0.0f
                        dubAudioPlayer.volume = 1.0f
                        bgmAudioPlayer.volume = if (hasBgmAudio) bgmBalance else 0.0f
                    }
                    ActiveAudioTrack.DUB_ONLY -> {
                        videoPlayer.volume = 0.0f
                        dubAudioPlayer.volume = 1.0f
                        bgmAudioPlayer.volume = 0.0f
                    }
                }
                dubAudioPlayer.playbackParameters = if (abs(livePitch - 1.0f) < 0.02f) {
                    PlaybackParameters.DEFAULT
                } else {
                    PlaybackParameters(1.0f, livePitch)
                }
            }
            isColabRemuxed -> {
                videoPlayer.volume = if (track == ActiveAudioTrack.ORIGINAL) 0.0f else 1.0f
            }
            else -> {
                videoPlayer.volume = 1.0f
            }
        }
    }

    private fun syncSecondaryTracksToVideo(forceSeek: Boolean) {
        val videoPos = videoPlayer.currentPosition.coerceAtLeast(0L)
        if (hasDubAudio) {
            val expectedDubPos = (videoPos - lipOffsetMs).coerceAtLeast(0L)
            val drift = abs(dubAudioPlayer.currentPosition - expectedDubPos)
            if (forceSeek || drift > 85L) {
                dubAudioPlayer.seekTo(expectedDubPos)
            }
        }
        if (hasBgmAudio) {
            val bgmDrift = abs(bgmAudioPlayer.currentPosition - videoPos)
            if (forceSeek || bgmDrift > 85L) {
                bgmAudioPlayer.seekTo(videoPos)
            }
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
                if (videoPlayer.isPlaying && (hasDubAudio || hasBgmAudio)) {
                    syncSecondaryTracksToVideo(forceSeek = false)
                }
                delay(80L)
            }
        }
    }

    fun release() {
        tickerJob?.cancel()
        videoPlayer.release()
        dubAudioPlayer.release()
        bgmAudioPlayer.release()
    }
}

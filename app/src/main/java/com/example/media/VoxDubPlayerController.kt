// File: VoxDubPlayerController.kt
// Purpose: Synchronizes 3 ExoPlayer streams (Video, AI Dubbed Voice, Isolated Clean BGM)
// so dubbed previews mute original dialogue completely and allow instant A/B monitoring.
package com.example.media

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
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

data class TrackMixState(
    val mutedTracks: Set<String> = emptySet(),
    val soloTracks: Set<String> = emptySet(),
    val trackVolumes: Map<String, Float> = emptyMap()
) {
    companion object {
        const val ORIGINAL_TRACK_KEY = "__ORIGINAL__"
        const val BGM_TRACK_KEY = "__BGM__"
    }

    fun effectiveGain(trackKey: String): Float {
        if (soloTracks.isNotEmpty()) {
            if (trackKey !in soloTracks) return 0f
        } else if (trackKey in mutedTracks) {
            return 0f
        }
        return (trackVolumes[trackKey] ?: 1.0f).coerceIn(0f, 1.5f)
    }
}

data class SpeakerAudioSpan(
    val startMs: Long,
    val endMs: Long,
    val speakerId: String
)

data class PlayerPlaybackState(
    val isPlaying: Boolean = false,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val activeTrack: ActiveAudioTrack = ActiveAudioTrack.AI_DUBBED,
    val hasDubTrack: Boolean = false,
    val hasCleanBgm: Boolean = false,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val videoAspectRatio: Float = 0f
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
    private var trackMixState: TrackMixState = TrackMixState()
    private var speakerSpans: List<SpeakerAudioSpan> = emptyList()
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

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val ratio = (videoSize.width.toFloat() * videoSize.pixelWidthHeightRatio) /
                        videoSize.height.toFloat()
                    if (ratio.isFinite() && ratio > 0f) {
                        _playbackState.value = _playbackState.value.copy(
                            videoWidth = videoSize.width,
                            videoHeight = videoSize.height,
                            videoAspectRatio = ratio
                        )
                    }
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
        val validColabPath = colabVideoPath?.takeIf { File(it).exists() }
        val colabExists = validColabPath != null
        isColabRemuxed = colabExists
        val effectiveVideo = validColabPath ?: videoUriString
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

    // Updates real-time Mute/Solo/Volume controls from the Multi-Track Timeline UI.
    fun updateTrackMixState(state: TrackMixState, spans: List<SpeakerAudioSpan>) {
        this.trackMixState = state
        this.speakerSpans = spans
        applyVolumesAndParams()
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

    private fun resolveDubGainAtPosition(posMs: Long): Float {
        if (trackMixState.mutedTracks.isEmpty() && trackMixState.soloTracks.isEmpty() && trackMixState.trackVolumes.isEmpty()) {
            return 1.0f
        }
        val activeSpan = speakerSpans.firstOrNull { posMs in it.startMs..it.endMs }
        return if (activeSpan != null) {
            trackMixState.effectiveGain(activeSpan.speakerId).coerceIn(0f, 1.0f)
        } else {
            // Between cues, allow reverb/tail smoothly unless all speaker tracks are muted/soloed out.
            val speakerKeys = speakerSpans.map { it.speakerId }.distinct()
            if (speakerKeys.isEmpty()) 1.0f
            else speakerKeys.maxOf { trackMixState.effectiveGain(it) }.coerceIn(0f, 1.0f)
        }
    }

    private fun applyVolumesAndParams() {
        val track = _playbackState.value.activeTrack
        val posMs = videoPlayer.currentPosition.coerceAtLeast(0L)
        val origMix = trackMixState.effectiveGain(TrackMixState.ORIGINAL_TRACK_KEY).coerceIn(0f, 1.0f)
        val bgmMix = trackMixState.effectiveGain(TrackMixState.BGM_TRACK_KEY).coerceIn(0f, 1.0f)
        val hasTimelineOverride = trackMixState.soloTracks.isNotEmpty() ||
            TrackMixState.ORIGINAL_TRACK_KEY in trackMixState.mutedTracks ||
            TrackMixState.BGM_TRACK_KEY in trackMixState.mutedTracks ||
            trackMixState.trackVolumes.isNotEmpty()

        when {
            hasDubAudio -> {
                val dubGain = resolveDubGainAtPosition(posMs)
                when (track) {
                    ActiveAudioTrack.ORIGINAL -> {
                        videoPlayer.volume = if (hasTimelineOverride) origMix else 1.0f
                        dubAudioPlayer.volume = if (trackMixState.soloTracks.isNotEmpty()) dubGain else 0.0f
                        bgmAudioPlayer.volume = if (hasBgmAudio && trackMixState.soloTracks.contains(TrackMixState.BGM_TRACK_KEY)) {
                            (bgmBalance * bgmMix).coerceIn(0f, 1f)
                        } else 0.0f
                    }
                    ActiveAudioTrack.AI_DUBBED -> {
                        // Keep original voice muted unless explicitly unmuted/soloed via multi-track timeline.
                        videoPlayer.volume = if (TrackMixState.ORIGINAL_TRACK_KEY in trackMixState.soloTracks) origMix else 0.0f
                        dubAudioPlayer.volume = dubGain
                        bgmAudioPlayer.volume = if (hasBgmAudio) (bgmBalance * bgmMix).coerceIn(0f, 1f) else 0.0f
                    }
                    ActiveAudioTrack.DUB_ONLY -> {
                        videoPlayer.volume = 0.0f
                        dubAudioPlayer.volume = dubGain
                        bgmAudioPlayer.volume = if (TrackMixState.BGM_TRACK_KEY in trackMixState.soloTracks && hasBgmAudio) {
                            (bgmBalance * bgmMix).coerceIn(0f, 1f)
                        } else 0.0f
                    }
                }
                dubAudioPlayer.playbackParameters = if (abs(livePitch - 1.0f) < 0.02f) {
                    PlaybackParameters.DEFAULT
                } else {
                    PlaybackParameters(1.0f, livePitch)
                }
            }
            isColabRemuxed -> {
                videoPlayer.volume = if (track == ActiveAudioTrack.ORIGINAL) 0.0f else origMix
            }
            else -> {
                videoPlayer.volume = origMix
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
                    applyVolumesAndParams()
                }
                delay(55L)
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

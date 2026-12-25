package com.example.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import com.example.data.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.min

/**
 * Continuous playlist auto-mixer used ONLY on the main screen when the "Mix" switch is ON.
 * Plays A -> mixes near the end of A into B (starting at 0:00) using the chosen style & bars ->
 * promotes B to active when A finishes -> seamlessly mixes B into C -> ...
 */
class PlaylistAutoMixController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onStateChanged: (isPlaying: Boolean, isPreparing: Boolean, isMixingNow: Boolean) -> Unit,
    private val onProgressChanged: (positionMs: Long, durationMs: Long) -> Unit,
    private val onPromotedToNextSong: (newActiveSong: Song) -> Unit,
    private val onError: () -> Unit,
) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var focusRequest: AudioFocusRequest? = null

    private var activePlayer: MediaPlayer? = null
    private var nextPlayer: MediaPlayer? = null
    private var activeSong: Song? = null
    private var nextSong: Song? = null

    private var activePrepared = false
    private var nextPrepared = false
    private var activeFinished = false
    private var nextStarted = false
    private var isPaused = false
    private var resumeOnFocusGain = false

    private var activeDurationMs = 0L
    private var nextDurationMs = 0L
    private var activeBpm = 124f
    private var fadeStartMs = 0L
    private var fadeDurationMs = 7_742L

    private var mixStyle = MixTransitionStyle.FADE
    private var mixBars = MixBars.FOUR
    private var tickJob: Job? = null

    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocusGain = false
                pause()
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                resumeOnFocusGain = isPlaying()
                pause()
            }

            AudioManager.AUDIOFOCUS_GAIN -> {
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    resume()
                }
            }
        }
    }

    fun updateSettings(style: MixTransitionStyle, bars: MixBars) {
        mixStyle = style
        mixBars = bars
        recomputeFadeWindow()
    }

    fun updateActiveBpm(bpm: Float) {
        activeBpm = bpm.coerceIn(72f, 170f)
        recomputeFadeWindow()
    }

    fun startSong(
        song: Song,
        upcomingSong: Song?,
        bpm: Float,
        startPositionMs: Long = 0L,
    ) {
        stopAll()
        activeSong = song
        nextSong = upcomingSong?.takeIf { it.contentUri != song.contentUri }
        activeDurationMs = song.durationMs
        nextDurationMs = nextSong?.durationMs ?: 0L
        activeBpm = bpm.coerceIn(72f, 170f)
        isPaused = false
        recomputeFadeWindow()

        if (!requestAudioFocus()) {
            onStateChanged(false, false, false)
            onError()
            return
        }

        onStateChanged(false, true, false)
        onProgressChanged(startPositionMs, activeDurationMs)

        val mp = MediaPlayer()
        activePlayer = mp
        try {
            mp.setAudioAttributes(audioAttributes)
            mp.setDataSource(context, song.contentUri)
            mp.setOnPreparedListener { prepared ->
                activePrepared = true
                activeDurationMs = safeDuration(prepared, song.durationMs)
                recomputeFadeWindow()
                if (startPositionMs > 0L) {
                    safeSeek(prepared, startPositionMs.coerceAtMost((activeDurationMs - 300L).coerceAtLeast(0L)))
                }
                safeSetVolume(prepared, 1f)
                if (!isPaused) {
                    prepared.start()
                    onStateChanged(true, false, false)
                    startTickLoop()
                }
            }
            mp.setOnCompletionListener {
                activeFinished = true
                if (!nextStarted) {
                    // Fallback if no next player was started before completion
                    handleTransitionComplete()
                }
            }
            mp.setOnErrorListener { _, _, _ ->
                stopAll()
                onStateChanged(false, false, false)
                onError()
                true
            }
            mp.prepareAsync()
        } catch (_: Exception) {
            stopAll()
            onStateChanged(false, false, false)
            onError()
        }

        prepareUpcomingDeck()
    }

    fun updateUpcomingSong(upcomingSong: Song?) {
        val candidate = upcomingSong?.takeIf { it.contentUri != activeSong?.contentUri }
        if (candidate?.contentUri == nextSong?.contentUri && nextPlayer != null) return
        if (nextStarted) return // Don't swap mid-crossfade
        releaseNextPlayer()
        nextSong = candidate
        nextDurationMs = candidate?.durationMs ?: 0L
        recomputeFadeWindow()
        if (activePlayer != null) {
            prepareUpcomingDeck()
        }
    }

    fun pause() {
        tickJob?.cancel()
        tickJob = null
        if (!activePrepared) return
        isPaused = true
        safePause(activePlayer)
        safePause(nextPlayer)
        onStateChanged(false, false, nextStarted)
    }

    fun resume(): Boolean {
        val mp = activePlayer ?: return false
        if (!activePrepared) return false
        if (!requestAudioFocus()) return false
        return try {
            isPaused = false
            mp.start()
            if (nextStarted && nextPrepared) {
                nextPlayer?.start()
            }
            onStateChanged(true, false, nextStarted)
            startTickLoop()
            true
        } catch (_: IllegalStateException) {
            false
        }
    }

    fun restartCurrentSong() {
        if (nextStarted) {
            releaseNextPlayer()
            nextStarted = false
        }
        val mp = activePlayer ?: return
        if (!activePrepared) return
        try {
            safeSeek(mp, 0L)
            safeSetVolume(mp, 1f)
            onProgressChanged(0L, activeDurationMs)
            if (!mp.isPlaying && requestAudioFocus()) {
                isPaused = false
                mp.start()
            }
            onStateChanged(true, false, false)
            prepareUpcomingDeck()
            startTickLoop()
        } catch (_: IllegalStateException) {
        }
    }

    fun getCurrentPositionMs(): Long = if (activePrepared) safePosition(activePlayer) else 0L

    fun isPlaying(): Boolean {
        return try {
            (activePrepared && activePlayer?.isPlaying == true) ||
                (nextStarted && nextPrepared && nextPlayer?.isPlaying == true)
        } catch (_: IllegalStateException) {
            false
        }
    }

    fun hasActiveTrack(): Boolean = activePrepared && activePlayer != null

    fun stopAll() {
        tickJob?.cancel()
        tickJob = null
        activePrepared = false
        nextPrepared = false
        activeFinished = false
        nextStarted = false
        isPaused = false
        activePlayer?.let { releaseSafely(it) }
        nextPlayer?.let { releaseSafely(it) }
        activePlayer = null
        nextPlayer = null
    }

    fun release() {
        stopAll()
        abandonAudioFocus()
        activeSong = null
        nextSong = null
    }

    private fun prepareUpcomingDeck() {
        val upcoming = nextSong ?: return
        releaseNextPlayer()
        val mp = MediaPlayer()
        nextPlayer = mp
        nextPrepared = false
        nextStarted = false
        try {
            mp.setAudioAttributes(audioAttributes)
            mp.setDataSource(context, upcoming.contentUri)
            mp.setOnPreparedListener { prepared ->
                nextPrepared = true
                nextDurationMs = safeDuration(prepared, upcoming.durationMs)
                recomputeFadeWindow()
                safeSetVolume(prepared, 0f)
            }
            mp.setOnErrorListener { _, _, _ ->
                releaseNextPlayer()
                true
            }
            mp.prepareAsync()
        } catch (_: Exception) {
            releaseNextPlayer()
        }
    }

    private fun startTickLoop() {
        tickJob?.cancel()
        tickJob = scope.launch {
            while (isActive) {
                val mpA = activePlayer ?: break
                if (!activePrepared) break

                val posA = if (activeFinished) activeDurationMs else safePosition(mpA)
                onProgressChanged(posA, activeDurationMs)

                // Start mixing into nextSong right near the end of activeSong (from 0:00 of B)!
                if (!nextStarted && nextPrepared && nextPlayer != null && (posA >= fadeStartMs || activeFinished)) {
                    nextStarted = true
                    val mpB = nextPlayer!!
                    try {
                        safeSeek(mpB, 0L)
                        val startVols = MixVolumeCurve.compute(
                            style = mixStyle,
                            progress = 0.001f,
                            totalBeats = mixBars.count * 4,
                            forAudioSmoothness = true,
                        )
                        safeSetVolume(mpA, startVols.volumeA)
                        safeSetVolume(mpB, startVols.volumeB)
                        mpB.start()
                        onStateChanged(true, false, true)
                    } catch (_: IllegalStateException) {
                        nextStarted = false
                    }
                }

                if (nextStarted && nextPlayer != null && nextPrepared) {
                    val mpB = nextPlayer!!
                    val posB = safePosition(mpB)
                    val progress = (posB.toFloat() / fadeDurationMs.toFloat()).coerceIn(0f, 1f)
                    val vols = MixVolumeCurve.compute(
                        style = mixStyle,
                        progress = progress,
                        totalBeats = mixBars.count * 4,
                        forAudioSmoothness = true,
                    )
                    safeSetVolume(mpA, if (activeFinished) 0f else vols.volumeA)
                    safeSetVolume(mpB, if (progress >= 1f) 1f else vols.volumeB)

                    if (progress >= 1f || activeFinished) {
                        handleTransitionComplete()
                        break
                    }
                }

                val intervalMs = if (nextStarted && mixStyle == MixTransitionStyle.RHYTHMIC_CUT) 20L else 60L
                delay(intervalMs)
            }
        }
    }

    private fun handleTransitionComplete() {
        tickJob?.cancel()
        tickJob = null

        val oldA = activePlayer
        val promotedB = nextPlayer
        val promotedSong = nextSong

        if (promotedB != null && promotedSong != null && nextPrepared) {
            // Release old A, promote B as the new active primary player!
            oldA?.let { releaseSafely(it) }
            activePlayer = promotedB
            activeSong = promotedSong
            activeDurationMs = safeDuration(promotedB, promotedSong.durationMs)
            activePrepared = true
            activeFinished = false
            nextPlayer = null
            nextSong = null
            nextPrepared = false
            nextStarted = false

            safeSetVolume(promotedB, 1f)
            promotedB.setOnCompletionListener {
                activeFinished = true
                if (!nextStarted) {
                    handleTransitionComplete()
                }
            }
            promotedB.setOnErrorListener { _, _, _ ->
                stopAll()
                onStateChanged(false, false, false)
                onError()
                true
            }

            onPromotedToNextSong(promotedSong)
            recomputeFadeWindow()
            onStateChanged(true, false, false)
            onProgressChanged(safePosition(promotedB), activeDurationMs)
            startTickLoop()
        } else {
            // No next deck prepared: restart cleanly with upcoming song if available.
            val fallbackNext = nextSong
            stopAll()
            if (fallbackNext != null) {
                onPromotedToNextSong(fallbackNext)
                startSong(
                    song = fallbackNext,
                    upcomingSong = null,
                    bpm = 120f,
                    startPositionMs = 0L,
                )
            } else {
                onStateChanged(false, false, false)
            }
        }
    }

    private fun recomputeFadeWindow() {
        val safeA = activeDurationMs.coerceAtLeast(4_000L)
        val safeB = if (nextDurationMs > 0L) nextDurationMs.coerceAtLeast(4_000L) else safeA
        val beatMs = (60_000f / activeBpm).coerceIn(350f, 850f)
        val desiredMs = (mixBars.count * 4 * beatMs).toLong()
        val maxFade = min(safeA - 500L, safeB - 500L).coerceAtLeast(1_500L)
        fadeDurationMs = min(desiredMs, maxFade)
        fadeStartMs = (safeA - fadeDurationMs).coerceAtLeast(0L)
    }

    private fun releaseNextPlayer() {
        nextPrepared = false
        nextStarted = false
        nextPlayer?.let { releaseSafely(it) }
        nextPlayer = null
    }

    private fun releaseSafely(mp: MediaPlayer) {
        try {
            mp.reset()
        } catch (_: IllegalStateException) {
        }
        mp.release()
    }

    private fun safePause(mp: MediaPlayer?) {
        if (mp == null) return
        try {
            if (mp.isPlaying) mp.pause()
        } catch (_: IllegalStateException) {
        }
    }

    private fun safeSeek(mp: MediaPlayer?, posMs: Long) {
        if (mp == null) return
        try {
            mp.seekTo(posMs.toInt().coerceAtLeast(0))
        } catch (_: IllegalStateException) {
        }
    }

    private fun safeSetVolume(mp: MediaPlayer?, vol: Float) {
        if (mp == null) return
        val clamped = vol.coerceIn(0f, 1f)
        try {
            mp.setVolume(clamped, clamped)
        } catch (_: IllegalStateException) {
        }
    }

    private fun safePosition(mp: MediaPlayer?): Long {
        if (mp == null) return 0L
        return try {
            mp.currentPosition.toLong().coerceAtLeast(0L)
        } catch (_: IllegalStateException) {
            0L
        }
    }

    private fun safeDuration(mp: MediaPlayer, fallback: Long): Long {
        return try {
            mp.duration.toLong().takeIf { it > 0L } ?: fallback
        } catch (_: IllegalStateException) {
            fallback
        }
    }

    private fun requestAudioFocus(): Boolean {
        val manager = audioManager ?: return true
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(audioAttributes)
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build()
                .also { focusRequest = it }
            manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            manager.requestAudioFocus(
                audioFocusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN,
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonAudioFocus() {
        val manager = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { manager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            manager.abandonAudioFocus(audioFocusListener)
        }
    }
}

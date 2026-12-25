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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class MixPhase {
    IDLE,
    PREPARING,
    PLAYING_A,
    CROSSFADING,
    PLAYING_B,
    PAUSED,
    COMPLETED,
}

enum class MixTransitionStyle {
    FADE,
    RHYTHMIC_CUT,
}

enum class MixBars(val count: Int) {
    FOUR(4),
    EIGHT(8),
    SIXTEEN(16),
}

data class MixVolumes(
    val volumeA: Float,
    val volumeB: Float,
)

/**
 * Shared pure volume-envelope math so audio output and the cyan waveform volume line
 * stay 100% synchronized in both "Fundido" and "Corte rítmico" modes.
 */
object MixVolumeCurve {

    fun compute(
        style: MixTransitionStyle,
        progress: Float,
        totalBeats: Int,
        forAudioSmoothness: Boolean = false,
    ): MixVolumes {
        val p = progress.coerceIn(0f, 1f)
        if (p <= 0f) return MixVolumes(volumeA = 1f, volumeB = 0f)
        if (p >= 1f) return MixVolumes(volumeA = 0f, volumeB = 1f)

        return when (style) {
            MixTransitionStyle.FADE -> {
                val angle = p * (PI / 2.0)
                MixVolumes(
                    volumeA = cos(angle).toFloat().coerceIn(0f, 1f),
                    volumeB = sin(angle).toFloat().coerceIn(0f, 1f),
                )
            }

            MixTransitionStyle.RHYTHMIC_CUT -> {
                val safeBeats = totalBeats.coerceAtLeast(4)
                val beatPos = p * safeBeats
                val beatIdx = floor(beatPos).toInt().coerceIn(0, safeBeats - 1)
                val phase = (beatPos - beatIdx).coerceIn(0f, 1f)

                // Ratio of each beat where Deck A stays ON drops progressively across the transition.
                val beatFrac = beatIdx.toFloat() / (safeBeats - 1).coerceAtLeast(1).toFloat()
                val dutyOn = (0.72f - beatFrac * 0.44f).coerceIn(0.24f, 0.75f)
                // Peak height of Deck A's returning pulses steps down cleanly each beat.
                val aStepLevel = (1f - beatFrac * 0.65f).coerceIn(0.3f, 1f)

                val volA = if (forAudioSmoothness) {
                    // Micro edge ramp (0.04 of a beat) keeps rhythmic cuts crisp without speaker clicks.
                    val edge = 0.04f
                    when {
                        phase < edge -> aStepLevel * (phase / edge)
                        phase < dutyOn - edge -> aStepLevel
                        phase < dutyOn -> aStepLevel * ((dutyOn - phase) / edge)
                        else -> 0f
                    }
                } else {
                    if (phase < dutyOn) aStepLevel else 0f
                }

                // Deck B enters in stepped rhythmic blocks synchronized to the same pulses.
                val bStepLevel = ((beatIdx + 1).toFloat() / safeBeats.toFloat()).coerceIn(0.1f, 1f)
                // Slightly open B fuller when A cuts off so the groove trades back and forth rhythmically.
                val volB = if (phase < dutyOn) {
                    (bStepLevel * 0.72f).coerceIn(0.08f, 1f)
                } else {
                    bStepLevel.coerceIn(0.12f, 1f)
                }

                MixVolumes(
                    volumeA = volA.coerceIn(0f, 1f),
                    volumeB = volB.coerceIn(0f, 1f),
                )
            }
        }
    }
}

data class MixPlaybackSnapshot(
    val phase: MixPhase = MixPhase.IDLE,
    val isPlaying: Boolean = false,
    val positionAMs: Long = 0L,
    val durationAMs: Long = 0L,
    val positionBMs: Long = 0L,
    val durationBMs: Long = 0L,
    val volumeA: Float = 1f,
    val volumeB: Float = 0f,
    val crossfadeProgress: Float = 0f,
    val fadeStartMs: Long = 6_000L,
    val mixInStartBMs: Long = 0L,
    val fadeDurationMs: Long = 7_742L,
    val totalBeats: Int = 16,
    val transitionStyle: MixTransitionStyle = MixTransitionStyle.FADE,
    val mixBars: MixBars = MixBars.FOUR,
    val bpmA: Float = 124f,
)

class MixPlayerEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onSnapshot: (MixPlaybackSnapshot) -> Unit,
    private val onError: () -> Unit,
) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var focusRequest: AudioFocusRequest? = null

    private var playerA: MediaPlayer? = null
    private var playerB: MediaPlayer? = null
    private var readyA = false
    private var readyB = false
    private var startedB = false
    private var finishedA = false
    private var finishedB = false
    private var isPaused = false
    private var resumeOnFocusGain = false

    private var durationAMs = 0L
    private var durationBMs = 0L
    private var bpmA = 124f
    private var mixStyle = MixTransitionStyle.FADE
    private var mixBars = MixBars.FOUR
    private var customFadeStartAMs: Long? = null
    private var mixInStartBMs = 0L

    private var fadeStartMs = 6_000L
    private var fadeDurationMs = 7_742L
    private var tickJob: Job? = null
    private var currentPhase = MixPhase.IDLE
    private var currentVolA = 1f
    private var currentVolB = 0f
    private var currentCrossfade = 0f

    private var songA: Song? = null
    private var songB: Song? = null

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
                resumeOnFocusGain = isCurrentlyPlaying()
                pause()
            }

            AudioManager.AUDIOFOCUS_GAIN -> {
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    playOrResume()
                }
            }
        }
    }

    fun prepareTracks(deckA: Song, deckB: Song, resetCuePoints: Boolean = true) {
        val deckAChanged = songA?.contentUri != deckA.contentUri
        val deckBChanged = songB?.contentUri != deckB.contentUri
        stopAndResetPlayers()
        songA = deckA
        songB = deckB
        durationAMs = deckA.durationMs
        durationBMs = deckB.durationMs
        if (resetCuePoints || deckAChanged) {
            customFadeStartAMs = null
        }
        if (resetCuePoints || deckBChanged) {
            mixInStartBMs = 0L
        }
        recomputeFadeWindow()
        currentPhase = MixPhase.IDLE
        emitSnapshot(isPlaying = false, posAOverride = initialPlayStartA(), posBOverride = mixInStartBMs)
    }

    fun setBpmA(bpm: Float) {
        bpmA = bpm.coerceIn(72f, 170f)
        recomputeFadeWindow()
        emitSnapshot(isPlaying = isCurrentlyPlaying())
    }

    fun setTransitionStyle(style: MixTransitionStyle) {
        mixStyle = style
        emitSnapshot(isPlaying = isCurrentlyPlaying())
    }

    fun setMixBars(bars: MixBars) {
        mixBars = bars
        recomputeFadeWindow()
        emitSnapshot(isPlaying = isCurrentlyPlaying())
    }

    fun setDeckACueFraction(fraction: Float) {
        if (durationAMs <= 0L) return
        val maxStart = (durationAMs - 1_500L).coerceAtLeast(0L)
        val newStart = (fraction.coerceIn(0f, 1f) * durationAMs).toLong().coerceIn(0L, maxStart)
        customFadeStartAMs = newStart
        recomputeFadeWindow()
        if (!isCurrentlyPlaying()) {
            emitSnapshot(
                isPlaying = false,
                posAOverride = newStart,
                posBOverride = mixInStartBMs,
            )
        } else {
            emitSnapshot(isPlaying = true)
        }
    }

    fun setDeckBCueFraction(fraction: Float) {
        if (durationBMs <= 0L) return
        val maxStart = (durationBMs - 2_000L).coerceAtLeast(0L)
        val newStart = (fraction.coerceIn(0f, 1f) * durationBMs).toLong().coerceIn(0L, maxStart)
        mixInStartBMs = newStart
        recomputeFadeWindow()
        if (!isCurrentlyPlaying()) {
            emitSnapshot(
                isPlaying = false,
                posAOverride = if (currentPhase == MixPhase.IDLE) (customFadeStartAMs ?: 0L) else safePosition(playerA),
                posBOverride = newStart,
            )
        } else {
            if (startedB && playerB != null && !finishedB) {
                safeSeek(playerB, newStart)
            }
            emitSnapshot(isPlaying = true)
        }
    }

    fun playTestMix() {
        val a = songA ?: return
        val b = songB ?: return
        isPaused = false
        stopAndResetPlayers()
        songA = a
        songB = b
        durationAMs = a.durationMs
        durationBMs = b.durationMs
        recomputeFadeWindow()
        if (!requestAudioFocus()) {
            onError()
            return
        }
        val testStartMs = (fadeStartMs - 5_000L).coerceAtLeast(0L)
        currentPhase = MixPhase.PREPARING
        emitSnapshot(
            isPlaying = false,
            posAOverride = testStartMs,
            posBOverride = mixInStartBMs,
        )
        prepareBothAndStart(a, b, startPosAMs = testStartMs)
    }

    fun playOrResume() {
        val a = songA ?: return
        val b = songB ?: return

        if (isCurrentlyPlaying()) return

        if (!requestAudioFocus()) {
            onError()
            return
        }

        if (readyA && readyB && isPaused && currentPhase != MixPhase.COMPLETED) {
            isPaused = false
            resumePreparedPlayers()
            return
        }

        // Fresh start of A -> B mix from A's beginning (or user cue).
        stopAndResetPlayers()
        songA = a
        songB = b
        durationAMs = a.durationMs
        durationBMs = b.durationMs
        recomputeFadeWindow()
        isPaused = false
        currentPhase = MixPhase.PREPARING
        val startA = initialPlayStartA()
        emitSnapshot(
            isPlaying = false,
            posAOverride = startA,
            posBOverride = mixInStartBMs,
        )

        prepareBothAndStart(a, b, startPosAMs = startA)
    }

    fun pause() {
        tickJob?.cancel()
        tickJob = null
        if (!readyA && !readyB) return
        if (currentPhase == MixPhase.COMPLETED || currentPhase == MixPhase.IDLE) return

        isPaused = true
        safePause(playerA)
        safePause(playerB)
        currentPhase = MixPhase.PAUSED
        emitSnapshot(isPlaying = false)
    }

    fun restart() {
        val a = songA ?: return
        val b = songB ?: return
        isPaused = false
        stopAndResetPlayers()
        songA = a
        songB = b
        durationAMs = a.durationMs
        durationBMs = b.durationMs
        recomputeFadeWindow()
        if (!requestAudioFocus()) {
            onError()
            return
        }
        val startA = initialPlayStartA()
        currentPhase = MixPhase.PREPARING
        emitSnapshot(
            isPlaying = false,
            posAOverride = startA,
            posBOverride = mixInStartBMs,
        )
        prepareBothAndStart(a, b, startPosAMs = startA)
    }

    fun release() {
        stopAndResetPlayers()
        abandonAudioFocus()
        songA = null
        songB = null
    }

    private fun initialPlayStartA(): Long {
        return 0L
    }

    private fun prepareBothAndStart(deckA: Song, deckB: Song, startPosAMs: Long = 0L) {
        val mpA = MediaPlayer()
        val mpB = MediaPlayer()
        playerA = mpA
        playerB = mpB
        readyA = false
        readyB = false
        startedB = false
        finishedA = false
        finishedB = false
        currentVolA = 1f
        currentVolB = 0f
        currentCrossfade = 0f

        var startedPlayback = false

        fun maybeStartMix() {
            if (startedPlayback || !readyA || !readyB || isPaused) return
            startedPlayback = true
            durationAMs = safeDuration(mpA, deckA.durationMs)
            durationBMs = safeDuration(mpB, deckB.durationMs)
            recomputeFadeWindow()

            val startA = startPosAMs.coerceIn(0L, (durationAMs - 500L).coerceAtLeast(0L))
            if (startA > 0L) safeSeek(mpA, startA)
            if (mixInStartBMs > 0L) safeSeek(mpB, mixInStartBMs)

            safeSetVolume(mpA, 1f)
            safeSetVolume(mpB, 0f)
            try {
                mpA.start()
                currentPhase = MixPhase.PLAYING_A
                emitSnapshot(isPlaying = true, posAOverride = startA, posBOverride = mixInStartBMs)
                startTickLoop()
            } catch (_: IllegalStateException) {
                onError()
            }
        }

        try {
            mpA.setAudioAttributes(audioAttributes)
            mpA.setDataSource(context, deckA.contentUri)
            mpA.setOnPreparedListener {
                readyA = true
                maybeStartMix()
            }
            mpA.setOnCompletionListener {
                finishedA = true
            }
            mpA.setOnErrorListener { _, _, _ ->
                handlePlaybackError()
                true
            }
            mpA.prepareAsync()

            mpB.setAudioAttributes(audioAttributes)
            mpB.setDataSource(context, deckB.contentUri)
            mpB.setOnPreparedListener {
                readyB = true
                maybeStartMix()
            }
            mpB.setOnCompletionListener {
                finishedB = true
                handleMixCompleted()
            }
            mpB.setOnErrorListener { _, _, _ ->
                handlePlaybackError()
                true
            }
            mpB.prepareAsync()
        } catch (_: Exception) {
            handlePlaybackError()
        }
    }

    private fun resumePreparedPlayers() {
        val mpA = playerA
        val mpB = playerB
        try {
            if (!startedB) {
                if (mpA != null && !finishedA) {
                    safeSetVolume(mpA, currentVolA)
                    mpA.start()
                }
                currentPhase = MixPhase.PLAYING_A
            } else if (currentCrossfade < 1f) {
                if (mpA != null && !finishedA) {
                    safeSetVolume(mpA, currentVolA)
                    mpA.start()
                }
                if (mpB != null && !finishedB) {
                    safeSetVolume(mpB, currentVolB)
                    mpB.start()
                }
                currentPhase = MixPhase.CROSSFADING
            } else {
                if (mpB != null && !finishedB) {
                    safeSetVolume(mpB, 1f)
                    mpB.start()
                }
                currentPhase = MixPhase.PLAYING_B
            }
            emitSnapshot(isPlaying = true)
            startTickLoop()
        } catch (_: IllegalStateException) {
            handlePlaybackError()
        }
    }

    private fun startTickLoop() {
        tickJob?.cancel()
        tickJob = scope.launch {
            while (isActive) {
                val mpA = playerA
                val mpB = playerB
                if (mpA == null || mpB == null || !readyA || !readyB) break

                val posA = if (finishedA) durationAMs else safePosition(mpA)
                val posB = if (!startedB) mixInStartBMs else if (finishedB) durationBMs else safePosition(mpB)

                if (!startedB && (posA >= fadeStartMs || finishedA)) {
                    startedB = true
                    try {
                        if (mixInStartBMs > 0L) {
                            safeSeek(mpB, mixInStartBMs)
                        }
                        val initialVols = MixVolumeCurve.compute(
                            style = mixStyle,
                            progress = 0.001f,
                            totalBeats = mixBars.count * 4,
                            forAudioSmoothness = true,
                        )
                        safeSetVolume(mpA, initialVols.volumeA)
                        safeSetVolume(mpB, initialVols.volumeB)
                        mpB.start()
                    } catch (_: IllegalStateException) {
                        handlePlaybackError()
                        break
                    }
                }

                if (startedB) {
                    val elapsedB = (posB - mixInStartBMs).coerceAtLeast(0L)
                    val fadeProgress = (elapsedB.toFloat() / fadeDurationMs.toFloat()).coerceIn(0f, 1f)
                    currentCrossfade = fadeProgress

                    val vols = MixVolumeCurve.compute(
                        style = mixStyle,
                        progress = fadeProgress,
                        totalBeats = mixBars.count * 4,
                        forAudioSmoothness = true,
                    )
                    currentVolA = if (finishedA) 0f else vols.volumeA
                    currentVolB = if (fadeProgress >= 1f) 1f else vols.volumeB

                    safeSetVolume(mpA, currentVolA)
                    safeSetVolume(mpB, currentVolB)

                    if (fadeProgress >= 1f) {
                        if (!finishedA) {
                            safePause(mpA)
                        }
                        currentPhase = MixPhase.PLAYING_B
                    } else {
                        currentPhase = MixPhase.CROSSFADING
                    }
                } else {
                    currentCrossfade = 0f
                    currentVolA = 1f
                    currentVolB = 0f
                    currentPhase = MixPhase.PLAYING_A
                }

                emitSnapshot(isPlaying = true, posAOverride = posA, posBOverride = posB)

                if (finishedB) {
                    handleMixCompleted()
                    break
                }

                // Tight 20ms update loop during active transition for razor-sharp rhythmic cuts.
                val intervalMs = if (currentPhase == MixPhase.CROSSFADING && mixStyle == MixTransitionStyle.RHYTHMIC_CUT) {
                    20L
                } else {
                    45L
                }
                delay(intervalMs)
            }
        }
    }

    private fun handleMixCompleted() {
        tickJob?.cancel()
        tickJob = null
        currentVolA = 0f
        currentVolB = 1f
        currentCrossfade = 1f
        currentPhase = MixPhase.COMPLETED
        emitSnapshot(
            isPlaying = false,
            posAOverride = if (finishedA) durationAMs else safePosition(playerA),
            posBOverride = durationBMs,
        )
    }

    private fun handlePlaybackError() {
        stopAndResetPlayers()
        currentPhase = MixPhase.IDLE
        emitSnapshot(isPlaying = false)
        onError()
    }

    private fun recomputeFadeWindow() {
        val safeA = durationAMs.coerceAtLeast(4_000L)
        val safeB = durationBMs.coerceAtLeast(4_000L)
        val beatMs = (60_000f / bpmA).coerceIn(350f, 850f)
        val desiredDurationMs = (mixBars.count * 4 * beatMs).toLong()

        val maxFadeFromB = (safeB - mixInStartBMs).coerceAtLeast(1_500L)
        val customStart = customFadeStartAMs

        if (customStart == null) {
            // Anchor the mix near the end of A so it finishes RIGHT when A ends!
            val maxFade = min(safeA - 500L, maxFadeFromB).coerceAtLeast(1_500L)
            fadeDurationMs = min(desiredDurationMs, maxFade)
            fadeStartMs = (safeA - fadeDurationMs).coerceAtLeast(0L)
        } else {
            fadeStartMs = customStart.coerceIn(0L, (safeA - 1_500L).coerceAtLeast(0L))
            val maxFadeFromA = (safeA - fadeStartMs).coerceAtLeast(1_500L)
            fadeDurationMs = min(desiredDurationMs, max(1_500L, min(maxFadeFromA, maxFadeFromB)))
        }
    }

    private fun isCurrentlyPlaying(): Boolean {
        return currentPhase == MixPhase.PLAYING_A ||
            currentPhase == MixPhase.CROSSFADING ||
            currentPhase == MixPhase.PLAYING_B
    }

    private fun emitSnapshot(
        isPlaying: Boolean,
        posAOverride: Long? = null,
        posBOverride: Long? = null,
    ) {
        val posA = posAOverride ?: when {
            finishedA -> durationAMs
            readyA -> safePosition(playerA)
            else -> customFadeStartAMs ?: 0L
        }
        val posB = posBOverride ?: when {
            !startedB -> mixInStartBMs
            finishedB -> durationBMs
            readyB -> safePosition(playerB)
            else -> mixInStartBMs
        }
        onSnapshot(
            MixPlaybackSnapshot(
                phase = currentPhase,
                isPlaying = isPlaying,
                positionAMs = posA.coerceIn(0L, durationAMs.coerceAtLeast(1L)),
                durationAMs = durationAMs,
                positionBMs = posB.coerceIn(0L, durationBMs.coerceAtLeast(1L)),
                durationBMs = durationBMs,
                volumeA = currentVolA,
                volumeB = currentVolB,
                crossfadeProgress = currentCrossfade,
                fadeStartMs = fadeStartMs,
                mixInStartBMs = mixInStartBMs,
                fadeDurationMs = fadeDurationMs,
                totalBeats = mixBars.count * 4,
                transitionStyle = mixStyle,
                mixBars = mixBars,
                bpmA = bpmA,
            ),
        )
    }

    private fun stopAndResetPlayers() {
        tickJob?.cancel()
        tickJob = null
        readyA = false
        readyB = false
        startedB = false
        finishedA = false
        finishedB = false
        currentVolA = 1f
        currentVolB = 0f
        currentCrossfade = 0f

        playerA?.let { releaseSafely(it) }
        playerB?.let { releaseSafely(it) }
        playerA = null
        playerB = null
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

    private fun safeSeek(mp: MediaPlayer?, positionMs: Long) {
        if (mp == null) return
        try {
            mp.seekTo(positionMs.toInt().coerceAtLeast(0))
        } catch (_: IllegalStateException) {
        }
    }

    private fun safeSetVolume(mp: MediaPlayer?, volume: Float) {
        if (mp == null) return
        val clamped = volume.coerceIn(0f, 1f)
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

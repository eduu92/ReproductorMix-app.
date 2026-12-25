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

class MusicPlayerController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onStateChanged: (isPlaying: Boolean, isPreparing: Boolean) -> Unit,
    private val onProgressChanged: (positionMs: Long, durationMs: Long) -> Unit,
    private val onSongCompleted: () -> Unit,
    private val onError: () -> Unit,
) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var mediaPlayer: MediaPlayer? = null
    private var isPrepared = false
    private var isPreparing = false
    private var resumeOnFocusGain = false
    private var progressJob: Job? = null
    private var focusRequest: AudioFocusRequest? = null

    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocusGain = false
                pauseInternal(abandonFocus = false)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                resumeOnFocusGain = isPlaying()
                pauseInternal(abandonFocus = false)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                safeSetVolume(0.3f)
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                safeSetVolume(1f)
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    resumeInternal()
                }
            }
        }
    }

    fun playSong(song: Song, startPositionMs: Long = 0L) {
        stopProgressUpdates()
        isPrepared = false
        isPreparing = true
        onStateChanged(false, true)
        onProgressChanged(startPositionMs, song.durationMs)

        if (!requestAudioFocus()) {
            isPreparing = false
            onStateChanged(false, false)
            onError()
            return
        }

        val player = ensurePlayer()
        try {
            player.reset()
            player.setAudioAttributes(audioAttributes)
            player.setDataSource(context, song.contentUri)
            player.setOnPreparedListener { preparedPlayer ->
                isPreparing = false
                isPrepared = true
                preparedPlayer.setVolume(1f, 1f)
                val duration = preparedPlayer.duration.toLong().coerceAtLeast(song.durationMs)
                if (startPositionMs > 0L) {
                    try {
                        preparedPlayer.seekTo(
                            startPositionMs.toInt().coerceIn(0, (duration.toInt() - 300).coerceAtLeast(0)),
                        )
                    } catch (_: IllegalStateException) {
                    }
                }
                preparedPlayer.start()
                onStateChanged(true, false)
                onProgressChanged(startPositionMs, duration)
                startProgressUpdates()
            }
            player.setOnCompletionListener {
                stopProgressUpdates()
                onStateChanged(false, false)
                onSongCompleted()
            }
            player.setOnErrorListener { _, _, _ ->
                stopProgressUpdates()
                isPreparing = false
                isPrepared = false
                onStateChanged(false, false)
                onError()
                true
            }
            player.prepareAsync()
        } catch (_: Exception) {
            isPreparing = false
            isPrepared = false
            onStateChanged(false, false)
            onError()
        }
    }

    fun resume(): Boolean {
        if (!isPrepared) return false
        if (!requestAudioFocus()) return false
        return resumeInternal()
    }

    private fun resumeInternal(): Boolean {
        val player = mediaPlayer ?: return false
        return try {
            player.setVolume(1f, 1f)
            player.start()
            onStateChanged(true, false)
            startProgressUpdates()
            true
        } catch (_: IllegalStateException) {
            false
        }
    }

    fun pause() {
        resumeOnFocusGain = false
        pauseInternal(abandonFocus = false)
    }

    private fun pauseInternal(abandonFocus: Boolean) {
        stopProgressUpdates()
        val player = mediaPlayer
        if (player != null && isPrepared) {
            try {
                if (player.isPlaying) {
                    player.pause()
                }
                onProgressChanged(
                    player.currentPosition.toLong().coerceAtLeast(0L),
                    player.duration.toLong().coerceAtLeast(0L),
                )
            } catch (_: IllegalStateException) {
                // Ignore transient player state error during pause.
            }
        }
        onStateChanged(false, isPreparing)
        if (abandonFocus) {
            abandonAudioFocus()
        }
    }

    fun restartCurrentSong() {
        val player = mediaPlayer ?: return
        if (!isPrepared) return
        try {
            player.seekTo(0)
            onProgressChanged(0L, player.duration.toLong().coerceAtLeast(0L))
            if (!player.isPlaying && requestAudioFocus()) {
                player.start()
                onStateChanged(true, false)
                startProgressUpdates()
            }
        } catch (_: IllegalStateException) {
            // Ignore seek failure if player was reset concurrently.
        }
    }

    fun getCurrentPositionMs(): Long {
        val player = mediaPlayer ?: return 0L
        if (!isPrepared) return 0L
        return try {
            player.currentPosition.toLong().coerceAtLeast(0L)
        } catch (_: IllegalStateException) {
            0L
        }
    }

    fun isPlaying(): Boolean {
        val player = mediaPlayer ?: return false
        if (!isPrepared) return false
        return try {
            player.isPlaying
        } catch (_: IllegalStateException) {
            false
        }
    }

    fun hasPreparedTrack(): Boolean = isPrepared

    fun release() {
        stopProgressUpdates()
        abandonAudioFocus()
        isPrepared = false
        isPreparing = false
        mediaPlayer?.let { player ->
            try {
                player.reset()
            } catch (_: IllegalStateException) {
                // Safe to ignore while releasing.
            }
            player.release()
        }
        mediaPlayer = null
    }

    private fun ensurePlayer(): MediaPlayer {
        val existing = mediaPlayer
        if (existing != null) return existing
        return MediaPlayer().also { mediaPlayer = it }
    }

    private fun safeSetVolume(volume: Float) {
        val player = mediaPlayer ?: return
        try {
            player.setVolume(volume, volume)
        } catch (_: IllegalStateException) {
            // Safe to ignore if player isn't initialized.
        }
    }

    private fun startProgressUpdates() {
        stopProgressUpdates()
        progressJob = scope.launch {
            while (isActive) {
                val player = mediaPlayer
                if (player != null && isPrepared) {
                    try {
                        if (player.isPlaying) {
                            onProgressChanged(
                                player.currentPosition.toLong().coerceAtLeast(0L),
                                player.duration.toLong().coerceAtLeast(0L),
                            )
                        }
                    } catch (_: IllegalStateException) {
                        // Ignore during state transitions.
                    }
                }
                delay(250L)
            }
        }
    }

    private fun stopProgressUpdates() {
        progressJob?.cancel()
        progressJob = null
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

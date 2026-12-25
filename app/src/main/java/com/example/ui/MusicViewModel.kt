package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.AudioRepository
import com.example.data.Song
import com.example.player.MixBars
import com.example.player.MixPhase
import com.example.player.MixPlaybackSnapshot
import com.example.player.MixPlayerEngine
import com.example.player.MixTransitionStyle
import com.example.player.MusicPlayerController
import com.example.player.PlaylistAutoMixController
import com.example.player.WaveformAnalysis
import com.example.player.WaveformExtractor
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MusicUiState(
    val hasPermission: Boolean = false,
    val isLoading: Boolean = false,
    val songs: List<Song> = emptyList(),
    val currentSongIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isPreparing: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val autoMixEnabled: Boolean = false,
    val isAutoMixingNow: Boolean = false,
    val mixTransitionStyle: MixTransitionStyle = MixTransitionStyle.FADE,
    val mixBars: MixBars = MixBars.FOUR,
    val feedbackMessage: String? = null,
) {
    val currentSong: Song?
        get() = songs.getOrNull(currentSongIndex)
    val hasDemoSongs: Boolean
        get() = songs.any { it.isDemo }
}

data class MixUiState(
    val isOpen: Boolean = false,
    val deckASong: Song? = null,
    val deckBSong: Song? = null,
    val waveformA: List<Float> = emptyList(),
    val waveformB: List<Float> = emptyList(),
    val isLoadingWaveformA: Boolean = false,
    val isLoadingWaveformB: Boolean = false,
    val playback: MixPlaybackSnapshot = MixPlaybackSnapshot(),
    val errorMessage: String? = null,
)

class MusicViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = AudioRepository(application.applicationContext)
    private val demoSongs: List<Song> = repository.loadBuiltInDemoSongs()
    private var pickedSongs: List<Song> = emptyList()
    private var deviceSongs: List<Song> = emptyList()
    private val waveformCache = mutableMapOf<String, WaveformAnalysis>()
    private var waveformJobA: Job? = null
    private var waveformJobB: Job? = null

    private val _uiState = MutableStateFlow(
        MusicUiState(songs = demoSongs),
    )
    val uiState: StateFlow<MusicUiState> = _uiState.asStateFlow()

    private val _mixUiState = MutableStateFlow(MixUiState())
    val mixUiState: StateFlow<MixUiState> = _mixUiState.asStateFlow()

    private val playerController = MusicPlayerController(
        context = application.applicationContext,
        scope = viewModelScope,
        onStateChanged = { isPlaying, isPreparing ->
            if (!_uiState.value.autoMixEnabled) {
                _uiState.update { state ->
                    state.copy(isPlaying = isPlaying, isPreparing = isPreparing, isAutoMixingNow = false)
                }
            }
        },
        onProgressChanged = { positionMs, durationMs ->
            if (!_uiState.value.autoMixEnabled) {
                _uiState.update { state ->
                    state.copy(
                        positionMs = positionMs,
                        durationMs = if (durationMs > 0L) durationMs else state.durationMs,
                    )
                }
            }
        },
        onSongCompleted = {
            if (!_uiState.value.autoMixEnabled) {
                playNext()
            }
        },
        onError = {
            if (!_uiState.value.autoMixEnabled) {
                val message = getApplication<Application>().getString(R.string.error_playback)
                _uiState.update { state ->
                    state.copy(feedbackMessage = message)
                }
            }
        },
    )

    private val playlistAutoMix = PlaylistAutoMixController(
        context = application.applicationContext,
        scope = viewModelScope,
        onStateChanged = { isPlaying, isPreparing, isMixingNow ->
            if (_uiState.value.autoMixEnabled) {
                _uiState.update { state ->
                    state.copy(
                        isPlaying = isPlaying,
                        isPreparing = isPreparing,
                        isAutoMixingNow = isMixingNow,
                    )
                }
            }
        },
        onProgressChanged = { positionMs, durationMs ->
            if (_uiState.value.autoMixEnabled) {
                _uiState.update { state ->
                    state.copy(
                        positionMs = positionMs,
                        durationMs = if (durationMs > 0L) durationMs else state.durationMs,
                    )
                }
            }
        },
        onPromotedToNextSong = { newActiveSong ->
            handleAutoMixPromoted(newActiveSong)
        },
        onError = {
            if (_uiState.value.autoMixEnabled) {
                val message = getApplication<Application>().getString(R.string.error_playback)
                _uiState.update { state ->
                    state.copy(feedbackMessage = message, isAutoMixingNow = false)
                }
            }
        },
    )

    private val mixEngine = MixPlayerEngine(
        context = application.applicationContext,
        scope = viewModelScope,
        onSnapshot = { snapshot ->
            _mixUiState.update { it.copy(playback = snapshot) }
        },
        onError = {
            val message = getApplication<Application>().getString(R.string.mix_error_playback)
            _mixUiState.update { it.copy(errorMessage = message) }
        },
    )

    init {
        viewModelScope.launch {
            pickedSongs = repository.loadSavedPickedSongs()
            rebuildSongList()
        }
    }

    fun syncPermissionStatus(granted: Boolean) {
        val previous = _uiState.value.hasPermission
        _uiState.update { it.copy(hasPermission = granted) }
        if (granted && (!previous || deviceSongs.isEmpty())) {
            loadSongs()
        }
    }

    fun loadSongs() {
        if (!_uiState.value.hasPermission || _uiState.value.isLoading) return
        _uiState.update { it.copy(isLoading = true) }

        viewModelScope.launch {
            try {
                deviceSongs = repository.loadDeviceSongs()
                rebuildSongList(isLoading = false)
            } catch (_: Exception) {
                val message = getApplication<Application>().getString(R.string.error_load_title)
                _uiState.update { state ->
                    state.copy(isLoading = false, feedbackMessage = message)
                }
            }
        }
    }

    fun addPickedSongs(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _uiState.update { it.copy(isLoading = true) }

        viewModelScope.launch {
            val app = getApplication<Application>()
            val resolved = repository.resolvePickedSongs(uris)
            if (resolved.isEmpty()) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        feedbackMessage = app.getString(R.string.songs_pick_error),
                    )
                }
                return@launch
            }

            val existingUris = (pickedSongs + deviceSongs + demoSongs)
                .map { it.contentUri.toString() }
                .toSet()
            val newlyAdded = resolved.filter { it.contentUri.toString() !in existingUris }

            if (newlyAdded.isEmpty()) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        feedbackMessage = app.getString(R.string.songs_already_added),
                    )
                }
                return@launch
            }

            pickedSongs = newlyAdded + pickedSongs
            val feedback = if (newlyAdded.size == 1) {
                app.getString(R.string.songs_added_one)
            } else {
                app.getString(R.string.songs_added_count, newlyAdded.size)
            }
            rebuildSongList(isLoading = false, feedbackMessage = feedback)

            if (!_uiState.value.isPlaying && _uiState.value.currentSong == null) {
                val firstNew = newlyAdded.first()
                val newIndex = _uiState.value.songs.indexOfFirst { it.id == firstNew.id }
                if (newIndex >= 0) {
                    _uiState.update { state ->
                        state.copy(
                            currentSongIndex = newIndex,
                            positionMs = 0L,
                            durationMs = firstNew.durationMs,
                        )
                    }
                }
            }
        }
    }

    private fun rebuildSongList(
        isLoading: Boolean = false,
        feedbackMessage: String? = null,
    ) {
        val previousSongUri = _uiState.value.currentSong?.contentUri?.toString()
        val combined = buildList {
            val seenUris = mutableSetOf<String>()
            (pickedSongs + deviceSongs + demoSongs).forEach { song ->
                if (seenUris.add(song.contentUri.toString())) {
                    add(song)
                }
            }
        }

        val preservedIndex = if (previousSongUri != null) {
            combined.indexOfFirst { it.contentUri.toString() == previousSongUri }
        } else {
            -1
        }

        _uiState.update { state ->
            state.copy(
                isLoading = isLoading,
                songs = combined,
                currentSongIndex = preservedIndex,
                durationMs = if (preservedIndex >= 0) {
                    state.durationMs.takeIf { it > 0L } ?: combined[preservedIndex].durationMs
                } else {
                    0L
                },
                feedbackMessage = feedbackMessage ?: state.feedbackMessage,
            )
        }

        if (_uiState.value.autoMixEnabled && preservedIndex >= 0) {
            playlistAutoMix.updateUpcomingSong(nextSongAfterIndex(preservedIndex))
        }
    }

    fun setAutoMixEnabled(enabled: Boolean) {
        val state = _uiState.value
        if (state.autoMixEnabled == enabled) return

        if (enabled) {
            val wasPlaying = playerController.isPlaying()
            val posMs = if (wasPlaying) playerController.getCurrentPositionMs() else state.positionMs
            val currentSong = state.currentSong
            playerController.pause()

            playlistAutoMix.updateSettings(state.mixTransitionStyle, state.mixBars)
            _uiState.update { it.copy(autoMixEnabled = true, isAutoMixingNow = false) }

            if (wasPlaying && currentSong != null) {
                startAutoMixAtIndex(state.currentSongIndex, startPositionMs = posMs)
            }
        } else {
            val wasPlaying = playlistAutoMix.isPlaying()
            val posMs = if (playlistAutoMix.hasActiveTrack()) {
                playlistAutoMix.getCurrentPositionMs()
            } else {
                state.positionMs
            }
            val currentSong = state.currentSong
            playlistAutoMix.stopAll()

            _uiState.update { it.copy(autoMixEnabled = false, isAutoMixingNow = false) }

            if (wasPlaying && currentSong != null) {
                playerController.playSong(currentSong, startPositionMs = posMs)
            }
        }
    }

    fun selectAndPlaySong(song: Song) {
        val state = _uiState.value
        val targetIndex = state.songs.indexOfFirst { it.id == song.id }
        if (targetIndex < 0) return

        if (state.autoMixEnabled) {
            if (targetIndex == state.currentSongIndex && playlistAutoMix.hasActiveTrack()) {
                togglePlayPause()
                return
            }
            startAutoMixAtIndex(targetIndex)
            return
        }

        if (targetIndex == state.currentSongIndex && playerController.hasPreparedTrack()) {
            togglePlayPause()
            return
        }

        _uiState.update {
            it.copy(
                currentSongIndex = targetIndex,
                positionMs = 0L,
                durationMs = song.durationMs,
                feedbackMessage = null,
            )
        }
        playerController.playSong(song)
    }

    fun togglePlayPause() {
        val state = _uiState.value
        if (state.songs.isEmpty()) return

        if (state.autoMixEnabled) {
            val currentSong = state.currentSong
            if (currentSong == null) {
                startAutoMixAtIndex(0)
                return
            }
            if (state.isPlaying) {
                playlistAutoMix.pause()
            } else if (!playlistAutoMix.resume()) {
                startAutoMixAtIndex(state.currentSongIndex)
            }
            return
        }

        val currentSong = state.currentSong
        if (currentSong == null) {
            val firstSong = state.songs.first()
            _uiState.update {
                it.copy(
                    currentSongIndex = 0,
                    positionMs = 0L,
                    durationMs = firstSong.durationMs,
                    feedbackMessage = null,
                )
            }
            playerController.playSong(firstSong)
            return
        }

        if (state.isPlaying) {
            playerController.pause()
        } else if (!playerController.resume()) {
            playerController.playSong(currentSong)
        }
    }

    fun playNext() {
        val state = _uiState.value
        if (state.songs.isEmpty()) return
        val nextIndex = if (state.currentSongIndex < 0) {
            0
        } else {
            (state.currentSongIndex + 1) % state.songs.size
        }
        if (state.autoMixEnabled) {
            startAutoMixAtIndex(nextIndex)
        } else {
            playSongAtIndex(nextIndex)
        }
    }

    fun playPrevious() {
        val state = _uiState.value
        if (state.songs.isEmpty()) return

        if (state.autoMixEnabled) {
            if (state.currentSongIndex >= 0 && playlistAutoMix.getCurrentPositionMs() > 3_000L) {
                playlistAutoMix.restartCurrentSong()
                return
            }
            val prevIndex = if (state.currentSongIndex <= 0) state.songs.lastIndex else state.currentSongIndex - 1
            startAutoMixAtIndex(prevIndex)
            return
        }

        if (state.currentSongIndex >= 0 && playerController.getCurrentPositionMs() > 3_000L) {
            playerController.restartCurrentSong()
            return
        }

        val prevIndex = when {
            state.currentSongIndex <= 0 -> state.songs.lastIndex
            else -> state.currentSongIndex - 1
        }
        playSongAtIndex(prevIndex)
    }

    fun clearFeedbackMessage() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    private fun startAutoMixAtIndex(index: Int, startPositionMs: Long = 0L) {
        val songs = _uiState.value.songs
        val song = songs.getOrNull(index) ?: return
        val upcoming = nextSongAfterIndex(index)
        val initialBpm = knownDemoBpm(song)
            ?: waveformCache[song.contentUri.toString()]?.bpm
            ?: 120f

        _uiState.update {
            it.copy(
                currentSongIndex = index,
                positionMs = startPositionMs,
                durationMs = song.durationMs,
                isAutoMixingNow = false,
                feedbackMessage = null,
            )
        }
        playlistAutoMix.updateSettings(_uiState.value.mixTransitionStyle, _uiState.value.mixBars)
        playlistAutoMix.startSong(
            song = song,
            upcomingSong = upcoming,
            bpm = initialBpm,
            startPositionMs = startPositionMs,
        )

        // Refine real BPM in background for non-cached user songs.
        if (knownDemoBpm(song) == null && waveformCache[song.contentUri.toString()] == null) {
            viewModelScope.launch {
                val analysis = WaveformExtractor.extractWaveform(
                    context = getApplication<Application>().applicationContext,
                    uri = song.contentUri,
                    barCount = 96,
                    knownBpm = null,
                )
                waveformCache[song.contentUri.toString()] = analysis
                if (_uiState.value.currentSong?.contentUri == song.contentUri) {
                    playlistAutoMix.updateActiveBpm(analysis.bpm)
                }
            }
        }
    }

    private fun handleAutoMixPromoted(newActiveSong: Song) {
        val songs = _uiState.value.songs
        val newIndex = songs.indexOfFirst { it.contentUri == newActiveSong.contentUri }
        if (newIndex < 0) return

        val nextAfter = nextSongAfterIndex(newIndex)
        _uiState.update { state ->
            state.copy(
                currentSongIndex = newIndex,
                durationMs = newActiveSong.durationMs,
                isAutoMixingNow = false,
            )
        }

        val knownBpm = knownDemoBpm(newActiveSong) ?: waveformCache[newActiveSong.contentUri.toString()]?.bpm
        if (knownBpm != null) {
            playlistAutoMix.updateActiveBpm(knownBpm)
        } else {
            viewModelScope.launch {
                val analysis = WaveformExtractor.extractWaveform(
                    context = getApplication<Application>().applicationContext,
                    uri = newActiveSong.contentUri,
                    barCount = 96,
                    knownBpm = null,
                )
                waveformCache[newActiveSong.contentUri.toString()] = analysis
                if (_uiState.value.currentSong?.contentUri == newActiveSong.contentUri) {
                    playlistAutoMix.updateActiveBpm(analysis.bpm)
                }
            }
        }

        playlistAutoMix.updateUpcomingSong(nextAfter)
    }

    private fun nextSongAfterIndex(index: Int): Song? {
        val songs = _uiState.value.songs
        if (songs.size < 2 || index < 0) return null
        return songs[(index + 1) % songs.size]
    }

    // ---- Mix Editor Screen Actions ----

    fun openMixScreen() {
        val songs = _uiState.value.songs
        if (songs.size < 2) {
            val message = getApplication<Application>().getString(R.string.mix_need_two_songs)
            _uiState.update { it.copy(feedbackMessage = message) }
            return
        }

        // Pause both list players so Mix preview never clashes with list playback.
        if (_uiState.value.isPlaying) {
            playerController.pause()
            playlistAutoMix.pause()
        }

        val existingMix = _mixUiState.value
        val validA = existingMix.deckASong?.takeIf { prev -> songs.any { it.id == prev.id } }
        val validB = existingMix.deckBSong?.takeIf { prev -> songs.any { it.id == prev.id } }

        val deckA = validA ?: songs[0]
        val deckB = validB?.takeIf { it.id != deckA.id } ?: songs.firstOrNull { it.id != deckA.id } ?: songs[1]

        _mixUiState.update {
            it.copy(
                isOpen = true,
                deckASong = deckA,
                deckBSong = deckB,
                errorMessage = null,
            )
        }
        mixEngine.setTransitionStyle(_uiState.value.mixTransitionStyle)
        mixEngine.setMixBars(_uiState.value.mixBars)
        mixEngine.prepareTracks(deckA, deckB, resetCuePoints = true)
        loadWaveformForDeck(isDeckA = true, song = deckA)
        loadWaveformForDeck(isDeckA = false, song = deckB)
    }

    fun closeMixScreen() {
        mixEngine.pause()
        _mixUiState.update { it.copy(isOpen = false, errorMessage = null) }
    }

    fun selectMixDeckASong(song: Song) {
        val deckB = _mixUiState.value.deckBSong ?: return
        _mixUiState.update { it.copy(deckASong = song, errorMessage = null) }
        mixEngine.prepareTracks(song, deckB, resetCuePoints = true)
        loadWaveformForDeck(isDeckA = true, song = song)
    }

    fun selectMixDeckBSong(song: Song) {
        val deckA = _mixUiState.value.deckASong ?: return
        _mixUiState.update { it.copy(deckBSong = song, errorMessage = null) }
        mixEngine.prepareTracks(deckA, song, resetCuePoints = true)
        loadWaveformForDeck(isDeckA = false, song = song)
    }

    fun setMixTransitionStyle(style: MixTransitionStyle) {
        _uiState.update { it.copy(mixTransitionStyle = style) }
        mixEngine.setTransitionStyle(style)
        playlistAutoMix.updateSettings(style, _uiState.value.mixBars)
    }

    fun setMixBars(bars: MixBars) {
        _uiState.update { it.copy(mixBars = bars) }
        mixEngine.setMixBars(bars)
        playlistAutoMix.updateSettings(_uiState.value.mixTransitionStyle, bars)
    }

    fun setMixDeckACueFraction(fraction: Float) {
        mixEngine.setDeckACueFraction(fraction)
    }

    fun setMixDeckBCueFraction(fraction: Float) {
        mixEngine.setDeckBCueFraction(fraction)
    }

    fun toggleMixPlayPause() {
        val playback = _mixUiState.value.playback
        val isPlaying = playback.phase == MixPhase.PLAYING_A ||
            playback.phase == MixPhase.CROSSFADING ||
            playback.phase == MixPhase.PLAYING_B
        if (isPlaying) {
            mixEngine.pause()
        } else {
            mixEngine.playOrResume()
        }
    }

    fun testMix() {
        mixEngine.playTestMix()
    }

    fun restartMix() {
        mixEngine.restart()
    }

    fun clearMixError() {
        _mixUiState.update { it.copy(errorMessage = null) }
    }

    private fun knownDemoBpm(song: Song): Float? {
        if (!song.isDemo) return null
        return when (song.id) {
            -101L -> 124f
            -102L -> 82f
            else -> null
        }
    }

    private fun loadWaveformForDeck(isDeckA: Boolean, song: Song) {
        val key = song.contentUri.toString()
        val cached = waveformCache[key]
        if (cached != null) {
            _mixUiState.update { state ->
                if (isDeckA) {
                    state.copy(waveformA = cached.bars, isLoadingWaveformA = false)
                } else {
                    state.copy(waveformB = cached.bars, isLoadingWaveformB = false)
                }
            }
            if (isDeckA) mixEngine.setBpmA(cached.bpm)
            return
        }

        if (isDeckA) {
            waveformJobA?.cancel()
            _mixUiState.update { it.copy(isLoadingWaveformA = true, waveformA = emptyList()) }
            waveformJobA = viewModelScope.launch {
                val analysis = WaveformExtractor.extractWaveform(
                    context = getApplication<Application>().applicationContext,
                    uri = song.contentUri,
                    barCount = 96,
                    knownBpm = knownDemoBpm(song),
                )
                waveformCache[key] = analysis
                if (_mixUiState.value.deckASong?.contentUri == song.contentUri) {
                    _mixUiState.update { it.copy(waveformA = analysis.bars, isLoadingWaveformA = false) }
                    mixEngine.setBpmA(analysis.bpm)
                }
            }
        } else {
            waveformJobB?.cancel()
            _mixUiState.update { it.copy(isLoadingWaveformB = true, waveformB = emptyList()) }
            waveformJobB = viewModelScope.launch {
                val analysis = WaveformExtractor.extractWaveform(
                    context = getApplication<Application>().applicationContext,
                    uri = song.contentUri,
                    barCount = 96,
                    knownBpm = knownDemoBpm(song),
                )
                waveformCache[key] = analysis
                if (_mixUiState.value.deckBSong?.contentUri == song.contentUri) {
                    _mixUiState.update { it.copy(waveformB = analysis.bars, isLoadingWaveformB = false) }
                }
            }
        }
    }

    private fun playSongAtIndex(index: Int) {
        val song = _uiState.value.songs.getOrNull(index) ?: return
        _uiState.update {
            it.copy(
                currentSongIndex = index,
                positionMs = 0L,
                durationMs = song.durationMs,
                feedbackMessage = null,
            )
        }
        playerController.playSong(song)
    }

    override fun onCleared() {
        super.onCleared()
        waveformJobA?.cancel()
        waveformJobB?.cancel()
        playerController.release()
        playlistAutoMix.release()
        mixEngine.release()
    }
}

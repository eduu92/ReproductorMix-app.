package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.MixScreen
import com.example.ui.MusicPlayerScreen
import com.example.ui.MusicViewModel
import com.example.ui.theme.ReproductorMixTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MusicViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val audioPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        setContent {
            val context = LocalContext.current
            val lifecycleOwner = LocalLifecycleOwner.current
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val mixState by viewModel.mixUiState.collectAsStateWithLifecycle()

            val pickSongsLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenMultipleDocuments(),
            ) { uris ->
                if (uris.isNotEmpty()) {
                    viewModel.addPickedSongs(uris)
                }
            }

            DisposableEffect(lifecycleOwner, audioPermission) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        val isGranted = ContextCompat.checkSelfPermission(
                            context,
                            audioPermission,
                        ) == PackageManager.PERMISSION_GRANTED
                        viewModel.syncPermissionStatus(isGranted)
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            ReproductorMixTheme {
                AnimatedContent(
                    targetState = mixState.isOpen,
                    transitionSpec = {
                        if (targetState) {
                            (fadeIn(tween(220)) + slideInHorizontally { it / 6 }) togetherWith
                                (fadeOut(tween(180)) + slideOutHorizontally { -it / 10 })
                        } else {
                            (fadeIn(tween(220)) + slideInHorizontally { -it / 10 }) togetherWith
                                (fadeOut(tween(180)) + slideOutHorizontally { it / 6 })
                        }
                    },
                    label = "screen_transition",
                ) { isMixOpen ->
                    if (isMixOpen) {
                        MixScreen(
                            mixState = mixState,
                            availableSongs = uiState.songs,
                            onBack = viewModel::closeMixScreen,
                            onSelectDeckA = viewModel::selectMixDeckASong,
                            onSelectDeckB = viewModel::selectMixDeckBSong,
                            onSelectTransitionStyle = viewModel::setMixTransitionStyle,
                            onSelectMixBars = viewModel::setMixBars,
                            onDeckACueChanged = viewModel::setMixDeckACueFraction,
                            onDeckBCueChanged = viewModel::setMixDeckBCueFraction,
                            onPlayPauseClick = viewModel::toggleMixPlayPause,
                            onTestMixClick = viewModel::testMix,
                            onRestartClick = viewModel::restartMix,
                            onDismissError = viewModel::clearMixError,
                        )
                    } else {
                        MusicPlayerScreen(
                            uiState = uiState,
                            onPickSongsClick = {
                                pickSongsLauncher.launch(arrayOf("audio/*"))
                            },
                            onMixClick = viewModel::openMixScreen,
                            onAutoMixToggle = viewModel::setAutoMixEnabled,
                            onRefreshSongs = viewModel::loadSongs,
                            onSongClick = viewModel::selectAndPlaySong,
                            onPlayPauseClick = viewModel::togglePlayPause,
                            onPreviousClick = viewModel::playPrevious,
                            onNextClick = viewModel::playNext,
                            onDismissFeedback = viewModel::clearFeedbackMessage,
                        )
                    }
                }
            }
        }
    }
}

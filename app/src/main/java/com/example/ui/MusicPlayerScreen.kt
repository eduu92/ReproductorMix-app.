package com.example.ui

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.Song
import com.example.player.MixTransitionStyle
import com.example.ui.components.ExpandedNowPlayingPane
import com.example.ui.components.NowPlayingDeck
import com.example.ui.components.SongListItem
import com.example.ui.theme.ReproductorMixTheme

@Composable
fun MusicPlayerScreen(
    uiState: MusicUiState,
    onPickSongsClick: () -> Unit,
    onMixClick: () -> Unit,
    onAutoMixToggle: (Boolean) -> Unit,
    onRefreshSongs: () -> Unit,
    onSongClick: (Song) -> Unit,
    onPlayPauseClick: () -> Unit,
    onPreviousClick: () -> Unit,
    onNextClick: () -> Unit,
    onDismissFeedback: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.feedbackMessage) {
        val message = uiState.feedbackMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        onDismissFeedback()
    }

    val primaryGlow = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
    val tertiaryGlow = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f)
    val secondaryGlow = MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f)

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(primaryGlow, Color.Transparent),
                        center = Offset(x = size.width * 0.12f, y = size.height * 0.04f),
                        radius = size.maxDimension * 0.55f,
                    ),
                    center = Offset(x = size.width * 0.12f, y = size.height * 0.04f),
                    radius = size.maxDimension * 0.55f,
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(tertiaryGlow, Color.Transparent),
                        center = Offset(x = size.width * 0.92f, y = size.height * 0.18f),
                        radius = size.maxDimension * 0.45f,
                    ),
                    center = Offset(x = size.width * 0.92f, y = size.height * 0.18f),
                    radius = size.maxDimension * 0.45f,
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(secondaryGlow, Color.Transparent),
                        center = Offset(x = size.width * 0.5f, y = size.height * 0.98f),
                        radius = size.maxDimension * 0.5f,
                    ),
                    center = Offset(x = size.width * 0.5f, y = size.height * 0.98f),
                    radius = size.maxDimension * 0.5f,
                )
            },
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState)
        },
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            val isExpanded = maxWidth >= 700.dp

            if (isExpanded) {
                ExpandedLibraryLayout(
                    uiState = uiState,
                    onPickSongsClick = onPickSongsClick,
                    onMixClick = onMixClick,
                    onAutoMixToggle = onAutoMixToggle,
                    onRefreshSongs = onRefreshSongs,
                    onSongClick = onSongClick,
                    onPlayPauseClick = onPlayPauseClick,
                    onPreviousClick = onPreviousClick,
                    onNextClick = onNextClick,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                CompactLibraryLayout(
                    uiState = uiState,
                    onPickSongsClick = onPickSongsClick,
                    onMixClick = onMixClick,
                    onAutoMixToggle = onAutoMixToggle,
                    onRefreshSongs = onRefreshSongs,
                    onSongClick = onSongClick,
                    onPlayPauseClick = onPlayPauseClick,
                    onPreviousClick = onPreviousClick,
                    onNextClick = onNextClick,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun CompactLibraryLayout(
    uiState: MusicUiState,
    onPickSongsClick: () -> Unit,
    onMixClick: () -> Unit,
    onAutoMixToggle: (Boolean) -> Unit,
    onRefreshSongs: () -> Unit,
    onSongClick: (Song) -> Unit,
    onPlayPauseClick: () -> Unit,
    onPreviousClick: () -> Unit,
    onNextClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize()) {
            LibraryTopBar(
                songCount = uiState.songs.size,
                hasDemoSongs = uiState.hasDemoSongs,
                showRefresh = uiState.hasPermission,
                isRefreshing = uiState.isLoading,
                onRefreshClick = onRefreshSongs,
            )

            PickSongsActionRow(
                onPickSongsClick = onPickSongsClick,
                onMixClick = onMixClick,
                mixEnabled = uiState.songs.size >= 2,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )

            AutoMixSwitchRow(
                uiState = uiState,
                onToggle = onAutoMixToggle,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )

            Spacer(modifier = Modifier.height(6.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("songs_list"),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 4.dp,
                    bottom = 180.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(
                    items = uiState.songs,
                    key = { _, song -> song.id },
                ) { index, song ->
                    val isSelected = index == uiState.currentSongIndex
                    SongListItem(
                        song = song,
                        isSelected = isSelected,
                        isPlaying = isSelected && uiState.isPlaying,
                        onClick = { onSongClick(song) },
                    )
                }
            }
        }

        // Docked modern playback controls deck
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            NowPlayingDeck(
                song = uiState.currentSong,
                isPlaying = uiState.isPlaying,
                isPreparing = uiState.isPreparing,
                positionMs = uiState.positionMs,
                durationMs = uiState.durationMs,
                hasSongs = uiState.songs.isNotEmpty(),
                onPreviousClick = onPreviousClick,
                onPlayPauseClick = onPlayPauseClick,
                onNextClick = onNextClick,
            )
        }
    }
}

@Composable
private fun ExpandedLibraryLayout(
    uiState: MusicUiState,
    onPickSongsClick: () -> Unit,
    onMixClick: () -> Unit,
    onAutoMixToggle: (Boolean) -> Unit,
    onRefreshSongs: () -> Unit,
    onSongClick: (Song) -> Unit,
    onPlayPauseClick: () -> Unit,
    onPreviousClick: () -> Unit,
    onNextClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Column(
            modifier = Modifier
                .weight(1.1f)
                .fillMaxHeight(),
        ) {
            LibraryTopBar(
                songCount = uiState.songs.size,
                hasDemoSongs = uiState.hasDemoSongs,
                showRefresh = uiState.hasPermission,
                isRefreshing = uiState.isLoading,
                onRefreshClick = onRefreshSongs,
                horizontalPadding = 0.dp,
            )
            PickSongsActionRow(
                onPickSongsClick = onPickSongsClick,
                onMixClick = onMixClick,
                mixEnabled = uiState.songs.size >= 2,
                modifier = Modifier.padding(vertical = 4.dp),
            )
            AutoMixSwitchRow(
                uiState = uiState,
                onToggle = onAutoMixToggle,
                modifier = Modifier.padding(vertical = 4.dp),
            )
            Spacer(modifier = Modifier.height(6.dp))
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("songs_list"),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(
                    items = uiState.songs,
                    key = { _, song -> song.id },
                ) { index, song ->
                    val isSelected = index == uiState.currentSongIndex
                    SongListItem(
                        song = song,
                        isSelected = isSelected,
                        isPlaying = isSelected && uiState.isPlaying,
                        onClick = { onSongClick(song) },
                    )
                }
            }
        }

        ExpandedNowPlayingPane(
            song = uiState.currentSong,
            isPlaying = uiState.isPlaying,
            isPreparing = uiState.isPreparing,
            positionMs = uiState.positionMs,
            durationMs = uiState.durationMs,
            hasSongs = uiState.songs.isNotEmpty(),
            onPreviousClick = onPreviousClick,
            onPlayPauseClick = onPlayPauseClick,
            onNextClick = onNextClick,
            modifier = Modifier
                .weight(0.9f)
                .fillMaxHeight(),
        )
    }
}

@Composable
private fun LibraryTopBar(
    songCount: Int,
    hasDemoSongs: Boolean,
    showRefresh: Boolean,
    isRefreshing: Boolean,
    onRefreshClick: () -> Unit,
    horizontalPadding: Dp = 16.dp,
) {
    val subtitleText = when {
        songCount == 0 -> stringResource(R.string.header_subtitle_empty)
        hasDemoSongs -> stringResource(R.string.header_subtitle_with_demo, songCount)
        songCount == 1 -> stringResource(R.string.header_subtitle_one_song)
        else -> stringResource(R.string.header_subtitle_songs_count, songCount)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = horizontalPadding,
                end = horizontalPadding,
                top = 14.dp,
                bottom = 8.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    Brush.linearGradient(
                        listOf(
                            MaterialTheme.colorScheme.primary,
                            MaterialTheme.colorScheme.secondary,
                        ),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.GraphicEq,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(24.dp),
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
            )
            Text(
                text = subtitleText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }

        if (showRefresh || isRefreshing) {
            IconButton(
                onClick = onRefreshClick,
                enabled = showRefresh && !isRefreshing,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("refresh_songs_button"),
            ) {
                if (isRefreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.action_refresh),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun PickSongsActionRow(
    onPickSongsClick: () -> Unit,
    onMixClick: () -> Unit,
    mixEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledTonalButton(
            onClick = onPickSongsClick,
            shape = RoundedCornerShape(16.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
            modifier = Modifier
                .weight(1f)
                .height(50.dp)
                .testTag("pick_songs_button"),
        ) {
            Icon(
                imageVector = Icons.Rounded.LibraryAdd,
                contentDescription = null,
                modifier = Modifier.size(19.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.action_pick_songs),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
            )
        }

        Button(
            onClick = onMixClick,
            enabled = mixEnabled,
            shape = RoundedCornerShape(16.dp),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
            modifier = Modifier
                .height(50.dp)
                .testTag("mix_button"),
        ) {
            Icon(
                imageVector = Icons.Rounded.Tune,
                contentDescription = null,
                modifier = Modifier.size(19.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.action_mix),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun AutoMixSwitchRow(
    uiState: MusicUiState,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val canMix = uiState.songs.size >= 2
    val styleLabel = if (uiState.mixTransitionStyle == MixTransitionStyle.RHYTHMIC_CUT) {
        stringResource(R.string.mix_style_cut)
    } else {
        stringResource(R.string.mix_style_fade)
    }
    val nextSongTitle = if (uiState.isAutoMixingNow && uiState.songs.size >= 2 && uiState.currentSongIndex >= 0) {
        uiState.songs[(uiState.currentSongIndex + 1) % uiState.songs.size].title
    } else {
        null
    }
    val subtitle = when {
        nextSongTitle != null -> stringResource(R.string.auto_mix_mixing_into, nextSongTitle)
        uiState.autoMixEnabled -> stringResource(R.string.auto_mix_switch_on, styleLabel, uiState.mixBars.count)
        else -> stringResource(R.string.auto_mix_switch_off)
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (uiState.autoMixEnabled) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f)
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (uiState.autoMixEnabled) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            },
        ),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.auto_mix_switch_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = if (uiState.autoMixEnabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }

            Switch(
                checked = uiState.autoMixEnabled,
                onCheckedChange = onToggle,
                enabled = canMix,
                colors = SwitchDefaults.colors(
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier.testTag("auto_mix_switch"),
            )
        }
    }
}

@Preview(showBackground = true, name = "Lista con demos (Oscuro)")
@Composable
private fun MusicPlayerScreenDarkPreview() {
    val sampleSongs = listOf(
        Song(
            id = -101L,
            title = "Noche de Neón",
            artist = "Ritmo electrónico • Demo",
            album = "Pistas de prueba",
            durationMs = 40_000L,
            contentUri = Uri.EMPTY,
            albumArtUri = null,
            isDemo = true,
        ),
        Song(
            id = -102L,
            title = "Atardecer Lo-Fi",
            artist = "Ritmo chill • Demo",
            album = "Pistas de prueba",
            durationMs = 40_000L,
            contentUri = Uri.EMPTY,
            albumArtUri = null,
            isDemo = true,
        ),
    )
    ReproductorMixTheme(darkTheme = true) {
        MusicPlayerScreen(
            uiState = MusicUiState(
                hasPermission = false,
                songs = sampleSongs,
                currentSongIndex = 0,
                isPlaying = true,
                autoMixEnabled = true,
                positionMs = 4_000L,
                durationMs = 40_000L,
            ),
            onPickSongsClick = {},
            onMixClick = {},
            onAutoMixToggle = {},
            onRefreshSongs = {},
            onSongClick = {},
            onPlayPauseClick = {},
            onPreviousClick = {},
            onNextClick = {},
            onDismissFeedback = {},
        )
    }
}

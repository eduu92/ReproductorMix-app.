package com.example.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Swipe
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.Song
import com.example.data.formatDuration
import com.example.player.MixBars
import com.example.player.MixPhase
import com.example.player.MixPlaybackSnapshot
import com.example.player.MixTransitionStyle
import com.example.player.MixVolumeCurve
import com.example.ui.components.PlayPauseGradientButton
import com.example.ui.theme.ReproductorMixTheme
import kotlin.math.roundToInt

private val PlayheadGreenDark = Color(0xFF22E58B)
private val PlayheadGreenLight = Color(0xFF16A34A)
private val VolumeCyanDark = Color(0xFF38BDF8)
private val VolumeCyanLight = Color(0xFF0284C7)

@Composable
fun MixScreen(
    mixState: MixUiState,
    availableSongs: List<Song>,
    onBack: () -> Unit,
    onSelectDeckA: (Song) -> Unit,
    onSelectDeckB: (Song) -> Unit,
    onSelectTransitionStyle: (MixTransitionStyle) -> Unit,
    onSelectMixBars: (MixBars) -> Unit,
    onDeckACueChanged: (Float) -> Unit,
    onDeckBCueChanged: (Float) -> Unit,
    onPlayPauseClick: () -> Unit,
    onTestMixClick: () -> Unit,
    onRestartClick: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(mixState.errorMessage) {
        val msg = mixState.errorMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        onDismissError()
    }

    val isDark = isSystemInDarkTheme()
    val playheadGreen = if (isDark) PlayheadGreenDark else PlayheadGreenLight
    val volumeCyan = if (isDark) VolumeCyanDark else VolumeCyanLight

    val primaryGlow = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
    val secondaryGlow = MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f)
    val cyanGlow = volumeCyan.copy(alpha = 0.08f)

    val playback = mixState.playback
    val durA = playback.durationAMs.takeIf { it > 0L } ?: mixState.deckASong?.durationMs ?: 0L
    val durB = playback.durationBMs.takeIf { it > 0L } ?: mixState.deckBSong?.durationMs ?: 0L
    val progressA = if (durA > 0L) (playback.positionAMs.toFloat() / durA.toFloat()).coerceIn(0f, 1f) else 0f
    val progressB = if (durB > 0L) (playback.positionBMs.toFloat() / durB.toFloat()).coerceIn(0f, 1f) else 0f

    val fadeStartFracA = if (durA > 0L) (playback.fadeStartMs.toFloat() / durA.toFloat()).coerceIn(0f, 1f) else 0.15f
    val fadeEndFracA = if (durA > 0L) {
        ((playback.fadeStartMs + playback.fadeDurationMs).toFloat() / durA.toFloat()).coerceIn(fadeStartFracA, 1f)
    } else {
        0.35f
    }

    val fadeStartFracB = if (durB > 0L) (playback.mixInStartBMs.toFloat() / durB.toFloat()).coerceIn(0f, 1f) else 0f
    val fadeEndFracB = if (durB > 0L) {
        ((playback.mixInStartBMs + playback.fadeDurationMs).toFloat() / durB.toFloat()).coerceIn(fadeStartFracB, 1f)
    } else {
        0.2f
    }

    val statusText = when (playback.phase) {
        MixPhase.IDLE -> stringResource(R.string.mix_status_ready)
        MixPhase.PREPARING -> stringResource(R.string.mix_status_preparing)
        MixPhase.PLAYING_A -> stringResource(R.string.mix_status_playing_a)
        MixPhase.CROSSFADING -> {
            val pct = (playback.crossfadeProgress * 100f).roundToInt().coerceIn(0, 100)
            if (playback.transitionStyle == MixTransitionStyle.RHYTHMIC_CUT) {
                stringResource(R.string.mix_status_cutting, pct)
            } else {
                stringResource(R.string.mix_status_crossfading, pct)
            }
        }

        MixPhase.PLAYING_B -> stringResource(R.string.mix_status_playing_b)
        MixPhase.PAUSED -> stringResource(R.string.mix_status_paused)
        MixPhase.COMPLETED -> stringResource(R.string.mix_status_completed)
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(primaryGlow, Color.Transparent),
                        center = Offset(x = size.width * 0.15f, y = size.height * 0.15f),
                        radius = size.maxDimension * 0.5f,
                    ),
                    center = Offset(x = size.width * 0.15f, y = size.height * 0.15f),
                    radius = size.maxDimension * 0.5f,
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(cyanGlow, Color.Transparent),
                        center = Offset(x = size.width * 0.5f, y = size.height * 0.48f),
                        radius = size.maxDimension * 0.42f,
                    ),
                    center = Offset(x = size.width * 0.5f, y = size.height * 0.48f),
                    radius = size.maxDimension * 0.42f,
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(secondaryGlow, Color.Transparent),
                        center = Offset(x = size.width * 0.85f, y = size.height * 0.82f),
                        radius = size.maxDimension * 0.5f,
                    ),
                    center = Offset(x = size.width * 0.85f, y = size.height * 0.82f),
                    radius = size.maxDimension * 0.5f,
                )
            },
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("mix_back_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.action_back),
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                }

                Spacer(modifier = Modifier.width(6.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.mix_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = stringResource(R.string.mix_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
                    modifier = Modifier.padding(end = 8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.mix_bpm_label, playback.bpmA.roundToInt()),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = volumeCyan,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }

            // Dual Waveform Decks + Mix Style & Bars controls
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .widthIn(max = 760.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MixModeControlsRow(
                    selectedStyle = playback.transitionStyle,
                    selectedBars = playback.mixBars,
                    volumeCyan = volumeCyan,
                    onSelectStyle = onSelectTransitionStyle,
                    onSelectBars = onSelectMixBars,
                )

                MixDeckCard(
                    deckLabel = stringResource(R.string.mix_deck_a_label),
                    isDeckA = true,
                    pickerTitle = stringResource(R.string.mix_pick_deck_a),
                    waveformDescription = stringResource(R.string.mix_cd_waveform_a),
                    cueText = stringResource(R.string.mix_cue_out_a, formatDuration(playback.fadeStartMs)),
                    song = mixState.deckASong,
                    availableSongs = availableSongs,
                    waveformBars = mixState.waveformA,
                    isLoadingWaveform = mixState.isLoadingWaveformA,
                    progress = progressA,
                    positionMs = playback.positionAMs,
                    durationMs = durA,
                    volume = playback.volumeA,
                    accentColor = MaterialTheme.colorScheme.primary,
                    playheadColor = playheadGreen,
                    volumeLineColor = volumeCyan,
                    fadeZoneStart = fadeStartFracA,
                    fadeZoneEnd = fadeEndFracA,
                    cueFraction = fadeStartFracA,
                    transitionStyle = playback.transitionStyle,
                    totalBeats = playback.totalBeats,
                    isDeckActive = playback.phase == MixPhase.PLAYING_A || playback.phase == MixPhase.CROSSFADING,
                    onSelectSong = onSelectDeckA,
                    onCueFractionChanged = onDeckACueChanged,
                    testTag = "mix_deck_a_card",
                )

                CrossfadeBridgeIndicator(
                    statusText = statusText,
                    phase = playback.phase,
                    crossfadeProgress = playback.crossfadeProgress,
                    playheadColor = playheadGreen,
                    volumeCyan = volumeCyan,
                )

                MixDeckCard(
                    deckLabel = stringResource(R.string.mix_deck_b_label),
                    isDeckA = false,
                    pickerTitle = stringResource(R.string.mix_pick_deck_b),
                    waveformDescription = stringResource(R.string.mix_cd_waveform_b),
                    cueText = stringResource(R.string.mix_cue_in_b, formatDuration(playback.mixInStartBMs)),
                    song = mixState.deckBSong,
                    availableSongs = availableSongs,
                    waveformBars = mixState.waveformB,
                    isLoadingWaveform = mixState.isLoadingWaveformB,
                    progress = progressB,
                    positionMs = playback.positionBMs,
                    durationMs = durB,
                    volume = playback.volumeB,
                    accentColor = MaterialTheme.colorScheme.secondary,
                    playheadColor = playheadGreen,
                    volumeLineColor = volumeCyan,
                    fadeZoneStart = fadeStartFracB,
                    fadeZoneEnd = fadeEndFracB,
                    cueFraction = fadeStartFracB,
                    transitionStyle = playback.transitionStyle,
                    totalBeats = playback.totalBeats,
                    isDeckActive = playback.phase == MixPhase.CROSSFADING || playback.phase == MixPhase.PLAYING_B,
                    onSelectSong = onSelectDeckB,
                    onCueFractionChanged = onDeckBCueChanged,
                    testTag = "mix_deck_b_card",
                )

                // Subtle hint for dragging waveforms
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Swipe,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.mix_drag_hint),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    )
                }
            }

            // Bottom Mix Transport Bar
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.95f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                tonalElevation = 8.dp,
                shadowElevation = 14.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onRestartClick,
                        modifier = Modifier
                            .size(52.dp)
                            .testTag("mix_restart_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Replay,
                            contentDescription = stringResource(R.string.action_restart_mix),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(28.dp),
                        )
                    }

                    PlayPauseGradientButton(
                        isPlaying = playback.isPlaying,
                        isPreparing = playback.phase == MixPhase.PREPARING,
                        enabled = mixState.deckASong != null && mixState.deckBSong != null,
                        size = 62.dp,
                        iconSize = 34.dp,
                        onClick = onPlayPauseClick,
                        modifier = Modifier.testTag("mix_play_pause_button"),
                    )

                    FilledTonalButton(
                        onClick = onTestMixClick,
                        enabled = mixState.deckASong != null && mixState.deckBSong != null,
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = volumeCyan.copy(alpha = 0.2f),
                            contentColor = volumeCyan,
                        ),
                        border = BorderStroke(1.dp, volumeCyan.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .height(50.dp)
                            .testTag("mix_test_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayCircle,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.action_test_mix),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MixModeControlsRow(
    selectedStyle: MixTransitionStyle,
    selectedBars: MixBars,
    volumeCyan: Color,
    onSelectStyle: (MixTransitionStyle) -> Unit,
    onSelectBars: (MixBars) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Segmented selector: Fundido / Corte rítmico
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SegmentedChipOption(
                    label = stringResource(R.string.mix_style_fade),
                    selected = selectedStyle == MixTransitionStyle.FADE,
                    activeColor = volumeCyan,
                    onClick = { onSelectStyle(MixTransitionStyle.FADE) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mix_style_fade"),
                )
                SegmentedChipOption(
                    label = stringResource(R.string.mix_style_cut),
                    selected = selectedStyle == MixTransitionStyle.RHYTHMIC_CUT,
                    activeColor = volumeCyan,
                    onClick = { onSelectStyle(MixTransitionStyle.RHYTHMIC_CUT) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mix_style_cut"),
                )
            }
        }

        // Segmented selector: 4 / 8 / 16 compases
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                MixBars.entries.forEach { barOption ->
                    SegmentedChipOption(
                        label = stringResource(R.string.mix_bars_summary, barOption.count),
                        selected = selectedBars == barOption,
                        activeColor = MaterialTheme.colorScheme.primary,
                        onClick = { onSelectBars(barOption) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mix_bars_${barOption.count}"),
                    )
                }
            }
        }
    }
}

@Composable
private fun SegmentedChipOption(
    label: String,
    selected: Boolean,
    activeColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bgColor by animateColorAsState(
        targetValue = if (selected) activeColor.copy(alpha = 0.22f) else Color.Transparent,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "seg_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) activeColor.copy(alpha = 0.65f) else Color.Transparent,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "seg_border",
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) activeColor else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "seg_text",
    )

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = bgColor,
        border = if (selected) BorderStroke(1.dp, borderColor) else null,
        modifier = modifier.height(48.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 8.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                ),
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MixDeckCard(
    deckLabel: String,
    isDeckA: Boolean,
    pickerTitle: String,
    waveformDescription: String,
    cueText: String,
    song: Song?,
    availableSongs: List<Song>,
    waveformBars: List<Float>,
    isLoadingWaveform: Boolean,
    progress: Float,
    positionMs: Long,
    durationMs: Long,
    volume: Float,
    accentColor: Color,
    playheadColor: Color,
    volumeLineColor: Color,
    fadeZoneStart: Float,
    fadeZoneEnd: Float,
    cueFraction: Float,
    transitionStyle: MixTransitionStyle,
    totalBeats: Int,
    isDeckActive: Boolean,
    onSelectSong: (Song) -> Unit,
    onCueFractionChanged: (Float) -> Unit,
    testTag: String,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    val borderColor by animateColorAsState(
        targetValue = if (isDeckActive) {
            accentColor.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.outline.copy(alpha = 0.42f)
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "deck_border_$deckLabel",
    )

    val volPercent = (volume * 100f).roundToInt().coerceIn(0, 100)

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.88f),
        border = BorderStroke(if (isDeckActive) 1.5.dp else 1.dp, borderColor),
        tonalElevation = 4.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = deckLabel,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = accentColor,
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = song?.title ?: pickerTitle,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = song?.artist.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Box {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable { menuExpanded = true }
                            .testTag("mix_change_song_$deckLabel"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.action_change_song),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Icon(
                                imageVector = Icons.Rounded.ExpandMore,
                                contentDescription = pickerTitle,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        availableSongs.forEach { candidate ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = candidate.title,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onSelectSong(candidate)
                                },
                            )
                        }
                    }
                }
            }

            // Draggable Real Waveform Box with cyan volume envelope & emerald-green advancing playhead
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.background.copy(alpha = 0.78f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp)
                    .testTag("mix_waveform_$deckLabel"),
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isLoadingWaveform && waveformBars.isEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = accentColor,
                            )
                            Text(
                                text = stringResource(R.string.mix_loading_waveform),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        WaveformTrackView(
                            bars = waveformBars,
                            progress = progress,
                            isDeckA = isDeckA,
                            accentColor = accentColor,
                            unplayedColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                            playheadColor = playheadColor,
                            volumeLineColor = volumeLineColor,
                            fadeZoneStart = fadeZoneStart,
                            fadeZoneEnd = fadeZoneEnd,
                            cueFraction = cueFraction,
                            transitionStyle = transitionStyle,
                            totalBeats = totalBeats,
                            description = waveformDescription,
                            onCueDragged = onCueFractionChanged,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                        )
                    }
                }
            }

            // Bottom telemetry row: cue label, time, and live volume %
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "${formatDuration(positionMs)} / ${formatDuration(durationMs)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isDeckActive) playheadColor else MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Text(
                    text = cueText,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = volumeLineColor,
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VolumeUp,
                        contentDescription = null,
                        tint = if (volPercent > 0) accentColor else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.mix_volume_percent, volPercent),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (volPercent > 0) accentColor else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    )
                }
            }
        }
    }
}

@Composable
private fun WaveformTrackView(
    bars: List<Float>,
    progress: Float,
    isDeckA: Boolean,
    accentColor: Color,
    unplayedColor: Color,
    playheadColor: Color,
    volumeLineColor: Color,
    fadeZoneStart: Float,
    fadeZoneEnd: Float,
    cueFraction: Float,
    transitionStyle: MixTransitionStyle,
    totalBeats: Int,
    description: String,
    onCueDragged: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .semantics {
                contentDescription = description
            }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (size.width > 0) {
                        onCueDragged((offset.x / size.width.toFloat()).coerceIn(0f, 1f))
                    }
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    if (size.width > 0) {
                        onCueDragged((change.position.x / size.width.toFloat()).coerceIn(0f, 1f))
                    }
                }
            },
    ) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas

        // Highlighted crossfade / rhythmic-cut zone mapped directly to real audio timing
        val fadeLeft = (size.width * fadeZoneStart).coerceIn(0f, size.width)
        val fadeRight = (size.width * fadeZoneEnd).coerceIn(fadeLeft, size.width)
        if (fadeRight > fadeLeft) {
            drawRoundRect(
                color = volumeLineColor.copy(alpha = 0.1f),
                topLeft = Offset(fadeLeft, 0f),
                size = Size(fadeRight - fadeLeft, size.height),
                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
            )
        }

        // Subtle center baseline
        val centerY = size.height / 2f
        drawLine(
            color = unplayedColor.copy(alpha = 0.35f),
            start = Offset(0f, centerY),
            end = Offset(size.width, centerY),
            strokeWidth = 1.dp.toPx(),
        )

        // Draw real waveform amplitude bars mirrored around center
        if (bars.isNotEmpty()) {
            val count = bars.size
            val slotWidth = size.width / count
            val barWidth = (slotWidth * 0.64f).coerceAtLeast(1.8f)
            val corner = CornerRadius(barWidth / 2f, barWidth / 2f)
            val playheadX = (size.width * progress).coerceIn(0f, size.width)

            for (i in 0 until count) {
                val amp = bars[i].coerceIn(0.06f, 1f)
                val barHeight = (size.height * 0.86f * amp).coerceAtLeast(4f)
                val x = i * slotWidth + (slotWidth - barWidth) / 2f
                val top = centerY - barHeight / 2f
                val isPlayed = (x + barWidth / 2f) <= playheadX

                drawRoundRect(
                    color = if (isPlayed) accentColor else unplayedColor,
                    topLeft = Offset(x, top),
                    size = Size(barWidth, barHeight),
                    cornerRadius = corner,
                )
            }
        }

        // Cyan volume envelope line over the waveform (smooth curve for Fundido, exact stepped blocks for Corte rítmico)
        val envTopY = 5.dp.toPx()
        val envBottomY = size.height - 5.dp.toPx()
        val envSpanY = (envBottomY - envTopY).coerceAtLeast(1f)
        fun volToY(vol: Float): Float = envBottomY - vol.coerceIn(0f, 1f) * envSpanY

        val volumePath = Path()
        val startVol = if (isDeckA) 1f else 0f
        val endVol = if (isDeckA) 0f else 1f
        volumePath.moveTo(0f, volToY(startVol))
        volumePath.lineTo(fadeLeft, volToY(startVol))

        if (fadeRight > fadeLeft) {
            val fadeWidth = fadeRight - fadeLeft
            when (transitionStyle) {
                MixTransitionStyle.FADE -> {
                    val curveSteps = 96
                    for (step in 1..curveSteps) {
                        val p = step.toFloat() / curveSteps.toFloat()
                        val pair = MixVolumeCurve.compute(
                            style = MixTransitionStyle.FADE,
                            progress = p,
                            totalBeats = totalBeats,
                            forAudioSmoothness = false,
                        )
                        val vol = if (isDeckA) pair.volumeA else pair.volumeB
                        volumePath.lineTo(fadeLeft + p * fadeWidth, volToY(vol))
                    }
                }

                MixTransitionStyle.RHYTHMIC_CUT -> {
                    val safeBeats = totalBeats.coerceAtLeast(4)
                    val beatWidth = fadeWidth / safeBeats
                    for (b in 0 until safeBeats) {
                        val beatStartFrac = b.toFloat() / (safeBeats - 1).coerceAtLeast(1).toFloat()
                        val dutyOn = (0.72f - beatStartFrac * 0.44f).coerceIn(0.24f, 0.75f)
                        val aLevel = (1f - beatStartFrac * 0.65f).coerceIn(0.3f, 1f)
                        val bLevel = ((b + 1).toFloat() / safeBeats.toFloat()).coerceIn(0.1f, 1f)

                        val onVol = if (isDeckA) aLevel else (bLevel * 0.72f).coerceIn(0.08f, 1f)
                        val offVol = if (isDeckA) 0f else bLevel.coerceIn(0.12f, 1f)

                        val bx0 = fadeLeft + b * beatWidth
                        val bxCut = bx0 + beatWidth * dutyOn
                        val bx1 = bx0 + beatWidth

                        volumePath.lineTo(bx0, volToY(onVol))
                        volumePath.lineTo(bxCut, volToY(onVol))
                        volumePath.lineTo(bxCut, volToY(offVol))
                        volumePath.lineTo(bx1, volToY(offVol))
                    }
                }
            }
        }

        volumePath.lineTo(fadeRight, volToY(endVol))
        volumePath.lineTo(size.width, volToY(endVol))

        // Soft outer cyan glow for readability over loud waveform bars
        drawPath(
            path = volumePath,
            color = volumeLineColor.copy(alpha = 0.28f),
            style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(
            path = volumePath,
            color = volumeLineColor,
            style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Miter),
        )

        // Draggable cue marker diamond/pin showing where mix starts
        val cueX = (size.width * cueFraction).coerceIn(3.dp.toPx(), size.width - 3.dp.toPx())
        drawLine(
            color = volumeLineColor.copy(alpha = 0.8f),
            start = Offset(cueX, 0f),
            end = Offset(cueX, size.height),
            strokeWidth = 1.6.dp.toPx(),
        )
        drawCircle(
            color = volumeLineColor,
            radius = 5.dp.toPx(),
            center = Offset(cueX, 5.dp.toPx()),
        )

        // Crisp emerald-green advancing vertical playhead line with soft glow & caps
        val playX = (size.width * progress).coerceIn(2f, size.width - 2f)
        drawLine(
            color = playheadColor.copy(alpha = 0.3f),
            start = Offset(playX, -2.dp.toPx()),
            end = Offset(playX, size.height + 2.dp.toPx()),
            strokeWidth = 8.dp.toPx(),
            cap = StrokeCap.Round,
        )
        drawLine(
            color = playheadColor,
            start = Offset(playX, -2.dp.toPx()),
            end = Offset(playX, size.height + 2.dp.toPx()),
            strokeWidth = 2.6.dp.toPx(),
            cap = StrokeCap.Round,
        )
        drawCircle(
            color = playheadColor,
            radius = 4.dp.toPx(),
            center = Offset(playX, 0f),
        )
        drawCircle(
            color = playheadColor,
            radius = 4.dp.toPx(),
            center = Offset(playX, size.height),
        )
    }
}

@Composable
private fun CrossfadeBridgeIndicator(
    statusText: String,
    phase: MixPhase,
    crossfadeProgress: Float,
    playheadColor: Color,
    volumeCyan: Color,
) {
    val isCrossfading = phase == MixPhase.CROSSFADING
    val pillColor by animateColorAsState(
        targetValue = if (isCrossfading) {
            playheadColor.copy(alpha = 0.16f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.75f)
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "crossfade_pill_color",
    )
    val borderColor = if (isCrossfading) {
        playheadColor.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = pillColor,
            border = BorderStroke(1.dp, borderColor),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ArrowDownward,
                    contentDescription = null,
                    tint = if (isCrossfading) playheadColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isCrossfading) playheadColor else MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        val primaryColor = MaterialTheme.colorScheme.primary
        val secondaryColor = MaterialTheme.colorScheme.secondary
        val trackBg = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        Canvas(
            modifier = Modifier
                .fillMaxWidth(0.68f)
                .height(4.dp)
                .clip(CircleShape),
        ) {
            drawRect(color = trackBg)
            val fill = crossfadeProgress.coerceIn(0f, 1f)
            if (fill > 0f) {
                drawRect(
                    brush = Brush.horizontalGradient(listOf(primaryColor, volumeCyan, secondaryColor)),
                    size = Size(width = size.width * fill, height = size.height),
                )
            }
        }
    }
}

@Preview(showBackground = true, name = "Mix Corte rítmico (Oscuro)")
@Composable
private fun MixScreenRhythmicPreview() {
    val songA = Song(-101L, "Noche de Neón", "Ritmo electrónico • Demo", "Pistas de prueba", 40_000L, Uri.EMPTY, null, true)
    val songB = Song(-102L, "Atardecer Lo-Fi", "Ritmo chill • Demo", "Pistas de prueba", 40_000L, Uri.EMPTY, null, true)
    val barsA = List(80) { i -> 0.25f + ((i * 17) % 10) / 14f }
    val barsB = List(80) { i -> 0.2f + ((i * 13) % 8) / 12f }
    ReproductorMixTheme(darkTheme = true) {
        MixScreen(
            mixState = MixUiState(
                isOpen = true,
                deckASong = songA,
                deckBSong = songB,
                waveformA = barsA,
                waveformB = barsB,
                playback = MixPlaybackSnapshot(
                    phase = MixPhase.CROSSFADING,
                    isPlaying = true,
                    positionAMs = 10_000L,
                    durationAMs = 40_000L,
                    positionBMs = 4_000L,
                    durationBMs = 40_000L,
                    volumeA = 0.6f,
                    volumeB = 0.55f,
                    crossfadeProgress = 0.5f,
                    fadeStartMs = 32_258L,
                    mixInStartBMs = 0L,
                    fadeDurationMs = 7_742L,
                    totalBeats = 16,
                    transitionStyle = MixTransitionStyle.RHYTHMIC_CUT,
                    mixBars = MixBars.FOUR,
                    bpmA = 124f,
                ),
            ),
            availableSongs = listOf(songA, songB),
            onBack = {},
            onSelectDeckA = {},
            onSelectDeckB = {},
            onSelectTransitionStyle = {},
            onSelectMixBars = {},
            onDeckACueChanged = {},
            onDeckBCueChanged = {},
            onPlayPauseClick = {},
            onTestMixClick = {},
            onRestartClick = {},
            onDismissError = {},
        )
    }
}

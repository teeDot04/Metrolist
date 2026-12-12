package com.metrolist.shared.ui.screens

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal data class ArtistActionWidths(
    val subscribeWidth: Dp,
    val separation: Dp,
    val radioWidth: Dp,
    val shuffleWidth: Dp,
    val playWidth: Dp,
    val spacing: Dp,
    val labelRadio: Boolean,
)

internal fun Density.artistActionWidths(
    availableWidth: Int,
    subscribeLabelWidth: Int,
    radioLabelWidth: Int,
    showSubscribe: Boolean,
    showMix: Boolean = true,
): ArtistActionWidths {
    // Budget whole pixels so independently rounded widths cannot trigger ButtonGroup overflow.
    val playbackButtonCount = if (showMix) 3 else 2
    val gapCount = (if (showSubscribe) 2 else 0) + playbackButtonCount - 1
    val spacing = minOf(4.dp.roundToPx(), (availableWidth / gapCount).coerceAtLeast(0))
    val contentWidth = (availableWidth - spacing * gapCount).coerceAtLeast(0)
    val totalMainButtons = playbackButtonCount + if (showSubscribe) 1 else 0
    val iconWidth = minOf(48.dp.roundToPx(), contentWidth / totalMainButtons)
    val minimumPlayWidth = minOf(64.dp.roundToPx(), (contentWidth - iconWidth * (totalMainButtons - 1)).coerceAtLeast(0))
    val minimumPlaybackWidth = iconWidth * (playbackButtonCount - 1) + minimumPlayWidth
    val minimumSeparation = if (showSubscribe) 28.dp.roundToPx() else 0
    val subscribeWidth =
        if (showSubscribe) {
            minOf(
                subscribeLabelWidth + 24.dp.roundToPx(),
                (contentWidth - minimumPlaybackWidth - minimumSeparation).coerceAtLeast(iconWidth),
            )
        } else {
            0
        }
    val playbackWidth =
        contentWidth - subscribeWidth - minOf(minimumSeparation, (contentWidth - subscribeWidth - minimumPlaybackWidth).coerceAtLeast(0))
    val labeledRadioWidth = radioLabelWidth + 56.dp.roundToPx()
    val labelRadio = showMix && playbackWidth >= labeledRadioWidth * 2 + 16.dp.roundToPx() + iconWidth
    val radioWidth =
        when {
            !showMix -> 0
            labelRadio -> labeledRadioWidth
            else -> iconWidth
        }
    val playWidth =
        if (showMix) {
            minOf(playbackWidth - radioWidth - iconWidth, maxOf(160.dp.roundToPx(), radioWidth + 16.dp.roundToPx()))
        } else {
            minOf((playbackWidth - iconWidth).coerceAtLeast(0), 160.dp.roundToPx())
        }
    val separation = if (showSubscribe) (contentWidth - subscribeWidth - radioWidth - iconWidth - playWidth).coerceAtLeast(0) else 0
    return ArtistActionWidths(
        subscribeWidth = subscribeWidth.toDp(),
        separation = separation.toDp(),
        radioWidth = radioWidth.toDp(),
        shuffleWidth = iconWidth.toDp(),
        playWidth = playWidth.toDp(),
        spacing = spacing.toDp(),
        labelRadio = labelRadio,
    )
}

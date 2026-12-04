package com.lastwave.app.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lastwave.app.lyrics.kinetic.KineticLyricsStage
import com.lastwave.app.playback.MusicPlayer

/**
 * Keeps kinetic rendering scoped to the artwork/video pane. Only this child
 * observes the high-frequency playback progress flow; the player screen itself
 * does not recompose for every playhead tick.
 */
@Composable
internal fun KineticLyricsPlayerOverlay(
    player: MusicPlayer,
    lrc: String,
    offsetMs: Long,
    seed: Int,
    onShuffle: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val progress by player.progressState.collectAsStateWithLifecycle()
    Box(modifier = modifier) {
        KineticLyricsStage(
            lrc = lrc,
            positionMs = (progress.positionMs + offsetMs).coerceAtLeast(0L),
            seed = seed,
            modifier = Modifier.fillMaxSize(),
        )
        if (onShuffle != null) {
            Surface(
                onClick = onShuffle,
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.55f),
                border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.20f)),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Rounded.Shuffle,
                        contentDescription = "Shuffle kinetic lyric style",
                        tint = Color.White,
                    )
                }
            }
        }
    }
}

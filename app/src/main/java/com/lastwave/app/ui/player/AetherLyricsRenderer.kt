package com.lastwave.app.ui.player

import android.graphics.Typeface
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.res.ResourcesCompat
import com.lastwave.app.R

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lastwave.app.data.lyrics.LyricLine
import com.lastwave.app.data.lyrics.LyricSyllable
import com.lastwave.app.playback.PlaybackProgressState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import com.lastwave.app.ui.player.aether.AetherConstellations
import com.lastwave.app.ui.player.aether.ConstellationCameraState
import com.lastwave.app.ui.player.aether.LocalConstellationCameraState
import com.lastwave.app.ui.player.aetherline.ContinuousLine
import com.lastwave.app.ui.player.aetherline.LineScript

/**
 * LastWave entry point for the AETHER renderers copied from the BitChord fork.
 * The frame clock consumes the same player progress stream as the stock lyrics
 * view; the AETHER renderers retain their own frame interpolation and path motion.
 */
@Composable
internal fun AetherLyricsRenderer(
    lines: List<LyricLine>,
    trackKey: String,
    progressFlow: StateFlow<PlaybackProgressState>,
    durationMs: Long,
    isPlaying: Boolean,
    lyricsStyle: LyricsStyle,
    lyricsOffsetMs: Long,
    lyricsFont: AetherLyricsFont = AetherLyricsFont.KALAM,
    lyricsCustomFontPath: String? = null,
    fontScale: Float = 1f,
    renderScale: Float = 1f,
    subLines: List<String?>?,
    displayMode: LyricsDisplayMode,
    subReveal: () -> Float,
    modifier: Modifier = Modifier,
    darkBackground: Boolean = false,
) {
    val sceneFontScale = (fontScale * renderScale).coerceIn(0.7f, 1.6f)
    val lyricsTypeface = rememberAetherLyricsTypeface(lyricsFont, lyricsCustomFontPath)
    val lyricsFontFamily = remember(lyricsTypeface) { FontFamily(lyricsTypeface) }
    val constellationCameraState = LocalConstellationCameraState.current
        ?: remember { ConstellationCameraState() }
    val position = remember { mutableLongStateOf(progressFlow.value.positionMs + lyricsOffsetMs) }
    LaunchedEffect(progressFlow, lyricsOffsetMs) {
        progressFlow.collect { progress ->
            position.longValue = progress.positionMs + lyricsOffsetMs
        }
    }
    val positionState: State<Long> = remember {
        derivedStateOf { position.longValue }
    }
    val displayLines = remember(lines) { lines.map(::includeBackingSyllables) }

    // Handwriting must write the selected lyric text itself. Do not keep the
    // source-script path and paint romanisation/translation as a second caption.
    // Constellation receives the original displayLines unchanged.
    val handwritingLines = remember(displayLines, displayMode, subLines) {
        if (displayMode == LyricsDisplayMode.Original) {
            displayLines
        } else {
            displayLines.mapIndexed { index, line ->
                val alternate = subLines?.getOrNull(index)
                    ?: if (displayMode == LyricsDisplayMode.Romanized) {
                        lines.getOrNull(index)?.transliteration
                    } else {
                        null
                    }
                if (alternate.isNullOrBlank()) line
                else line.copy(text = alternate.trim(), syllables = emptyList())
            }
        }
    }
    val script = remember(handwritingLines, durationMs) {
        LineScript.synced(handwritingLines, durationMs.takeIf { it > 0L })
    }

    Box(modifier.fillMaxSize()) {
        when (lyricsStyle) {
            LyricsStyle.CONSTELLATIONS -> AetherConstellations(
                lines = displayLines,
                sceneKey = trackKey,
                cameraState = constellationCameraState,
                position = positionState,
                playing = isPlaying,
                darkBackground = darkBackground,
                lyricsFontFamily = lyricsFontFamily,
                fontScale = sceneFontScale,
                displayMode = displayMode,
                subLines = subLines,
                modifier = Modifier.fillMaxSize(),
            )
            LyricsStyle.HANDWRITING -> ContinuousLine(
                positionNow = { position.longValue },
                script = script,
                trackKey = trackKey,
                advancing = isPlaying,
                description = "Lyrics written by hand",
                darkBackground = darkBackground,
                lyricsTypeface = lyricsTypeface,
                fontScale = sceneFontScale,
                modifier = Modifier.fillMaxSize(),
            )
            else -> Unit
        }

        if (lines.isNotEmpty()) {
            val activeIndex by remember(lines) {
                derivedStateOf {
                    lines.indexOfLast { it.timeMs <= position.longValue }.coerceAtLeast(0)
                }
            }
            val translated = when (displayMode) {
                LyricsDisplayMode.Original -> null
                LyricsDisplayMode.Both -> subLines?.getOrNull(activeIndex)
                LyricsDisplayMode.Translated -> subLines?.getOrNull(activeIndex)
                LyricsDisplayMode.Romanized -> subLines?.getOrNull(activeIndex)
                    ?: lines.getOrNull(activeIndex)?.transliteration
            }?.takeIf { it.isNotBlank() }
            // The handwriting renderer already writes the selected script into
            // its path. Only ordinary lyrics may show a supplemental sub-line.
            if (translated != null &&
                lyricsStyle != LyricsStyle.CONSTELLATIONS &&
                lyricsStyle != LyricsStyle.HANDWRITING
            ) {
                Text(
                    text = translated,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 26.dp, vertical = 28.dp)
                        .alpha(subReveal().coerceIn(0f, 1f)),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = lyricsFontFamily,
                        fontStyle = FontStyle.Italic,
                        fontSize = (MaterialTheme.typography.bodyMedium.fontSize.value * sceneFontScale).sp,
                        color = Color.White.copy(alpha = 0.78f),
                        textAlign = TextAlign.Center,
                    ),
                )
            }
        }
    }
}

/** Backing words remain visible in AETHER scenes instead of being discarded by the adapter. */
private fun includeBackingSyllables(line: LyricLine): LyricLine {
    val backing = line.syllables.filter { it.isBackground && it.text.isNotBlank() }
    if (backing.isEmpty()) return line

    val extra = buildString {
        backing.forEach { syllable ->
            val token = syllable.text.trim()
            if (token.isEmpty() || line.text.contains(token, ignoreCase = true) || contains(token, ignoreCase = true)) return@forEach
            if (isNotEmpty() && !syllable.appendToPrevious) append(' ')
            append(token)
        }
    }
    if (extra.isBlank()) return line
    val mergedSyllables: List<LyricSyllable> = line.syllables.map { it.copy(isBackground = false) }
    return line.copy(text = (line.text.trim() + " " + extra).trim(), syllables = mergedSyllables)
}


/** Bundled handwriting face for the AETHER scene renderers. */
internal enum class AetherLyricsFont { KALAM }

@Composable
internal fun rememberAetherLyricsTypeface(
    font: AetherLyricsFont,
    customFontPath: String? = null,
): Typeface {
    val context = LocalContext.current
    return remember(context, font, customFontPath) {
        customFontPath?.takeIf(String::isNotBlank)
            ?.let { path -> runCatching { Typeface.createFromFile(path) }.getOrNull() }
            ?: ResourcesCompat.getFont(context, R.font.kalam)
            ?: Typeface.DEFAULT
    }
}

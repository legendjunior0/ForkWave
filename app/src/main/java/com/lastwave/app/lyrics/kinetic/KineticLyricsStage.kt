package com.lastwave.app.lyrics.kinetic

import android.graphics.Typeface
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lastwave.app.data.lyrics.LyricLine
import kotlin.math.min
import kotlin.math.sin

/**
 * Kinetic typography configuration. These values are intentionally centralized:
 * visual tuning must not change the timing or playback integration.
 */
object KineticConfig {
    val Teal = Color(0xFF2FB5A8)
    val TealDeep = Color(0xFF1F9E92)
    val Mint = Color(0xFF9FE6DC)
    val Ink = Color(0xFF071414)
    val Bg = Color(0xFF030808)

    /** Chance that a longer single word becomes a full-screen word. */
    var hugeChance = 0.45f

    /** Keep very long gaps from stretching a single line across the screen. */
    var maxLineMs = 6_000L

    /** Duration used for the final line when no later timestamp exists. */
    var tailMs = 3_000L

    const val enterMs = 260L
    const val exitMs = 120L
    const val lettersTotalMs = 260
    const val washBase = 0.12f
    const val washHuge = 0.32f
    const val washInk = 0.72f
}

val CondensedHeavy: FontFamily by lazy(LazyThreadSafetyMode.NONE) {
    FontFamily(Typeface.create("sans-serif-condensed", Typeface.BOLD))
}
val CondensedLight: FontFamily by lazy(LazyThreadSafetyMode.NONE) {
    FontFamily(Typeface.create("sans-serif-condensed-light", Typeface.NORMAL))
}

data class LyricLineCue(val timeMs: Long, val text: String)
data class Cue(val text: String, val startMs: Long, val endMs: Long, val lineEnd: Boolean)

enum class Look { SMALL, HUGE, STACKED, BOLD_PHRASE }
enum class Motion { POP, SLIDE_UP, SLIDE_SIDE, ZOOM_OUT, BLUR_IN, SHAKE, LETTERS }

data class CueStyle(
    val look: Look,
    val motion: Motion,
    val offX: Float,
    val offY: Float,
    val tilt: Float,
    val ink: Boolean,
    val smallSp: Float,
    val dir: Int,
)

/** Converts already-synchronized app lyrics to the LRC input expected by this renderer. */
fun buildKineticLrc(lines: List<LyricLine>): String =
    lines.asSequence()
        .filter { it.timeMs >= 0L && it.text.isNotBlank() }
        .sortedBy { it.timeMs }
        .joinToString("\n") { line ->
            val centiseconds = line.timeMs / 10L
            val minutes = centiseconds / 6_000L
            val seconds = (centiseconds / 100L) % 60L
            val fraction = centiseconds % 100L
            "[${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}.${fraction.toString().padStart(2, '0')}] ${line.text.trim()}"
        }

object LrcParser {
    private val tag = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val inlineWordTag = Regex("""<\d{1,3}:\d{2}(?:[.:]\d{1,3})?>""")

    fun parse(lrc: String): List<LyricLineCue> {
        val out = mutableListOf<LyricLineCue>()
        for (raw in lrc.lineSequence()) {
            val matches = tag.findAll(raw).toList()
            if (matches.isEmpty()) continue
            val text = inlineWordTag.replace(tag.replace(raw, ""), "").trim()
            if (text.isEmpty()) continue
            for (match in matches) {
                val minutes = match.groupValues[1].toLong()
                val seconds = match.groupValues[2].toLong()
                val fraction = match.groupValues[3]
                val millis = when (fraction.length) {
                    0 -> 0L
                    1 -> fraction.toLong() * 100L
                    2 -> fraction.toLong() * 10L
                    else -> fraction.take(3).toLong()
                }
                out += LyricLineCue(minutes * 60_000L + seconds * 1_000L + millis, text)
            }
        }
        return out.sortedBy { it.timeMs }
    }
}

object CueBuilder {
    fun build(lines: List<LyricLineCue>): List<Cue> {
        val cues = mutableListOf<Cue>()
        lines.forEachIndexed { index, line ->
            val nextStart = lines.getOrNull(index + 1)?.timeMs
                ?: (line.timeMs + KineticConfig.tailMs)
            val span = (nextStart - line.timeMs).coerceIn(300L, KineticConfig.maxLineMs)
            val chunks = chunk(line.text)
            if (chunks.isEmpty()) return@forEachIndexed

            val weights = chunks.map { chunk ->
                chunk.count { it.isLetterOrDigit() }.coerceAtLeast(1) + 2
            }
            val totalWeight = weights.sum()
            var cursor = line.timeMs
            chunks.forEachIndexed { chunkIndex, chunk ->
                val duration = span * weights[chunkIndex] / totalWeight
                cues += Cue(
                    text = chunk,
                    startMs = cursor,
                    endMs = cursor + duration,
                    lineEnd = chunkIndex == chunks.lastIndex,
                )
                cursor += duration
            }
        }
        return cues
    }

    /** Short words are grouped (up to three); words of five or more letters stand alone. */
    private fun chunk(text: String): List<String> {
        val words = text.trim().split(Regex("\\s+")).filter(String::isNotBlank)
        val output = mutableListOf<String>()
        val pending = mutableListOf<String>()

        fun flush() {
            if (pending.isNotEmpty()) {
                output += pending.joinToString(" ")
                pending.clear()
            }
        }

        for (word in words) {
            val letters = word.count(Char::isLetterOrDigit)
            if (letters >= 5) {
                flush()
                output += word
            } else {
                pending += word
                if (pending.size >= 3) flush()
            }
        }
        flush()
        return output
    }
}

object StyleEngine {
    fun styleFor(cue: Cue, index: Int, seed: Int, previous: CueStyle?): CueStyle {
        val random = java.util.Random(
            seed * 1_000_003L + index * 7_919L + cue.text.hashCode(),
        )
        val wordCount = cue.text.trim().split(" ").size
        val coreLength = cue.text.count(Char::isLetterOrDigit)

        var look = when {
            wordCount == 1 && coreLength <= 3 -> Look.SMALL
            wordCount == 1 ->
                if (random.nextFloat() < KineticConfig.hugeChance) Look.HUGE else Look.SMALL
            wordCount >= 3 ->
                if (random.nextBoolean()) Look.STACKED else Look.BOLD_PHRASE
            else ->
                if (random.nextFloat() < 0.5f) Look.BOLD_PHRASE else Look.SMALL
        }
        if (look == Look.HUGE && previous?.look == Look.HUGE) look = Look.SMALL

        val motions = Motion.values()
        var motion = motions[random.nextInt(motions.size)]
        if (motion == previous?.motion) {
            motion = motions[(motion.ordinal + 1) % motions.size]
        }

        val spread = when (look) {
            Look.HUGE -> 0f
            Look.SMALL -> 0.28f
            else -> 0.12f
        }
        return CueStyle(
            look = look,
            motion = motion,
            offX = (random.nextFloat() * 2f - 1f) * spread,
            offY = (random.nextFloat() * 2f - 1f) * spread * 0.8f,
            tilt = if (look == Look.HUGE) 0f else (random.nextFloat() * 2f - 1f) * 4f,
            ink = look == Look.BOLD_PHRASE,
            smallSp = 26f + random.nextFloat() * 18f,
            dir = if (random.nextBoolean()) 1 else -1,
        )
    }
}

/**
 * Overlay renderer driven by the existing Media3 playhead. It never creates
 * or owns an audio player; seeking and scrubbing simply pass a new position.
 */
@Composable
fun KineticLyricsStage(
    lrc: String,
    positionMs: Long,
    seed: Int,
    modifier: Modifier = Modifier,
    heavyFont: FontFamily = CondensedHeavy,
    lightFont: FontFamily = CondensedLight,
    backdrop: @Composable BoxScope.() -> Unit = {},
) {
    val cues = remember(lrc) { CueBuilder.build(LrcParser.parse(lrc)) }
    val styles = remember(cues, seed) {
        var previous: CueStyle? = null
        cues.mapIndexed { index, cue ->
            StyleEngine.styleFor(cue, index, seed, previous).also { previous = it }
        }
    }
    val active = activeIndex(cues, positionMs)

    Box(modifier.fillMaxSize()) {
        backdrop()

        var wash = KineticConfig.washBase
        if (active >= 0) {
            val style = styles[active]
            val elapsed = positionMs - cues[active].startMs
            val flashProgress = (elapsed / 380f).coerceIn(0f, 1f)
            wash = when {
                style.ink -> KineticConfig.washInk
                style.look == Look.HUGE ->
                    KineticConfig.washBase +
                        (KineticConfig.washHuge - KineticConfig.washBase) * (1f - flashProgress)
                else -> KineticConfig.washBase
            }
        }
        Box(
            Modifier.fillMaxSize().background(KineticConfig.Teal.copy(alpha = wash)),
        )

        if (active >= 0) {
            androidx.compose.runtime.key(active) {
                CueView(
                    cue = cues[active],
                    style = styles[active],
                    elapsed = positionMs - cues[active].startMs,
                    remaining = cues[active].endMs - positionMs,
                    heavy = heavyFont,
                    light = lightFont,
                )
            }
        }
    }
}

private fun activeIndex(cues: List<Cue>, positionMs: Long): Int {
    var low = 0
    var high = cues.lastIndex
    var answer = -1
    while (low <= high) {
        val middle = (low + high) ushr 1
        if (cues[middle].startMs <= positionMs) {
            answer = middle
            low = middle + 1
        } else {
            high = middle - 1
        }
    }
    if (answer >= 0 && positionMs >= cues[answer].endMs) return -1
    return answer
}

@Composable
private fun CueView(
    cue: Cue,
    style: CueStyle,
    elapsed: Long,
    remaining: Long,
    heavy: FontFamily,
    light: FontFamily,
) {
    val enterProgress = (elapsed / KineticConfig.enterMs.toFloat()).coerceIn(0f, 1f)
    val exitProgress = if (cue.lineEnd) {
        (remaining / KineticConfig.exitMs.toFloat()).coerceIn(0f, 1f)
    } else {
        1f
    }
    val eased = easeOutCubic(enterProgress)
    val density = LocalDensity.current

    BoxWithConstraints(
        Modifier.fillMaxSize().padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        val baseColor = when {
            style.ink -> KineticConfig.Ink
            style.look == Look.HUGE -> KineticConfig.TealDeep
            else -> KineticConfig.Teal
        }
        val shownText = when (style.look) {
            Look.HUGE, Look.BOLD_PHRASE -> cue.text.uppercase()
            Look.STACKED -> cue.text.split(" ").joinToString("\n")
            Look.SMALL -> cue.text
        }
        val annotated = if (style.motion == Motion.LETTERS) {
            lettersString(shownText, baseColor, elapsed)
        } else {
            AnnotatedString(shownText)
        }

        Box(
            Modifier.graphicsLayer {
                var scale = 1f
                var translateX = style.offX * widthPx
                var translateY = style.offY * heightPx
                val alpha = if (style.motion == Motion.LETTERS) 1f else min(1f, enterProgress * 2.2f)
                var blur: BlurEffect? = null
                when (style.motion) {
                    Motion.POP -> scale = 0.5f + 0.5f * easeOutBack(enterProgress)
                    Motion.SLIDE_UP -> translateY += (1f - eased) * heightPx * 0.12f
                    Motion.SLIDE_SIDE ->
                        translateX += (1f - eased) * widthPx * 0.2f * style.dir
                    Motion.ZOOM_OUT -> scale = 1.8f - 0.8f * eased
                    Motion.BLUR_IN -> {
                        val radius = (1f - eased) * 40f
                        if (Build.VERSION.SDK_INT >= 31 && radius > 0.5f) {
                            blur = BlurEffect(radius, radius, TileMode.Decal)
                        }
                    }
                    Motion.SHAKE ->
                        translateX += sin(elapsed * 0.09f) * (1f - enterProgress) * widthPx * 0.03f
                    Motion.LETTERS -> Unit
                }
                scaleX = scale
                scaleY = scale
                translationX = translateX
                translationY = translateY
                rotationZ = style.tilt
                this.alpha = alpha * exitProgress
                renderEffect = blur
            },
            contentAlignment = Alignment.Center,
        ) {
            when (style.look) {
                Look.SMALL -> FitText(
                    annotated,
                    style.smallSp,
                    14f,
                    3,
                    TextStyle(
                        color = baseColor,
                        fontFamily = light,
                        textAlign = TextAlign.Center,
                    ),
                    Modifier.widthIn(max = (widthPx * 0.8f / density.density).dp),
                )
                Look.HUGE -> {
                    val startSp = with(density) { (heightPx * 0.6f).toSp().value }
                    FitText(
                        annotated,
                        startSp,
                        40f,
                        1,
                        TextStyle(
                            color = baseColor,
                            fontFamily = heavy,
                            fontWeight = FontWeight.Black,
                            textAlign = TextAlign.Center,
                        ),
                        Modifier.fillMaxWidth(),
                    )
                }
                Look.STACKED -> FitText(
                    annotated,
                    52f,
                    20f,
                    5,
                    TextStyle(
                        color = baseColor,
                        fontFamily = light,
                        textAlign = TextAlign.Center,
                    ),
                    Modifier.widthIn(max = (widthPx * 0.8f / density.density).dp),
                )
                Look.BOLD_PHRASE -> FitText(
                    annotated,
                    90f,
                    24f,
                    2,
                    TextStyle(
                        color = baseColor,
                        fontFamily = heavy,
                        fontWeight = FontWeight.Black,
                        textAlign = TextAlign.Center,
                    ),
                    Modifier.widthIn(max = (widthPx * 0.9f / density.density).dp),
                )
            }
        }
    }
}

@Composable
private fun FitText(
    text: AnnotatedString,
    startSp: Float,
    minSp: Float,
    maxLines: Int,
    style: TextStyle,
    modifier: Modifier,
) {
    var sizeSp by androidx.compose.runtime.remember(text.text, startSp) {
        androidx.compose.runtime.mutableFloatStateOf(startSp)
    }
    var ready by androidx.compose.runtime.remember(text.text, startSp) {
        androidx.compose.runtime.mutableStateOf(false)
    }
    Text(
        text = text,
        style = style.copy(fontSize = sizeSp.sp, lineHeight = (sizeSp * 0.95f).sp),
        maxLines = maxLines,
        softWrap = maxLines > 1,
        overflow = TextOverflow.Clip,
        modifier = modifier.drawWithContent { if (ready) drawContent() },
        onTextLayout = { layout ->
            if (layout.hasVisualOverflow && sizeSp > minSp) {
                sizeSp = (sizeSp * 0.9f).coerceAtLeast(minSp)
            } else {
                ready = true
            }
        },
    )
}

private fun lettersString(text: String, base: Color, elapsed: Long): AnnotatedString {
    val count = text.length.coerceAtLeast(1)
    val staggerMs = (KineticConfig.lettersTotalMs / count).coerceIn(15, 45)
    return buildAnnotatedString {
        text.forEachIndexed { index, character ->
            val alpha = ((elapsed - index * staggerMs) / 160f).coerceIn(0f, 1f)
            withStyle(SpanStyle(color = base.copy(alpha = alpha))) {
                append(character)
            }
        }
    }
}

private fun easeOutCubic(value: Float): Float {
    val inverse = 1f - value
    return 1f - inverse * inverse * inverse
}

private fun easeOutBack(value: Float): Float {
    val c1 = 1.70158f
    val c3 = c1 + 1f
    val shifted = value - 1f
    return 1f + c3 * shifted * shifted * shifted + c1 * shifted * shifted
}

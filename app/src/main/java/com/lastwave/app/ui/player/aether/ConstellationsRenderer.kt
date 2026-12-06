// AETHER Constellations renderer, adapted to LastWave's lyric timing model; viewport changes preserve camera continuity.
// Original project: https://github.com/GHOSTxASR/AETHER (GPL-3.0).
package com.lastwave.app.ui.player.aether

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import com.lastwave.app.ui.theme.lyricsUnifiedFontFamily
import com.lastwave.app.ui.player.LyricsFont
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lastwave.app.data.lyrics.LyricLine
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

private class Star(val at: Offset, val word: String, val start: Long, val reading: String)
private class Figure(val centre: Offset, val stars: List<Star>, val start: Long, val end: Long)
private class Dust(val x: Float, val y: Float, val r: Float, val a: Float, val phase: Float)
private class Sprites(val cross: ImageBitmap, val glow: ImageBitmap)

private val CameraSpring = FluidSpring(1.15f, 0.78f)
private val PopSpring = FluidSpring(0.52f, 0.62f)
private val BloomSpring = FluidSpring(0.38f, 0.82f)
private val FadeSpring = FluidSpring(0.34f, 1f)
private val DrawSpring = FluidSpring(0.5f, 1f)
private val DimSpring = FluidSpring(0.95f, 1f)


private fun chart(
    lines: List<LyricLine>, w: Float, h: Float,
    displayMode: com.lastwave.app.ui.player.LyricsDisplayMode,
    subLines: List<String?>?,
): List<Figure> {
    val figures = ArrayList<Figure>()
    var centre = Offset.Zero
    var heading = 0f
    var n = 0
    lines.forEachIndexed { i, line ->
        if (line.text.isBlank()) return@forEachIndexed
        val next = lines.drop(i + 1).firstOrNull()?.timeMs
        val units = AetherWordTiming.units(line, next)
        if (units.isEmpty()) return@forEachIndexed
        val alternateWords = if (displayMode != com.lastwave.app.ui.player.LyricsDisplayMode.Original) {
            subLines?.getOrNull(i)?.trim()?.split(Regex("\\s+"))?.filter(String::isNotBlank).orEmpty()
        } else emptyList()
        val end = AetherWordTiming.end(line, next)
        val rnd = Random(i * 7919 + 17)
        if (n > 0) {
            heading = (heading + (rnd.nextFloat() - 0.5f) * 2.1f).coerceIn(-1.25f, 1.25f)
            centre += Offset(cos(heading), sin(heading) * 0.85f) * (w * 0.95f)
        }
        val k = units.size
        val spread = min(w * 0.74f, k * w * 0.15f)
        var y = 0f
        val stars = units.mapIndexed { j, unit ->
            val x = if (k == 1) 0f else -spread / 2f + spread * j / (k - 1) + (rnd.nextFloat() - 0.5f) * w * 0.05f
            y = (y + (rnd.nextFloat() - 0.5f) * h * 0.16f).coerceIn(-h * 0.17f, h * 0.17f)
            Star(centre + Offset(x, y), alternateWords.getOrNull(j) ?: unit.text, unit.startMs, unit.text)
        }
        figures += Figure(centre, stars, line.timeMs, end)
        n++
    }
    return figures
}

private fun makeSprites(density: Density): Sprites {
    fun paint(px: Int, block: DrawScope.() -> Unit): ImageBitmap {
        val image = ImageBitmap(px, px)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(image), Size(px.toFloat(), px.toFloat()), block)
        return image
    }
    val cross = paint(176) { drawLightCross(intensity = 1f, centre = center, extent = size.minDimension) }
    val glow = paint(128) {
        drawCircle(
            Brush.radialGradient(
                0f to Color.White,
                0.35f to Color.White.copy(alpha = 0.36f),
                1f to Color.Transparent,
                center = center,
                radius = size.minDimension / 2f,
            ),
            radius = size.minDimension / 2f,
        )
    }
    return Sprites(cross, glow)
}

private fun DrawScope.stamp(image: ImageBitmap, at: Offset, extent: Float, alpha: Float, stretch: Float = 1f) {
    if (alpha <= 0.004f || extent <= 0.5f) return
    val sx = extent * stretch / image.width
    val sy = extent / image.height
    withTransform({
        translate(at.x - extent * stretch / 2f, at.y - extent / 2f)
        scale(sx, sy, pivot = Offset.Zero)
    }) {
        drawImage(image, alpha = alpha.coerceAtMost(1f), blendMode = BlendMode.Plus)
    }
}

private fun FluidSpring.progress(ms: Long): Float =
    if (ms <= 0) 0f else (1f + solve(-1f, 0f, ms / 1000f).first)

/**
 * The quiet AETHER star field, shared with fullscreen handwriting so both
 * alternate renderers sit in the same textured visual world.
 */
@Composable
internal fun AetherStarfield(modifier: Modifier = Modifier) {
    val dust = remember {
        val random = Random(2026)
        List(180) {
            Dust(
                x = random.nextFloat(),
                y = random.nextFloat(),
                r = 0.45f + random.nextFloat() * 1.15f,
                a = 0.07f + random.nextFloat() * 0.24f,
                phase = random.nextFloat() * 6.28f,
            )
        }
    }
    var frame by remember { mutableLongStateOf(0L) }
    var seconds by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            seconds += ((now - last) / 1e9f).coerceIn(0f, 0.1f)
            last = now
            frame++
        }
    }
    Canvas(modifier.fillMaxSize()) {
        frame
        dust.forEach { star ->
            val twinkle = 0.58f + 0.42f * sin(seconds * 0.75f + star.phase)
            drawCircle(
                Color.White.copy(alpha = star.a * twinkle),
                radius = star.r,
                center = Offset(star.x * size.width, star.y * size.height),
            )
        }
    }
}

@Composable
internal fun AetherConstellations(
    lines: List<LyricLine>,
    sceneKey: String,
    cameraState: ConstellationCameraState,
    position: State<Long>,
    playing: Boolean,
    darkBackground: Boolean = false,
    lyricsFontFamily: FontFamily,
    fontScale: Float = 1f,
    displayMode: com.lastwave.app.ui.player.LyricsDisplayMode = com.lastwave.app.ui.player.LyricsDisplayMode.Original,
    subLines: List<String?>? = null,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    // The exact face selected by the user is shared by the main glyphs and all labels.
    val sharedItalicFont = lyricsFontFamily
    // Font size is applied once to the complete scene below, just like handwriting.
    val bigStyle = remember(sharedItalicFont) {
        TextStyle(fontFamily = sharedItalicFont, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Medium, fontSize = 34.sp, lineHeight = 38.sp)
    }
    val smallStyle = remember(sharedItalicFont) {
        TextStyle(fontFamily = sharedItalicFont, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Medium, fontSize = 10.sp, lineHeight = 12.sp)
    }
    val reduce = false
    BoxWithConstraints(if (darkBackground) modifier.background(Color.Black) else modifier) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val figures = remember(lines, w, h, displayMode, subLines) { chart(lines, w, h, displayMode, subLines) }
        val dust = remember(w, h) {
            val rnd = Random(2026)
            List(150) {
                Dust(
                    rnd.nextFloat() * w,
                    rnd.nextFloat() * h,
                    0.6f + rnd.nextFloat() * 1.2f,
                    0.08f + rnd.nextFloat() * 0.32f,
                    rnd.nextFloat() * 6.28f,
                )
            }
        }
        val labels = remember(lines, lyricsFontFamily) { HashMap<String, TextLayoutResult>() }
        val density = LocalDensity.current
        val sprites = remember(density) { makeSprites(density) }
        var clock by remember { mutableLongStateOf(position.value) }
        val cameraSession = remember(cameraState, sceneKey) {
            cameraState.acquire(sceneKey, figures.firstOrNull()?.centre ?: Offset.Zero, CameraSpring)
        }
        val camera = cameraSession.camera
        DisposableEffect(cameraState, cameraSession) {
            onDispose { cameraState.release(cameraSession) }
        }
        var frame by remember { mutableLongStateOf(0L) }
        var seconds by remember { mutableFloatStateOf(0f) }
        LaunchedEffect(figures, playing, reduce, cameraSession) {
            if (!cameraState.isActive(cameraSession)) return@LaunchedEffect
            // The incoming layout can be a different width; preserve normalized camera framing.
            cameraState.updateViewport(cameraSession, w)
            var measuredUpTo = -1
            var base = position.value
            var baseAt = withFrameNanos { it }
            var last = baseAt
            while (true) {
                val now = withFrameNanos { it }
                if (!cameraState.isActive(cameraSession)) break
                if (position.value != base) { base = position.value; baseAt = now }
                clock = if (playing) base + (now - baseAt) / 1_000_000 else base
                val dt = ((now - last) / 1e9f).coerceIn(0f, 0.1f)
                last = now
                seconds += dt
                val current = figures.indexOfLast { it.start <= clock }.coerceAtLeast(0)
                if (current != measuredUpTo) {
                    measuredUpTo = current
                    for (fi in current..minOf(current + 1, figures.lastIndex)) {
                        figures[fi].stars.forEach { star ->
                            label(measurer, labels, star.word, big = true, density = density, bigStyle = bigStyle, smallStyle = smallStyle)
                            label(measurer, labels, star.reading, big = false, density = density, bigStyle = bigStyle, smallStyle = smallStyle)
                        }
                    }
                }
                val target = figures.getOrNull(current)?.centre ?: Offset.Zero
                if (reduce) {
                    camera.snap(target)
                } else {
                    camera.retarget(target)
                    camera.step(dt)
                }
                frame++
                if (!playing && (reduce || hypot(camera.velocity.x, camera.velocity.y) < 1f)) break
            }
        }
        val sceneScale = fontScale.coerceIn(0.7f, 1.5f)
        Canvas(Modifier.fillMaxSize()) {
            frame
            val t = clock
            val cam = camera.value
            val focus = Offset(size.width / 2f, size.height * 0.47f)
            // Scale stars, camera framing, labels and connecting lines as one composition.
            withTransform({
                scale(sceneScale, sceneScale, pivot = focus)
            }) {
                val origin = focus - cam
                dust.forEach { d ->
                    val px = ((d.x - cam.x * 0.25f) % size.width + size.width) % size.width
                    val py = ((d.y - cam.y * 0.25f) % size.height + size.height) % size.height
                    val twinkle = 0.62f + 0.38f * sin(seconds * 0.9f + d.phase)
                    drawCircle(Color.White.copy(alpha = d.a * twinkle), radius = d.r, center = Offset(px, py))
                }
                if (figures.isNotEmpty()) {
                    val current = figures.indexOfLast { it.start <= t }
                    val from = max(0, current - 3)
                    val to = min(figures.lastIndex, max(current, 0))
                    if (from <= to) for (fi in from..to) {
                        val f = figures[fi]
                        val alpha = when {
                            fi == current -> 1f
                            fi == current - 1 -> 1f - 0.72f * DimSpring.progress(t - figures[current].start)
                            fi < current -> 0.28f / (current - fi)
                            else -> 0f
                        }
                        if (alpha > 0.01f) drawFigure(f, fi == current, t, alpha, origin, measurer, labels, sprites, bigStyle, smallStyle)
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawFigure(
    f: Figure,
    live: Boolean,
    t: Long,
    alpha: Float,
    origin: Offset,
    measurer: TextMeasurer,
    labels: HashMap<String, TextLayoutResult>,
    sprites: Sprites,
    bigStyle: TextStyle,
    smallStyle: TextStyle,
) {
    val shown = if (live) f.stars.count { it.start <= t } else f.stars.size
    if (shown == 0) return
    val glowWidth = 6.dp.toPx()
    val lineWidth = 1.dp.toPx()
    for (j in 1 until shown) {
        val a = origin + f.stars[j - 1].at
        val b = origin + f.stars[j].at
        val reach = if (live) DrawSpring.progress(t - f.stars[j].start) else 1f
        val end = a + (b - a) * reach
        drawLine(Color.White.copy(alpha = 0.07f * alpha), a, end, strokeWidth = glowWidth, cap = StrokeCap.Round)
        drawLine(Color.White.copy(alpha = 0.5f * alpha), a, end, strokeWidth = lineWidth, cap = StrokeCap.Round)
    }
    for (j in 0 until shown) {
        val s = f.stars[j]
        val at = origin + s.at
        val over = if (j + 1 < shown) f.stars[j + 1].start else if (live && t >= f.end) f.end else Long.MAX_VALUE
        val singing = live && t < over
        val small = label(measurer, labels, s.reading, big = false, density = this, bigStyle = bigStyle, smallStyle = smallStyle)
        if (singing) {
            val since = t - s.start
            val pop = PopSpring.progress(since)
            val bloom = BloomSpring.progress(since)
            val seen = FadeSpring.progress(since)
            stamp(sprites.glow, at, 190.dp.toPx(), 0.075f * seen)
            stamp(sprites.cross, at, 50.4.dp.toPx() * (1.6f - 0.6f * bloom), 1f)
            val big = label(measurer, labels, s.word, big = true, density = this, bigStyle = bigStyle, smallStyle = smallStyle)
            val grow = 0.72f + 0.28f * pop
            val rise = (1f - pop) * 10.dp.toPx()
            scale(grow, grow, pivot = at) {
                val topLeft = at + Offset(-big.size.width / 2f, -big.size.height - 14.dp.toPx() + rise)
                stamp(
                    sprites.glow,
                    topLeft + Offset(big.size.width / 2f, big.size.height / 2f),
                    big.size.height * 2.2f,
                    0.3f * seen,
                    stretch = (big.size.width / big.size.height.toFloat() * 0.62f).coerceAtLeast(1f),
                )
                drawText(big, color = Color.White, topLeft = topLeft, alpha = seen)
            }
        } else {
            val since = if (over == Long.MAX_VALUE) Long.MAX_VALUE else t - over
            val settled = if (since == Long.MAX_VALUE) 1f else FadeSpring.progress(since)
            stamp(sprites.cross, at, (17.dp.toPx() + 20.dp.toPx() * (1f - settled)) * 1.2f, 0.82f * alpha)
            if (settled < 0.999f && live) {
                val big = label(measurer, labels, s.word, big = true, density = this, bigStyle = bigStyle, smallStyle = smallStyle)
                val shrink = 1f - 0.45f * settled
                scale(shrink, shrink, pivot = at) {
                    drawText(big, color = Color.White, topLeft = at + Offset(-big.size.width / 2f, -big.size.height - 14.dp.toPx()), alpha = (1f - settled) * alpha)
                }
            }
            drawText(small, color = Color(0xFF9A9A9A), topLeft = at + Offset(5.dp.toPx(), 4.dp.toPx()), alpha = 0.9f * alpha * settled)
        }
    }
}

private fun label(
    measurer: TextMeasurer,
    cache: HashMap<String, TextLayoutResult>,
    word: String,
    big: Boolean,
    density: Density,
    bigStyle: TextStyle,
    smallStyle: TextStyle,
): TextLayoutResult = cache.getOrPut((if (big) "B" else "s") + word) {
    measurer.measure(word, if (big) bigStyle else smallStyle, density = density)
}

private fun DrawScope.drawLightCross(intensity: Float = 1f, centre: Offset = center, extent: Float = size.minDimension) {
    val i = intensity.coerceIn(0f, 1.5f)
    val s = extent
    val white = Color.White
    drawCircle(
        Brush.radialGradient(listOf(white.copy(alpha = 0.42f * i), white.copy(alpha = 0.08f * i), Color.Transparent), centre, s * 0.3f),
        radius = s * 0.3f, center = centre, blendMode = BlendMode.Plus,
    )
    fun beam(halfLength: Float, thickness: Float, alpha: Float, vertical: Boolean) {
        val brush = if (vertical) {
            Brush.verticalGradient(listOf(Color.Transparent, white.copy(alpha = alpha), Color.Transparent), centre.y - halfLength, centre.y + halfLength)
        } else {
            Brush.horizontalGradient(listOf(Color.Transparent, white.copy(alpha = alpha), Color.Transparent), centre.x - halfLength, centre.x + halfLength)
        }
        val topLeft = if (vertical) Offset(centre.x - thickness / 2, centre.y - halfLength) else Offset(centre.x - halfLength, centre.y - thickness / 2)
        val sz = if (vertical) Size(thickness, halfLength * 2) else Size(halfLength * 2, thickness)
        drawRect(brush, topLeft, sz, blendMode = BlendMode.Plus)
    }
    beam(s * 0.5f, s * 0.012f, 0.95f * i, vertical = true)
    beam(s * 0.5f, s * 0.05f, 0.18f * i, vertical = true)
    beam(s * 0.3f, s * 0.011f, 0.9f * i, vertical = false)
    beam(s * 0.3f, s * 0.045f, 0.15f * i, vertical = false)
    rotate(45f, centre) {
        beam(s * 0.11f, s * 0.008f, 0.5f * i, vertical = true)
        beam(s * 0.11f, s * 0.008f, 0.5f * i, vertical = false)
    }
    drawCircle(
        Brush.radialGradient(listOf(white.copy(alpha = i), white.copy(alpha = 0f)), centre, s * 0.04f),
        radius = s * 0.04f, center = centre, blendMode = BlendMode.Plus,
    )
}

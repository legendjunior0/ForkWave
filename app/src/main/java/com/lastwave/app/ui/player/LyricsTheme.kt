package com.lastwave.app.ui.player

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import android.content.Context
import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.res.ResourcesCompat
import com.lastwave.app.R
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

private fun bundledScriptFont(resourceId: Int): FontFamily =
    FontFamily(Font(resourceId), Font(R.font.noto_sans_fallback))

enum class LyricsFont(
    val id: String,
    val displayName: String,
    val androidTypefaceName: String,
    val composeFamily: FontFamily,
) {
    KALAM("kalam", "Kalam", "sans-serif", bundledScriptFont(R.font.kalam)),
    CAVEAT("caveat", "Caveat · Cyrillic", "sans-serif", bundledScriptFont(R.font.caveat)),
    NANUM_PEN_SCRIPT("nanum-pen-script", "Nanum Pen Script · Korean", "sans-serif", bundledScriptFont(R.font.nanum_pen_script)),
    YOMOGI("yomogi", "Yomogi · Japanese", "sans-serif", bundledScriptFont(R.font.yomogi)),
    ZCOOL_KUAILE("zcool-kuaile", "ZCOOL KuaiLe · Chinese", "sans-serif", bundledScriptFont(R.font.zcool_kuaile)),
    MARHEY("marhey", "Marhey · Arabic / Persian / Urdu", "sans-serif", bundledScriptFont(R.font.marhey)),
    SHANTELL_SANS("shantell-sans", "Shantell Sans · Greek / Latin", "sans-serif", bundledScriptFont(R.font.shantell_sans)),
    SRIRACHA("sriracha", "Sriracha · Thai", "sans-serif", bundledScriptFont(R.font.sriracha)),
    NOTO_GURMUKHI("noto-sans-gurmukhi", "Noto Sans Gurmukhi · Punjabi", "sans-serif", bundledScriptFont(R.font.noto_sans_gurmukhi)),
    NOTO_TAMIL("noto-sans-tamil", "Noto Sans Tamil", "sans-serif", bundledScriptFont(R.font.noto_sans_tamil)),
    NOTO_TELUGU("noto-sans-telugu", "Noto Sans Telugu", "sans-serif", bundledScriptFont(R.font.noto_sans_telugu)),
    NOTO_BENGALI("noto-sans-bengali", "Noto Sans Bengali · Assamese", "sans-serif", bundledScriptFont(R.font.noto_sans_bengali)),
    // Retain legacy IDs so old preferences remain valid and selectable.
    CURSIVE("system-cursive", "System Cursive", "cursive", FontFamily.Cursive),
    SERIF("serif", "Serif", "serif", FontFamily.Serif),
    SANS_SERIF("sans-serif", "Sans Serif", "sans-serif", FontFamily.SansSerif),
    MONOSPACE("monospace", "Monospace", "monospace", FontFamily.Monospace),
    CUSTOM("custom", "Imported font", "sans-serif", FontFamily.Default);

    val languageCoverage: String
        get() = when (this) {
            KALAM -> "English, Spanish, French, German, Vietnamese, Hindi, Marathi, Nepali and Sanskrit"
            CAVEAT -> "Russian, Ukrainian, Bulgarian and Serbian (Cyrillic)"
            NANUM_PEN_SCRIPT -> "Korean (Hangul)"
            YOMOGI -> "Japanese (Hiragana, Katakana and Kanji)"
            ZCOOL_KUAILE -> "Chinese (Simplified and Traditional Han characters)"
            MARHEY -> "Arabic, Persian and Urdu"
            SHANTELL_SANS -> "Greek and Latin-script fallback"
            SRIRACHA -> "Thai"
            NOTO_GURMUKHI -> "Punjabi (Gurmukhi)"
            NOTO_TAMIL -> "Tamil"
            NOTO_TELUGU -> "Telugu"
            NOTO_BENGALI -> "Bengali and Assamese"
            else -> "Legacy or imported font"
        }

    val scriptPreview: String
        get() = when (this) {
            KALAM -> "हर धुन में एक कहानी है · Music"
            CAVEAT -> "Музыка — это чувства"
            NANUM_PEN_SCRIPT -> "음악은 마음의 언어"
            YOMOGI -> "音楽は心の言葉"
            ZCOOL_KUAILE -> "音乐是心灵的语言"
            MARHEY -> "الموسيقى لغة القلب"
            SHANTELL_SANS -> "Η μουσική είναι η γλώσσα της ψυχής"
            SRIRACHA -> "ดนตรีคือภาษาของหัวใจ"
            NOTO_GURMUKHI -> "ਸੰਗੀਤ ਦਿਲ ਦੀ ਭਾਸ਼ਾ ਹੈ"
            NOTO_TAMIL -> "இசை இதயத்தின் மொழி"
            NOTO_TELUGU -> "సంగీతం హృదయ భాష"
            NOTO_BENGALI -> "সঙ্গীত হৃদয়ের ভাষা"
            else -> "The words should feel like music."
        }

    companion object {
        val SCRIPT_FONTS: List<LyricsFont> = listOf(
            KALAM, CAVEAT, NANUM_PEN_SCRIPT, YOMOGI, ZCOOL_KUAILE, MARHEY,
            SHANTELL_SANS, SRIRACHA, NOTO_GURMUKHI, NOTO_TAMIL, NOTO_TELUGU, NOTO_BENGALI,
        )

        fun fromId(id: String?): LyricsFont = when {
            id.isNullOrBlank() || id.equals("cursive", ignoreCase = true) -> KALAM
            else -> entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: KALAM
        }
    }
}

private fun scriptTypeface(context: Context, resourceId: Int): Typeface {
    val primary = ResourcesCompat.getFont(context, resourceId)
        ?: Typeface.create("sans-serif", Typeface.NORMAL)
    if (android.os.Build.VERSION.SDK_INT < 29) return primary
    return runCatching {
        val primaryFont = android.graphics.fonts.Font.Builder(context.resources, resourceId).build()
        val fallbackFont = android.graphics.fonts.Font.Builder(
            context.resources, R.font.noto_sans_fallback,
        ).build()
        val primaryFamily = android.graphics.fonts.FontFamily.Builder(primaryFont).build()
        val fallbackFamily = android.graphics.fonts.FontFamily.Builder(fallbackFont).build()
        Typeface.CustomFallbackBuilder(primaryFamily)
            .addCustomFallback(fallbackFamily)
            .setStyle(android.graphics.fonts.FontStyle(400, android.graphics.fonts.FontStyle.FONT_SLANT_UPRIGHT))
            .build()
    }.getOrDefault(primary)
}

/**
 * One ordered fallback family for lyrics. Android chooses the first bundled
 * face containing each glyph, so mixed-language lines can switch scripts
 * without changing the user's setting or splitting the timed lyric spans.
 *
 * Kalam is intentionally first for Latin + Devanagari. The script-specific
 * Google Fonts follow, and Noto Sans is last for uncovered glyphs/symbols.
 */
private fun automaticScriptTypeface(context: Context): Typeface {
    if (android.os.Build.VERSION.SDK_INT < 29) {
        // CustomFallbackBuilder is API 29+. Older Android releases keep the
        // Kalam base face and use their native system glyph fallback.
        return scriptTypeface(context, R.font.kalam)
    }

    return runCatching {
        val resources = listOf(
            R.font.kalam,
            R.font.caveat,
            R.font.nanum_pen_script,
            R.font.yomogi,
            R.font.zcool_kuaile,
            R.font.marhey,
            R.font.shantell_sans,
            R.font.sriracha,
            R.font.noto_sans_gurmukhi,
            R.font.noto_sans_tamil,
            R.font.noto_sans_telugu,
            R.font.noto_sans_bengali,
            R.font.noto_sans_fallback,
        )
        val families = resources.map { resourceId ->
            val font = android.graphics.fonts.Font.Builder(context.resources, resourceId).build()
            android.graphics.fonts.FontFamily.Builder(font).build()
        }
        val builder = Typeface.CustomFallbackBuilder(families.first())
        families.drop(1).forEach(builder::addCustomFallback)
        builder
            .setStyle(
                android.graphics.fonts.FontStyle(
                    400,
                    android.graphics.fonts.FontStyle.FONT_SLANT_UPRIGHT,
                ),
            )
            .build()
    }.getOrElse {
        scriptTypeface(context, R.font.kalam)
    }
}

internal fun loadLyricsTypeface(
    context: Context,
    font: LyricsFont = LyricsFont.KALAM,
    customFontPath: String? = null,
): Typeface = automaticScriptTypeface(context)

@Composable
internal fun rememberLyricsTypeface
        LyricsFont.KALAM -> scriptTypeface(context, R.font.kalam)
        LyricsFont.CAVEAT -> scriptTypeface(context, R.font.caveat)
        LyricsFont.NANUM_PEN_SCRIPT -> scriptTypeface(context, R.font.nanum_pen_script)
        LyricsFont.YOMOGI -> scriptTypeface(context, R.font.yomogi)
        LyricsFont.ZCOOL_KUAILE -> scriptTypeface(context, R.font.zcool_kuaile)
        LyricsFont.MARHEY -> scriptTypeface(context, R.font.marhey)
        LyricsFont.SHANTELL_SANS -> scriptTypeface(context, R.font.shantell_sans)
        LyricsFont.SRIRACHA -> scriptTypeface(context, R.font.sriracha)
        LyricsFont.NOTO_GURMUKHI -> scriptTypeface(context, R.font.noto_sans_gurmukhi)
        LyricsFont.NOTO_TAMIL -> scriptTypeface(context, R.font.noto_sans_tamil)
        LyricsFont.NOTO_TELUGU -> scriptTypeface(context, R.font.noto_sans_telugu)
        LyricsFont.NOTO_BENGALI -> scriptTypeface(context, R.font.noto_sans_bengali)
        LyricsFont.CUSTOM -> customFontPath
            ?.let { path -> runCatching { Typeface.createFromFile(path) }.getOrNull() }
            ?: scriptTypeface(context, R.font.kalam)
        LyricsFont.CURSIVE -> Typeface.create("cursive", Typeface.NORMAL)
        LyricsFont.SERIF -> Typeface.create("serif", Typeface.NORMAL)
        LyricsFont.SANS_SERIF -> Typeface.create("sans-serif", Typeface.NORMAL)
@Composable
internal fun rememberLyricsTypeface(font: LyricsFont, customFontPath: String? = null): Typeface {
    val context = LocalContext.current
    return remember(context, font, customFontPath) { loadLyricsTypeface(context, font, customFontPath) }
}

@Composable
internal fun rememberLyricsFontFamily(font: LyricsFont = LyricsFont.KALAM, customFontPath: String? = null): FontFamily {
    val typeface = rememberLyricsTypeface(font, customFontPath)
    return remember(typeface) { FontFamily(typeface) }
}

enum class LyricsStyle(val id: String, val displayName: String) {
    DEFAULT("default", "Default"),
    FLOW("flow", "Flow"),
    HALO("halo", "Halo"),
    CONSTELLATIONS("constellations", "Constellations"),
    HANDWRITING("handwriting", "Handwriting");

    companion object {
        fun fromId(id: String?): LyricsStyle =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: DEFAULT
    }
}

/**
 * Declarative visual specification for a lyrics theme.
 * All style-specific presentation logic lives here.
 */
data class LyricsThemeSpec(
    // ── Opacity hierarchy ──────────────────────────────────────────────────
    /** Alpha of the currently active line (1.0 = fully opaque). */
    val activeLineAlpha: Float = 1.0f,
    /** Alpha of lines BEFORE the active line (previous lines). */
    val previousLineAlpha: Float = 0.5f,
    /** Alpha of lines AFTER the active line (future lines). */
    val futureLineAlpha: Float = 0.65f,
    /** Per-distance alpha falloff for future lines (index 0 = distance 1). */
    val futureAlphaFalloff: List<Float> = listOf(0.65f, 0.45f, 0.30f),

    // ── Blur ───────────────────────────────────────────────────────────────
    /** Apply Gaussian blur to previous lines. */
    val blurPreviousLines: Boolean = false,
    /** Blur radius in pixels for previous lines. */
    val blurRadiusPx: Float = 18f,
    /** Apply blur to future lines. */
    val blurFutureLines: Boolean = false,
    /** Per-distance blur falloff for future lines (index 0 = distance 1). */
    val futureBlurFalloffPx: List<Float> = emptyList(),

    // ── Scale ──────────────────────────────────────────────────────────────
    /** Scale factor for the active line. 1.0 = no scale change. */
    val activeLineScale: Float = 1.0f,
    /** Scale factor per-distance falloff (index 0 = distance 1). */
    val inactiveScaleFalloff: List<Float> = listOf(0.97f, 0.94f, 0.92f),
    /** Use spring physics for scale transitions instead of tween. */
    val useSpringForScale: Boolean = true,
    /** Whether to scale vertical layout height with animatedScale to eliminate empty gaps on shrunk lines. */
    val collapseInactiveLineHeight: Boolean = false,

    // ── Typography ─────────────────────────────────────────────────────────
    /** Font family. If null, uses app/system default. */
    val fontFamily: FontFamily? = null,
    /** Font weight for the active line. */
    val activeFontWeight: FontWeight = FontWeight.Bold,
    /** Font weight for inactive lines. */
    val inactiveFontWeight: FontWeight = FontWeight.Bold,
    /** Line height multiplier (relative to fontSize). */
    val lineHeightMultiplier: Float = 1.20f,
    /** Font size multiplier to scale text for specific themes. */
    val fontSizeMultiplier: Float = 1.0f,
    /** Font size multiplier for sub-lines (translation/romanization) relative to parent line font size. */
    val subLineScaleMultiplier: Float? = null,
    /** Custom letter spacing override for lyrics text in this theme. If null, default spacing (-0.6.sp) is used. */
    val letterSpacing: TextUnit? = null,

    // ── Word sync ──────────────────────────────────────────────────────────
    /** Enable soft glow on the currently active word. */
    val glowActiveWord: Boolean = false,
    /** Glow radius in px when glowActiveWord = true. */
    val wordGlowRadiusPx: Float = 16f,
    /** Active line blur glow radius in px. Set to 0f to completely disable line-level glow. */
    val activeLineGlowRadiusPx: Float = 0f,
    /** Alpha of future (not-yet-sung) words within the active line. */
    val futureWordAlpha: Float = 0.35f,
    /** Alpha of past (already-sung) words within the active line. */
    val passedWordAlpha: Float = 1.0f,
    /** Use the expressive accent color for the active word's glow instead of white. */
    val useAccentForWordGlow: Boolean = false,
    /** Base alpha for the active word glow. */
    val activeWordGlowAlpha: Float = 0.75f,
    /** Theme-specific accent color override. If null, default accent is used. */
    val themeAccentColor: Color? = null,
    /** Whether the line immediately after the active line should be tinted with accent color. */
    val tintNextLineWithAccent: Boolean = false,
    /** Whether the active line should use a left-to-right progress fill animation. */
    val activeLineProgressFill: Boolean = false,
    /** Enable Apple Music-style vertical word lift effect on active words. */
    val wordLiftEffect: Boolean = false,
    /** Enable wobble transform animation on active words (Flow style). */
    val wordWobbleEffect: Boolean = false,
    /** Enable vertical word glide animation on active words (Halo style). */
    val wordGlideEffect: Boolean = false,
    /** Selective glow bloom: full white glow for words >= 5 chars, faint for shorter (Flow style). */
    val selectiveLongWordGlow: Boolean = false,
    /** Apply subtle dark drop shadow on inactive/dim text runs (Flow style). */
    val inactiveTextDropShadow: Boolean = false,
    /** Render translated lyrics at smaller font size (Halo style). */
    val smallerTranslatedSize: Boolean = false,

    // ── Romanized / Translated ─────────────────────────────────────────────
    /** Font style for the romanized/translated text. If null, uses default. */
    val romanizedFontStyle: FontStyle? = null,
    val romanizedFontFamily: FontFamily? = null,
    /** Alpha for the romanized text. */
    val romanizedTextAlpha: Float = 0.5f,
    /** Background container alpha for romanized text. 0.0f = no background. */
    val romanizedBackgroundAlpha: Float = 0.0f,
    /** Alpha for the translated text. */
    val translatedTextAlpha: Float = 0.5f,

    // ── Loader ─────────────────────────────────────────────────────────────
    /** Enable vertical floating animation for the music note loader. */
    val loaderUseFloatAnim: Boolean = false,
    /** Enable scale breathing animation for the music note loader. */
    val loaderUseScaleAnim: Boolean = false,
    /** Enable opacity breathing animation for the music note loader. */
    val loaderUseOpacityPulse: Boolean = false,
    /** Enable 3000ms breathing pulse animation for the music note loader (Flow style). */
    val loaderUseBreathingPulse: Boolean = false,
    /** Base glow radius for the music note loader in pixels. */
    val loaderGlowRadiusPx: Float = 0f,
    /** Theme-specific accent color override for the loader's glow. */
    val loaderGlowColorOverride: Color? = null,
    /** Whether to draw the loader as a hollow outline instead of a filled shape. */
    val loaderDrawOutline: Boolean = false,

    // ── Scroll ─────────────────────────────────────────────────────────────
    /** Lookahead (ms) added to currentPositionMs for the auto-scroll target
     *  index. The horizontal syllable sweep still uses the real position. */
    val scrollLookaheadMs: Long = 0L,
    /** Vertical anchor fraction: active line sits this far from the top of
     *  the viewport (0.0 = very top, 0.5 = center). Null = use default. */
    val scrollAnchorFraction: Float? = null,
    /** Auto-scroll animation duration (ms). Null = use default band. */
    val scrollDurationMs: Float? = null,
    /** Auto-scroll easing. Null = use default LYRIC_EASE. */
    val scrollEasing: Easing? = null,

    // ── Transitions ────────────────────────────────────────────────────────
    /** Duration (ms) for opacity/blur transitions on inactive lines. */
    val transitionDurationMs: Int = 420,
    /** Duration (ms) for alpha transition when a line becomes previous. */
    val previousAlphaDurationMs: Int? = null,
    /** Duration (ms) for blur transition when a line becomes previous. */
    val previousBlurDurationMs: Int? = null,
    /** Duration (ms) for scale transition. */
    val scaleDurationMs: Int? = null,
    /** Custom easing for scale transitions. Null = use transitionEasing. */
    val scaleEasing: Easing? = null,
    /** Delay (ms) before blur/opacity transition starts. */
    val transitionDelayMs: Int = 0,
    /** Easing for blur/alpha transitions. */
    val transitionEasing: Easing = FastOutSlowInEasing,
)

private val FlowEasing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1.0f)
private val FlowScaleEasing = CubicBezierEasing(0.0f, 0.0f, 0.2f, 1.0f)

fun LyricsStyle.toThemeSpec(): LyricsThemeSpec = when (this) {
    LyricsStyle.DEFAULT -> LyricsThemeSpec(
        activeLineAlpha = 1.0f,
        previousLineAlpha = 0.50f,
        futureLineAlpha = 0.50f,
        futureAlphaFalloff = listOf(0.50f, 0.40f, 0.30f, 0.22f),
        blurPreviousLines = false,
        blurRadiusPx = 0f,
        blurFutureLines = false,
        activeLineScale = 1.0f,
        inactiveScaleFalloff = listOf(0.97f),
        useSpringForScale = true,
        fontFamily = com.lastwave.app.ui.theme.lyricsUnifiedFontFamily(italic = true),
        romanizedFontFamily = com.lastwave.app.ui.theme.lyricsUnifiedFontFamily(italic = true),
        romanizedFontStyle = FontStyle.Italic,
        activeFontWeight = FontWeight.Bold,
        inactiveFontWeight = FontWeight.Bold,
        lineHeightMultiplier = 1.20f,
        fontSizeMultiplier = 1.0f,
        glowActiveWord = true,
        activeLineGlowRadiusPx = 16f,
        wordLiftEffect = false,
        loaderDrawOutline = false,
        transitionDurationMs = 420,
        transitionEasing = FastOutSlowInEasing,
    )

    LyricsStyle.FLOW -> LyricsThemeSpec(
        activeLineAlpha = 1.0f,
        previousLineAlpha = 0.32f,
        futureLineAlpha = 0.48f,
        futureAlphaFalloff = listOf(0.48f, 0.36f, 0.26f),
        blurPreviousLines = true,
        blurRadiusPx = 6.0f,
        blurFutureLines = false,
        activeLineScale = 1.0f,
        inactiveScaleFalloff = listOf(0.58f, 0.54f, 0.50f),
        useSpringForScale = false,
        scaleDurationMs = 300,
        scaleEasing = FlowScaleEasing,
        collapseInactiveLineHeight = true,
        fontFamily = com.lastwave.app.ui.theme.lyricsUnifiedFontFamily(),
        romanizedFontFamily = com.lastwave.app.ui.theme.lyricsUnifiedFontFamily(italic = true),
        romanizedFontStyle = FontStyle.Italic,
        activeFontWeight = FontWeight(650),
        inactiveFontWeight = FontWeight(650),
        lineHeightMultiplier = 1.33f,
        fontSizeMultiplier = 1.0f,
        subLineScaleMultiplier = 0.60f,
        glowActiveWord = true,
        selectiveLongWordGlow = true,
        wordGlowRadiusPx = 14f,
        wordWobbleEffect = true,
        futureWordAlpha = 0.38f,
        passedWordAlpha = 1.0f,
        useAccentForWordGlow = false,
        activeWordGlowAlpha = 0.75f,
        inactiveTextDropShadow = true,
        romanizedTextAlpha = 0.5f,
        romanizedBackgroundAlpha = 0.0f,
        translatedTextAlpha = 0.5f,
        themeAccentColor = null,
        loaderUseBreathingPulse = true,
        loaderUseFloatAnim = false,
        loaderUseOpacityPulse = false,
        loaderGlowRadiusPx = 0f,
        scrollLookaheadMs = 600L,
        scrollAnchorFraction = 0.45f,
        scrollDurationMs = 400f,
        scrollEasing = FastOutSlowInEasing,
        transitionDurationMs = 300,
        transitionDelayMs = 0,
        transitionEasing = FlowEasing,
    )

    LyricsStyle.HALO -> LyricsThemeSpec(
        activeLineAlpha = 1.0f,
        previousLineAlpha = 0.0f,
        futureLineAlpha = 0.20f,
        futureAlphaFalloff = listOf(0.20f),
        blurPreviousLines = true,
        blurRadiusPx = 5.0f,
        blurFutureLines = true,
        futureBlurFalloffPx = listOf(2.0f, 3.5f, 5.0f, 6.5f, 8.0f, 9.5f),
        activeLineScale = 1.0f,
        inactiveScaleFalloff = listOf(0.92f),
        useSpringForScale = false,
        scaleDurationMs = 600,
        fontFamily = com.lastwave.app.ui.theme.lyricsUnifiedFontFamily(),
        romanizedFontFamily = com.lastwave.app.ui.theme.lyricsUnifiedFontFamily(italic = true),
        romanizedFontStyle = FontStyle.Italic,
        activeFontWeight = FontWeight.Black,
        inactiveFontWeight = FontWeight.Black,
        lineHeightMultiplier = 1.38f,
        fontSizeMultiplier = 1.05f,
        letterSpacing = (-0.7).sp,
        glowActiveWord = false,
        wordGlowRadiusPx = 0f,
        activeLineGlowRadiusPx = 0f,
        futureWordAlpha = 0.20f,
        passedWordAlpha = 1.0f,
        useAccentForWordGlow = false,
        wordLiftEffect = false,
        wordGlideEffect = true,
        romanizedTextAlpha = 0.20f,
        romanizedBackgroundAlpha = 0.0f,
        translatedTextAlpha = 0.20f,
        smallerTranslatedSize = true,
        themeAccentColor = null,
        tintNextLineWithAccent = false,
        activeLineProgressFill = false,
        loaderUseScaleAnim = true,
        loaderGlowRadiusPx = 0f,
        scrollLookaheadMs = 600L,
        scrollAnchorFraction = 0.45f,
        scrollDurationMs = 400f,
        scrollEasing = FastOutSlowInEasing,
        transitionDurationMs = 500,
        previousAlphaDurationMs = 900,
        previousBlurDurationMs = 250,
        transitionDelayMs = 0,
        transitionEasing = FastOutSlowInEasing,
    )

    LyricsStyle.CONSTELLATIONS -> LyricsThemeSpec(
        activeLineAlpha = 1f, previousLineAlpha = 0.24f, futureLineAlpha = 0.42f,
        futureAlphaFalloff = listOf(0.42f, 0.28f, 0.18f, 0.12f),
        blurPreviousLines = true, blurRadiusPx = 5f,
        activeLineScale = 1.04f, inactiveScaleFalloff = listOf(0.96f, 0.92f, 0.88f),
        useSpringForScale = true,
        fontFamily = com.lastwave.app.ui.theme.lyricsUnifiedFontFamily(),
        romanizedFontFamily = com.lastwave.app.ui.theme.lyricsUnifiedFontFamily(italic = true),
        romanizedFontStyle = FontStyle.Italic,
        activeFontWeight = FontWeight.Bold, inactiveFontWeight = FontWeight.SemiBold,
        lineHeightMultiplier = 1.28f, glowActiveWord = true, wordGlowRadiusPx = 20f,
        activeLineGlowRadiusPx = 10f, activeWordGlowAlpha = 0.9f,
        wordLiftEffect = true, romanizedTextAlpha = 0.68f, translatedTextAlpha = 0.50f,
        scrollAnchorFraction = 0.48f, scrollDurationMs = 520f,
        transitionDurationMs = 520, transitionEasing = FastOutSlowInEasing,
    )

    LyricsStyle.HANDWRITING -> LyricsThemeSpec(
        activeLineAlpha = 1f, previousLineAlpha = 0.34f, futureLineAlpha = 0.48f,
        futureAlphaFalloff = listOf(0.48f, 0.34f, 0.22f, 0.14f),
        blurPreviousLines = true, blurRadiusPx = 4f,
        activeLineScale = 1.02f, inactiveScaleFalloff = listOf(0.97f, 0.93f, 0.90f),
        useSpringForScale = true,
        fontFamily = com.lastwave.app.ui.theme.lyricsUnifiedFontFamily(italic = true),
        romanizedFontFamily = com.lastwave.app.ui.theme.lyricsUnifiedFontFamily(italic = true),
        romanizedFontStyle = FontStyle.Italic,
        activeFontWeight = FontWeight.SemiBold, inactiveFontWeight = FontWeight.Medium,
        lineHeightMultiplier = 1.36f, letterSpacing = 0.sp,
        // Word-timed providers use the shared karaoke mask plus a restrained
        // glow so the active handwritten word reads without washing out the line.
        glowActiveWord = true,
        wordGlowRadiusPx = 13f,
        activeLineGlowRadiusPx = 7f,
        activeWordGlowAlpha = 0.72f,
        wordGlideEffect = true, wordWobbleEffect = true,
        futureWordAlpha = 0.42f, passedWordAlpha = 1f,
        romanizedTextAlpha = 0.76f, translatedTextAlpha = 0.56f,
        scrollAnchorFraction = 0.50f, scrollDurationMs = 560f,
        transitionDurationMs = 560,
        transitionEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f),
    )

}

package com.lastwave.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsScriptFontTest {
    @Test fun scriptSelectionUsesTheBundledGoogleFaces() {
        assertEquals(LyricsFont.KALAM, scriptLyricsFont("Hindi नमस्ते"))
        assertEquals(LyricsFont.KALAM, scriptLyricsFont("Hello Việt Nam"))
        assertEquals(LyricsFont.CAVEAT, scriptLyricsFont("Привет"))
        assertEquals(LyricsFont.NANUM_PEN_SCRIPT, scriptLyricsFont("안녕하세요"))
        assertEquals(LyricsFont.YOMOGI, scriptLyricsFont("こんにちは漢字"))
        assertEquals(LyricsFont.ZCOOL_KUAILE, scriptLyricsFont("你好"))
        assertEquals(LyricsFont.MARHEY, scriptLyricsFont("مرحبا"))
        assertEquals(LyricsFont.SHANTELL_SANS, scriptLyricsFont("γειά"))
        assertEquals(LyricsFont.SRIRACHA, scriptLyricsFont("สวัสดี"))
        assertEquals(LyricsFont.NOTO_GURMUKHI, scriptLyricsFont("ਸਤ ਸ੍ਰੀ ਅਕਾਲ"))
        assertEquals(LyricsFont.NOTO_TAMIL, scriptLyricsFont("வணக்கம்"))
        assertEquals(LyricsFont.NOTO_TELUGU, scriptLyricsFont("నమస్కారం"))
        assertEquals(LyricsFont.NOTO_BENGALI, scriptLyricsFont("নমস্কাৰ"))
    }
}

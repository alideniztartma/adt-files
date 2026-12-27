package com.alideniz.adtfiles.ui

import androidx.compose.ui.graphics.Color
import com.alideniz.adtfiles.ui.theme.contrast
import com.alideniz.adtfiles.ui.theme.darkAdtColors
import com.alideniz.adtfiles.ui.theme.lightAdtColors
import org.junit.Assert.assertTrue
import org.junit.Test

class ContrastTest {
    private val accents = listOf(0xFF18B36B, 0xFFFF5A1F, 0xFF2F6BFF, 0xFF7A4DFF, 0xFFFF3D7F, 0xFFE5322D, 0xFF12A4A0, 0xFFF2B705).map { Color(it) }

    @Test fun yazilarOkunur() {
        for (a in accents) for (c in listOf(lightAdtColors(a), darkAdtColors(a), darkAdtColors(a, pureBlack = true))) {
            fun check(what: String, fg: Color, bg: Color, min: Float) =
                assertTrue("$what ${contrast(fg, bg)} (koyu=${c.isDark}, vurgu=$a)", contrast(fg, bg) >= min)
            check("yazı", c.ink, c.paper, 7f)
            check("ikincil", c.muted, c.paper, 4.5f)
            check("soluk", c.faint, c.paper, 4.5f)
            check("vurgu yazısı", c.accentText, c.paper, 4.5f)
            check("kartta vurgu yazısı", c.accentText, c.surface, 4.5f)
            check("simge kutusunda vurgu", c.accentText, c.accentSoft, 4.5f)
            check("kartta ikincil", c.muted, c.surface, 4.5f)
            check("mürekkepte vurgu", c.accentOnInk, c.ink, 4.5f)
            check("vurgu düğmesi", c.onAccent, c.accent, 3f)
        }
    }
}

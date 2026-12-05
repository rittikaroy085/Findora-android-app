package com.teamnebula.findora
import androidx.compose.ui.graphics.Color

/** The four Findora palettes, copied from themes.py. */
class Pal(val name: String, val dark: Boolean, val bg: Color, val bg2: Color, val text: Color, val muted: Color,
          val card: Color, val stroke: Color, val accent: Color, val accent2: Color, val field: Color)

private fun c(h: Long) = Color(0xFF000000 or h)

val PALS = listOf(
    Pal("Cream Violet", false, c(0xFBF6EC), c(0xF1E6CF), c(0x2A2140), c(0x6E6486), Color(0xB8FFFFFF), Color(0x2E7C3AED), c(0x7C3AED), c(0x0EA5E9), Color.White),
    Pal("Rose Sunset", false, c(0xFFF4F1), c(0xFFDDD2), c(0x3B1D2A), c(0x86606D), Color(0xB8FFFFFF), Color(0x2EE11D74), c(0xE11D74), c(0xF97316), Color.White),
    Pal("Mint Ocean", false, c(0xEFFAF6), c(0xCFEFE4), c(0x123A36), c(0x4F7A74), Color(0xB8FFFFFF), Color(0x330D9488), c(0x0D9488), c(0x2563EB), Color.White),
    Pal("Obsidian", true, c(0x090A0F), c(0x11131C), c(0xF4F2FF), c(0x9A96B5), Color(0x0DFFFFFF), Color(0x1FFFFFFF), c(0x8B5CF6), c(0x22D3EE), c(0x12131C)),
)

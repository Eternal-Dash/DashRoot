package com.dashroot.ui

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color

internal data class Palette(val bg: Color, val card: Color, val ink: Color, val sub: Color, val line: Color, val soft: Color, val inverse: Color)
internal val Light = Palette(Color(0xFFF3F3F1), Color.White, Color(0xFF181918), Color(0xFF656963), Color(0xFFE7E8E5), Color(0xFFF1F2EF), Color.White)
internal val Dark = Palette(Color(0xFF111211), Color(0xFF202220), Color(0xFFF4F5F1), Color(0xFFA6AAA4), Color(0xFF383B38), Color(0xFF2B2D2B), Color(0xFF151615))
internal val LocalPalette = staticCompositionLocalOf { Light }
internal val P: Palette @Composable get() = LocalPalette.current

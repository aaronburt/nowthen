package uk.co.aaronburt.nowthen.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Tether's navy and orange. */
data class Palette(
    val ink: Color, val muted: Color, val line: Color, val divider: Color,
    val primary: Color, val onPrimary: Color, val page: Color, val card: Color, val chip: Color,
    val cord: Color, val red: Color, val header: Color, val onHeader: Color, val headerMuted: Color,
)

private val light = Palette(
    ink = Color(0xFF17212B), muted = Color(0xFF576573), line = Color(0xFF8895A1), divider = Color(0xFFDFE4E9),
    primary = Color(0xFF17324D), onPrimary = Color.White, page = Color.White, card = Color(0xFFF4F6F8), chip = Color(0xFFE3EAF1),
    cord = Color(0xFFE5622E), red = Color(0xFFB23A17),
    header = Color(0xFF12263A), onHeader = Color(0xFFF4F6F8), headerMuted = Color(0xFFA9BCCF),
)
private val dark = Palette(
    ink = Color(0xFFEDF1F5), muted = Color(0xFFA6B3C0), line = Color(0xFF7F8D9A), divider = Color(0xFF384450),
    primary = Color(0xFFFF8A57), onPrimary = Color(0xFF17212B), page = Color(0xFF242C35), card = Color(0xFF1D252D), chip = Color(0xFF33404D),
    cord = Color(0xFFFF7A45), red = Color(0xFFFF9C8E),
    header = Color(0xFF1A3048), onHeader = Color(0xFFEDF1F5), headerMuted = Color(0xFFA9BCCF),
)

val LocalPalette = staticCompositionLocalOf { light }
val palette: Palette @Composable get() = LocalPalette.current

@Composable
fun NowThenTheme(isDark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val p = if (isDark) dark else light
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    MaterialTheme(
        colorScheme = base.copy(
            primary = p.primary, onPrimary = p.onPrimary, primaryContainer = p.chip, onPrimaryContainer = p.ink,
            secondary = p.primary, onSecondary = p.onPrimary, secondaryContainer = p.chip, onSecondaryContainer = p.ink,
            tertiary = p.primary, onTertiary = p.onPrimary, tertiaryContainer = p.chip, onTertiaryContainer = p.ink,
            background = p.page, onBackground = p.ink, surface = p.page, onSurface = p.ink, surfaceVariant = p.card,
            onSurfaceVariant = p.muted, outline = p.line, outlineVariant = p.divider, error = p.red,
            surfaceContainerLowest = p.page, surfaceContainerLow = p.page, surfaceContainer = p.page,
            surfaceContainerHigh = p.page, surfaceContainerHighest = p.chip,
        ),
    ) { CompositionLocalProvider(LocalPalette provides p, content = content) }
}

object Type {
    val display = TextStyle(fontSize = 28.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
    val bar = TextStyle(fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
    val section = TextStyle(fontSize = 20.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold)
    val group = TextStyle(fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold)
    val item = TextStyle(fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium)
    val body = TextStyle(fontSize = 16.sp, lineHeight = 22.sp)
    val small = TextStyle(fontSize = 14.sp, lineHeight = 19.sp)
    val note = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
    val button = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold)
    val mono = TextStyle(fontSize = 13.sp, lineHeight = 19.sp, fontFamily = FontFamily.Monospace)
}

object Icons {
    private fun stroke(name: String, vararg paths: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            paths.forEach {
                addPath(
                    addPathNodes(it), stroke = SolidColor(Color.Black), strokeLineWidth = 2f,
                    strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()

    private fun ring(x: Float, y: Float, r: Float) = "M${x - r},${y}a$r,$r 0,1 1,${2 * r} 0a$r,$r 0,1 1,${-2 * r} 0"

    val back = stroke("back", "M19 12H5M11 6l-6 6 6 6")
    val close = stroke("close", "M6 6l12 12M18 6L6 18")
    val up = stroke("up", "M6 15l6-6 6 6")
    val down = stroke("down", "M6 9l6 6 6-6")
    val next = stroke("next", "M9 6l6 6-6 6")
    val plus = stroke("plus", "M12 5v14M5 12h14")
    val history = stroke("history", ring(12f, 12f, 8.5f), "M12 7.5V12l3 2")
    val setup = stroke("setup", "M4 8h9M19 8h1M4 16h1M11 16h9", ring(16f, 8f, 2.6f), ring(8f, 16f, 2.6f))
    val rules = stroke("rules", "M5 16C6 4 18 4 19 12.5", ring(5f, 16.5f, 1.6f), ring(5f, 16.5f, 2.2f), ring(19f, 16f, 2.6f))
    val done = stroke("done", "M8 12.5l2.7 2.6L16 9.5")
    val failed = stroke("failed", "M12 7.5v5.5M12 16.4v.1")
    val waiting = stroke("waiting", ring(12f, 12f, 8f), "M12 8v4l2.5 1.5")
    val skipped = stroke("skipped", ring(12f, 12f, 8f), "M9 12h6")
}

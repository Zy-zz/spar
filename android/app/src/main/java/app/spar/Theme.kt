package app.spar

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 设计规范：DESIGN.md「编辑式账本」。UI 代码只通过这里的 token 取色、取字号、取圆角。 */
@Immutable
data class LedgerColors(
    val paper: Color,
    val card: Color,
    val field: Color,
    val ink: Color,
    val muted: Color,
    val faint: Color,
    val rule: Color,
    val accent: Color,
    val seal: Color,
    val sealSoft: Color,
    val paw: Color,
    val pawSelected: Color,
    val onInk: Color,
    /** Toast 等 ink 底上的强调色：取相反外观的 accent。 */
    val inkAccent: Color,
    /** 浮层阴影色。 */
    val shadow: Color,
    val dark: Boolean,
)

private val LightAccent = Color(0xFF1D3A8A)
private val DarkAccent = Color(0xFF9BB4FF)
private val LightSeal = Color(0xFFB83B28)
private val DarkSeal = Color(0xFFFF8A75)
private val LightPaw = Color(0xFFE87A90)
private val DarkPaw = Color(0xFFF497AA)
private val LightPawSelected = Color(0xFFD14767)
private val DarkPawSelected = Color(0xFFF26D8A)

val LightLedgerColors = LedgerColors(
    paper = Color(0xFFF6F3EC), card = Color(0xFFFDFBF7), field = Color(0xFFECE8DF),
    ink = Color(0xFF181715), muted = Color(0xFF6B6860), faint = Color(0xFFA39E93), rule = Color(0xFFDDD7CB),
    accent = LightAccent, seal = LightSeal, sealSoft = LightSeal.copy(alpha = .12f), paw = LightPaw, pawSelected = LightPawSelected,
    onInk = Color(0xFFF6F3EC), inkAccent = DarkAccent, shadow = Color(0xFF181715).copy(alpha = .14f), dark = false,
)

val DarkLedgerColors = LedgerColors(
    paper = Color(0xFF121213), card = Color(0xFF1B1B1E), field = Color(0xFF252529),
    ink = Color(0xFFF2EFE9), muted = Color(0xFF9E9B94), faint = Color(0xFF66635D), rule = Color(0xFF2D2C31),
    accent = DarkAccent, seal = DarkSeal, sealSoft = DarkSeal.copy(alpha = .16f), paw = DarkPaw, pawSelected = DarkPawSelected,
    // 深色下 ink 为浅色，浅色阴影会发光，因此阴影改用黑色。
    onInk = Color(0xFF121213), inkAccent = LightAccent, shadow = Color.Black.copy(alpha = .42f), dark = true,
)

val LocalLedgerColors = staticCompositionLocalOf { LightLedgerColors }

object Ledger {
    val colors: LedgerColors
        @Composable @ReadOnlyComposable get() = LocalLedgerColors.current
}

object LedgerType {
    private val serif = FontFamily.Serif
    val display = TextStyle(fontFamily = serif, fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.SemiBold)
    val numeral = TextStyle(fontFamily = serif, fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Normal)
    val title = TextStyle(fontFamily = serif, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold)
    val heading = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val headline = TextStyle(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
    val catalogueTitle = TextStyle(fontFamily = serif, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
    val body = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal)
    val callout = TextStyle(fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Normal)
    val caption = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Normal)
    val label = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
    val mono = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum")
}

object Space {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
    /** 页面水平边距。 */
    val page = l
}

object Radius {
    val sm = 8.dp
    val md = 14.dp
    val lg = 22.dp
    val Small = RoundedCornerShape(sm)
    val Card = RoundedCornerShape(md)
    val Large = RoundedCornerShape(lg)
    val Sheet = RoundedCornerShape(topStart = lg, topEnd = lg)
    val Chop = RoundedCornerShape(3.dp)
    val Plaque = RoundedCornerShape(6.dp)
    val Pill = RoundedCornerShape(percent = 50)
}

object LedgerStroke {
    /** 卡片描边 1px。 */
    val card = 1.dp
    /** 列表内部分隔 0.5px。 */
    val hairline = 0.5.dp
}

/** 浮层阴影：y 6 / blur 18 / ink 14%。只用于 FAB、Toast、地图浮钮与气泡。 */
fun Modifier.floatingShadow(color: Color, corner: Dp) = drawBehind {
    drawIntoCanvas { canvas ->
        val paint = Paint().asFrameworkPaint().apply {
            isAntiAlias = true
            this.color = android.graphics.Color.TRANSPARENT
            setShadowLayer(9.dp.toPx(), 0f, 6.dp.toPx(), color.toArgb())
        }
        val r = corner.toPx().coerceAtMost(size.minDimension / 2)
        canvas.nativeCanvas.drawRoundRect(0f, 0f, size.width, size.height, r, r, paint)
    }
}

@Composable
fun LedgerTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val c = if (dark) DarkLedgerColors else LightLedgerColors
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(
        primary = c.accent, onPrimary = c.onInk, primaryContainer = c.field, onPrimaryContainer = c.ink,
        secondary = c.muted, onSecondary = c.paper, secondaryContainer = c.field, onSecondaryContainer = c.ink,
        tertiary = c.seal, onTertiary = c.onInk,
        background = c.paper, onBackground = c.ink,
        surface = c.paper, onSurface = c.ink, surfaceVariant = c.field, onSurfaceVariant = c.muted,
        surfaceTint = Color.Transparent, inverseSurface = c.ink, inverseOnSurface = c.onInk, inversePrimary = c.inkAccent,
        surfaceBright = c.card, surfaceDim = c.field,
        surfaceContainerLowest = c.card, surfaceContainerLow = c.card, surfaceContainer = c.card,
        surfaceContainerHigh = c.card, surfaceContainerHighest = c.field,
        outline = c.rule, outlineVariant = c.rule,
        error = c.seal, onError = c.onInk, errorContainer = c.sealSoft, onErrorContainer = c.seal,
        scrim = Color.Black,
    )
    val type = Typography(
        displayLarge = LedgerType.display, displayMedium = LedgerType.display, displaySmall = LedgerType.numeral,
        headlineLarge = LedgerType.display, headlineMedium = LedgerType.title, headlineSmall = LedgerType.title,
        titleLarge = LedgerType.heading, titleMedium = LedgerType.headline, titleSmall = LedgerType.callout,
        bodyLarge = LedgerType.body, bodyMedium = LedgerType.callout, bodySmall = LedgerType.caption,
        labelLarge = LedgerType.callout.copy(fontWeight = FontWeight.Medium), labelMedium = LedgerType.caption,
        labelSmall = LedgerType.label,
    )
    CompositionLocalProvider(LocalLedgerColors provides c) {
        MaterialTheme(colorScheme = scheme, typography = type, content = content)
    }
}

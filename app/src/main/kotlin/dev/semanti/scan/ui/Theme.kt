package dev.semanti.scan.ui

import android.app.Activity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import dev.semanti.scan.R
import dev.semanti.scan.core.vehicle.Brand

/*
 * 모습의 규칙
 *  - 바탕은 색기 없는 옅은 회색, 글과 표는 그 위의 흰 판(cell). 색은 누르는 것과 고른 것에만 써요.
 *  - 강조색은 차량 브랜드색 그대로. 차를 모르면 의미부여증 핑크.
 *  - 고장은 빨강, 주의는 주황, 정상은 초록, 응답 없음은 회색. 브랜드가 바뀌어도 이 네 가지는 안 바뀌어요.
 *  - 그림자와 테두리 대신 밝기 차이로 나눠요.
 */

/** 차량 브랜드 → 강조색 */
fun seedFor(b: Brand): Color = when (b) {
    Brand.KIA -> Color(0xFF05141F); Brand.HYUNDAI -> Color(0xFF002C5F); Brand.GENESIS -> Color(0xFFA36B4F)
    Brand.CHEVROLET -> Color(0xFFCD9834); Brand.RENAULT_KOREA -> Color(0xFFFFCC33); Brand.KGM -> Color(0xFF3C3C3C)
    Brand.BMW -> Color(0xFF1C69D4); Brand.MERCEDES -> Color(0xFF8E9499); Brand.AUDI -> Color(0xFFBB0A30)
    Brand.VOLKSWAGEN -> Color(0xFF001E50); Brand.TOYOTA, Brand.LEXUS -> Color(0xFFEB0A1E); Brand.HONDA -> Color(0xFFCC0000)
    Brand.TESLA -> Color(0xFFE82127); Brand.FORD -> Color(0xFF003478); Brand.VOLVO -> Color(0xFF1C3F6E); Brand.PORSCHE -> Color(0xFFD5001C)
    else -> Color(0xFFF1055A)   // 기본: 의미부여증 핑크
}

private fun contrast(a: Color, b: Color): Float { val x = a.luminance() + 0.05f; val y = b.luminance() + 0.05f; return if (x > y) x / y else y / x }
private fun Color.over(base: Color, a: Float) = copy(alpha = a).compositeOver(base)

/** 강조색 하나로 앱 전체 색 만들기 */
internal fun schemeOf(seed: Color, dark: Boolean): ColorScheme {
    val tone = dynamicColorScheme(seed, dark, false, style = PaletteStyle.TonalSpot)
    val gray = dynamicColorScheme(seed, dark, false, style = PaletteStyle.Neutral)
    val page = if (dark) Color(0xFF111214) else Color(0xFFF3F3F5)
    val cell = if (dark) Color(0xFF1D1E21) else Color.White
    // 브랜드색 그대로 쓰되, 어두운 화면에선 글자가 읽힐 만큼만 밝게 올려요. 그래도 안 되는 색(노랑·은색, 어두운 화면의 남색)은 톤을 맞춘 색으로
    val main = if (dark) (0..6).map { lerp(seed, Color.White, it * 0.05f) }.firstOrNull { contrast(it, cell) >= 4.4f } ?: tone.primary
        else if (contrast(seed, Color.White) >= 4f) seed else tone.primary
    val onMain = if (contrast(Color.White, main) >= 3.4f) Color.White else tone.onPrimary
    return tone.copy(
        primary = main, onPrimary = onMain, primaryContainer = main.over(cell, if (dark) 0.26f else 0.11f), onPrimaryContainer = if (dark) lerp(main, Color.White, 0.55f) else lerp(main, Color.Black, 0.25f),
        secondary = gray.secondary, secondaryContainer = if (dark) Color(0xFF2B2C30) else Color(0xFFE7E7EA), onSecondaryContainer = gray.onSurface,
        tertiary = if (dark) Color(0xFFFFB868) else Color(0xFF9A5B00), onTertiary = if (dark) Color(0xFF482900) else Color.White,
        tertiaryContainer = if (dark) Color(0xFF5A3A08) else Color(0xFFFFE6C2), onTertiaryContainer = if (dark) Color(0xFFFFDDB5) else Color(0xFF5B3500),
        background = page, onBackground = gray.onSurface, surface = page, onSurface = gray.onSurface, onSurfaceVariant = gray.onSurfaceVariant, surfaceVariant = if (dark) Color(0xFF2B2C30) else Color(0xFFE7E7EA),
        surfaceContainerLowest = cell, surfaceContainerLow = if (dark) Color(0xFF1D1E21) else Color(0xFFF8F8F9), surfaceContainer = if (dark) Color(0xFF232427) else Color(0xFFEDEDF0),
        surfaceContainerHigh = if (dark) Color(0xFF2B2C30) else Color(0xFFE7E7EA), surfaceContainerHighest = if (dark) Color(0xFF35363B) else Color(0xFFDEDEE2),
        outline = gray.outline, outlineVariant = if (dark) Color(0xFF3A3B40) else Color(0xFFD9D9DE), surfaceTint = Color.Transparent,
    )
}

val ColorScheme.isDark: Boolean get() = surface.luminance() < 0.5f
/** 글과 표가 놓이는 흰 판(어두운 화면에선 바탕보다 한 단계 밝은 회색) */
val ColorScheme.cell: Color get() = surfaceContainerLowest
/** 정상 */
val ColorScheme.ok: Color get() = if (isDark) Color(0xFF79DB8F) else Color(0xFF12733A)
val ColorScheme.okContainer: Color get() = if (isDark) Color(0xFF123D22) else Color(0xFFD6F3DE)

/** 흰 판 위에 있는지. 흰 판 위에서는 표의 줄과 입력칸이 회색이 돼요 */
val LocalOnCell = compositionLocalOf { false }
/** 표의 줄이 놓일 색 */
val rowColor: Color @Composable get() = MaterialTheme.colorScheme.let { if (LocalOnCell.current) it.surface else it.cell }

private val PRETENDARD = FontFamily(Font(R.font.pretendard_regular), Font(R.font.pretendard_semibold, FontWeight.SemiBold), Font(R.font.pretendard_bold, FontWeight.Bold))
// 한글이 줄 끝에서 "봐 / 요." 처럼 쪼개지지 않게, 되는 기기에서는 낱말 단위로 줄을 바꿔요
private val WORDS = LineBreak(LineBreak.Strategy.HighQuality, LineBreak.Strictness.Normal, LineBreak.WordBreak.Phrase)
/** tnum: 숫자 너비가 모두 같아서 실시간 값이 바뀌어도 줄이 흔들리지 않아요 */
private fun t(size: Double, line: Int, w: FontWeight = FontWeight.Normal, gap: Double = 0.0) = TextStyle(fontFamily = PRETENDARD, fontSize = size.sp, lineHeight = line.sp, fontWeight = w, letterSpacing = gap.sp, lineBreak = WORDS, fontFeatureSettings = "tnum")
private val S = FontWeight.SemiBold; private val B = FontWeight.Bold
private val TYPE = Typography(
    displayLarge = t(56.0, 64, B, -1.2), displayMedium = t(44.0, 52, B, -1.0), displaySmall = t(34.0, 42, B, -0.8),
    headlineLarge = t(30.0, 38, B, -0.7), headlineMedium = t(26.0, 34, B, -0.6), headlineSmall = t(23.0, 31, B, -0.5),
    titleLarge = t(20.0, 28, S, -0.4), titleMedium = t(16.5, 24, S, -0.2), titleSmall = t(14.5, 21, S, -0.1),
    bodyLarge = t(16.0, 24, gap = -0.2), bodyMedium = t(14.5, 21, gap = -0.1), bodySmall = t(12.5, 18),
    labelLarge = t(14.0, 20, S, -0.1), labelMedium = t(12.5, 17, S), labelSmall = t(11.5, 15),
)
private val SHAPES = Shapes(extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(22.dp), extraLarge = RoundedCornerShape(28.dp))

/** 상태 표시줄·아래 줄 글자색을 바탕 밝기에 맞추기 */
private fun bars(w: android.view.Window?, v: android.view.View, dark: Boolean) { w?.let { WindowCompat.getInsetsController(it, v).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark } } }

/** 화면을 가득 채우는 창: 상태 표시줄 자리가 어둡게 깔리지 않게 하고 글자색도 바탕에 맞춰요 */
@Composable
fun DialogBars() { val v = LocalView.current; val dark = MaterialTheme.colorScheme.isDark
    SideEffect { (v.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.let { it.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND); bars(it, v, dark) } } }

@Composable
fun ScanTheme(brand: Brand, darkMode: String, content: @Composable () -> Unit) {
    val dark = when (darkMode) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val s = remember(brand, dark) { schemeOf(seedFor(brand), dark) }
    // 차를 알아보면 강조색만 스르르 바뀌어요
    val main by animateColorAsState(s.primary, tween(500), label = "main"); val soft by animateColorAsState(s.primaryContainer, tween(500), label = "soft")
    // 상태 표시줄 글자색: 앱의 밝기 설정을 따라요
    val view = LocalView.current
    if (!view.isInEditMode) SideEffect { bars((view.context as? Activity)?.window, view, dark) }
    MaterialTheme(colorScheme = s.copy(primary = main, primaryContainer = soft), shapes = SHAPES, typography = TYPE, content = content)
}

package dev.semanti.scan.ui

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import dev.semanti.scan.core.vehicle.Brand

/*
 * 모습의 규칙: 머티리얼 3 를 그대로 따라요. 여기서 정하는 것은 색의 씨앗뿐이에요.
 *  - 색: 차량 브랜드색을 씨앗으로 만든 색 역할(primary, secondaryContainer, surfaceContainer …)만 써요. 화면에서 색 값을 직접 적지 않아요.
 *  - 모서리와 글자 크기·굵기: 머티리얼 3 기본 척도. 글꼴은 기기 글꼴.
 *  - 부품: 앱 바 · 탭 · 칩 · 카드 · 목록 · FAB · 대화창 · 입력칸 모두 라이브러리의 기본 부품. 여러 화면이 같이 쓰는 묶음은 Skin.kt 와 Shell.kt 에.
 *  - 고장은 error, 주의는 tertiary(주황 씨앗), 정상은 확장 색 ok. 브랜드가 바뀌어도 이 셋은 안 바뀌어요.
 */

/** 차량 브랜드 → 색의 씨앗 */
fun seedFor(b: Brand): Color = when (b) {
    Brand.KIA -> Color(0xFF05141F); Brand.HYUNDAI -> Color(0xFF002C5F); Brand.GENESIS -> Color(0xFFA36B4F)
    Brand.CHEVROLET -> Color(0xFFCD9834); Brand.RENAULT_KOREA -> Color(0xFFFFCC33); Brand.KGM -> Color(0xFF3C3C3C)
    Brand.BMW -> Color(0xFF1C69D4); Brand.MERCEDES -> Color(0xFF8E9499); Brand.AUDI -> Color(0xFFBB0A30)
    Brand.VOLKSWAGEN -> Color(0xFF001E50); Brand.TOYOTA, Brand.LEXUS -> Color(0xFFEB0A1E); Brand.HONDA -> Color(0xFFCC0000)
    Brand.TESLA -> Color(0xFFE82127); Brand.FORD -> Color(0xFF003478); Brand.VOLVO -> Color(0xFF1C3F6E); Brand.PORSCHE -> Color(0xFFD5001C)
    else -> Color(0xFFF1055A)   // 기본: 의미부여증 핑크
}
private val CAUTION = Color(0xFFF59E0B)

/**
 * 색 역할 만들기. primary 는 브랜드색을 살리는 '색 맞춤(Fidelity)', tertiary 는 주의(주황 씨앗), 나머지 secondary · 면 · 글자는 색기를 뺀 중립(Neutral).
 * 브랜드색이 고른 줄과 바탕까지 물들이면 고장 빨강과 주의 주황이 묻혀서 그래요.
 */
internal fun schemeOf(seed: Color, dark: Boolean): ColorScheme {
    fun make(c: Color, s: PaletteStyle) = dynamicColorScheme(c, dark, false, style = s)
    val brand = make(seed, PaletteStyle.Fidelity); val n = make(seed, PaletteStyle.Neutral); val caution = make(CAUTION, PaletteStyle.TonalSpot)
    // 거의 검은 남색(기아·현대)이나 은색(벤츠)은 글자색으로 쓰면 보통 글이나 꺼진 글처럼 보여요. 누르는 글자는 같은 색상의 기본 채도(TonalSpot)로, FAB 같은 면은 브랜드색 그대로
    fun tint(c: Color) = maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue)
    val ink = if (tint(seed) > 0.03f && (seed.luminance() < 0.06f || tint(seed) < 0.06f)) dynamicColorScheme(seedColor = seed, isDark = dark, isAmoled = false, style = PaletteStyle.TonalSpot) else brand
    val face = if (dark) ink else brand; val lum = face.primaryContainer.luminance()   // 어두운 화면에서 검은 남색 단추는 바탕에 묻혀요
    return n.copy(
        primary = ink.primary, onPrimary = ink.onPrimary, inversePrimary = ink.inversePrimary, surfaceTint = ink.surfaceTint,
        primaryContainer = face.primaryContainer, onPrimaryContainer = if (1.05f / (lum + 0.05f) >= 4.5f) Color.White else face.onPrimaryContainer,
        tertiary = caution.primary, onTertiary = caution.onPrimary, tertiaryContainer = caution.primaryContainer, onTertiaryContainer = caution.onPrimaryContainer,
    )
}

val ColorScheme.isDark: Boolean get() = surface.luminance() < 0.5f
/** 확장 색 '정상'(초록 씨앗의 톤 40·90·10, 어두운 화면은 80·30·90) */
val ColorScheme.ok: Color get() = if (isDark) Color(0xFF90D889) else Color(0xFF276C2B)
val ColorScheme.okContainer: Color get() = if (isDark) Color(0xFF075315) else Color(0xFFABF5A3)
val ColorScheme.onOkContainer: Color get() = if (isDark) Color(0xFFABF5A3) else Color(0xFF002204)

/** 화면 가장자리 여백: 휴대전화 16dp, 태블릿 24dp */
val EDGE: Dp @Composable @ReadOnlyComposable get() = if (narrowWindow) 16.dp else 24.dp

// 창 크기 갈래는 머티리얼 3 의 경계(가로 600·840, 세로 480)를 그대로 써요. 기기가 아니라 지금 창의 크기라서 화면 분할에서도 맞아요
/** 휴대전화 세로만큼 좁은 창 */
val narrowWindow: Boolean @Composable @ReadOnlyComposable get() = LocalConfiguration.current.screenWidthDp < 600
/** 휴대전화 가로나 화면 분할처럼 세로가 짧은 창 */
val shortWindow: Boolean @Composable @ReadOnlyComposable get() = LocalConfiguration.current.screenHeightDp < 480
/** 목록과 상세를 나란히 둘 수 있는 창 */
val twoPane: Boolean @Composable @ReadOnlyComposable get() = LocalConfiguration.current.screenWidthDp.let { it >= 840 || it >= 600 && shortWindow }

/** 기기에서 키운 글씨 배율. dp 로 정해 둔 자리(표의 칸 너비 등)에 곱해서 글씨와 같이 커지게 해요 */
val textScale: Float @Composable @ReadOnlyComposable get() = LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
/** 표의 칸 너비 */
@Composable @ReadOnlyComposable fun col(n: Int): Dp = n.dp * textScale
/** 아이콘 카드의 칸 수. 좁은 폰에서 글씨를 키우면 이름이 낱말 가운데서 끊기지 않게 두 칸으로 줄여요 */
@Composable @ReadOnlyComposable fun tileCols(n: Int): Int = if (narrowWindow && LocalDensity.current.fontScale > 1.15f) 2 else n
/** 창은 넓어도 상세 카드와 나눠 써서 이 칸은 좁은지(휴대전화를 눕혔을 때) */
val LocalTight = compositionLocalOf { false }
val narrowPane: Boolean @Composable @ReadOnlyComposable get() = narrowWindow || LocalTight.current
/** 좁은 폰에서 글씨까지 크게 쓰거나 칸이 반으로 나뉘면 표를 여러 칸으로 나눌 수 없어요. 그때는 두 줄로 쌓아요 */
val stackRows: Boolean @Composable @ReadOnlyComposable get() = LocalTight.current || narrowWindow && LocalDensity.current.fontScale > 1.25f

/** 높이가 정해진 앱 바와 기능키의 글자는 조금만 커져요(안드로이드 기본 아래 바와 같은 방식). 두 배로 키우면 이름이 잘려요 */
@Composable
fun BarText(max: Float, content: @Composable () -> Unit) { val d = LocalDensity.current; CompositionLocalProvider(LocalDensity provides Density(d.density, minOf(d.fontScale, max)), content = content) }
/** 카드나 대화창 안인지. 안에서는 목록과 글의 좌우 여백이 달라져요 */
val LocalOnCell = compositionLocalOf { false }
/** 글 사이에 낀 표: 옆 여백 없이 글과 줄을 맞춰요 */
val LocalFlush = compositionLocalOf { false }

/** 화면 검사가 다른 기기의 글꼴로 그려 볼 때만 꽂아요. 앱에서는 늘 null(기기 글꼴) */
internal var fontProbe: androidx.compose.ui.text.font.FontFamily? = null

// 크기 · 줄 높이 · 굵기는 기본 척도 그대로. 자간만 0 으로 둬요(한글은 벌리면 낱말이 흩어져 보여요)
private val TYPE by lazy { Typography().run {
    fun TextStyle.ko() = copy(letterSpacing = 0.sp, fontFamily = fontProbe ?: fontFamily)
    copy(displayLarge.ko(), displayMedium.ko(), displaySmall.ko(), headlineLarge.ko(), headlineMedium.ko(), headlineSmall.ko(), titleLarge.ko(), titleMedium.ko(), titleSmall.ko(),
        bodyLarge.ko(), bodyMedium.ko(), bodySmall.ko(), labelLarge.ko(), labelMedium.ko(), labelSmall.ko())
} }

/** 상태 표시줄·아래 줄 글자색을 바탕 밝기에 맞추기 */
private fun bars(w: android.view.Window?, v: android.view.View, dark: Boolean) { w?.let { WindowCompat.getInsetsController(it, v).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark } } }

/** 화면을 가득 채우는 창: 상태 표시줄 자리가 어둡게 깔리지 않게 하고 글자색도 바탕에 맞춰요. 열 때는 아래에서 올라오고 닫을 때는 내려가요 */
@Composable
fun DialogBars() { val v = LocalView.current; val dark = MaterialTheme.colorScheme.isDark
    SideEffect { (v.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.let { it.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND); bars(it, v, dark)
        if (it.attributes.windowAnimations != dev.semanti.scan.R.style.FullDialogMotion) it.setWindowAnimations(dev.semanti.scan.R.style.FullDialogMotion) } } }

@Composable
fun ScanTheme(brand: Brand, darkMode: String, content: @Composable () -> Unit) {
    val dark = when (darkMode) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val s = remember(brand, dark) { schemeOf(seedFor(brand), dark) }
    // 상태 표시줄 글자색: 앱의 밝기 설정을 따라요
    val view = LocalView.current
    if (!view.isInEditMode) SideEffect { bars((view.context as? Activity)?.window, view, dark) }
    MaterialTheme(colorScheme = s, typography = TYPE, content = content)
}

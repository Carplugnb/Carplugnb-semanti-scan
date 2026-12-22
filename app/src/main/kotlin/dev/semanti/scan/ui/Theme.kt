package dev.semanti.scan.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.LineBreak
import com.materialkolor.DynamicMaterialTheme
import dev.semanti.scan.core.vehicle.Brand

private fun r(dp: Int) = androidx.compose.foundation.shape.RoundedCornerShape(androidx.compose.ui.unit.Dp(dp.toFloat()))

/** 차량 브랜드 → Material 3 시드 색. 시드 하나로 버튼·컨테이너 색 전체가 톤에 맞춰 만들어져요. */
fun seedFor(b: Brand): Color = when (b) {
    Brand.KIA -> Color(0xFF05141F); Brand.HYUNDAI -> Color(0xFF002C5F); Brand.GENESIS -> Color(0xFFA36B4F)
    Brand.CHEVROLET -> Color(0xFFCD9834); Brand.RENAULT_KOREA -> Color(0xFFFFCC33); Brand.KGM -> Color(0xFF3C3C3C)
    Brand.BMW -> Color(0xFF1C69D4); Brand.MERCEDES -> Color(0xFF8E9499); Brand.AUDI -> Color(0xFFBB0A30)
    Brand.VOLKSWAGEN -> Color(0xFF001E50); Brand.TOYOTA, Brand.LEXUS -> Color(0xFFEB0A1E); Brand.HONDA -> Color(0xFFCC0000)
    Brand.TESLA -> Color(0xFFE82127); Brand.FORD -> Color(0xFF003478); Brand.VOLVO -> Color(0xFF1C3F6E); Brand.PORSCHE -> Color(0xFFD5001C)
    else -> Color(0xFFF1055A)   // 기본: 의미부여증 핑크
}

/** 한글이 줄 끝에서 "봐 / 요." 처럼 쪼개지지 않게, 되는 기기에서는 낱말 단위로 줄을 바꿔요 */
private val TYPE = androidx.compose.material3.Typography().run {
    val lb = LineBreak(LineBreak.Strategy.HighQuality, LineBreak.Strictness.Normal, LineBreak.WordBreak.Phrase)
    copy(bodyLarge = bodyLarge.copy(lineBreak = lb), bodyMedium = bodyMedium.copy(lineBreak = lb), bodySmall = bodySmall.copy(lineBreak = lb), titleMedium = titleMedium.copy(lineBreak = lb), titleLarge = titleLarge.copy(lineBreak = lb))
}

@Composable
fun ScanTheme(brand: Brand, darkMode: String, content: @Composable () -> Unit) {
    val dark = when (darkMode) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    DynamicMaterialTheme(seedColor = seedFor(brand), useDarkTheme = dark, animate = true, content = content, typography = TYPE,
        shapes = androidx.compose.material3.Shapes(extraSmall = r(3), small = r(4), medium = r(6), large = r(8), extraLarge = r(12)))
}

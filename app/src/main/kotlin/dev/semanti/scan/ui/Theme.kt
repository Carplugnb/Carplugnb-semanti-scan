package dev.semanti.scan.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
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

@Composable
fun ScanTheme(brand: Brand, darkMode: String, content: @Composable () -> Unit) {
    val dark = when (darkMode) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    DynamicMaterialTheme(seedColor = seedFor(brand), useDarkTheme = dark, animate = true, content = content,
        shapes = androidx.compose.material3.Shapes(extraSmall = r(3), small = r(4), medium = r(6), large = r(8), extraLarge = r(12)))
}

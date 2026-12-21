package dev.semanti.scan.ui

import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.semanti.scan.core.obd.Abbrev
import dev.semanti.scan.core.obd.Units
import dev.semanti.scan.core.util.ShopCalc

/** 유틸리티(지스캔 유틸리티 메뉴): 단위 변환 · 정비 계산기 · 약어 사전 */
@Composable
fun UtilityScreen() {
    var tab by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 900.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf("단위 변환", "계산기", "약어 사전").forEachIndexed { i, l -> SegmentedButton(selected = tab == i, onClick = { tab = i }, shape = SegmentedButtonDefaults.itemShape(i, 3), icon = {}) { Text(l, maxLines = 1) } }
        }
        when (tab) { 0 -> UnitConverter(); 1 -> Calculators(); else -> AbbrevDict() }
    }
}

@Composable
private fun Box(title: String, content: @Composable () -> Unit) = Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(title, style = MaterialTheme.typography.titleMedium); content() }
}

@Composable
private fun Num(label: String, v: String, set: (String) -> Unit, m: Modifier = Modifier.width(160.dp)) =
    OutlinedTextField(v, { set(it.filter { c -> c.isDigit() || c == '.' || c == '-' }) }, label = { Text(label) }, singleLine = true, modifier = m)

private fun f(v: Double) = if (v.isInfinite() || v.isNaN()) "—" else if (kotlin.math.abs(v) >= 1000) "%,.1f".format(v) else "%.4g".format(v)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnitConverter() {
    var from by remember { mutableStateOf("kPa") }
    var v by remember { mutableStateOf("100") }
    Box("단위 변환") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Units.ALL.forEach { u -> FilterChip(selected = from == u, onClick = { from = u }, label = { Text(u) }) } }
        Num("값 ($from)", v, { v = it })
        v.toDoubleOrNull()?.let { x -> Units.options(from).filter { it != from }.forEach { to -> Row { Text("$to", Modifier.width(80.dp)); Text(f(Units.convert(x, from, to)), fontWeight = FontWeight.SemiBold) } } }
        Text("토크(kgf·m↔Nm)·타이어 공기압(psi↔kPa)처럼 정비지침서와 공구 단위가 다를 때 써요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Calculators() {
    var vv by remember { mutableStateOf("12") }; var ii by remember { mutableStateOf("") }; var rr by remember { mutableStateOf("4") }
    Box("옴의 법칙 (두 칸만 채우세요)") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Num("전압 V", vv, { vv = it }); Num("전류 A", ii, { ii = it }); Num("저항 Ω", rr, { rr = it }) }
        val res = runCatching { ShopCalc.ohm(vv.toDoubleOrNull(), ii.toDoubleOrNull(), rr.toDoubleOrNull()) }
        Text(res.getOrNull()?.entries?.joinToString("   ") { "${f(it.value)} ${it.key}" } ?: (res.exceptionOrNull()?.message ?: ""), fontWeight = FontWeight.SemiBold)
    }
    var rs by remember { mutableStateOf("100, 100") }
    Box("병렬 · 직렬 저항") {
        OutlinedTextField(rs, { rs = it }, label = { Text("저항들 Ω (쉼표로)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        val list = rs.split(',', ' ').mapNotNull { it.trim().toDoubleOrNull() }
        Text(runCatching { "병렬 ${f(ShopCalc.parallel(list))} Ω   ·   직렬 ${f(ShopCalc.series(list))} Ω" }.getOrElse { it.message ?: "" }, fontWeight = FontWeight.SemiBold)
    }
    var hz by remember { mutableStateOf("50") }; var on by remember { mutableStateOf("") }
    Box("주파수 · 주기 · 듀티") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Num("주파수 Hz", hz, { hz = it }); Num("켜진 시간 ms", on, { on = it }) }
        hz.toDoubleOrNull()?.takeIf { it > 0 }?.let { h ->
            val p = ShopCalc.periodMs(h)
            Text("주기 ${f(p)} ms" + (on.toDoubleOrNull()?.let { "   ·   듀티 ${f(ShopCalc.duty(it, p))} %" } ?: ""), fontWeight = FontWeight.SemiBold)
        }
    }
    var a by remember { mutableStateOf("") }; var b by remember { mutableStateOf("") }
    Box("퍼센트") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Num("A", a, { a = it }); Num("B", b, { b = it }) }
        val x = a.toDoubleOrNull(); val y = b.toDoubleOrNull()
        if (x != null && y != null && y != 0.0 && x != 0.0) Text("A 는 B 의 ${f(ShopCalc.percent(x, y))} %   ·   A→B 변화 ${f(ShopCalc.change(x, y))} %", fontWeight = FontWeight.SemiBold)
    }
    var tire by remember { mutableStateOf("225/45R17") }
    Box("타이어 1회전 거리") {
        OutlinedTextField(tire, { tire = it }, label = { Text("규격 (예: 225/45R17)") }, singleLine = true, modifier = Modifier.widthIn(max = 260.dp))
        val t = runCatching { ShopCalc.tire(tire) }
        Text(t.getOrNull()?.let { "지름 ${it.diameterMm} mm · 1회전 ${it.circumferenceM} m · km 당 ${it.revPerKm} 회전" } ?: (t.exceptionOrNull()?.message ?: ""), fontWeight = FontWeight.SemiBold)
        Text("소리·진동 분석의 바퀴 차수 계산에 쓰는 값(환경설정 › 타이어 둘레)이에요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AbbrevDict() {
    var q by remember { mutableStateOf("") }
    OutlinedTextField(q, { q = it }, label = { Text("찾기 (약어 · 영문 · 한글)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Abbrev.search(q).forEach { e ->
        ListItem(headlineContent = { Row(verticalAlignment = Alignment.CenterVertically) { Text(e.abbr, fontWeight = FontWeight.Bold, modifier = Modifier.width(72.dp)); Text(e.ko) } },
            supportingContent = { Text(e.full) })
    }
}

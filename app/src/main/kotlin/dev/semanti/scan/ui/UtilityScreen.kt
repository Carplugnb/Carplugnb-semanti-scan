package dev.semanti.scan.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.obd.Abbrev
import dev.semanti.scan.core.obd.Jargon
import dev.semanti.scan.core.obd.Units
import dev.semanti.scan.core.util.ShopCalc

private val UTABS = listOf("단위 변환", "계산기", "약어", "현장용어")

/** 유틸리티: 단위 변환 · 정비 계산기 · 약어 사전 · 현장용어 */
@Composable
fun UtilityScreen(start: Int? = null) {
    var tab by androidx.compose.runtime.saveable.rememberSaveable(start) { mutableIntStateOf(start ?: 0) }
    Tabbed(UTABS, tab, { tab = it }) { t -> ToolPage(emptyList()) { when (t) { 0 -> UnitConverter(); 1 -> Calculators(); 2 -> AbbrevDict(); else -> Terms() } } }
}

@Composable
private fun ColumnScope.Section(title: String, content: @Composable ColumnScope.() -> Unit) { PaneTitle(title); Block(content) }

@Composable
private fun Num(label: String, v: String, set: (String) -> Unit) =
    OutlinedTextField(v, { set(it.filter { c -> c.isDigit() || c == '.' || c == '-' }) }, label = { Text(label) }, singleLine = true, modifier = Modifier.width(col(150)), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))

@Composable
private fun Result(t: String?) = Text(t ?: "", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)

private fun f(v: Double) = if (v.isInfinite() || v.isNaN()) "—" else if (kotlin.math.abs(v) >= 1000) "%,.1f".format(v) else "%.4g".format(v)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.UnitConverter() {
    var from by rememberSaveable { mutableStateOf("kPa") }; var v by rememberSaveable { mutableStateOf("100") }
    Block {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Units.ALL.forEach { u -> PickChip(selected = from == u, onClick = { from = u }, label = { Text(u) }) } }
        Num("값 ($from)", v) { v = it }
    }
    TableHead { HeadCell("단위", Modifier.weight(1f)); HeadCell("값", Modifier.weight(1f)) }
    v.toDoubleOrNull()?.let { x -> Units.options(from).filter { it != from }.forEachIndexed { i, to -> KvRow(i, to, f(Units.convert(x, from, to))) } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.Calculators() {
    var vv by rememberSaveable { mutableStateOf("12") }; var ii by rememberSaveable { mutableStateOf("") }; var rr by rememberSaveable { mutableStateOf("4") }
    Section("옴의 법칙 · 두 칸만 채우기") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Num("전압 V", vv) { vv = it }; Num("전류 A", ii) { ii = it }; Num("저항 Ω", rr) { rr = it } }
        val res = runCatching { ShopCalc.ohm(vv.toDoubleOrNull(), ii.toDoubleOrNull(), rr.toDoubleOrNull()) }
        Result(res.getOrNull()?.entries?.joinToString("   ") { "${f(it.value)}\u00A0${it.key}" } ?: res.exceptionOrNull()?.message)
    }
    var rs by remember { mutableStateOf("100, 100") }
    Section("병렬 · 직렬 저항") {
        OutlinedTextField(rs, { rs = it }, label = { Text("저항들 Ω (쉼표로)") }, singleLine = true, modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth())
        val list = rs.split(',', ' ').mapNotNull { it.trim().toDoubleOrNull() }
        Result(runCatching { "병렬 ${f(ShopCalc.parallel(list))} Ω   ·   직렬 ${f(ShopCalc.series(list))} Ω" }.getOrElse { it.message ?: "" })
    }
    var hz by rememberSaveable { mutableStateOf("50") }; var on by rememberSaveable { mutableStateOf("") }
    Section("주파수 · 주기 · 듀티") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Num("주파수 Hz", hz) { hz = it }; Num("켜진 시간 ms", on) { on = it } }
        hz.toDoubleOrNull()?.takeIf { it > 0 }?.let { h -> val p = ShopCalc.periodMs(h); Result("주기 ${f(p)} ms" + (on.toDoubleOrNull()?.let { "   ·   듀티 ${f(ShopCalc.duty(it, p))} %" } ?: "")) }
    }
    var a by rememberSaveable { mutableStateOf("") }; var b by rememberSaveable { mutableStateOf("") }
    Section("퍼센트") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Num("A", a) { a = it }; Num("B", b) { b = it } }
        val x = a.toDoubleOrNull(); val y = b.toDoubleOrNull()
        if (x != null && y != null && y != 0.0 && x != 0.0) Result("A 는 B 의 ${f(ShopCalc.percent(x, y))} %   ·   A→B 변화 ${f(ShopCalc.change(x, y))} %")
    }
    var tire by remember { mutableStateOf("225/45R17") }
    Section("타이어 1회전 거리") {
        OutlinedTextField(tire, { tire = it }, label = { Text("규격") }, singleLine = true, modifier = Modifier.widthIn(max = 260.dp))
        val t = runCatching { ShopCalc.tire(tire) }
        Result(t.getOrNull()?.let { "지름 ${it.diameterMm} mm · 1회전 ${it.circumferenceM} m · km 당 ${it.revPerKm} 회전" } ?: t.exceptionOrNull()?.message)
    }
}

@Composable
private fun ColumnScope.AbbrevDict() {
    var q by rememberSaveable { mutableStateOf("") }
    Block { OutlinedTextField(q, { q = it }, label = { Text("찾기 (약어 · 영문 · 한글)") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
    TableHead { HeadCell("약어", Modifier.width(col(88))); HeadCell("뜻", Modifier.weight(1f)) }
    Abbrev.search(q).forEachIndexed { i, e -> TableRow(i) { Text(e.abbr, Modifier.width(col(88)), fontWeight = FontWeight.Medium); Column(Modifier.weight(1f)) { Text(e.ko); Text(e.full, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } } }
}

@Composable
private fun ColumnScope.Terms() {
    val shop by Ui.shopTerms.collectAsStateWithLifecycle(); var q by rememberSaveable { mutableStateOf("") }
    Block {
        Line { Column(Modifier.weight(1f)) { Text("현장용어 덧붙이기", style = MaterialTheme.typography.titleMedium); Text("고장코드 설명과 AI 답에 괄호로 붙여요. 예: 변속기(현장: 미션). 고객용 리포트에는 안 붙여요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Switch(shop, { setShopTerms(it) }) }
        OutlinedTextField(q, { q = it }, label = { Text("찾기 (현장말이나 표준말)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }
    TableHead { HeadCell("현장말", Modifier.weight(0.7f)); HeadCell("표준말", Modifier.weight(1f)) }
    Jargon.TERMS.filter { q.isBlank() || it.field.contains(q) || it.standard.contains(q) || it.meaning.contains(q) }.forEachIndexed { i, t -> TableRow(i) { Text(t.field, Modifier.weight(0.7f).padding(end = 8.dp), fontWeight = FontWeight.Medium); Column(Modifier.weight(1f)) { Text(t.standard); Text(t.meaning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } } }
}

/** 현장용어 덧붙이기 켜고 끄기 */
fun setShopTerms(on: Boolean) { Ui.shopTerms.value = on; AppGraph.settings.termStyle = if (on) "shop" else "standard" }

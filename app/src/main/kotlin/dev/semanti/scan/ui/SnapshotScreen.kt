package dev.semanti.scan.ui

import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.wrapContentWidth
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.ClaudeLauncher
import dev.semanti.scan.core.analysis.Snapshot
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.obd.SensorDiagnosis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * AI 종합 분석: 읽을 수 있는 걸 전부(고장코드·레디니스·프리즈 프레임·Mode 06·센서 기록·제조사 신호) 모아서
 * Claude 에게 넘겨요. 제조사가 특수 기능을 막아 둔 차에서도 센서 데이터로 원인을 좁힐 수 있게.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SnapshotScreen(activity: MainActivity) {
    val bridge by AppGraph.bridge.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var cond by remember { mutableStateOf("공회전(시동 후 충분히 데운 상태)") }
    var secs by remember { mutableStateOf(15) }
    var symptom by remember { mutableStateOf("") }
    var step by remember { mutableStateOf<String?>(null) }
    var data by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }

    fun prompt(withData: Boolean): String = buildString {
        append("차량 종합 진단을 부탁해. 측정 조건: $cond.")
        if (symptom.isNotBlank()) append(" 증상: $symptom.")
        if (withData) {
            append(" 아래는 Semanti Scan 이 모은 데이터(JSON)야. analysisGuide 대로 신호들을 서로 엮어서, 가장 가능성 높은 원인부터 근거와 함께 순서대로, 다음에 확인할 측정, 정상인 부분까지 한국어로 정리해 줘.\n\n")
            append(Json.stringify(data))
        } else append(" 연결된 Semanti Scan 의 vehicle_snapshot 도구(seconds=$secs)로 데이터를 모으고, analysisGuide 대로 신호를 엮어서 원인 후보를 근거와 함께 순서대로, 다음 확인 측정까지 알려 줘.")
    }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 1000.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("고장코드, 레디니스, 프리즈 프레임, 온보드 시험(Mode 06), 실린더별 실화 수, 지원되는 센서 전부(최대 30개)를 정해진 시간 동안 기록하고, 제조사 신호(OBDb)까지 한 번에 모아요. 차를 바꾸지 않고 읽기만 해요.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("측정 조건", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("공회전(시동 후 충분히 데운 상태)", "냉간 시동 직후", "2500rpm 유지", "에어컨 켜고 공회전", "주행 중(동승자가 조작)").forEach { c ->
                FilterChip(selected = cond == c, onClick = { cond = c }, label = { Text(c) })
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(10, 15, 30, 60).forEach { s -> FilterChip(selected = secs == s, onClick = { secs = s }, label = { Text("${s}초") }) }
        }
        androidx.compose.material3.OutlinedTextField(symptom, { symptom = it }, label = { Text("증상 (선택: 예) 공회전 떨림, 가속 시 울컥)") }, modifier = Modifier.fillMaxWidth(), minLines = 2)

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = step == null, onClick = {
                err = null; data = null; step = "시작"
                scope.launch {
                    data = withContext(Dispatchers.IO) {
                        runCatching { Snapshot.collect(AppGraph.elm ?: error("어댑터가 연결되지 않았어요"), secs.toDouble(), AppGraph.settings.displacementL.toDoubleOrNull(), AppGraph.signalSet.value) { step = it } }
                            .getOrElse { err = it.message; null }
                    }
                    step = null
                }
            }) { Text(if (step != null) "모으는 중…" else "데이터 모으기") }
            if (bridge.connected) OutlinedButton(onClick = { ClaudeLauncher.open(activity, prompt(false)) }) { Text("Claude가 직접 모으고 분석") }
        }
        step?.let { Text(it); LinearProgressIndicator(Modifier.fillMaxWidth()) }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        data?.let { d ->
            val dtcs = d["dtcs"].arr().map { it.obj() }
            val sensors = d["sensors"].obj()
            val mis = d["mode06"].obj()["misfirePerCylinder"].arr().map { it.obj() }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("모은 데이터", style = MaterialTheme.typography.titleMedium)
                    KeyValueRow("고장코드", if (dtcs.isEmpty()) "없음" else dtcs.joinToString { "${it.str("code")}(${it.str("kind")})" })
                    KeyValueRow("센서 기록", "${sensors["items"].arr().size}개 · ${sensors["seconds"]}초 · 초당 ${sensors["ratePerSec"]}회")
                    if (mis.isNotEmpty()) KeyValueRow("실린더별 실화", mis.joinToString { "${it["cylinder"]}번 ${it["count"]}" })
                    KeyValueRow("제조사 신호", d["manufacturerSignals"].arr().size.takeIf { it > 0 }?.let { "${it}개" } ?: "차종 정의 없음")
                    Text("크기 약 ${Json.stringify(d).length / 1000}KB", style = MaterialTheme.typography.bodySmall)
                }
            }
            val findings = d["ruleChecks"].arr().map { it.obj() }.map { f ->
                SensorDiagnosis.Finding(f.str("item") ?: "", SensorDiagnosis.Level.entries.firstOrNull { it.label == f.str("level") } ?: SensorDiagnosis.Level.INFO, f.str("detail") ?: "", f.str("evidence") ?: "")
            }
            if (findings.isNotEmpty()) DiagnosisCard(findings) {}
            Text("AI에게 맡기기", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val text = prompt(true)
                    activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("차량 데이터", text))
                    ClaudeLauncher.open(activity, text)
                }) { Text("Claude에 데이터째 보내기") }
                OutlinedButton(onClick = {
                    val dir = File(activity.cacheDir, "exports").apply { mkdirs() }
                    val f = File(dir, "차량데이터_${System.currentTimeMillis()}.json").apply { writeText(Json.stringify(d, pretty = true)) }
                    val uri = FileProvider.getUriForFile(activity, activity.packageName + ".files", f)
                    activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "데이터 파일 보내기"))
                }) { Text("JSON 파일로 공유") }
            }
            Text("데이터째 보내기는 클립보드에도 복사돼요. Claude 앱에 안 들어가면 붙여 넣으세요. VIN 이 들어 있어요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

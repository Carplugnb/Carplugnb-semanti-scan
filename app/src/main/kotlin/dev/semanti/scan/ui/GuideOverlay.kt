package dev.semanti.scan.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.GuidedCapture
import kotlinx.coroutines.delay

/** AI 안내 녹음 창: 준비 안내 → 녹음 중 큰 글씨 신호(지금 시동 거세요 등) → 분석 중. 어느 화면에서든 떠요 */
@Composable
fun GuideOverlay() {
    val ph by GuidedCapture.phase.collectAsStateWithLifecycle()
    val p = ph ?: return
    val ctx = LocalContext.current
    when (p) {
        is GuidedCapture.Phase.Waiting -> AlertDialog(onDismissRequest = {}, properties = DialogProperties(dismissOnClickOutside = false),
            title = { Text(p.req.title) },
            text = {
                Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("AI 가 녹음을 부탁했어요. 아래대로 준비하고 '녹음 시작'을 눌러 주세요.", style = MaterialTheme.typography.bodyMedium)
                    p.req.steps.forEachIndexed { i, s ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("${i + 1}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            Text(s, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    if (p.req.cues.isNotEmpty()) Text("녹음 ${p.req.seconds.toInt()}초 · " + p.req.cues.joinToString(" → ") { "${"%.0f".format(it.atS)}초에 '${it.text}'" },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val what = listOfNotNull("소리".takeIf { p.req.sound }, "떨림(가속도 센서)".takeIf { p.req.vibration }, "회전수".takeIf { dev.semanti.scan.AppGraph.elm != null })
                    Text("기록: " + what.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (p.req.needsHelper) Text("운전 중에는 운전자가 화면을 만지지 마세요. 동승자가 눌러 주세요.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = { Button(onClick = { GuidedCapture.start() }) { Text("녹음 시작") } },
            dismissButton = { TextButton(onClick = { GuidedCapture.cancel() }) { Text("취소") } })
        is GuidedCapture.Phase.Recording -> {
            var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(p.startedMs) { while (true) { now = System.currentTimeMillis(); delay(100) } }
            val t = (now - p.startedMs) / 1000.0
            val cue = p.req.cues.lastOrNull { t >= it.atS }
            val next = p.req.cues.firstOrNull { t < it.atS }
            LaunchedEffect(cue) {   // 신호가 바뀌면 짧게 진동
                if (cue != null) runCatching {
                    val v = ctx.getSystemService(android.os.Vibrator::class.java)
                    v?.vibrate(android.os.VibrationEffect.createOneShot(300, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
                }
            }
            AlertDialog(onDismissRequest = {}, properties = DialogProperties(dismissOnClickOutside = false, dismissOnBackPress = false),
                title = { Text("녹음 중 · ${"%.0f".format((p.req.seconds - t).coerceAtLeast(0.0))}초 남음") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(cue?.text ?: next?.let { "${"%.0f".format((it.atS - t).coerceAtLeast(0.0) + 0.4)}초 뒤 '${it.text}'" } ?: "그대로 두세요",
                            style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                            color = if (cue != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, modifier = Modifier.fillMaxWidth())
                        LinearProgressIndicator(progress = { (t / p.req.seconds).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                }, confirmButton = {})
        }
        is GuidedCapture.Phase.Analyzing -> AlertDialog(onDismissRequest = {}, title = { Text("분석하는 중…") },
            text = { Text("소리·떨림·회전수를 맞춰 보고 있어요. AI 가 곧 결과를 설명해요.") }, confirmButton = {})
    }
}

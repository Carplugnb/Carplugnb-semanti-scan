package dev.semanti.scan.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.GuidedCapture
import dev.semanti.scan.Guiding

/** 안내 녹음 창: 준비 안내 → 녹음하면서 지금 할 일(지금 시동을 거세요 등) → 분석 중. 어느 화면에서든 떠요 */
@Composable
fun GuideOverlay() {
    val ph by GuidedCapture.phase.collectAsStateWithLifecycle()
    val p = ph ?: return
    DisposableEffect(Unit) { Guiding.sit("guided"); onDispose { Guiding.leave("guided") } }
    when (p) {
        is GuidedCapture.Phase.Waiting -> AlertDialog(onDismissRequest = {}, properties = DialogProperties(dismissOnClickOutside = false),
            title = { Text(p.req.title) },
            text = {
                Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("아래대로 준비하고 '녹음 시작'을 눌러 주세요.", style = MaterialTheme.typography.bodyMedium)
                    p.req.steps.forEachIndexed { i, s ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("${i + 1}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            Text(s, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    Text("시작하면 할 일을 하나씩 크게 보여 주고 말로도 알려 드려요. " + if (p.req.situation in setOf("start", "rev")) "늦게 해도 기다려요" else "녹음은 ${p.req.seconds.toInt()}초예요",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val what = listOfNotNull("소리".takeIf { p.req.sound }, "떨림(가속도 센서)".takeIf { p.req.vibration }, "회전수".takeIf { dev.semanti.scan.AppGraph.elm != null })
                    Text("기록: " + what.joinToString(" · ") + if (p.req.sound) ". 소리는 분석만 하고 저장하지 않아요" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (p.req.needsHelper) Text("운전 중에는 운전자가 화면을 만지지 마세요. 동승자가 눌러 주세요.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = { Button(onClick = { GuidedCapture.start() }) { Text("녹음 시작") } },
            dismissButton = { TextButton(onClick = { GuidedCapture.cancel() }) { Text("취소") } })
        is GuidedCapture.Phase.Recording -> {
            val now by Guiding.now.collectAsStateWithLifecycle()
            now?.takeIf { it.session.seat == "guided" }?.let { n -> androidx.compose.ui.window.Dialog({}, DialogProperties(dismissOnClickOutside = false, dismissOnBackPress = false, usePlatformDefaultWidth = false)) { Column(Modifier.padding(16.dp).widthIn(max = 640.dp)) { CoachCard(n, floating = true, title = "녹음 중") } } }
        }
        is GuidedCapture.Phase.Analyzing -> AlertDialog(onDismissRequest = {}, title = { Text("분석하는 중") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { Text("소리·떨림·회전수를 맞춰 보고 있어요."); LinearProgressIndicator(Modifier.fillMaxWidth()) } }, confirmButton = {})
    }
}

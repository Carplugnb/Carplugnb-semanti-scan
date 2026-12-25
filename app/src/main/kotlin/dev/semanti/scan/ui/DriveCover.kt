package dev.semanti.scan.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.Driving
import kotlinx.coroutines.delay

/** 달리는 동안 화면을 가리는 한 장. 운전자가 볼 것도 누를 것도 없게 두고, 멈추면 저절로 걷혀요. 밤에 눈부시지 않게 늘 어두운 색이에요 */
@Composable
fun DriveCover() {
    val s by Driving.state.collectAsStateWithLifecycle()
    LaunchedEffect(s.moving) { while (s.moving) { delay(3000); Driving.tick() } }
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    AnimatedVisibility(s.cover, enter = fadeIn(), exit = fadeOut()) { MaterialTheme(colorScheme = remember(conn.brand) { schemeOf(seedFor(conn.brand), true) }) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(32.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                Text("달리는 중이에요", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                Text("값은 계속 읽고 있어요. 멈추면 다시 보여요.", Modifier.widthIn(max = 480.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                FilledTonalButton(onClick = { Driving.notDriver() }, Modifier.padding(top = 16.dp)) { Text("운전자가 아니에요") }
            }
        }
    } }
}

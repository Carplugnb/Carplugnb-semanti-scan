package dev.semanti.scan.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/*
 * 여러 화면이 같이 쓰는 작은 묶음. 모두 머티리얼 3 기본 부품이고, 여기서는 쓰는 법만 정해요.
 */

/** 채운 카드. 안에 놓인 목록과 입력칸은 여백을 스스로 맞춰요 */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Card(modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer, contentColor = MaterialTheme.colorScheme.onSurface)) {
    CompositionLocalProvider(LocalOnCell provides true) { content() }
}

/** 걸러 보기 칩. 고르면 앞에 체크가 붙어요 */
@Composable
fun PickChip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    FilterChip(selected, onClick, label, modifier, enabled, leadingIcon = if (selected) ({ Icon(Icons.Filled.Check, null, Modifier.size(FilterChipDefaults.IconSize)) }) else null)

/** 옆으로 밀리는 줄에서, 고른 칩이 화면 밖에 있으면 보이는 데로 데려와요(화면 끝 여백까지 두고) */
@Composable
fun Modifier.shown(on: Boolean): Modifier { if (!on) return this
    val here = remember { BringIntoViewRequester() }; val size = remember { intArrayOf(0, 0) }; val gap = with(LocalDensity.current) { EDGE.toPx() }
    LaunchedEffect(here) { withFrameNanos { }; here.bringIntoView(Rect(-gap, 0f, size[0] + gap, size[1].toFloat())) }
    return onSizeChanged { size[0] = it.width; size[1] = it.height }.bringIntoViewRequester(here) }

/** 누르면 목록이 펼쳐지는 칩(지금 고른 것 + 아래 화살표) */
@Composable
fun DropButton(text: String, onClick: () -> Unit) = FilterChip(true, onClick, { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) }, trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(FilterChipDefaults.IconSize)) })

/** 상태 이름표 */
@Composable
fun Tag(text: String, bg: Color, fg: Color, modifier: Modifier = Modifier) = Surface(modifier, shape = MaterialTheme.shapes.extraSmall, color = bg, contentColor = fg) {
    Text(text, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1)
}

/** 고장코드 상태: 지금 있는 것은 error, 대기는 주의색, 지난 것은 회색 */
@Composable
fun StateTag(state: String) = MaterialTheme.colorScheme.let { cs -> when (state) {
    "현재", "확정", "영구" -> Tag(state, cs.error, cs.onError)
    "대기" -> Tag(state, cs.tertiaryContainer, cs.onTertiaryContainer)
    else -> Tag(state, cs.surfaceContainerHighest, cs.onSurfaceVariant)
} }

/** 눌러서 고르는 답이나 증상 */
@Composable
fun Choice(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = OutlinedCard(onClick, modifier) {
    Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) { Text(text, style = MaterialTheme.typography.bodyLarge) }
}

/** 색으로 알리는 카드(위험·주의·정상) */
@Composable
fun Callout(bg: Color, fg: Color, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Card(modifier.padding(horizontal = if (LocalOnCell.current) 0.dp else EDGE, vertical = 8.dp).fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = bg, contentColor = fg)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
    }

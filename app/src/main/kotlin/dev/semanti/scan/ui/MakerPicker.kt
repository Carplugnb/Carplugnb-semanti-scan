package dev.semanti.scan.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.vehicle.Brand
import dev.semanti.scan.core.vehicle.Catalog
import dev.semanti.scan.core.vehicle.Region
import dev.semanti.scan.core.vehicle.WorldCatalog

/*
 * 제조사와 차종 고르기. 제조사가 백 곳 가까이라 지역으로 묶고, 이름을 치면 바로 좁혀져요.
 */

/** 목록 위의 찾기 칸(머티리얼 3 검색창 모양) */
@Composable
fun FindField(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    TextField(value, { onChange(it.take(30)) }, modifier.fillMaxWidth(), placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true, shape = CircleShape,
        leadingIcon = { Icon(Icons.Outlined.Search, null) }, trailingIcon = if (value.isEmpty()) null else ({ IconButton(onClick = { onChange("") }) { Icon(Icons.Outlined.Close, "지우기") } }),
        colors = TextFieldDefaults.colors(focusedContainerColor = cs.surfaceContainerHighest, unfocusedContainerColor = cs.surfaceContainerHighest, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
}

/** 고르는 목록의 한 줄. 고른 줄은 바탕색과 체크로. 창 안쪽 목록은 모서리를 둥글게 */
@Composable
fun PickRow(text: String, sub: String = "", mark: String = "", on: Boolean, round: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().then(if (round) Modifier.clip(MaterialTheme.shapes.medium) else Modifier).background(if (on) cs.secondaryContainer else Color.Transparent).clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(text, color = if (on) cs.onSecondaryContainer else cs.onSurface, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, color = if (on) cs.onSecondaryContainer else cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (mark.isNotEmpty()) Text(mark, Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.labelMedium, color = if (on) cs.onSecondaryContainer else cs.onSurfaceVariant)
        if (on) Icon(Icons.Filled.Check, null, tint = cs.onSecondaryContainer)
    }
}

/** 목록에서 한글 이름 아래에 적을 영어 이름. 국내에서 흔한 차(정밀 목록)에는 안 적어요 */
fun modelSub(b: Brand, m: String): String = if (Catalog.ALL.any { it.brand == b && it.model == m }) "" else WorldCatalog.english(b, m)

/** 차종 목록을 이 말로 거르기 */
fun modelsOf(b: Brand, q: String): List<String> = Catalog.models(b).let { l -> if (q.isBlank()) l else l.filter { WorldCatalog.matches(b, it, q) } }

/**
 * 제조사 목록. 찾는 말이 없으면 최근에 고른 곳과 지역 묶음, 있으면 맞는 제조사와 (onModel 을 주면) 맞는 차종까지.
 * @param none 맨 위에 둘 '고르지 않음' 줄
 * @param round 창 안쪽에 놓인 목록인지
 */
@Composable
fun MakerList(selected: Brand?, query: String, modifier: Modifier = Modifier, none: String? = null, round: Boolean = false, onModel: ((Brand, String) -> Unit)? = null, onPick: (Brand?) -> Unit) {
    val cars by AppGraph.vehicles.collectAsStateWithLifecycle()
    // 국산차 한 곳만 골라 온 사람에게는 바로 아래에 같은 이름이 또 있어서 안 보여요
    val recent = remember(cars) { cars.map { it.brand }.filter { it != Brand.OTHER }.distinct().take(4).let { l -> if (l.size == 1 && l[0].region == Region.KOREA) emptyList() else l } }
    val found = remember(query) { if (query.isBlank()) emptyList() else Brand.find(query).filter { it != Brand.OTHER } }
    val models = remember(query, onModel == null) { if (query.isBlank() || onModel == null) emptyList() else WorldCatalog.search(query) }
    val state = rememberLazyListState()
    // 열 때 고른 제조사가 보이게. 찾는 말이 바뀌면 맨 위부터
    LaunchedEffect(query.isBlank()) {
        if (query.isNotBlank() || selected == null || selected == Brand.OTHER || selected in recent) { state.scrollToItem(0); return@LaunchedEffect }
        var i = (if (none != null) 1 else 0) + (if (recent.isEmpty()) 0 else recent.size + 1)
        for ((_, l) in Brand.byRegion) { val k = l.indexOf(selected); if (k >= 0) { state.scrollToItem(maxOf(0, i + k - 1)); break }; i += l.size + 1 }
    }
    LazyColumn(modifier.fillMaxWidth(), state) {
        if (query.isNotBlank()) {
            items(found) { b -> PickRow(b.label, b.en.takeIf { it != b.label }.orEmpty(), on = b == selected, round = round) { onPick(b) } }
            if (models.isNotEmpty()) item { ListLabel("차종") }
            items(models) { (b, m) -> PickRow(m, listOf(b.label, modelSub(b, m)).filter { it.isNotEmpty() }.joinToString(" · "), if (Catalog.isTruck(b, m)) "24V" else "", false, round) { onModel?.invoke(b, m) } }
            if (found.isEmpty() && models.isEmpty()) item { Text("맞는 이름이 없어요. 영어 이름으로도 찾을 수 있어요.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            none?.let { t -> item { PickRow(t, on = selected == null, round = round) { onPick(null) } } }
            if (recent.isNotEmpty()) { item { ListLabel("최근") }; items(recent) { b -> PickRow(b.label, on = b == selected, round = round) { onPick(b) } } }
            Brand.byRegion.forEach { (r, l) -> item { ListLabel(r.label) }; items(l) { b -> PickRow(b.label, on = b == selected && b !in recent, round = round) { onPick(b) } } }
            item { ListLabel("목록에 없음") }; item { PickRow("기타", on = selected == Brand.OTHER, round = round) { onPick(Brand.OTHER) } }
        }
    }
}

/** 목록 안의 묶음 이름 */
@Composable
fun ListLabel(text: String) = Text(text, Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

/** 제조사만 고르는 창 */
@Composable
fun MakerDialog(selected: Brand?, none: String? = null, onDone: () -> Unit, onPick: (Brand?) -> Unit) {
    var q by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDone, properties = STAY, title = { Text("제조사 고르기") }, text = {
        Column(Modifier.heightIn(max = 560.dp)) {
            FindField(q, { q = it }, "제조사 찾기")
            MakerList(selected, q, Modifier.padding(top = 8.dp).weight(1f, fill = false), none, round = true) { onPick(it); onDone() }
            HorizontalDivider()
        }
    }, confirmButton = {}, dismissButton = { TextButton(onClick = onDone) { Text("취소") } })
}

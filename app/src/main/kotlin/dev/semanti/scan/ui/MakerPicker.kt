package dev.semanti.scan.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.vehicle.Brand
import dev.semanti.scan.core.vehicle.Catalog
import dev.semanti.scan.core.vehicle.Region
import dev.semanti.scan.core.vehicle.WorldCatalog

/*
 * 제조사와 차종 고르기. 제조사가 백 곳 가까이라 지역으로 묶고, 이름을 치면 바로 좁혀져요.
 */

/** 누르면 찾기 화면이 열리는 막대(머티리얼 3 검색 막대) */
@Composable
fun SearchPill(hint: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick, modifier.semantics { role = Role.Button }, shape = CircleShape, color = cs.surfaceContainerHighest, contentColor = cs.onSurfaceVariant) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Outlined.Search, null); Text(hint, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

/**
 * 찾기 화면(머티리얼 3 검색 화면). 맨 위가 글을 적는 칸이고 그 아래가 모두 결과라서, 태블릿을 눕혀 쓰다가 키보드가 올라와도 결과가 보여요.
 * @param typing 열자마자 글을 적게 할지(목록을 먼저 보여 주는 창이면 false)
 */
@Composable
fun SearchPane(query: String, onQuery: (String) -> Unit, hint: String, onBack: () -> Unit, modifier: Modifier = Modifier, typing: Boolean = true, results: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme; val focus = remember { FocusRequester() }; val keyboard = LocalSoftwareKeyboardController.current; val focusing = LocalFocusManager.current
    BackHandler(onBack = onBack)
    if (typing) LaunchedEffect(Unit) { focus.requestFocus() }
    Column(modifier) {
        BarText(1.3f) { Row(Modifier.fillMaxWidth().height(if (shortWindow) 48.dp else 64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "찾기 닫기", tint = cs.onSurface) }
            BasicTextField(query, { onQuery(it.take(30)) }, Modifier.weight(1f).fillMaxHeight().focusRequester(focus), singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface), cursorBrush = SolidColor(cs.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); focusing.clearFocus() }),
                decorationBox = { field -> Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) { if (query.isEmpty()) Text(hint, color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis); field() } })
            if (query.isNotEmpty()) IconButton(onClick = { onQuery(""); focus.requestFocus() }) { Icon(Icons.Outlined.Close, "지우기", tint = cs.onSurfaceVariant) }
        } }
        HorizontalDivider()
        Box(Modifier.weight(1f, fill = false)) { results() }
    }
}

/** 고르는 목록의 한 줄. 고른 줄은 바탕색과 체크로 */
@Composable
fun PickRow(text: String, sub: String = "", mark: String = "", on: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().background(if (on) cs.secondaryContainer else Color.Transparent).clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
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
 * 제조사 목록. 찾는 말이 없으면 최근에 고른 곳과 지역 묶음, 있으면 맞는 제조사와 (onModel 을 주면) 맞는 차종까지. 넓은 자리에서는 여러 칸으로 늘어놓아요.
 * @param none 맨 위에 둘 '고르지 않음' 줄
 */
@Composable
fun MakerList(selected: Brand?, query: String, modifier: Modifier = Modifier, none: String? = null, onModel: ((Brand, String) -> Unit)? = null, onPick: (Brand?) -> Unit) {
    val cars by AppGraph.vehicles.collectAsStateWithLifecycle()
    // 국산차 한 곳만 골라 온 사람에게는 바로 아래에 같은 이름이 또 있어서 안 보여요
    val recent = remember(cars) { cars.map { it.brand }.filter { it != Brand.OTHER }.distinct().take(4).let { l -> if (l.size == 1 && l[0].region == Region.KOREA) emptyList() else l } }
    val found = remember(query) { if (query.isBlank()) emptyList() else Brand.find(query).filter { it != Brand.OTHER } }
    val models = remember(query, onModel == null, selected) { if (query.isBlank() || onModel == null) emptyList() else WorldCatalog.search(query, first = selected) }
    val state = rememberLazyGridState(); val whole: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
    // 열 때 고른 제조사가 보이게. 찾는 말이 바뀌면 맨 위부터
    LaunchedEffect(query.isBlank()) {
        if (query.isNotBlank() || selected == null || selected == Brand.OTHER || selected in recent) { state.scrollToItem(0); return@LaunchedEffect }
        var i = (if (none != null) 1 else 0) + (if (recent.isEmpty()) 0 else recent.size + 1)
        for ((_, l) in Brand.byRegion) { val k = l.indexOf(selected); if (k >= 0) { state.scrollToItem(maxOf(0, i + k - 1)); break }; i += l.size + 1 }
    }
    LazyVerticalGrid(GridCells.Adaptive(260.dp), modifier.fillMaxWidth(), state) {
        if (query.isNotBlank()) {
            items(found) { b -> PickRow(b.label, b.en.takeIf { it != b.label }.orEmpty(), on = b == selected) { onPick(b) } }
            if (models.isNotEmpty()) item(span = whole) { ListLabel("차종") }
            items(models) { (b, m) -> PickRow(m, listOf(b.label, modelSub(b, m)).filter { it.isNotEmpty() }.joinToString(" · "), if (Catalog.isTruck(b, m)) "24V" else "", false) { onModel?.invoke(b, m) } }
            if (found.isEmpty() && models.isEmpty()) item(span = whole) { Text("맞는 이름이 없어요. 영어 이름으로도 찾을 수 있어요.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            none?.let { t -> item(span = whole) { PickRow(t, on = selected == null) { onPick(null) } } }
            if (recent.isNotEmpty()) { item(span = whole) { ListLabel("최근") }; items(recent) { b -> PickRow(b.label, on = b == selected) { onPick(b) } } }
            Brand.byRegion.forEach { (r, l) -> item(span = whole) { ListLabel(r.label) }; items(l) { b -> PickRow(b.label, on = b == selected && b !in recent) { onPick(b) } } }
            item(span = whole) { ListLabel("목록에 없음") }; item { PickRow("기타", on = selected == Brand.OTHER) { onPick(Brand.OTHER) } }
        }
    }
}

/** 목록 안의 묶음 이름 */
@Composable
fun ListLabel(text: String) = Text(text, Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

/** 제조사만 고르는 창. 태블릿에서는 가운데 카드, 휴대전화에서는 화면 가득 */
@Composable
fun MakerDialog(selected: Brand?, none: String? = null, onDone: () -> Unit, onPick: (Brand?) -> Unit) = Dialog(onDone, DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
    var q by remember { mutableStateOf("") }; val full = narrowWindow || shortWindow; val color = MaterialTheme.colorScheme.surfaceContainerHigh
    if (full) DialogBars()
    Box(Modifier.fillMaxSize().background(if (full) color else Color.Transparent).windowInsetsPadding(WindowInsets.safeDrawing).padding(if (full) 0.dp else 24.dp), contentAlignment = Alignment.Center) {
        Surface(if (full) Modifier.fillMaxSize() else Modifier.widthIn(max = 560.dp).heightIn(max = 640.dp), shape = if (full) RectangleShape else MaterialTheme.shapes.extraLarge, color = color) {
            SearchPane(q, { q = it }, "제조사 찾기", onDone, typing = false) { MakerList(selected, q, none = none) { onPick(it); onDone() } }
        }
    }
}

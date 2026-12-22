package dev.semanti.scan.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

/*
 * 머티리얼 3 부품에 이 앱의 모습(테두리 없이 밝기 차이로 나누기, 둥근 모양)을 입힌 것. 화면에서는 이 이름들로 써요.
 */

/** 흰 판. 안에 놓인 표의 줄과 입력칸은 저절로 회색이 돼요 */
@Composable
fun Panel(modifier: Modifier = Modifier, shape: Shape = MaterialTheme.shapes.large, content: @Composable ColumnScope.() -> Unit) = Surface(modifier, shape = shape, color = MaterialTheme.colorScheme.cell) {
    CompositionLocalProvider(LocalOnCell provides true) { Column(content = content) }
}

/** 글 넣는 칸 */
@Composable
fun Field(value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, label: @Composable (() -> Unit)? = null, placeholder: @Composable (() -> Unit)? = null, supportingText: @Composable (() -> Unit)? = null,
          trailingIcon: @Composable (() -> Unit)? = null, singleLine: Boolean = false, minLines: Int = 1, maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE, enabled: Boolean = true, isError: Boolean = false,
          shape: Shape = MaterialTheme.shapes.medium, textStyle: TextStyle = MaterialTheme.typography.bodyLarge, visualTransformation: VisualTransformation = VisualTransformation.None, keyboardOptions: KeyboardOptions = KeyboardOptions.Default, keyboardActions: KeyboardActions = KeyboardActions.Default) {
    val bg = rowColor; val none = Color.Transparent
    TextField(value, onValueChange, modifier, enabled = enabled, textStyle = textStyle, label = label, placeholder = placeholder, supportingText = supportingText, trailingIcon = trailingIcon, isError = isError, singleLine = singleLine, minLines = minLines, maxLines = maxLines,
        visualTransformation = visualTransformation, keyboardOptions = keyboardOptions, keyboardActions = keyboardActions, shape = shape,
        colors = TextFieldDefaults.colors(focusedContainerColor = bg, unfocusedContainerColor = bg, disabledContainerColor = bg, errorContainerColor = bg, focusedIndicatorColor = none, unfocusedIndicatorColor = none, disabledIndicatorColor = none, errorIndicatorColor = none))
}

/** 골라 보는 칩 */
@Composable
fun PickChip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, leadingIcon: @Composable (() -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    androidx.compose.material3.FilterChip(selected, onClick, label, modifier, enabled, leadingIcon, shape = CircleShape, border = null,
        colors = FilterChipDefaults.filterChipColors(containerColor = rowColor, labelColor = cs.onSurface, selectedContainerColor = cs.primary, selectedLabelColor = cs.onPrimary, selectedLeadingIconColor = cs.onPrimary))
}

/** 다른 화면으로 가는 칩 */
@Composable
fun LinkChip(onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier) =
    androidx.compose.material3.SuggestionChip(onClick, label, modifier, shape = CircleShape, border = null, colors = SuggestionChipDefaults.suggestionChipColors(containerColor = rowColor, labelColor = MaterialTheme.colorScheme.onSurface))

/** 덜 중요한 단추 */
@Composable
fun SoftButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    androidx.compose.material3.FilledTonalButton(onClick, modifier, enabled, colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSurface), content = content)

/** 물어보는 창 */
@Composable
fun AskDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier = Modifier, dismissButton: @Composable (() -> Unit)? = null, title: @Composable (() -> Unit)? = null, text: @Composable (() -> Unit)? = null, properties: DialogProperties = DialogProperties()) =
    androidx.compose.material3.AlertDialog(onDismissRequest, confirmButton, modifier, dismissButton, title = title, text = text?.let { t -> { CompositionLocalProvider(LocalOnCell provides true) { t() } } }, containerColor = MaterialTheme.colorScheme.cell, tonalElevation = 0.dp, properties = properties)

/** 펼침 목록 */
@Composable
fun Menu(expanded: Boolean, onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    androidx.compose.material3.DropdownMenu(expanded, onDismissRequest, shape = MaterialTheme.shapes.medium, containerColor = MaterialTheme.colorScheme.cell, tonalElevation = 0.dp, shadowElevation = 0.dp, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), content = content)

/** 둘셋 가운데 하나 고르기(탭). 자리가 좁아서 이름이 잘리면 옆으로 밀어 봐요 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PillTabs(tabs: List<String>, tab: Int, onTab: (Int) -> Unit, modifier: Modifier = Modifier) = BoxWithConstraints(modifier) {
    val cs = MaterialTheme.colorScheme; val fit = maxWidth / tabs.size >= 84.dp
    @Composable fun one(i: Int, l: String, m: Modifier) = Box(m.fillMaxHeight().clip(CircleShape).background(if (tab == i) cs.primary else Color.Transparent).clickable { onTab(i) }.padding(horizontal = if (fit) 4.dp else 16.dp), contentAlignment = Alignment.Center) {
        Text(l, color = if (tab == i) cs.onPrimary else cs.onSurfaceVariant, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    // 옆으로 밀어 보는 탭이면 고른 것이 보이는 자리로 와요
    val here = remember { BringIntoViewRequester() }; LaunchedEffect(tab, fit) { if (!fit) here.bringIntoView() }
    Row(Modifier.clip(CircleShape).background(rowColor).then(if (fit) Modifier else Modifier.horizontalScroll(rememberScrollState())).padding(4.dp).height(38.dp)) { tabs.forEachIndexed { i, l -> one(i, l, (if (fit) Modifier.weight(1f) else Modifier).then(if (i == tab) Modifier.bringIntoViewRequester(here) else Modifier)) } }
}

/** 이름표 */
@Composable
fun Badge(text: String, bg: Color, fg: Color, modifier: Modifier = Modifier) = Surface(modifier, shape = CircleShape, color = bg, contentColor = fg) {
    Text(text, Modifier.padding(horizontal = 10.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1)
}

/** 고장코드 상태: 지금 있는 것은 빨강, 대기는 주황, 지난 것은 회색 */
@Composable
fun StateBadge(state: String) = MaterialTheme.colorScheme.let { cs -> when (state) {
    "현재", "확정", "영구" -> Badge(state, cs.error, cs.onError)
    "대기" -> Badge(state, cs.tertiaryContainer, cs.onTertiaryContainer)
    else -> Badge(state, cs.secondaryContainer, cs.onSurfaceVariant)
} }

/** 눌러서 고르는 답이나 증상 */
@Composable
fun Choice(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Surface(onClick = onClick, modifier = modifier, color = rowColor, shape = MaterialTheme.shapes.small) {
    Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) { Text(text, style = MaterialTheme.typography.bodyLarge) }
}

/** 메뉴 줄 앞의 아이콘 */
@Composable
fun IconBox(icon: ImageVector, size: Int = 36) = Box(Modifier.size(size.dp).clip(RoundedCornerShape((size / 3).dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
    Icon(icon, null, Modifier.size((size * 0.58f).dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
}

/** 색으로 알리는 판(위험·주의·정상) */
@Composable
fun Callout(bg: Color, fg: Color, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Surface(modifier.padding(horizontal = if (LocalOnCell.current) 0.dp else EDGE).fillMaxWidth(), shape = MaterialTheme.shapes.large, color = bg, contentColor = fg) {
    Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
}

/** 누르면 목록이 펼쳐지는 단추(지금 고른 것 + 아래 화살표) */
@Composable
fun DropButton(text: String, onClick: () -> Unit) = Surface(onClick = onClick, color = rowColor, shape = CircleShape) {
    Row(Modifier.height(40.dp).padding(start = 16.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) { Text(text, maxLines = 1, style = MaterialTheme.typography.labelLarge); Icon(Icons.Rounded.ExpandMore, null, Modifier.size(20.dp)) }
}

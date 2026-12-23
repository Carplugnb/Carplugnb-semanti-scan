package dev.semanti.scan.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 앱에 든 프로그램·자료 하나의 저작자와 라이선스 */
class License(val name: String, val by: String, val license: String, val note: String, val text: String?, val url: String?)

/** 라이선스 목록과 전문은 assets/licenses 에 있어요. 라이브러리를 더하면 index.json 도 고쳐야 빌드가 돼요(checkLicenses) */
object Licenses {
    fun groups(ctx: Context): List<Pair<String, List<License>>> = Json.parse(ctx.assets.open("licenses/index.json").bufferedReader().readText()).obj()["groups"].arr().map { g0 -> val g = g0.obj()
        (g.str("title") ?: "") to g["items"].arr().map { it.obj().let { m -> License(m.str("name") ?: "", m.str("by") ?: "", m.str("license") ?: "", m.str("note") ?: "", m.str("text"), m.str("url")) } } }

    /** 전문을 줄 단위로. 압축해 둔 것(.bin)은 풀어서 읽어요 */
    fun lines(ctx: Context, file: String): List<String> = ctx.assets.open("licenses/$file").let { if (file.endsWith(".bin")) GZIPInputStream(it) else it }.bufferedReader().useLines { it.toList() }
}

@Composable
fun LicenseList() {
    val ctx = LocalContext.current
    val groups = remember { Licenses.groups(ctx) }
    var open by remember { mutableStateOf<License?>(null) }
    groups.forEach { (title, items) ->
        TableHead { HeadCell(title, Modifier.weight(1f)); HeadCell("라이선스", Modifier.weight(0.5f)); Spacer(Modifier.width(24.dp)) }
        items.forEachIndexed { i, l -> TableRow(i, minHeight = 56.dp, onClick = { if (l.text != null) open = l else l.url?.let { u -> openWeb(ctx, u) } }) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(l.name, fontWeight = FontWeight.Medium)
                Text(listOf(l.by, l.note).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(l.license, Modifier.weight(0.5f), style = MaterialTheme.typography.bodyMedium)
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "전문 보기", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        } }
    }
    open?.let { l -> TextFileDialog(l.name, "${l.by} · ${l.license}", { open = null }) { Licenses.lines(ctx, l.text!!) } }
}

/** 긴 글 한 편을 화면 가득 보여 줘요 */
@Composable
fun TextFileDialog(title: String, sub: String, onClose: () -> Unit, load: () -> List<String>) = Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
    val lines by produceState<List<String>?>(null, title) { value = withContext(Dispatchers.IO) { runCatching(load).getOrElse { listOf("글을 열지 못했어요: ${it.message}") } } }
    DialogBars()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { Column {
        PaneTitle(title) { TextButton(onClick = onClose) { Text("닫기") } }
        if (sub.isNotBlank()) Note(sub)
        SelectionContainer(Modifier.weight(1f).fillMaxWidth()) { LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            val l = lines; if (l == null) item { Text("여는 중…", style = MaterialTheme.typography.bodyMedium) } else items(l.size) { Text(l[it], style = MaterialTheme.typography.bodySmall) }
        } }
    } }
}

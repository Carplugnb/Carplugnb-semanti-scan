package dev.semanti.scan.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import dev.semanti.scan.AppGraph
import dev.semanti.scan.ClaudeLauncher
import dev.semanti.scan.DiagRunner
import dev.semanti.scan.ai.AiEngine
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.manual.ManualIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 정비지침서 브라우저.
 * - 로그인은 사용자가 사이트에 직접 해요(앱은 비밀번호를 보지도 저장하지도 않아요 — 자바스크립트 다리도 안 붙여요).
 * - 앱은 페이지를 저절로 모으지 않아요. 사용자가 'AI 정리'를 누를 때만 지금 화면의 글을 한 번 읽어
 *   메모리에 두고(저장·업로드 안 함), 사용자가 고른 AI 가 읽어요.
 * - 사이트의 글은 제조사 저작물이고 약관이 쓰임새를 막아 두기도 해서, AI 에게 보여 주는 것은 처음에 한 번 물어보고 켜요.
 */
private data class Site(val name: String, val url: String)
private val DEFAULT_SITES = listOf(Site("현대 GSW", "https://gsw.hyundai.com"), Site("기아 GSW", "https://gsw.kia.com"))

/** 테슬라를 골랐을 때만 맨 앞에 */
private val TESLA_SITE = Site("테슬라", "https://service.tesla.com")

private fun loadSites(): List<Site> = runCatching {
    Json.parse(AppGraph.settings.manualSites).arr().map { it.obj().let { m -> Site(m.str("name") ?: "", m.str("url") ?: "") } }.filter { it.url.startsWith("https://") }
}.getOrNull()?.takeIf { it.isNotEmpty() } ?: DEFAULT_SITES

/** 한국어 페이지를 달라고 알려요 — 기기 언어가 영어여도 국내 정비 사이트가 한글을 ?로 바꿔 보내지 않게 */
internal val KO_HEADERS = mapOf("Accept-Language" to "ko-KR,ko;q=0.9,en;q=0.5")

private fun saveSites(list: List<Site>) { AppGraph.settings.manualSites = Json.stringify(list.map { mapOf("name" to it.name, "url" to it.url) }) }

internal object ManTab { var tab by mutableIntStateOf(0) }
private val MTABS = listOf("지침서 사이트", "내 PDF", "정비 수첩")

/** 정비지침서: 제조사 사이트를 앱 안에서 열기 · 내가 가진 PDF 를 기기 안에서 검색하기 · 앱에 든 정비 수첩 */
@Composable
fun ManualScreen(activity: MainActivity, start: Int? = null) {
    OpenTab(start) { ManTab.tab = it }
    Tabbed(MTABS, ManTab.tab, { ManTab.tab = it }) { when (it) { 0 -> SiteTab(activity); 1 -> PdfTab(activity); else -> NotesTab() } }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SiteTab(activity: MainActivity) {
    var sites by remember { mutableStateOf(loadSites().let { l -> if (dev.semanti.scan.TeslaRunner.active && l.none { "tesla.com" in it.url }) listOf(TESLA_SITE) + l else l }) }
    var current by remember { mutableStateOf(sites.first()) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var msg by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    val shared by AppGraph.manualPage.collectAsStateWithLifecycle()
    val codes = remember { AppGraph.lastReport.value?.let { r -> (r.obdDtcs.map { it.code } + r.systems.flatMap { s -> s.dtcs.map { it.code } }).distinct() }.orEmpty() }
    LaunchedEffect(sites) { ManualController.hosts = sites.mapNotNull { runCatching { Uri.parse(it.url).host?.lowercase() }.getOrNull() }.toSet() }
    DisposableEffect(Unit) { onDispose { CookieManager.getInstance().flush(); ManualController.web = null; web?.destroy() } }
    val aiAct by ManualController.lastAction.collectAsStateWithLifecycle()
    val aiPaused by ManualController.paused.collectAsStateWithLifecycle()
    var nowT by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(aiAct) { while (true) { nowT = System.currentTimeMillis(); kotlinx.coroutines.delay(1000) } }
    BackHandler(enabled = web?.canGoBack() == true && LocalScreen.current.front) { web?.goBack() }   // 앱 바의 화살표는 사이트를 바로 나가요

    /** 지금 화면의 글을 한 번 읽어 메모리에만 둬요 */
    fun capture(then: () -> Unit) {
        val w = web ?: return
        w.evaluateJavascript("(function(){return document.title+'\\n\\n'+(document.body?document.body.innerText:'')})()") { raw ->
            val text = runCatching { Json.parse(raw) as? String }.getOrNull().orEmpty().trim()
            if (text.length < 20) { err = "이 화면에서 글을 읽지 못했어요(그림이나 PDF 보기 화면일 수 있어요)"; return@evaluateJavascript }
            err = null
            AppGraph.manualPage.value = mapOf("shared" to true, "site" to current.name, "title" to (w.title ?: ""), "url" to (w.url ?: ""), "capturedAt" to System.currentTimeMillis(), "text" to text.take(20000), "truncated" to (text.length > 20000))
            then()
        }
    }
    fun toClaude() = capture { ClaudeLauncher.open(activity, "Semanti Scan 정비지침서 화면 하나를 보여 줬어. manual_page 도구로 읽고(더 찾아볼 게 있으면 manual_browser 로 직접 검색해도 돼)" + (if (codes.isNotEmpty()) " 지금 고장코드(${codes.joinToString()})와 연결해서" else "") + " 핵심 절차·규정값·주의사항만 정리해 줘.") }
    val inApp = remember { (AiEngine.current(activity)?.smart ?: 0) >= 2 }
    var ask by remember { mutableStateOf<(() -> Unit)?>(null) }; var allowed by remember { mutableStateOf(AppGraph.settings.manualAi == "1") }
    fun ai(go: () -> Unit) { if (allowed) go() else ask = go }
    ask?.let { go -> ManualAiAsk({ ask = null }) { AppGraph.settings.manualAi = "1"; allowed = true; ask = null; go() } }

    ToolPage(scroll = false, keys = listOf(
        FKey("AI 정리", Icons.Outlined.SmartToy) { ai { if (inApp) capture { DiagRunner.readPage(); Ui.openAi() } else toClaude() } },
        FKey("고장코드 복사", Icons.Outlined.ContentCopy, enabled = codes.isNotEmpty()) {
            activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("DTC", codes.joinToString(" "))); msg = "${codes.joinToString(" ")} 를 복사했어요. 사이트 검색창에 붙여 넣으세요" },
        FKey("새로 고침", Icons.Outlined.Refresh) { web?.reload() },
    ), more = listOfNotNull(
        if (inApp) FKey("Claude 앱에 보여 주기") { ai { toClaude() } } else null,
        if (allowed) FKey("AI 에게 안 보여 주기") { AppGraph.settings.manualAi = ""; allowed = false; AppGraph.manualPage.value = null; msg = "이제 이 사이트들을 AI 가 볼 수 없어요" } else null,
        FKey("사이트 추가") { adding = true },
        FKey("보여 준 화면 지우기", enabled = shared != null) { AppGraph.manualPage.value = null; msg = "보여 준 화면을 지웠어요" },
        FKey("로그아웃(기록 지우기)") { CookieManager.getInstance().removeAllCookies(null); web?.clearHistory(); web?.loadUrl(current.url, KO_HEADERS); msg = "로그인 기록을 지웠어요" },
    )) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = EDGE), horizontalArrangement = Arrangement.spacedBy(8.dp)) { sites.forEach { s -> PickChip(selected = current == s, onClick = { current = s; web?.loadUrl(s.url, KO_HEADERS) }, label = { Text(s.name) }) } }
        aiAct?.takeIf { nowT - it.first < 8000 || aiPaused }?.let { (_, what) -> Surface(Modifier.padding(horizontal = EDGE), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.tertiaryContainer) { Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (aiPaused) "AI 탐색을 멈춰 뒀어요" else "AI 가 보는 중 · $what", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f)); TextButton(onClick = { ManualController.paused.value = !aiPaused }) { Text(if (aiPaused) "다시 허용" else "AI 멈추기") } } } }
        StatusLine(null, err, msg)
        if (msg == null && err == null) Note("로그인은 직접 해요(비밀번호는 저장하지 않아요). 정비지침서는 제조사 저작물이니 사이트 약관을 지켜 주세요.")
        if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
        AndroidView(modifier = Modifier.weight(1f).fillMaxWidth(), factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.builtInZoomControls = true; settings.displayZoomControls = false
                settings.useWideViewPort = true; settings.loadWithOverviewMode = true
                settings.allowFileAccess = false; settings.allowContentAccess = false
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                webViewClient = object : WebViewClient() {
                    // https 만 열어요. 사이트가 http 로 돌려보내면 같은 주소를 https 로 바꿔 다시 열어요(비밀번호가 암호화 없이 가지 않게).
                    // 앱 링크·intent: 같은 다른 주소는 열지 않아요.
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = when (request.url.scheme) {
                        "https" -> false
                        "http" -> { view.loadUrl(request.url.buildUpon().scheme("https").build().toString(), KO_HEADERS); true }
                        else -> true
                    }
                    // 양식을 보낼 때(POST)는 위를 거치지 않아요. 암호화 안 된 곳으로는 아무것도 나가지 않게 여기서 한 번 더 막아요
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): android.webkit.WebResourceResponse? = if (request.url.scheme != "http") null else {
                        if (request.isForMainFrame) view.post { err = "보안 연결(https)이 아닌 주소라 열지 않았어요" }
                        android.webkit.WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0)))
                    }
                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                        if (request.isForMainFrame) err = "이 페이지를 열지 못했어요(${error.description}). 인터넷을 확인해 주세요. 보안 연결(https)을 지원하지 않는 사이트는 앱에서 열 수 없어요"
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView, p: Int) { progress = p; ManualController.loading = p < 100; if (p == 10) err = null }
                }
                loadUrl(current.url, KO_HEADERS)
                web = this
                ManualController.web = this
            }
        })
    }
    if (adding) {
        var name by remember { mutableStateOf("") }; var url by remember { mutableStateOf("https://") }
        AlertDialog(onDismissRequest = { adding = false }, properties = STAY, title = { Text("정비지침서 사이트 추가") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("이름") }, placeholder = { Text("KGM") }, singleLine = true)
                OutlinedTextField(url, { url = it.trim() }, label = { Text("주소 (https://…)") }, singleLine = true)
                if (sites != DEFAULT_SITES) TextButton(onClick = { sites = DEFAULT_SITES; saveSites(sites); adding = false }) { Text("기본 목록으로 되돌리기") }
            }
        }, confirmButton = { Button(enabled = name.isNotBlank() && url.startsWith("https://") && url.length > 10, onClick = { val s = Site(name.trim(), url); sites = sites + s; saveSites(sites); current = s; web?.loadUrl(url, KO_HEADERS); adding = false }) { Text("추가") } },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("취소") } })
    }
}

/** 내 PDF: 가진 자료를 넣으면 이 기기 안에서만 색인하고 찾아요 */
@Composable
private fun PdfTab(activity: MainActivity) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var docs by remember { mutableStateOf(AppGraph.manual.docs) }
    var q by rememberSaveable { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<ManualIndex.Hit>?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }; var err by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            err = null
            for (u in uris) {
                val name = displayName(ctx, u); busy = "$name 읽는 중…"
                val r = withContext(Dispatchers.IO) { runCatching { val p = extractPages(ctx, u, name); if (p.sumOf { it.length } < 50) error("글자가 없는 그림 PDF 예요. 검색이 안 돼요"); AppGraph.manual.addDocument(name, p) } }
                r.exceptionOrNull()?.let { err = "$name: ${it.message}" }
            }
            docs = AppGraph.manual.docs; busy = null
        }
    }
    fun find() { hits = AppGraph.manual.search(q, 20) }
    val inApp = remember { (AiEngine.current(activity)?.smart ?: 0) >= 2 }
    ToolPage(scroll = false, keys = listOf(
        FKey("자료 넣기", Icons.Outlined.UploadFile, enabled = busy == null, main = true) { picker.launch(arrayOf("application/pdf", "text/*")) },
        FKey("찾기", Icons.Outlined.Search, enabled = q.isNotBlank() && docs.isNotEmpty()) { find() },
        FKey("AI 에게 묻기", Icons.Outlined.SmartToy, enabled = q.isNotBlank() && docs.isNotEmpty()) { if (inApp) { DiagRunner.ask(q); Ui.openAi() } else ClaudeLauncher.open(activity, "내 정비지침서(search_manual 도구)에서 '$q' 를 찾아서 쪽 번호와 함께 정리해 줘.") },
    )) {
        Block { OutlinedTextField(q, { q = it }, label = { Text("찾을 말") }, placeholder = { Text("P0300 점화코일 저항") }, singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { find() })) }
        StatusLine(busy, err)
        LazyColumn(Modifier.weight(1f)) {
            val h = hits
            if (h != null) {
                item { TableHead { HeadCell("찾은 곳 ${h.size}", Modifier.weight(1f)); TextButton(onClick = { hits = null }) { Text("닫기") } } }
                if (h.isEmpty()) item { EmptyBody("'$q' 를 찾지 못했어요") }
                itemsIndexed(h) { i, x -> TableRow(i) { Column(Modifier.weight(1f).padding(vertical = 4.dp)) { Text("${x.doc} · ${x.page}쪽", fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium); Text(x.snippet, style = MaterialTheme.typography.bodyMedium) } } }
            } else {
                item { TableHead { HeadCell("넣은 자료 ${docs.size} · ${AppGraph.manual.size}쪽", Modifier.weight(1f)); HeadCell("", Modifier.width(col(72))) } }
                if (docs.isEmpty()) item { EmptyBody("넣은 자료가 없어요", "가지고 있는 정비지침서(PDF·텍스트)를 넣으면 이 기기 안에서만 찾아요. 어디에도 올라가지 않아요. AI 진단에서 물어볼 때도 같이 찾아봐요") }
                itemsIndexed(docs) { i, d -> TableRow(i) { Text(d, Modifier.weight(1f)); TextButton(onClick = { AppGraph.manual.removeDocument(d); docs = AppGraph.manual.docs }) { Text("빼기") } } }
            }
        }
    }
}

private fun displayName(ctx: Context, u: Uri): String =
    ctx.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: u.lastPathSegment ?: "문서"

/** 자료를 쪽마다 글로. 지침서 PDF 는 수백 MB 이기도 해서 메모리 대신 임시 파일에 두고 읽어요 */
internal fun extractPages(ctx: Context, u: Uri, name: String): List<String> {
    val input = ctx.contentResolver.openInputStream(u) ?: error("열 수 없어요")
    if (!name.lowercase().endsWith(".pdf") && ctx.contentResolver.getType(u) != "application/pdf") return koText(input.use { it.readBytes() }).chunked(3000)
    val mem = com.tom_roush.pdfbox.io.MemoryUsageSetting.setupTempFileOnly().setTempDir(ctx.cacheDir)
    return input.use { s -> PDDocument.load(s, mem).use { doc -> val strip = PDFTextStripper(); (1..doc.numberOfPages).map { p -> strip.startPage = p; strip.endPage = p; strip.getText(doc) } } }
}

/** 한글 텍스트 파일은 윈도우에서 만든 옛 방식(CP949)도 흔해요. UTF-8 로 안 읽히면 그걸로 읽어요 */
internal fun koText(b: ByteArray): String = try { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString().removePrefix("\uFEFF") }
    catch (_: java.nio.charset.CharacterCodingException) { String(b, runCatching { java.nio.charset.Charset.forName("MS949") }.getOrElse { java.nio.charset.Charset.forName("EUC-KR") }) }

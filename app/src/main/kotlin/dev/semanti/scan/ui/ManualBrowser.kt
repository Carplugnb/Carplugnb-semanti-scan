package dev.semanti.scan.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.ClaudeLauncher
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str

/**
 * 정비지침서 브라우저.
 * - 로그인은 사용자가 사이트에 직접 해요(앱은 비밀번호를 보지도 저장하지도 않아요 — 자바스크립트 다리도 안 붙여요).
 * - 앱은 페이지를 저절로 모으지 않아요. 사용자가 'AI에게 보여 주기'를 누를 때만 지금 화면의 글을 한 번 읽어
 *   메모리에 두고(저장·업로드 안 함), 사용자가 고른 AI 가 manual_page 도구로 읽어요.
 * - 사이트 이용약관은 사용자가 확인해야 해요.
 */
private data class Site(val name: String, val url: String)
private val DEFAULT_SITES = listOf(Site("현대 GSW", "https://gsw.hyundai.com"), Site("기아 GSW", "https://gsw.kia.com"))

private fun loadSites(): List<Site> = runCatching {
    Json.parse(AppGraph.settings.manualSites).arr().map { it.obj().let { m -> Site(m.str("name") ?: "", m.str("url") ?: "") } }.filter { it.url.startsWith("https://") }
}.getOrNull()?.takeIf { it.isNotEmpty() } ?: DEFAULT_SITES

/** 한국어 페이지를 달라고 알려요 — 기기 언어가 영어여도 국내 정비 사이트가 한글을 ?로 바꿔 보내지 않게 */
internal val KO_HEADERS = mapOf("Accept-Language" to "ko-KR,ko;q=0.9,en;q=0.5")

private fun saveSites(list: List<Site>) { AppGraph.settings.manualSites = Json.stringify(list.map { mapOf("name" to it.name, "url" to it.url) }) }

@OptIn(ExperimentalLayoutApi::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ManualBrowserScreen(activity: MainActivity) {
    var sites by remember { mutableStateOf(loadSites()) }
    var current by remember { mutableStateOf(sites.first()) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableStateOf(0) }
    var title by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var askWhere by remember { mutableStateOf(false) }
    val shared by AppGraph.manualPage.collectAsStateWithLifecycle()
    val codes = remember { AppGraph.lastReport.value?.let { r -> (r.obdDtcs.map { it.code } + r.systems.flatMap { s -> s.dtcs.map { it.code } }).distinct() }.orEmpty() }
    LaunchedEffect(sites) { ManualController.hosts = sites.mapNotNull { runCatching { android.net.Uri.parse(it.url).host?.lowercase() }.getOrNull() }.toSet() }
    DisposableEffect(Unit) { onDispose { CookieManager.getInstance().flush(); ManualController.web = null; web?.destroy() } }
    val aiAct by ManualController.lastAction.collectAsStateWithLifecycle()
    val aiPaused by ManualController.paused.collectAsStateWithLifecycle()
    var nowT by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(aiAct) { while (true) { nowT = System.currentTimeMillis(); kotlinx.coroutines.delay(1000) } }
    BackHandler(enabled = web?.canGoBack() == true) { web?.goBack() }

    fun capture(then: () -> Unit) {
        val w = web ?: return
        w.evaluateJavascript("(function(){return document.title+'\\n\\n'+(document.body?document.body.innerText:'')})()") { raw ->
            val text = runCatching { Json.parse(raw) as? String }.getOrNull().orEmpty().trim()
            if (text.length < 20) { msg = "이 화면에서 글을 읽지 못했어요(그림·PDF 뷰어일 수 있어요)."; return@evaluateJavascript }
            AppGraph.manualPage.value = mapOf("shared" to true, "site" to current.name, "title" to (w.title ?: ""), "url" to (w.url ?: ""),
                "capturedAt" to System.currentTimeMillis(), "text" to text.take(20000), "truncated" to (text.length > 20000))
            msg = "이 화면을 AI 에게 보여 줄 준비가 됐어요(${text.length.coerceAtMost(20000)}자, 저장하지 않아요)"
            then()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                sites.forEach { s -> FilterChip(selected = current == s, onClick = { current = s; web?.loadUrl(s.url, KO_HEADERS) }, label = { Text(s.name) }) }
                TextButton(onClick = { adding = true }) { Text("사이트 추가") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { capture { askWhere = true } }) { Text("이 화면 AI에게 보여 주기") }
                if (codes.isNotEmpty()) OutlinedButton(onClick = {
                    activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("DTC", codes.joinToString(" ")))
                    msg = "고장코드 ${codes.joinToString(" ")} 를 복사했어요. 사이트 검색창에 붙여 넣으세요."
                }) { Text("고장코드 복사") }
                if (shared != null) TextButton(onClick = { AppGraph.manualPage.value = null; msg = "보여 준 화면을 지웠어요" }) { Text("보여 준 화면 지우기") }
                TextButton(onClick = {
                    CookieManager.getInstance().removeAllCookies(null); web?.clearHistory(); web?.loadUrl(current.url, KO_HEADERS); msg = "로그인 기록을 지웠어요"
                }) { Text("로그아웃(기록 지우기)") }
            }
            aiAct?.takeIf { nowT - it.first < 8000 || aiPaused }?.let { (_, what) ->
                androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.medium) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (aiPaused) "AI 탐색을 멈춰 뒀어요" else "AI 가 보는 중 · $what", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { ManualController.paused.value = !aiPaused }) { Text(if (aiPaused) "다시 허용" else "AI 멈추기") }
                    }
                }
            }
            msg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text("로그인은 직접 해요. 로그인해 두면 AI 가 이 화면에서 직접 검색하고 눌러 볼 수 있어요(사람 속도로, 보는 앞에서만, 계정·저장 버튼은 못 눌러요). 사이트 이용약관을 지켜 주세요.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
        }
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
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val u = request.url
                        return when (u.scheme) {
                            "https" -> false
                            "http" -> { view.loadUrl(u.buildUpon().scheme("https").build().toString(), KO_HEADERS); true }
                            else -> true
                        }
                    }
                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                        if (request.isForMainFrame) msg = "이 페이지를 열지 못했어요(${error.description}). 사이트가 보안 연결(https)을 지원하지 않으면 앱에서는 열 수 없어요."
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView, p: Int) { progress = p; ManualController.loading = p < 100 }
                    override fun onReceivedTitle(view: WebView, t: String?) { title = t.orEmpty() }
                }
                loadUrl(current.url, KO_HEADERS)
                web = this
                ManualController.web = this
            }
        })
    }

    if (askWhere) AlertDialog(onDismissRequest = { askWhere = false },
        title = { Text("어느 AI 에게 보여 줄까요?") },
        text = { Text("화면 글은 이 기기 메모리에만 있고, 고른 AI 가 읽을 때만 넘어가요.") },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = {
                    askWhere = false
                    ClaudeLauncher.open(activity, "Semanti Scan 정비지침서 브라우저에서 화면 하나를 보여 줬어. manual_page 도구로 읽고(더 찾아볼 게 있으면 manual_browser 로 직접 검색해도 돼)" +
                        (if (codes.isNotEmpty()) " 지금 고장코드(${codes.joinToString()})와 연결해서" else "") + " 핵심 절차·규정값·주의사항만 정리해 줘.")
                }) { Text("Claude 앱") }
                Button(onClick = {
                    askWhere = false
                    Ui.aiDraft.value = "방금 보여 준 정비지침서 화면(manual_page)을 읽고" + (if (codes.isNotEmpty()) " 고장코드 ${codes.joinToString()}와 연결해서" else "") + " 핵심 절차와 규정값을 정리해 줘."
                    Ui.tab.value = Tab.AI
                }) { Text("앱 안 AI") }
            }
        },
        dismissButton = { TextButton(onClick = { askWhere = false }) { Text("취소") } })

    if (adding) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("https://") }
        AlertDialog(onDismissRequest = { adding = false }, title = { Text("정비지침서 사이트 추가") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("이름 (예: KGM)") }, singleLine = true)
                    OutlinedTextField(url, { url = it.trim() }, label = { Text("주소 (https://…)") }, singleLine = true)
                    if (sites != DEFAULT_SITES) TextButton(onClick = { sites = DEFAULT_SITES; saveSites(sites); adding = false }) { Text("기본 목록으로 되돌리기") }
                }
            },
            confirmButton = { Button(enabled = name.isNotBlank() && url.startsWith("https://") && url.length > 10, onClick = {
                val s = Site(name.trim(), url); sites = sites + s; saveSites(sites); current = s; web?.loadUrl(url, KO_HEADERS); adding = false
            }) { Text("추가") } },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("취소") } })
    }
}

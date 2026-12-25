package dev.semanti.scan.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.semanti.scan.AppGraph
import dev.semanti.scan.Http
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request

/** Claude 앱 연결용 다리를 본인 Cloudflare 계정에 올리는 순서. 비밀값은 이 기기에서 만들고 다른 데로 보내지 않아요. */
object BridgeSetup {
    const val DEPLOY_URL = "https://deploy.workers.cloudflare.com/?url=https://github.com/Carplugnb/Carplugnb-semanti-scan/tree/main/worker"

    fun newSecret(): String { val b = ByteArray(32); SecureRandom().nextBytes(b); return b.joinToString("") { "%02x".format(it) } }

    /** 붙여 넣은 주소 정리: https 붙이기, 뒤쪽 경로 떼기 */
    fun cleanUrl(raw: String): String {
        val t = raw.trim().ifEmpty { return "" }
        val u = Uri.parse(if (t.startsWith("http")) t else "https://$t")
        return "https://${u.host ?: return ""}" + (if (u.port > 0) ":${u.port}" else "")
    }

    /** 다리가 살아 있고 두 비밀값이 맞는지 확인. 도구 호출은 하지 않아요 */
    fun test(base: String, phoneToken: String, mcpSecret: String): String {
        fun code(path: String, auth: String? = null) = Http.client.newCall(Request.Builder().url(base + path).apply { auth?.let { header("Authorization", "Bearer $it") } }.build()).execute().use { it.code to (it.body?.string() ?: "") }
        val (c, body) = code("/")
        if (c != 200 || !body.contains("Semanti Scan bridge")) return "이 주소는 다리가 아니에요(HTTP $c). Cloudflare 배포가 끝났는지, 주소를 맞게 붙였는지 확인해 주세요."
        // 웹소켓이 아니라서 맞는 토큰이면 426, 틀리면 401
        if (code("/phone", phoneToken).first == 401) return "다리는 살아 있는데 폰 토큰이 달라요. Cloudflare 의 PHONE_TOKEN 을 앱 값과 같게 맞춰 주세요."
        // GET 은 안 받아서 맞는 비밀값이면 405, 틀리면 404
        if (code("/mcp/$mcpSecret").first == 404) return "다리는 살아 있는데 커넥터 비밀값이 달라요. Cloudflare 의 MCP_SECRET 을 앱 값과 같게 맞춰 주세요."
        return "연결 확인 끝 — 주소와 비밀값 두 개가 모두 맞아요. 위쪽 'Claude 앱 연결' 스위치를 켜고, Claude 앱에 커넥터 주소를 등록하면 돼요."
    }
}

/** 열쇠가 되는 값을 복사해요. 안드로이드 13 부터 화면에 내용이 미리 보이지 않게 표시해 둬요 */
internal fun copySecret(ctx: Context, label: String, text: String) {
    val clip = ClipData.newPlainText(label, text)
    clip.description.extras = PersistableBundle().apply { putBoolean(if (android.os.Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true) }
    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BridgeSetupPanel() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = AppGraph.settings
    var token by remember { mutableStateOf(s.phoneToken) }
    var secret by remember { mutableStateOf(s.mcpSecret) }
    var url by remember { mutableStateOf(s.bridgeUrl) }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val ready = token.length >= 16 && secret.length >= 16
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Claude 앱이 이 기기의 진단기를 쓰려면 중간 다리가 하나 필요해요. 본인 Cloudflare 계정(무료 요금제로 가능)에 올려요. GitHub·Cloudflare 로그인이 필요해요.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("1. 비밀값 두 개 만들기", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!ready) Button(onClick = {
                if (token.length < 16) { token = BridgeSetup.newSecret(); s.phoneToken = token }
                if (secret.length < 16) { secret = BridgeSetup.newSecret(); s.mcpSecret = secret }
                msg = "만들어서 이 기기에 저장했어요."
            }) { Text("비밀값 만들기") }
            else {
                OutlinedButton(onClick = { copySecret(ctx, "PHONE_TOKEN", token); msg = "폰 토큰을 복사했어요 → PHONE_TOKEN 칸에 붙여 넣으세요" }) { Text("폰 토큰 복사") }
                OutlinedButton(onClick = { copySecret(ctx, "MCP_SECRET", secret); msg = "커넥터 비밀값을 복사했어요 → MCP_SECRET 칸에 붙여 넣으세요" }) { Text("커넥터 비밀값 복사") }
            }
        }
        Text("2. Cloudflare 에 올리기", style = MaterialTheme.typography.titleSmall)
        Text("열린 화면에서 PHONE_TOKEN, MCP_SECRET 칸에 위에서 복사한 값을 넣고 배포를 눌러요.", style = MaterialTheme.typography.bodySmall)
        Button(enabled = ready, onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BridgeSetup.DEPLOY_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { msg = "브라우저를 열지 못했어요" } }) { Text("배포 화면 열기") }
        Text("3. 만들어진 주소 붙여 넣고 확인", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(url, { url = it }, label = { Text("https://….workers.dev") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(enabled = ready && url.isNotBlank() && !busy, onClick = {
            val u = BridgeSetup.cleanUrl(url); if (u.isEmpty()) { msg = "주소 형식이 아니에요" } else {
                url = u; s.bridgeUrl = u; busy = true; msg = "확인 중…"
                scope.launch { msg = withContext(Dispatchers.IO) { runCatching { BridgeSetup.test(u, token, secret) }.getOrElse { "연결하지 못했어요: ${it.message}" } }; busy = false }
            }
        }) { Text("저장하고 확인") }
        msg?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
        if (ready && url.isNotBlank()) {
            Text("4. Claude 앱에 등록", style = MaterialTheme.typography.titleSmall)
            Text("Claude 의 커넥터 설정에서 '사용자 지정 커넥터 추가'에 아래 주소를 넣어요. 주소 자체가 열쇠라 다른 사람에게 보여 주지 마세요.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { copySecret(ctx, "MCP", BridgeSetup.cleanUrl(url) + "/mcp/" + secret); msg = "커넥터 주소를 복사했어요" }) { Text("커넥터 주소 복사") }
        }
    }
}

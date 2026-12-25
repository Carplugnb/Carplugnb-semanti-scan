package dev.semanti.scan.ai

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import dev.semanti.scan.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

/**
 * 기기 안(온디바이스) AI 모델: 기기 램에 맞는 모델을 고르고 내려받아요.
 * 모델은 APK 에 넣지 않고(2~4GB) 필요할 때 Hugging Face(LiteRT Community)에서 받아요. 모두 Apache-2.0.
 */
object LocalModels {
    /**
     * smart: 쉬운 말 똑똑함(1~3) · cpuOnly: GPU 에서 말이 반복되는 모델은 CPU 로 · maxTokens: 모델이 버티는 문맥 길이 · pick: 그 램 칸의 기본 추천
     */
    data class Model(val id: String, val name: String, val file: String, val url: String, val sizeMb: Int, val minRamGb: Int, val note: String,
                     val smart: Int = 1, val cpuOnly: Boolean = false, val maxTokens: Int = 8192, val pick: Boolean = true, val textToolCalls: Boolean = false)

    val CATALOG = listOf(
        Model("qwen25-1_5b", "Qwen2.5 1.5B", "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
            "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
            1524, 4, "가장 가벼움 · 짧은 질문만", smart = 1, maxTokens = 4096),
        Model("gemma4-e2b", "Gemma 4 E2B", "gemma-4-E2B-it.litertlm",
            "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
            2367, 6, "읽은 값으로 질문 답하기 · 손님 설명 쓰기", smart = 2),
        Model("gemma4-e4b", "Gemma 4 E4B", "gemma-4-E4B-it.litertlm",
            "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm",
            3325, 12, "질문 답에 더해 원인 순서 검토 소견까지", smart = 3),
        // Qwen3.5 4B (litert-community 변환, Apache-2.0). 도구 호출을 글로 돌려줄 때가 있어서 앱이 직접 읽어요.
        // int8 은 GPU 에서 긴 답이 반복되는 문제가 알려져 있어 CPU 로 돌려요. 문맥은 4096 토큰까지.
        Model("qwen35-4b", "Qwen3.5 4B", "Qwen3.5-4B_int8.litertlm",
            "https://huggingface.co/litert-community/Qwen3.5-4B/resolve/main/Qwen3.5-4B_int8.litertlm",
            4214, 12, "E4B 와 같은 일 · CPU 로 돌아서 느려요",
            smart = 3, cpuOnly = true, maxTokens = 4096, pick = false, textToolCalls = true),
    )

    fun ramGb(ctx: Context): Double {
        val mi = ActivityManager.MemoryInfo(); (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
        return mi.totalMem / 1024.0 / 1024 / 1024
    }

    /** 모델을 돌리는 엔진(LiteRT-LM)은 64비트 기기에서만 돌아요 */
    val supported = android.os.Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()

    /** 램으로 고른 추천 모델(없으면 null = 기기 안 모델은 무리) */
    fun recommended(ctx: Context): Model? {
        if (!supported) return null
        val ram = ramGb(ctx) + 0.5   // 표기 용량보다 조금 적게 잡히는 걸 감안
        return CATALOG.filter { ram >= it.minRamGb && it.pick }.maxByOrNull { it.minRamGb }
    }

    fun dir(ctx: Context) = File(ctx.filesDir, "models").apply { mkdirs() }
    fun path(ctx: Context, m: Model) = File(dir(ctx), m.file)
    fun isReady(ctx: Context, m: Model) = path(ctx, m).let { it.exists() && it.length() > m.sizeMb * 1024L * 1024 * 9 / 10 }
    fun freeGb(ctx: Context) = StatFs(ctx.filesDir.path).availableBytes / 1024.0 / 1024 / 1024
    fun byId(id: String) = CATALOG.firstOrNull { it.id == id }

    data class Download(val id: String, val done: Long, val total: Long, val error: String? = null, val finished: Boolean = false)
    val download = MutableStateFlow<Download?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val http = dev.semanti.scan.Http.client.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()

    /** 이어받기 지원(.part). 화면을 벗어나도 계속 받아요. */
    fun start(ctx: Context, m: Model) {
        if (job?.isActive == true) return
        job = scope.launch {
            val part = File(dir(ctx), m.file + ".part")
            try {
                val have = if (part.exists()) part.length() else 0L
                if (freeGb(ctx) < (m.sizeMb - have / 1048576.0) / 1024 + 0.5) error("저장 공간이 부족해요 (${"%.1f".format(freeGb(ctx))}GB 남음)")
                val req = Request.Builder().url(m.url).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
                http.newCall(req).execute().use { r ->
                    if (r.code == 416 && have > 0) return@use   // 다 받아 놓고 검사하기 전에 앱이 꺼졌던 파일: 아래 검사로 바로 가요
                    if (!r.isSuccessful) error("내려받기 실패 ${r.code}")
                    val resumed = r.code == 206
                    val body = r.body ?: error("빈 응답")
                    val total = (if (resumed) have else 0L) + body.contentLength().coerceAtLeast(0)
                    RandomAccessFile(part, "rw").use { out ->
                        if (!resumed) out.setLength(0) else out.seek(have)
                        var done = if (resumed) have else 0L
                        val buf = ByteArray(1 shl 16); val input = body.byteStream()
                        var last = 0L
                        while (isActive) {
                            val n = input.read(buf); if (n < 0) break
                            out.write(buf, 0, n); done += n
                            if (done - last > 4_000_000) { last = done; download.value = Download(m.id, done, total) }
                        }
                        if (!isActive) return@launch
                    }
                }
                // 무결성 검사: Hugging Face 가 알려 주는 SHA-256(X-Linked-Etag)과 받은 파일을 비교해요
                download.value = Download(m.id, 1, 1)
                val expected = expectedSha256(m.url)
                if (expected != null) {
                    val got = sha256(part)
                    if (!got.equals(expected, ignoreCase = true)) { part.delete(); error("받은 파일이 원본과 달라요(손상 또는 변조). 다시 받아 주세요") }
                }
                if (!part.renameTo(path(ctx, m))) error("받은 파일을 저장하지 못했어요. 다시 눌러 주세요")
                download.value = Download(m.id, 1, 1, finished = true)
                AppGraph.settings.localModel = m.id
            } catch (e: Exception) {
                download.value = Download(m.id, part.length(), 0, error = e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun cancel() { job?.cancel(); download.value = null }

    /** Hugging Face resolve 주소가 리다이렉트 전에 주는 LFS SHA-256. 못 받으면 null(검사 생략) */
    private fun expectedSha256(url: String): String? = runCatching {
        http.newBuilder().followRedirects(false).build().newCall(Request.Builder().url(url).head().build()).execute().use { r ->
            (r.header("X-Linked-Etag") ?: r.header("x-linked-etag"))?.trim('"', 'W', '/', ' ')?.takeIf { it.length == 64 && it.all { c -> c.isLetterOrDigit() } }
        }
    }.getOrNull()

    private fun sha256(f: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered(1 shl 20).use { inp -> val buf = ByteArray(1 shl 20); while (true) { val n = inp.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun delete(ctx: Context, m: Model) {
        if (AppGraph.settings.localModel == m.id) AppGraph.settings.localModel = ""
        LocalAgent.drop()
        path(ctx, m).delete(); File(dir(ctx), m.file + ".part").delete()
    }
}

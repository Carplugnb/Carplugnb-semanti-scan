package dev.semanti.scan

import dev.semanti.scan.core.agent.HttpPost
import dev.semanti.scan.core.agent.Lan
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

object Http {
    // 앱 설정은 http 를 허용하지만(집 컴퓨터 AI 서버가 http 예요) 집 안 주소가 아니면 보내기 전에 막아요. https 에서 http 로 넘겨 보내는 것도 안 따라가요
    private val guard = Interceptor { c -> val u = c.request().url; if (!u.isHttps && !Lan.isLocal(u.host)) throw IOException(Lan.WHY); c.proceed(c.request()) }
    val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).followSslRedirects(false).addInterceptor(guard).addNetworkInterceptor(guard).build()
    val post = HttpPost { url, headers, body, timeoutMs ->
        val c = client.newBuilder().readTimeout(timeoutMs, TimeUnit.MILLISECONDS).callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        val req = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }
            .post(body.toRequestBody("application/json".toMediaType())).build()
        val call = c.newCall(req); asking = call
        try { call.execute().use { it.code to (it.body?.string() ?: "") } } finally { if (asking === call) asking = null }
    }
    /** AI 의 답을 기다리는 요청. '멈추기'를 누르면 끊어요 */
    @Volatile private var asking: okhttp3.Call? = null
    fun stopAsk() { asking?.cancel() }
    fun postJson(url: String, body: String): Pair<Int, String> = client.newCall(Request.Builder().url(url)
        .post(body.toRequestBody("application/json".toMediaType())).build()).execute().use { it.code to (it.body?.string() ?: "") }

    fun get(url: String, maxS: Long = 0): String = (if (maxS > 0) client.newBuilder().callTimeout(maxS, TimeUnit.SECONDS).build() else client).newCall(Request.Builder().url(url).build()).execute().use {
        if (!it.isSuccessful) throw IllegalStateException("HTTP ${it.code}")
        it.body?.string() ?: ""
    }
}

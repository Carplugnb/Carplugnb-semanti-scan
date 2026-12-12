package dev.semanti.scan

import dev.semanti.scan.core.agent.HttpPost
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

object Http {
    val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).build()
    val post = HttpPost { url, headers, body, timeoutMs ->
        val c = client.newBuilder().readTimeout(timeoutMs, TimeUnit.MILLISECONDS).callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        val req = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }
            .post(body.toRequestBody("application/json".toMediaType())).build()
        c.newCall(req).execute().use { it.code to (it.body?.string() ?: "") }
    }
    fun postJson(url: String, body: String): Pair<Int, String> = client.newCall(Request.Builder().url(url)
        .post(body.toRequestBody("application/json".toMediaType())).build()).execute().use { it.code to (it.body?.string() ?: "") }

    fun get(url: String): String = client.newCall(Request.Builder().url(url).build()).execute().use {
        if (!it.isSuccessful) throw IllegalStateException("HTTP ${it.code}")
        it.body?.string() ?: ""
    }
}

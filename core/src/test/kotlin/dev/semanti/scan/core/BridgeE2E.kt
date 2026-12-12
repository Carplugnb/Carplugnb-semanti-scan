package dev.semanti.scan.core

import dev.semanti.scan.core.bridge.BridgeProtocol
import dev.semanti.scan.core.elm.AdapterCalibrator
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.sim.FakeElm327
import dev.semanti.scan.core.tools.ApprovalGate
import dev.semanti.scan.core.tools.DiagnosticTools
import dev.semanti.scan.core.tools.VehicleHost
import dev.semanti.scan.core.vehicle.SignalSet
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.util.concurrent.CompletionStage

/** 로컬 다리(wrangler dev)에 가상 차를 붙이고 MCP 로 전체 스캔까지 해 보는 끝-끝 검사 */
object BridgeE2E {
    @JvmStatic fun main(args: Array<String>) {
        val base = args.getOrElse(0) { "http://127.0.0.1:8799" }
        val elm = ElmConnection(FakeElm327())
        AdapterCalibrator(elm).run("데모")
        val host = object : VehicleHost {
            override val elm = elm
            override val signalSet: SignalSet? = null
            override fun connect() = mapOf("ok" to true)
            override fun status() = mapOf("adapter" to elm.version, "protocol" to elm.protocol.label)
        }
        val tools = DiagnosticTools.build(host, ApprovalGate { _, _, _, _ -> false })
        val client = HttpClient.newHttpClient()
        lateinit var ws: WebSocket
        val proto = BridgeProtocol(tools, "E2E 가상 태블릿", { ws.sendText(it, true) }, onLog = { println("  [앱] $it") })
        ws = client.newWebSocketBuilder().header("Authorization", "Bearer dev-phone-token")
            .buildAsync(URI.create(base.replace("http", "ws") + "/phone"), object : WebSocket.Listener {
                val sb = StringBuilder()
                override fun onText(w: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
                    sb.append(data); if (last) { proto.onMessage(sb.toString()); sb.clear() }
                    w.request(1); return null
                }
            }).join()
        proto.onOpen()
        Thread.sleep(500)
        fun rpc(method: String, params: Map<String, Any?>): Map<String, Any?> {
            val body = Json.stringify(mapOf("jsonrpc" to "2.0", "id" to 1, "method" to method, "params" to params))
            val r = client.send(HttpRequest.newBuilder(URI.create("$base/mcp/dev-mcp-secret")).header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString())
            return Json.parse(r.body()).obj()
        }
        val list = rpc("tools/list", emptyMap())["result"].obj()["tools"].arr()
        println("MCP 도구 ${list.size}개: " + list.joinToString { it.obj()["name"].toString() })
        val scan = rpc("tools/call", mapOf("name" to "full_scan", "arguments" to emptyMap<String, Any?>()))["result"].obj()
        val text = scan["content"].arr().first().obj()["text"].toString()
        val summary = Json.parse(text).obj()["summary"]
        println("전체 스캔 요약: $summary")
        val blocked = rpc("tools/call", mapOf("name" to "uds_request", "arguments" to mapOf("ecu" to "7E0", "payload" to "2EF19001")))["result"].obj()
        println("쓰기 시도: isError=${blocked["isError"]} · " + blocked["content"].arr().first().obj()["text"])
        val clear = rpc("tools/call", mapOf("name" to "obd_clear_dtcs", "arguments" to emptyMap<String, Any?>()))["result"].obj()
        println("승인 없는 삭제: isError=${clear["isError"]}")
        val ok = list.size >= 19 && summary.obj()["fault"] == 2L && blocked["isError"] == true && clear["isError"] == true
        println(if (ok) "끝-끝 검사 통과" else "끝-끝 검사 실패")
        ws.sendClose(1000, "bye").join(); proto.shutdown()
        if (!ok) kotlin.system.exitProcess(1)
    }
}

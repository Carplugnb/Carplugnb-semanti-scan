package dev.semanti.scan

import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.sim.FakeElm327
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/*
 * 기기 밖에 있어야 할 것들을 기기 안에서 흉내 내요: 와이파이 진단기 · 집 컴퓨터 AI 서버 · Claude 앱과 잇는 다리.
 * 앱은 진짜와 똑같이 소켓으로 붙어요.
 */

private val HOME: InetAddress = InetAddress.getByName("127.0.0.1")

/** 와이파이 진단기: 받은 글자를 가상 차에 넘기고 답을 돌려줘요 */
class FakeWifiDongle(at: Int = 0) : AutoCloseable {
    private val srv = ServerSocket(at, 4, HOME); val port = srv.localPort; var car = FakeElm327(latencyMs = 5); @Volatile private var now: Socket? = null
    init { thread(isDaemon = true) { while (!srv.isClosed) { val s = runCatching { srv.accept() }.getOrNull() ?: break; now = s; s.tcpNoDelay = true; val c = car
        thread(isDaemon = true) { val x = ByteArray(512); while (!s.isClosed) { val n = runCatching { c.read(x, 20) }.getOrDefault(-1); if (n < 0) break; if (n > 0) runCatching { s.getOutputStream().write(x, 0, n) } } }
        thread(isDaemon = true) { val b = ByteArray(512); while (true) { val n = runCatching { s.getInputStream().read(b) }.getOrDefault(-1); if (n < 0) break; c.write(b.copyOf(n)) }; runCatching { s.close() } } } } }   // 앱이 끊으면 여기서도 닫아야, 옛 연결이 다음 연결의 답을 가로채지 않아요
    /** 진단기를 뽑은 것처럼 */
    fun drop() { runCatching { now?.close() } }
    override fun close() { drop(); runCatching { srv.close() } }
}

/** 가상 테슬라의 열쇠 쪽. 컴퓨터의 bt_dongle.py 가 블루투스로 받은 것을 그대로 넘겨줘요 */
class FakeTeslaRadio(at: Int, val car: dev.semanti.scan.core.sim.FakeTeslaKey) : AutoCloseable {
    private val srv = ServerSocket(at, 4, HOME); @Volatile private var now: Socket? = null; @Volatile var links = 0
    init { thread(isDaemon = true) { while (!srv.isClosed) { val s = runCatching { srv.accept() }.getOrNull() ?: break; now = s; links++; s.tcpNoDelay = true
        thread(isDaemon = true) { val o = s.getOutputStream(); while (!s.isClosed) { val m = car.receive(100) ?: continue; if (runCatching { o.write(dev.semanti.scan.core.tesla.TeslaFrames.wrap(m)); o.flush() }.isFailure) break } }
        thread(isDaemon = true) { val i = DataInputStream(s.getInputStream()); runCatching { while (true) { val b = ByteArray(i.readUnsignedShort()); i.readFully(b); car.send(b) } }; runCatching { s.close() } } } } }
    /** 차에서 멀어진 것처럼 */
    fun drop() { runCatching { now?.close() } }
    override fun close() { drop(); runCatching { srv.close() } }
}

/** OpenAI 방식 AI 서버. answer 는 받은 요청을 보고 (상태, 본문)을 돌려줘요 */
class FakeAiServer(private val answer: (Map<String, Any?>) -> Pair<Int, String>) : AutoCloseable {
    private val srv = ServerSocket(0, 8, HOME); val port = srv.localPort; val asked = CopyOnWriteArrayList<Map<String, Any?>>(); private val open = CopyOnWriteArrayList<Socket>()
    init { thread(isDaemon = true) { while (!srv.isClosed) { val s = runCatching { srv.accept() }.getOrNull() ?: break; open += s; thread(isDaemon = true) { runCatching { serve(s) } } } } }
    private fun serve(s: Socket) = s.use {
        val inp = DataInputStream(s.getInputStream().buffered()); while (true) {
            val first = line(inp) ?: return@use; var len = 0; while (true) { val h = line(inp) ?: return@use; if (h.isEmpty()) break; if (h.startsWith("content-length:", true)) len = h.substringAfter(':').trim().toInt() }
            val body = ByteArray(len).also { b -> inp.readFully(b) }.toString(Charsets.UTF_8)
            @Suppress("UNCHECKED_CAST") val req = (runCatching { Json.parse(body) }.getOrNull() as? Map<String, Any?> ?: emptyMap()) + ("path" to first.split(' ').getOrElse(1) { "" })
            asked += req; val (code, text) = answer(req); val b = text.toByteArray()
            s.getOutputStream().apply { write("HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${b.size}\r\n\r\n".toByteArray()); write(b); flush() }
        }
    }
    override fun close() { runCatching { srv.close() }; open.forEach { runCatching { it.close() } } }
    companion object {
        fun say(text: String) = 200 to Json.stringify(mapOf("choices" to listOf(mapOf("message" to mapOf("role" to "assistant", "content" to text)))))
        fun use(tool: String, args: Map<String, Any?> = emptyMap()) = 200 to Json.stringify(mapOf("choices" to listOf(mapOf("message" to mapOf("role" to "assistant", "content" to "",
            "tool_calls" to listOf(mapOf("id" to "c1", "type" to "function", "function" to mapOf("name" to tool, "arguments" to Json.stringify(args)))))))))
    }
}

/** Claude 앱과 잇는 다리(Cloudflare 워커)가 하는 일 가운데 폰 쪽: 웹소켓으로 붙은 앱에 도구를 부르고 답을 받아요 */
class FakeBridge(private val token: String) : AutoCloseable {
    private val srv = ServerSocket(0, 4, HOME); val port = srv.localPort; val got = LinkedBlockingQueue<Map<String, Any?>>(); @Volatile private var out: OutputStream? = null; @Volatile var links = 0; @Volatile var refused = 0; @Volatile private var now: Socket? = null
    init { thread(isDaemon = true) { while (!srv.isClosed) { val s = runCatching { srv.accept() }.getOrNull() ?: break; thread(isDaemon = true) { runCatching { serve(s) } } } } }
    private fun serve(s: Socket) {
        val inp = DataInputStream(s.getInputStream().buffered()); val first = line(inp) ?: return; val head = HashMap<String, String>(); while (true) { val h = line(inp) ?: return; if (h.isEmpty()) break; head[h.substringBefore(':').lowercase()] = h.substringAfter(':').trim() }
        val o = s.getOutputStream()
        if (!first.startsWith("GET /phone ") || head["authorization"] != "Bearer $token") { refused++; o.write("HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); o.flush(); s.close(); return }
        val key = android.util.Base64.encodeToString(MessageDigest.getInstance("SHA-1").digest((head["sec-websocket-key"] + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()), android.util.Base64.NO_WRAP)
        o.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $key\r\n\r\n".toByteArray()); o.flush(); out = o; now = s; links++
        val text = java.io.ByteArrayOutputStream()
        while (true) {
            val a = inp.readUnsignedByte(); val b = inp.readUnsignedByte(); var len = (b and 0x7F).toLong(); if (len == 126L) len = inp.readUnsignedShort().toLong() else if (len == 127L) len = inp.readLong()
            val mask = if (b and 0x80 != 0) ByteArray(4).also { inp.readFully(it) } else null; val d = ByteArray(len.toInt()).also { inp.readFully(it) }; if (mask != null) for (i in d.indices) d[i] = (d[i].toInt() xor mask[i % 4].toInt()).toByte()
            when (a and 0x0F) {
                0, 1 -> { text.write(d); if (a and 0x80 != 0) { @Suppress("UNCHECKED_CAST") got += Json.parse(text.toString("UTF-8")) as Map<String, Any?>; text.reset() } }
                8 -> { frame(o, 8, d); s.close(); return }
                9 -> frame(o, 10, d)
            }
        }
    }
    @Synchronized private fun frame(o: OutputStream, op: Int, d: ByteArray) { o.write(0x80 or op); if (d.size < 126) o.write(d.size) else { o.write(126); o.write(d.size shr 8); o.write(d.size and 255) }; o.write(d); o.flush() }
    /** 도구 하나 부르기. 폰이 돌려준 것(없으면 null) */
    fun call(name: String, args: Map<String, Any?> = emptyMap(), ms: Long = 30_000): Map<String, Any?>? {
        val id = "t${System.nanoTime()}"; frame(out!!, 1, Json.stringify(mapOf("type" to "call", "id" to id, "name" to name, "arguments" to args)).toByteArray()); return wait(ms) { it["type"] == "result" && it["id"] == id }
    }
    fun wait(ms: Long, ok: (Map<String, Any?>) -> Boolean): Map<String, Any?>? { val end = System.currentTimeMillis() + ms; while (true) { val left = end - System.currentTimeMillis(); if (left <= 0) return null; val m = got.poll(left, TimeUnit.MILLISECONDS) ?: return null; if (ok(m)) return m } }
    /** 서버가 새로 배포될 때처럼 연결을 끊어요 */
    fun restart() { runCatching { frame(out!!, 8, byteArrayOf(0x03, 0xE9.toByte())) }; Thread.sleep(300); runCatching { now?.close() } }
    override fun close() { runCatching { now?.close() }; runCatching { srv.close() } }
}

private fun line(i: DataInputStream): String? { val sb = StringBuilder(); while (true) { val c = i.read(); if (c < 0) return null; if (c == '\n'.code) return sb.toString().trimEnd('\r'); sb.append(c.toChar()) } }

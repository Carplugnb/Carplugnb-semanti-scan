package dev.semanti.scan.core.elm

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/** 와이파이 ELM327 (보통 192.168.0.10:35000). 폰·태블릿을 동글의 와이파이에 붙인 뒤 써요. */
class TcpTransport(
    private val host: String = "192.168.0.10",
    private val port: Int = 35000,
    socketFactory: javax.net.SocketFactory = javax.net.SocketFactory.getDefault(),  // 안드로이드: 와이파이 네트워크의 소켓 팩토리(인터넷 없는 와이파이라도 그쪽으로)
) : ElmTransport {
    override val name = "Wi-Fi $host:$port"
    // apply 안에서 port 라고 쓰면 이 설정값이 아니라 소켓의 port(아직 0)가 돼요. 그래서 also 를 써요
    private val socket: Socket = socketFactory.createSocket().also { s ->
        try { s.tcpNoDelay = true; s.connect(InetSocketAddress(host, port), 5000) }
        catch (e: IOException) { runCatching { s.close() }; throw ElmException("와이파이 진단기($host:$port)에 연결하지 못했어요. 이 기기가 진단기의 와이파이에 붙어 있는지, 주소와 포트가 맞는지 확인해 주세요") }
    }
    private val input = socket.getInputStream()
    private val output = socket.getOutputStream()
    override fun write(data: ByteArray) { output.write(data); output.flush() }
    override fun read(buffer: ByteArray, timeoutMs: Long): Int {
        socket.soTimeout = timeoutMs.toInt().coerceAtLeast(1)
        return try { input.read(buffer) } catch (_: SocketTimeoutException) { 0 } catch (_: IOException) { -1 }   // 끊기면 -1
    }
    override fun close() { runCatching { socket.close() } }
}

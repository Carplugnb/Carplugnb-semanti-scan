package dev.semanti.scan.core.elm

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
    private val socket: Socket = socketFactory.createSocket().apply { tcpNoDelay = true; connect(InetSocketAddress(host, port), 5000) }
    private val input = socket.getInputStream()
    private val output = socket.getOutputStream()
    override fun write(data: ByteArray) { output.write(data); output.flush() }
    override fun read(buffer: ByteArray, timeoutMs: Long): Int {
        socket.soTimeout = timeoutMs.toInt().coerceAtLeast(1)
        return try { input.read(buffer) } catch (_: SocketTimeoutException) { 0 }
    }
    override fun close() { runCatching { socket.close() } }
}

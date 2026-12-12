package dev.semanti.scan.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import dev.semanti.scan.core.elm.ElmException
import dev.semanti.scan.core.elm.ElmTransport
import java.util.UUID

/** 블루투스 클래식(SPP) ELM327 — 가장 흔한 ELM327 미니 */
@SuppressLint("MissingPermission")
class BluetoothSppTransport(ctx: Context, address: String) : ElmTransport {
    private val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: throw ElmException("블루투스를 쓸 수 없는 기기예요")
    private val device = adapter.getRemoteDevice(address)
    override val name: String = device.name ?: address
    private val socket: BluetoothSocket

    init {
        if (!adapter.isEnabled) throw ElmException("블루투스가 꺼져 있어요")
        adapter.cancelDiscovery()
        socket = try {
            device.createRfcommSocketToServiceRecord(SPP).also { it.connect() }
        } catch (e: Exception) {
            // 일부 클론은 보안 연결을 못 해요 → 비보안 연결로 한 번 더
            try { device.createInsecureRfcommSocketToServiceRecord(SPP).also { it.connect() } }
            catch (e2: Exception) { throw ElmException("블루투스 연결 실패: ${e2.message} (페어링·전원·다른 앱 연결 여부를 확인해 주세요)") }
        }
    }

    private val input = socket.inputStream
    private val output = socket.outputStream

    override fun write(data: ByteArray) { output.write(data); output.flush() }

    override fun read(buffer: ByteArray, timeoutMs: Long): Int {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (!socket.isConnected) return -1
            val n = try { input.available() } catch (_: Exception) { return -1 }
            if (n > 0) return input.read(buffer, 0, minOf(n, buffer.size))
            Thread.sleep(4)
        }
        return 0
    }

    override fun close() { runCatching { socket.close() } }

    companion object { val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB") }
}

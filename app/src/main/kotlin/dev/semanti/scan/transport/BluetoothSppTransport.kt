package dev.semanti.scan.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import dev.semanti.scan.FieldLog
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
        if (!adapter.isEnabled) throw ElmException(OFF)
        adapter.cancelDiscovery()
        // 싼 ELM327 클론은 연결 방식마다 되고 안 되고가 달라요. 차례로 시도해요:
        // 1) 보안 SPP  2) 비보안 SPP  3) 1번 채널 직접(서비스 기록이 없는 클론용)
        val attempts: List<Pair<String, () -> BluetoothSocket>> = listOf(
            "SPP" to { device.createRfcommSocketToServiceRecord(SPP) },
            "비보안 SPP" to { device.createInsecureRfcommSocketToServiceRecord(SPP) },
            "채널 1" to { device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType).invoke(device, 1) as BluetoothSocket },
        )
        val errors = mutableListOf<String>()
        var s: BluetoothSocket? = null
        for ((label, make) in attempts) {
            val sock = runCatching(make).getOrNull() ?: continue
            try { sock.connect(); s = sock; break }
            catch (e: Exception) { errors += "$label: ${e.message}"; runCatching { sock.close() }; Thread.sleep(300) }
        }
        socket = s ?: run { FieldLog.event("오류", "블루투스 연결 실패: " + errors.joinToString(" / ")); throw ElmException(AWAY) }   // 안드로이드가 준 영어 까닭은 기록에만 남겨요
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

    companion object { const val OFF = "블루투스가 꺼져 있어요"
        const val AWAY = "진단기에 연결하지 못했어요. 시동 키를 ON 으로 두고, 페어링(PIN 은 보통 1234 나 0000)이 돼 있는지, 다른 앱이 붙잡고 있지 않은지 봐 주세요"
        val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB") }
}

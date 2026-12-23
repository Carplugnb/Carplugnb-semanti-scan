package dev.semanti.scan.transport

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import dev.semanti.scan.core.elm.ElmException
import dev.semanti.scan.core.elm.ElmTransport

/**
 * 유선 USB ELM327 (OTG 케이블). FTDI·CH340·CP210x·PL2303 칩을 지원해요.
 * 속도(baud)를 모르면 38400 → 115200 → 9600 → 500000 순서로 ATI 를 보내 맞춰요.
 */
class UsbSerialTransport(ctx: Context, baud: String) : ElmTransport {
    private val port: UsbSerialPort
    override val name: String

    init {
        val um = ctx.getSystemService(UsbManager::class.java)
        val driver = UsbSerialProber.getDefaultProber().findAllDrivers(um).firstOrNull()
            ?: throw ElmException("USB 어댑터를 못 찾았어요 (OTG 케이블·전원을 확인해 주세요)")
        if (!um.hasPermission(driver.device)) {
            val pi = PendingIntent.getBroadcast(ctx, 0, Intent("dev.semanti.scan.USB_PERMISSION").setPackage(ctx.packageName), PendingIntent.FLAG_IMMUTABLE)
            um.requestPermission(driver.device, pi)
            throw ElmException("USB 사용 허용 창이 떴어요. 허용한 뒤 다시 연결해 주세요")
        }
        val conn = um.openDevice(driver.device) ?: throw ElmException("USB 장치를 열 수 없어요")
        port = driver.ports.first()
        try { port.open(conn) } catch (e: Exception) { runCatching { conn.close() }; throw ElmException("USB 장치를 열 수 없어요: ${e.message}") }
        name = "USB " + driver.javaClass.simpleName.removeSuffix("SerialDriver")
        val candidates = baud.toIntOrNull()?.let { listOf(it) } ?: listOf(38400, 115200, 9600, 500000)
        var found: Int? = null
        for (b in candidates) {
            port.setParameters(b, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            runCatching { port.setDTR(true); port.setRTS(true) }
            if (probe()) { found = b; break }
        }
        if (found == null) { runCatching { port.close() }; throw ElmException("USB 속도를 못 맞췄어요 (설정에서 직접 지정해 보세요)") }
    }

    private fun probe(): Boolean {
        val buf = ByteArray(256)
        runCatching { port.write("\rATI\r".toByteArray(), 300) }
        val sb = StringBuilder(); val end = System.currentTimeMillis() + 1200
        while (System.currentTimeMillis() < end) {
            val n = runCatching { port.read(buf, 100) }.getOrDefault(0)
            if (n > 0) sb.append(String(buf, 0, n, Charsets.US_ASCII))
            if (sb.contains(">")) break
        }
        return sb.contains("ELM") || sb.contains("STN")
    }

    override fun write(data: ByteArray) = port.write(data, 1000)
    override fun read(buffer: ByteArray, timeoutMs: Long): Int = try { port.read(buffer, timeoutMs.toInt().coerceAtLeast(1)) } catch (e: Exception) { -1 }
    override fun close() { runCatching { port.close() } }
}

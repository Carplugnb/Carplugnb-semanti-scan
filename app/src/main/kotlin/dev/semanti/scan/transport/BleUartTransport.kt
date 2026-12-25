package dev.semanti.scan.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import dev.semanti.scan.FieldLog
import dev.semanti.scan.core.elm.ElmException
import dev.semanti.scan.core.elm.ElmTransport
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * BLE ELM327 (vLinker, OBDLink CX, iCar, 각종 BLE 동글).
 * 알려진 UART 서비스(FFF0·FFE0·18F0·Nordic)를 먼저 찾고, 없으면 알림+쓰기 특성이 있는 서비스를 골라요.
 * 안드로이드의 BLE 는 첫 연결이 이유 없이 실패하는 일이 흔해서(상태 133 등) [open] 이 세 번까지 다시 해요.
 */
@SuppressLint("MissingPermission")
class BleUartTransport private constructor(ctx: Context, address: String, label: String) : ElmTransport {
    private val dev: BluetoothDevice = ctx.getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(address)
        ?: throw ElmException("블루투스를 쓸 수 없는 기기예요")
    override val name: String = dev.name ?: label.ifBlank { address }
    private val incoming = LinkedBlockingQueue<ByteArray>()
    private var pending: ByteArray? = null
    private val ready = CountDownLatch(1)
    private var writeChar: BluetoothGattCharacteristic? = null
    private var failure: String? = null
    private val writeLock = Object()
    @Volatile private var writeDone = true
    private val gatt: BluetoothGatt
    /** 다시 해 보면 될 수 있는 실패인지(중간에 끊김·답 없음). 서비스가 없는 것은 다시 해도 같아요 */
    @Volatile private var again = false
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var discovering = false
    private fun discover(g: BluetoothGatt) { synchronized(writeLock) { if (discovering) return; discovering = true }; g.discoverServices() }

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            // 싼 동글은 MTU 요청에 답하지 않기도 해요. 1.5초 안에 답이 없으면 그냥 서비스 찾기로 넘어가요
            if (newState == BluetoothProfile.STATE_CONNECTED) { if (g.requestMtu(185)) main.postDelayed({ if (failure == null) discover(g) }, 1500) else discover(g) }
            else if (newState == BluetoothProfile.STATE_DISCONNECTED) { again = true; failure = "BLE 연결이 끊겼어요 ($status)"; incoming.offer(ByteArray(0)); ready.countDown() }
        }
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { discover(g) }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) { again = true; failure = "BLE 서비스를 읽지 못했어요 ($status)"; ready.countDown(); return }   // 못 읽은 것이지 진단기가 아닌 게 아니에요
            val (notify, write) = pick(g) ?: run { failure = "이 블루투스 기기는 ELM327 진단기가 아닌 것 같아요. 목록에서 다른 기기를 골라 주세요"; ready.countDown(); return }
            writeChar = write
            g.setCharacteristicNotification(notify, true)
            // 알림(notify)이 없고 표시(indicate)만 있는 동글도 있어요
            val on = if (notify.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            // 켜는 요청을 넣지 못했으면 답이 안 와요. 15초를 기다리지 말고 넘어가요(켜지 않아도 알림을 보내는 동글도 있어요)
            val sent = notify.getDescriptor(CCCD)?.let { d -> if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, on) == android.bluetooth.BluetoothStatusCodes.SUCCESS else legacyWriteDescriptor(g, d, on) } ?: false
            if (!sent) ready.countDown()
        }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) { ready.countDown() }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            synchronized(writeLock) { writeDone = true; writeLock.notifyAll() }
        }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) { incoming.offer(value.copyOf()) }
        @Deprecated("Android 12 이하")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) incoming.offer(c.value?.copyOf() ?: ByteArray(0))
        }
    }

    init {
        gatt = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
        val why = if (!ready.await(15, TimeUnit.SECONDS)) "진단기가 블루투스에 답하지 않아요. 시동 키를 ON 으로 두고, 진단기를 뽑았다가 다시 꽂은 뒤 연결해 주세요" else failure   // 닫으면서 '끊겼어요'가 또 와서 까닭을 덮어써요. 먼저 받아 둬요
        if (why != null) { val retry = again; failure = why; close(); throw if (retry) Again(why) else ElmException(why) }
    }

    private fun pick(g: BluetoothGatt): Pair<BluetoothGattCharacteristic, BluetoothGattCharacteristic>? {
        for ((svc, n, w) in KNOWN) {
            val s = g.getService(svc) ?: continue
            val nc = s.getCharacteristic(n); val wc = s.getCharacteristic(w)
            if (nc != null && wc != null) return nc to wc
        }
        for (s in g.services) {
            val nc = s.characteristics.firstOrNull { it.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0 }
            val wc = s.characteristics.firstOrNull { it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0 }
            if (nc != null && wc != null) return nc to wc
        }
        return null
    }

    override fun write(data: ByteArray) {
        val c = writeChar ?: throw ElmException("진단기와 연결이 끊겼어요")
        val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        data.toList().chunked(20).forEach { part ->
            val bytes = part.toByteArray()
            synchronized(writeLock) {
                val t0 = System.currentTimeMillis()
                while (!writeDone && System.currentTimeMillis() - t0 < 1000) writeLock.wait(50)
                writeDone = false
            }
            // 앞의 쓰기가 덜 끝났으면 안 받아 줘요(BUSY). 조각이 빠지면 명령이 깨지니까 받아 줄 때까지 잠깐씩 다시 넣어요
            var ok = false
            for (i in 0 until 25) { ok = if (Build.VERSION.SDK_INT >= 33) gatt.writeCharacteristic(c, bytes, type) == android.bluetooth.BluetoothStatusCodes.SUCCESS else legacyWrite(c, bytes, type); if (ok || failure != null) break; Thread.sleep(20) }
            if (!ok) { writeDone = true; if (failure != null) throw ElmException(failure!!) }
        }
    }

    override fun read(buffer: ByteArray, timeoutMs: Long): Int {
        val chunk = pending ?: incoming.poll(timeoutMs, TimeUnit.MILLISECONDS) ?: return if (failure != null) -1 else 0
        if (chunk.isEmpty() && failure != null) return -1
        val n = minOf(buffer.size, chunk.size)
        System.arraycopy(chunk, 0, buffer, 0, n)
        pending = if (n < chunk.size) chunk.copyOfRange(n, chunk.size) else null
        return n
    }

    @Suppress("DEPRECATION")
    private fun legacyWrite(c: BluetoothGattCharacteristic, bytes: ByteArray, type: Int): Boolean { c.writeType = type; c.value = bytes; return gatt.writeCharacteristic(c) }

    @Suppress("DEPRECATION")
    private fun legacyWriteDescriptor(g: BluetoothGatt, d: BluetoothGattDescriptor, v: ByteArray): Boolean { d.value = v; return g.writeDescriptor(d) }

    override fun close() { runCatching { gatt.disconnect(); gatt.close() } }

    private class Again(m: String) : ElmException(m)

    companion object {
        /** 붙을 때까지 세 번. 끊긴 직후 바로 다시 하면 또 실패해서 조금씩 쉬어요 */
        fun open(ctx: Context, address: String, label: String = ""): BleUartTransport {
            if (ctx.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == false) throw ElmException(BluetoothSppTransport.OFF)
            for (i in 1..3) try { return BleUartTransport(ctx, address, label) } catch (e: Again) { FieldLog.event("오류", "BLE $i 번째: ${e.message}"); if (i < 3) Thread.sleep(600L * i) }
            throw ElmException("진단기에 연결하지 못했어요. 시동 키를 ON 으로 두고, 진단기를 뽑았다가 다시 꽂거나 다른 앱이 붙잡고 있지 않은지 봐 주세요")
        }
        private fun u(s: String) = UUID.fromString(if (s.length == 4) "0000$s-0000-1000-8000-00805f9b34fb" else s)
        val CCCD: UUID = u("2902")
        val KNOWN = listOf(
            Triple(u("fff0"), u("fff1"), u("fff2")),
            Triple(u("ffe0"), u("ffe1"), u("ffe1")),
            Triple(u("18f0"), u("2af0"), u("2af1")),
            Triple(u("6e400001-b5a3-f393-e0a9-e50e24dcca9e"), u("6e400003-b5a3-f393-e0a9-e50e24dcca9e"), u("6e400002-b5a3-f393-e0a9-e50e24dcca9e")),
        )
    }
}

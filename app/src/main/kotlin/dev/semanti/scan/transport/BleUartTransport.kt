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
import dev.semanti.scan.core.elm.ElmException
import dev.semanti.scan.core.elm.ElmTransport
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * BLE ELM327 (vLinker, OBDLink CX, iCar, 각종 BLE 동글).
 * 알려진 UART 서비스(FFF0·FFE0·18F0·Nordic)를 먼저 찾고, 없으면 알림+쓰기 특성이 있는 서비스를 골라요.
 */
@SuppressLint("MissingPermission")
class BleUartTransport(ctx: Context, address: String) : ElmTransport {
    private val dev: BluetoothDevice = ctx.getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(address)
        ?: throw ElmException("블루투스를 쓸 수 없는 기기예요")
    override val name: String = dev.name ?: address
    private val incoming = LinkedBlockingQueue<ByteArray>()
    private var pending: ByteArray? = null
    private val ready = CountDownLatch(1)
    private var writeChar: BluetoothGattCharacteristic? = null
    private var failure: String? = null
    private val writeLock = Object()
    @Volatile private var writeDone = true
    private val gatt: BluetoothGatt

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) { g.requestMtu(185) }
            else if (newState == BluetoothProfile.STATE_DISCONNECTED) { failure = "BLE 연결이 끊겼어요 ($status)"; incoming.offer(ByteArray(0)); ready.countDown() }
        }
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { g.discoverServices() }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val (notify, write) = pick(g) ?: run { failure = "ELM UART 서비스를 못 찾았어요"; ready.countDown(); return }
            writeChar = write
            g.setCharacteristicNotification(notify, true)
            notify.getDescriptor(CCCD)?.let { d ->
                if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                else legacyWriteDescriptor(g, d)
            } ?: ready.countDown()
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
        if (!ready.await(15, TimeUnit.SECONDS)) { gatt.close(); throw ElmException("BLE 연결 시간 초과") }
        failure?.let { gatt.close(); throw ElmException(it) }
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
        val c = writeChar ?: throw ElmException("BLE 쓰기 특성이 없어요")
        val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        data.toList().chunked(20).forEach { part ->
            val bytes = part.toByteArray()
            synchronized(writeLock) {
                val t0 = System.currentTimeMillis()
                while (!writeDone && System.currentTimeMillis() - t0 < 1000) writeLock.wait(50)
                writeDone = false
            }
            if (Build.VERSION.SDK_INT >= 33) gatt.writeCharacteristic(c, bytes, type)
            else legacyWrite(c, bytes, type)
        }
    }

    override fun read(buffer: ByteArray, timeoutMs: Long): Int {
        val chunk = pending ?: incoming.poll(timeoutMs, TimeUnit.MILLISECONDS) ?: return 0
        if (chunk.isEmpty() && failure != null) return -1
        val n = minOf(buffer.size, chunk.size)
        System.arraycopy(chunk, 0, buffer, 0, n)
        pending = if (n < chunk.size) chunk.copyOfRange(n, chunk.size) else null
        return n
    }

    @Suppress("DEPRECATION")
    private fun legacyWrite(c: BluetoothGattCharacteristic, bytes: ByteArray, type: Int) { c.writeType = type; c.value = bytes; gatt.writeCharacteristic(c) }

    @Suppress("DEPRECATION")
    private fun legacyWriteDescriptor(g: BluetoothGatt, d: BluetoothGattDescriptor) { d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(d) }

    override fun close() { runCatching { gatt.disconnect(); gatt.close() } }

    companion object {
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

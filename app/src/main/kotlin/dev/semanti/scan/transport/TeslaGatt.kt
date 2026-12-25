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
import dev.semanti.scan.core.tesla.TeslaException
import dev.semanti.scan.core.tesla.TeslaException.Kind
import dev.semanti.scan.core.tesla.TeslaFrames
import dev.semanti.scan.core.tesla.TeslaPipe
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * 테슬라와 메시지를 주고받는 블루투스 길(공개 규격 teslamotors/vehicle-command 의 서비스 0211).
 * 쓰기는 하나씩 확인을 받으며 보내고, 받기는 표시(indicate)로 온 조각을 이어 붙여요.
 */
@SuppressLint("MissingPermission")
class TeslaGatt private constructor(ctx: Context, dev: BluetoothDevice) : TeslaPipe {
    private val inbox = LinkedBlockingQueue<ByteArray>(); private val frames = TeslaFrames()
    private val ready = CountDownLatch(1); private val wrote = LinkedBlockingQueue<Boolean>()
    @Volatile private var failure: String? = null; @Volatile private var again = false
    @Volatile private var block = 20; private var tx: BluetoothGattCharacteristic? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper()); @Volatile private var looking = false
    private fun look(g: BluetoothGatt) { synchronized(inbox) { if (looking) return; looking = true }; g.discoverServices() }
    private fun fail(why: String, retry: Boolean) { if (failure == null) { failure = why; again = retry }; wrote.offer(false); inbox.offer(ByteArray(0)); ready.countDown() }

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, state: Int) {
            if (state == BluetoothProfile.STATE_CONNECTED) { if (g.requestMtu(517)) main.postDelayed({ if (failure == null) look(g) }, 1500) else look(g) }
            else if (state == BluetoothProfile.STATE_DISCONNECTED) fail("차와 블루투스가 끊겼어요 ($status)", true)
        }
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { if (status == BluetoothGatt.GATT_SUCCESS) block = (mtu - 3).coerceIn(20, 512); look(g) }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) { fail("차의 서비스를 읽지 못했어요 ($status)", true); return }
            val s = g.getService(SERVICE); val rx = s?.getCharacteristic(FROM_CAR); tx = s?.getCharacteristic(TO_CAR); val d = rx?.getDescriptor(BleUartTransport.CCCD)
            if (rx == null || tx == null || d == null) { fail("이 기기는 테슬라가 아니에요", false); return }
            g.setCharacteristicNotification(rx, true)
            // 차는 표시(indicate)로만 보내요
            val on = if (rx.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) BluetoothGattDescriptor.ENABLE_INDICATION_VALUE else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            if (!(if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, on) == android.bluetooth.BluetoothStatusCodes.SUCCESS else old(g, d, on))) fail("차가 답을 보내게 하지 못했어요", true)
        }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) { if (status == BluetoothGatt.GATT_SUCCESS) ready.countDown() else fail("차가 답을 보내게 하지 못했어요 ($status)", true) }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { wrote.offer(status == BluetoothGatt.GATT_SUCCESS) }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) { frames.add(value).forEach { inbox.offer(it) } }
        @Deprecated("Android 12 이하") @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) { if (Build.VERSION.SDK_INT < 33) c.value?.copyOf()?.let { v -> frames.add(v).forEach { inbox.offer(it) } } }
    }
    private val gatt: BluetoothGatt = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE) ?: throw TeslaException(Kind.LOST, "블루투스를 쓸 수 없어요")
    val lost get() = failure != null

    init {
        val why = if (!ready.await(15, TimeUnit.SECONDS)) "차가 블루투스에 답하지 않아요" else failure
        if (why != null) { val r = again || failure == null; failure = why; close(); throw if (r) Again(why) else TeslaException(Kind.BAD, why) }
    }

    @Synchronized override fun send(msg: ByteArray) {
        val c = tx ?: throw TeslaException(Kind.LOST, LOST); wrote.clear()
        for (part in TeslaFrames.wrap(msg).toList().chunked(block)) { val b = part.toByteArray()
            var ok = false
            for (i in 0 until 25) { if (failure != null) throw TeslaException(Kind.LOST, LOST); ok = if (Build.VERSION.SDK_INT >= 33) gatt.writeCharacteristic(c, b, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == android.bluetooth.BluetoothStatusCodes.SUCCESS else old(c, b); if (ok) break; Thread.sleep(20) }
            if (!ok || wrote.poll(4, TimeUnit.SECONDS) != true) throw TeslaException(Kind.LOST, LOST) }
    }
    override fun receive(timeoutMs: Long): ByteArray? { val m = inbox.poll(maxOf(1L, timeoutMs), TimeUnit.MILLISECONDS) ?: return null; if (m.isEmpty() && failure != null) { inbox.offer(m); throw TeslaException(Kind.LOST, LOST) }; return m }
    override fun close() { runCatching { gatt.disconnect(); gatt.close() } }

    @Suppress("DEPRECATION") private fun old(c: BluetoothGattCharacteristic, b: ByteArray): Boolean { c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT; c.value = b; return gatt.writeCharacteristic(c) }
    @Suppress("DEPRECATION") private fun old(g: BluetoothGatt, d: BluetoothGattDescriptor, v: ByteArray): Boolean { d.value = v; return g.writeDescriptor(d) }
    private class Again(m: String) : Exception(m)

    companion object {
        const val LOST = "차와 블루투스가 끊겼어요. 차 가까이에서 다시 연결해 주세요"
        val SERVICE: UUID = UUID.fromString("00000211-b2d1-43f0-9b88-960cebf8b91e"); private val TO_CAR = UUID.fromString("00000212-b2d1-43f0-9b88-960cebf8b91e"); private val FROM_CAR = UUID.fromString("00000213-b2d1-43f0-9b88-960cebf8b91e")
        /** 붙을 때까지 세 번 */
        fun open(ctx: Context, dev: BluetoothDevice): TeslaGatt {
            if (ctx.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled != true) throw TeslaException(Kind.LOST, BluetoothSppTransport.OFF)
            for (i in 1..3) try { return TeslaGatt(ctx, dev) } catch (e: Again) { FieldLog.event("오류", "테슬라 블루투스 $i 번째: ${e.message}"); if (i < 3) Thread.sleep(600L * i) }
            throw TeslaException(Kind.LOST, "차에 붙지 못했어요. 차 옆에서 문을 열거나 화면을 켜고 다시 해 주세요. 휴대폰 열쇠가 이미 세 대 붙어 있으면 하나를 떼야 해요")
        }
    }
}

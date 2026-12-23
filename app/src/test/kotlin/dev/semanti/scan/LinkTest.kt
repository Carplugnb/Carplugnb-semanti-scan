package dev.semanti.scan

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import dev.semanti.scan.core.elm.AdapterCalibrator
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ElmTransport
import dev.semanti.scan.core.elm.TcpTransport
import dev.semanti.scan.core.obd.FullScan
import dev.semanti.scan.core.sim.FakeElm327
import dev.semanti.scan.transport.BleUartTransport
import dev.semanti.scan.transport.BluetoothSppTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * 진단기와 이어지는 길(블루투스 · 블루투스 LE · 와이파이)을 실제 연결 코드로 검사해요. 안드로이드의 블루투스는 Robolectric 이 흉내 내고, 반대쪽 끝에 가상 진단기를 물려요.
 * 돌리는 법: gradle :app:testDebugUnitTest --tests dev.semanti.scan.LinkTest -Plook=x
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 34])   // 13 부터 블루투스 LE 의 쓰기·알림 방식이 달라서 양쪽 다
class LinkTest {
    private val app = RuntimeEnvironment.getApplication()
    private val addr = "00:11:22:33:44:55"
    private fun device(): BluetoothDevice = app.getSystemService(BluetoothManager::class.java).adapter.also { shadowOf(it).setEnabled(true) }.getRemoteDevice(addr).also { shadowOf(it).setName("OBDII") }

    /** 이 길로 차를 처음부터 끝까지: 어댑터 맞춤 → 통신 찾기 → 차대번호 → 전체 고장코드 검색 */
    private fun drive(t: ElmTransport) {
        val e = ElmConnection(t); val r = AdapterCalibrator(e).run(t.name)
        assertEquals("차대번호", "KNAGT41AXM5123456", r.vin)
        val s = FullScan(e).run(r.vin); assertTrue("고장코드: ${s.obdDtcs.map { it.code }}", s.obdDtcs.any { it.code == "P0300" }); assertTrue("답한 제어기 ${s.systems.count { it.state.answered }}개", s.systems.count { it.state.answered } >= 7)
        e.close()
    }

    @Test fun classic() {
        device(); val t = BluetoothSppTransport(app, addr); assertEquals("OBDII", t.name)
        val sock = BluetoothSppTransport::class.java.getDeclaredField("socket").apply { isAccessible = true }.get(t) as BluetoothSocket
        val car = FakeElm327(); val feed = shadowOf(sock).inputStreamFeeder; val sink = shadowOf(sock).outputStreamSink
        val a = thread(isDaemon = true) { val b = ByteArray(256); while (true) { val n = runCatching { sink.read(b) }.getOrDefault(-1); if (n < 0) break; car.write(b.copyOf(n)) } }
        val b = thread(isDaemon = true) { val x = ByteArray(256); while (true) { val n = runCatching { car.read(x, 20) }.getOrDefault(-1); if (n < 0) break; if (n > 0) runCatching { feed.write(x, 0, n); feed.flush() } } }
        try { drive(t) } finally { car.close(); a.interrupt(); b.interrupt() }
    }

    @Test fun wifi() {
        val car = FakeElm327(); val srv = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) { val s = srv.accept(); s.tcpNoDelay = true
            thread(isDaemon = true) { val x = ByteArray(256); while (true) { val n = runCatching { car.read(x, 20) }.getOrDefault(-1); if (n < 0) break; if (n > 0) runCatching { s.getOutputStream().write(x, 0, n) } } }
            val b = ByteArray(256); while (true) { val n = runCatching { s.getInputStream().read(b) }.getOrDefault(-1); if (n < 0) break; car.write(b.copyOf(n)) } }
        try { drive(TcpTransport("127.0.0.1", srv.localPort)) } finally { srv.close() }
    }

    /** 붙다가 실패했으면 진단기를 놓아 줘야 해요. 쥐고 있으면 다음에 다시 못 붙어요(진단기는 한 번에 하나만 받아요) */
    @Test fun letsGoAfterFailure() {
        val srv = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")); val gone = CountDownLatch(1); val s = AppGraph.settings
        thread(isDaemon = true) { val c = srv.accept(); runCatching { while (c.getInputStream().read() >= 0) Unit }; gone.countDown() }   // 붙기만 하고 아무 말도 안 하는 진단기
        try { s.adapterType = AdapterType.WIFI; s.wifiHost = "127.0.0.1"; s.wifiPort = "${srv.localPort}"; AppGraph.connect(true); assertTrue("${AppGraph.conn.value}", AppGraph.conn.value.let { !it.connected && it.busy == null && it.error != null }); assertTrue("진단기를 쥐고 있어요", gone.await(3, TimeUnit.SECONDS)) }
        finally { srv.close(); s.adapterType = AdapterType.DEMO; s.wifiHost = "192.168.0.10"; s.wifiPort = "35000" }
    }

    // ── 블루투스 LE ──

    private fun id(s: String) = UUID.fromString("0000$s-0000-1000-8000-00805f9b34fb")
    /** 진단기 쪽: 서비스 하나(알림 칸과 쓰기 칸)와, 쓴 것을 가상 진단기에 넘기고 답을 알림으로 돌려주는 끝 */
    private class Dongle(val gatt: BluetoothGatt, svc: UUID, n: UUID, w: UUID, val prop: Int, val muteMtu: Boolean) {
        val car = FakeElm327(); val notify = BluetoothGattCharacteristic(n, prop, 0); var cccd: ByteArray? = null; var mtuAsked = false
        init {
            notify.addDescriptor(BluetoothGattDescriptor(BleUartTransport.CCCD, BluetoothGattDescriptor.PERMISSION_WRITE))
            val s = BluetoothGattService(svc, BluetoothGattService.SERVICE_TYPE_PRIMARY); s.addCharacteristic(notify)
            if (w != n) s.addCharacteristic(BluetoothGattCharacteristic(w, BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE, 0))
            val sh = shadowOf(gatt); sh.addDiscoverableService(s); sh.allowCharacteristicNotification(notify)
            val app = sh.gattCallback
            sh.gattCallback = object : BluetoothGattCallback() {
                override fun onConnectionStateChange(g: BluetoothGatt, st: Int, ns: Int) = app.onConnectionStateChange(g, st, ns)
                override fun onMtuChanged(g: BluetoothGatt, mtu: Int, st: Int) { mtuAsked = true; if (!muteMtu) app.onMtuChanged(g, mtu, st) }
                override fun onServicesDiscovered(g: BluetoothGatt, st: Int) = app.onServicesDiscovered(g, st)
                override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, st: Int) { cccd = @Suppress("DEPRECATION") d.value; app.onDescriptorWrite(g, d, st) }
                override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, st: Int) { shadowOf(g).latestWrittenBytes?.let { car.write(it.copyOf()) }; app.onCharacteristicWrite(g, c, st) }
            }
            thread(isDaemon = true) { val x = ByteArray(20); while (true) { val k = runCatching { car.read(x, 20) }.getOrDefault(-1); if (k < 0) break; if (k > 0) { val v = x.copyOf(k); if (android.os.Build.VERSION.SDK_INT >= 33) app.onCharacteristicChanged(gatt, notify, v) else { @Suppress("DEPRECATION") notify.value = v; @Suppress("DEPRECATION") app.onCharacteristicChanged(gatt, notify) } } } }
        }
    }

    /** fails 번은 연결하자마자 끊기고(상태 133), 그다음 번에 붙어요 */
    private fun ble(svc: String, n: String, w: String, fails: Int = 0, muteMtu: Boolean = false, prop: Int = BluetoothGattCharacteristic.PROPERTY_NOTIFY or if (n == w) BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE else 0): Dongle {
        val dev = device(); var t: BleUartTransport? = null; var err: Throwable? = null; val before = shadowOf(dev).bluetoothGatts.size
        val job = thread { runCatching { BleUartTransport.open(app, addr) }.onSuccess { t = it }.onFailure { err = it } }
        var dongle: Dongle? = null; var seen = before; val end = System.currentTimeMillis() + 20_000
        while (job.isAlive && System.currentTimeMillis() < end) {
            val l = shadowOf(dev).bluetoothGatts
            if (l.size > seen) { val g = l[seen]; val sh = shadowOf(g); Thread.sleep(50)
                if (seen - before < fails) sh.gattCallback.onConnectionStateChange(g, 133, BluetoothProfile.STATE_DISCONNECTED)
                else { dongle = Dongle(g, id(svc), id(n), id(w), prop, muteMtu); sh.notifyConnection(addr) }
                seen++ }
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS); Thread.sleep(20)
        }
        job.join(1000); err?.let { throw it }
        try { drive(t!!) } finally { dongle!!.car.close() }
        assertEquals("연결을 해 본 횟수", fails + 1, seen - before); return dongle!!
    }

    @Test fun bleFff0() { ble("fff0", "fff1", "fff2") }
    @Test fun bleFfe0() { ble("ffe0", "ffe1", "ffe1") }
    @Test fun ble18f0() { ble("18f0", "2af0", "2af1") }
    /** 목록에 없는 서비스라도 알림과 쓰기가 있으면 써요 */
    @Test fun bleUnknown() { ble("abf0", "abf1", "abf2") }
    @Test fun bleRetries133() { ble("fff0", "fff1", "fff2", fails = 2) }
    @Test fun bleSilentMtu() { val d = ble("fff0", "fff1", "fff2", muteMtu = true); assertTrue(d.mtuAsked) }
    @Test fun bleIndicateOnly() { val d = ble("fff0", "fff1", "fff2", prop = BluetoothGattCharacteristic.PROPERTY_INDICATE); if (android.os.Build.VERSION.SDK_INT < 33) assertTrue("표시(indicate)로 켜야 해요: ${d.cccd?.toList()}", d.cccd.contentEquals(BluetoothGattDescriptor.ENABLE_INDICATION_VALUE)) }
}

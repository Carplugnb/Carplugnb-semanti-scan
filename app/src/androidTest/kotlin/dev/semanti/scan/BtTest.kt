package dev.semanti.scan

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import dev.semanti.scan.ui.Ui
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.util.concurrent.ConcurrentHashMap

/**
 * 진짜 블루투스로 붙어 봐요. 컴퓨터에서 scripts/bt_dongle.py 가 가상 진단기 두 개를 켜 두고, 그 진단기는 여기의 가상 차에 이어져요.
 * scripts/bt.sh 로만 돌려요.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class BtTest : Hand() {
    private val ctx get() = inst.targetContext
    private val bt by lazy { ctx.getSystemService(BluetoothManager::class.java).adapter!! }
    private val seen = ConcurrentHashMap<String, BluetoothDevice>()
    private lateinit var car: FakeWifiDongle

    @Before fun power() { car = FakeWifiDongle(35000); on() }
    @After fun done() { car.close(); AppGraph.disconnect(); AppGraph.settings.adapterType = AdapterType.DEMO }
    private fun on() { if (!bt.isEnabled) d.executeShellCommand("svc bluetooth enable"); until("블루투스 켜기", 30_000, { bt.state }) { bt.isEnabled } }
    private fun off() { d.executeShellCommand("svc bluetooth disable"); until("블루투스 끄기", 30_000, { bt.state }) { !bt.isEnabled } }

    /** 기기 설정에서 하는 일(찾아서 PIN 넣고 페어링)을 대신해요 */
    private fun pair(name: String): BluetoothDevice {
        bt.bondedDevices.firstOrNull { it.name == name }?.let { return it }
        val r = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { val x = IntentCompat.getParcelableExtra(i, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
            if (i.action == BluetoothDevice.ACTION_PAIRING_REQUEST) x.setPin("1234".toByteArray()) else (i.getStringExtra(BluetoothDevice.EXTRA_NAME) ?: x.name)?.let { seen[it] = x } } }
        ContextCompat.registerReceiver(ctx, r, IntentFilter().apply { addAction(BluetoothDevice.ACTION_FOUND); addAction(BluetoothDevice.ACTION_NAME_CHANGED); addAction(BluetoothDevice.ACTION_PAIRING_REQUEST) }, ContextCompat.RECEIVER_EXPORTED)
        try {
            assertTrue("찾기를 시작하지 못했어요", bt.startDiscovery()); until("근처에서 $name 찾기", 40_000, { seen.keys }) { seen.containsKey(name) }; bt.cancelDiscovery(); val x = seen[name]!!
            assertTrue("페어링을 시작하지 못했어요", x.createBond())
            until("페어링", 40_000, { x.bondState }) { val pin = d.findObject(By.pkg("com.android.settings").clazz("android.widget.EditText")); if (pin != null) runCatching { pin.text = "1234"; d.findObject(By.res("android:id/button1"))?.click() }; x.bondState == BluetoothDevice.BOND_BONDED }
            return x
        } finally { ctx.unregisterReceiver(r) }
    }
    private fun linked() = AppGraph.conn.value.let { it.connected && it.busy == null }
    /** 붙고, 검색하고, 센서값을 보고, 뽑았다가 다시 꽂아요 */
    private fun use(what: String) {
        key("통신 연결"); until("$what 연결", 120_000, { AppGraph.conn.value.error }) { linked() }; assertEquals("KNAGT41AXM5123456", AppGraph.conn.value.vin)
        AppGraph.lastReport.value = null; home(); tap("고장코드 검색"); until("$what 전체 검색", 180_000) { !ScanRunner.state.value.busy && AppGraph.lastReport.value != null }; assertTrue("코드가 없어요", AppGraph.lastReport.value!!.obdDtcs.isNotEmpty())
        val n = AppGraph.lastReport.value!!.systems.count { it.state.answered }; assertTrue("제어기를 $n 개만 찾았어요", n >= 5)
        ui { Ui.openLive() }; until("$what 센서값", 30_000) { dev.semanti.scan.ui.LiveState.data["rpm"].orEmpty().size > 5 }; home()
        car.drop(); until("$what 뽑은 걸 알아채기", 40_000) { !AppGraph.conn.value.connected }; see("연결이 끊겼어요"); tap("다시 연결"); until("$what 다시 붙기", 120_000, { AppGraph.conn.value.error }) { linked() }
        ui { Ui.openSettings("link") }; key("통신 끊기"); until("끊기") { !AppGraph.conn.value.connected }; key("통신 연결"); until("$what 또 붙기", 120_000, { AppGraph.conn.value.error }) { linked() }
    }

    @Test fun b01_classic() {
        AppGraph.disconnect(); ui { Ui.openSettings("link") }; tap("블루투스"); see("페어링한 기기"); if (bt.bondedDevices.none { it.name == "OBDII" }) see("페어링한 진단기가 없어요")
        pair("OBDII"); until("페어링하면 목록에 저절로", 10_000) { has("OBDII") }; see("진단기 이름"); tapRow("OBDII"); use("블루투스")
    }

    @Test fun b02_ble() {
        AppGraph.disconnect(); ui { Ui.openSettings("link") }; tap("블루투스 LE"); key("진단기 찾기"); see("OBDBLE", 20_000); tapRow("OBDBLE"); Thread.sleep(8500); use("블루투스 LE")
    }

    /** 꺼 두면 꺼졌다고 알려 주고, 켜면 저절로 바뀌어요. 곁에 없는 진단기에 붙으려 하면 까닭과 할 일을 말해 줘요 */
    @Test fun b03_offAndAway() {
        AppGraph.disconnect(); ui { Ui.openSettings("link") }; tap("블루투스"); off(); until("꺼진 걸 알아채기", 10_000) { has("블루투스가 꺼져 있어요") }; key("통신 연결"); until("까닭", 20_000) { AppGraph.conn.value.error?.contains("꺼져") == true }
        on(); until("켜진 걸 알아채기", 15_000) { !has("블루투스가 꺼져 있어요") }; assertEquals("까닭이 사라졌는데 오류가 남았어요", null, AppGraph.conn.value.error); val old = AppGraph.settings.btAddress
        try { AppGraph.settings.btAddress = "00:11:22:33:44:55"; key("통신 연결"); until("없는 진단기", 90_000) { AppGraph.conn.value.let { it.busy == null && it.error?.contains("진단기에 연결하지 못했어요") == true } }; see("시동 키를 ON") } finally { AppGraph.settings.btAddress = old }
    }

    /** 테슬라: 진단기 없이 시스템 창으로 차를 찾고, 카드 키로 읽기 전용 열쇠를 등록하고, 값을 읽어요. 다음부터는 찾지도 등록하지도 않고 바로 붙어요 */
    @Test fun b05_tesla() {
        val vin = "LRWYGCEK5MC123456"; val radio = FakeTeslaRadio(35001, dev.semanti.scan.core.sim.FakeTeslaKey(vin, tapMs = 3000)); val t = TeslaRunner.state; val K = TeslaRunner.Key.entries.associateBy { it.name }
        try {
            AppGraph.disconnect(); AppGraph.settings.adapterType = AdapterType.BT_CLASSIC; TeslaKeys.forget(vin)
            ui { dev.semanti.scan.ui.saveAndApplyVehicle(dev.semanti.scan.core.vehicle.VehicleRecord("btT", plate = "123가4568", brand = dev.semanti.scan.core.vehicle.Brand.TESLA, model = "모델 Y", year = 2021, fuel = "전기", vin = vin)); Ui.goHome() }
            tap("테슬라 연결"); see("차 옆에서"); tap("블루투스 연결")
            val yes = fresh(60_000) { d.findObject(By.res("com.android.companiondevicemanager:id/btn_positive"))?.takeIf { it.isEnabled }?.visibleCenter } ?: throw AssertionError("기기 고르기 창이 안 떴어요: ${t.value.key} ${t.value.keyError}"); d.takeScreenshot(java.io.File(out, "tesla-1-find.png")); hit(yes)
            until("차에 붙기", 60_000, { t.value.keyError }) { t.value.key == K["NEED"] }; tap("열쇠 등록"); see("지금 카드 키를 대 주세요"); d.takeScreenshot(java.io.File(out, "tesla-2-card.png"))
            until("카드 키로 등록", 60_000, { t.value.keyError }) { t.value.key == K["ON"] }; until("값 읽기", 40_000, { t.value.keyError }) { t.value.snap.v("soc") == 62.0 && t.value.snap.v("tp_rr") != null }
            see("62.0"); d.takeScreenshot(java.io.File(out, "tesla-3-on.png")); key("점검"); see("공기압"); ui { Ui.openTool("tesla:2") }; see("충전량")
            // 차에서 멀어지면 알려 주고, 돌아와서 누르면 바로 붙어요
            ui { Ui.openTool("tesla:0") }; radio.drop(); until("끊긴 걸 알아채기", 30_000) { t.value.key == K["NONE"] }; see("끊겼어요"); tap("블루투스 연결"); until("찾기·등록 없이 다시 붙기", 60_000, { t.value.keyError }) { t.value.key == K["ON"] }
            // 차 화면에서 열쇠를 지우면 다시 등록하라고 해요
            tap("블루투스 끊기"); until("끊기") { t.value.key == K["NONE"] }; radio.car.forget(); tap("블루투스 연결"); until("지워진 열쇠", 60_000, { t.value.keyError }) { t.value.key == K["NEED"] }
            assertEquals("읽기 말고 다른 것을 시켰어요", 0, radio.car.refused); assertEquals("위치를 물었어요", 0, radio.car.askedPlace)
        } finally { TeslaRunner.dropKey(); radio.close(); ui { dev.semanti.scan.ui.saveAndApplyVehicle(dev.semanti.scan.core.vehicle.VehicleRecord("btK", brand = dev.semanti.scan.core.vehicle.Brand.KIA, model = "K5", year = 2021, fuel = "가솔린")) } }
    }

    /** 차 옆에 인터넷이 없어도 똑같이 붙고, 검색하고, 진단해요(온라인 조회를 기다리느라 늦어지면 안 돼요) */
    @Test fun b04_noInternet() {
        listOf("wifi", "data").forEach { d.executeShellCommand("svc $it disable") }; Thread.sleep(3000)
        try {
            AppGraph.disconnect(); ui { Ui.openSettings("link") }; tap("블루투스"); until("목록", 10_000) { has("OBDII") }; tapRow("OBDII"); val t = System.currentTimeMillis(); key("통신 연결"); until("인터넷 없이 연결", 60_000, { AppGraph.conn.value }) { linked() }
            val s = (System.currentTimeMillis() - t) / 1000; assertTrue("연결에 ${s}초 걸렸어요", s < 25); AppGraph.lastReport.value = null; home(); tap("고장코드 검색"); until("인터넷 없이 검색", 180_000) { !ScanRunner.state.value.busy && AppGraph.lastReport.value != null }; assertTrue(AppGraph.lastReport.value!!.obdDtcs.isNotEmpty())
            home(); ui { DiagRunner.reset() }; tap("AI 진단"); tap("방금 검색한 결과로"); until("인터넷 없이 진단", 60_000, { DiagRunner.state.value.phase }) { DiagRunner.state.value.phase == DiagRunner.Phase.RESULT }
        } finally { listOf("wifi", "data").forEach { d.executeShellCommand("svc $it enable") } }
    }
}

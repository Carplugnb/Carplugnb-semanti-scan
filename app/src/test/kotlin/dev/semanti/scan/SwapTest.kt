package dev.semanti.scan

import dev.semanti.scan.core.tesla.TeslaItems
import dev.semanti.scan.core.vehicle.Brand
import dev.semanti.scan.core.vehicle.VehicleRecord
import dev.semanti.scan.ui.saveAndApplyVehicle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import kotlin.concurrent.thread

/**
 * 테슬라(듣기만 하는 연결)와 다른 차(묻는 연결)를 여러 순간에 바꿔 골라 봐요. 늦게 끝난 앞 차의 일이 방금 고른 차를 덮으면 안 돼요.
 * 돌리는 법: gradle :app:testDebugUnitTest --tests dev.semanti.scan.SwapTest -Plook=x
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SwapTest {
    private fun until(what: String, ms: Long, ok: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!ok()) { if (System.currentTimeMillis() > end) throw AssertionError("$what — ${AppGraph.currentVehicle.value?.brand} · ${AppGraph.conn.value}".take(400)); ShadowLooper.idleMainLooper(); Thread.sleep(20) } }
    private fun isTesla(what: String) = until(what, 30_000) { AppGraph.conn.value.let { it.connected && it.busy == null } && TeslaRunner.state.value.wired && AppGraph.elm?.listenOnly == true && TeslaRunner.active }
    private fun isCar(what: String, id: String) = until(what, 30_000) { AppGraph.conn.value.let { it.connected && it.busy == null } && AppGraph.elm?.listenOnly == false && AppGraph.currentVehicle.value?.id == id }
    private val tesla get() = AppGraph.vehicles.value.first { it.id == "swapT" }

    private fun start(): VehicleRecord { AppGraph.settings.adapterType = AdapterType.DEMO; AppGraph.connect(false); val car = AppGraph.currentVehicle.value!!
        saveAndApplyVehicle(VehicleRecord("swapT", plate = "123가4568", brand = Brand.TESLA, model = "모델 Y", year = 2021, fuel = "전기")); isTesla("테슬라로 바꾸기"); return car }

    @Test fun whileListening() {
        val car = start(); Thread.sleep(1200); AppGraph.applyVehicle(car); isCar("첫 바퀴를 듣다가 다른 차로", car.id); Thread.sleep(2500); assertEquals("늦게 온 값이 테슬라를 다시 골랐어요", car.id, AppGraph.currentVehicle.value?.id)
        AppGraph.applyVehicle(tesla); isTesla("다시 테슬라로"); until("한 바퀴", 60_000) { TeslaRunner.state.value.let { it.busy == null && it.snap.alertsAt > 0 } }
        repeat(3) { i -> val l = TeslaRunner.look(setOf(TeslaItems.BATTERY)); Thread.sleep(700L + 350 * i); AppGraph.applyVehicle(car); isCar("값을 보다가 다른 차로 $i", car.id); Thread.sleep(2500); TeslaRunner.leave(l)
            assertEquals("늦게 온 값이 테슬라를 다시 골랐어요 $i", car.id, AppGraph.currentVehicle.value?.id); assertTrue("앞 테슬라의 값이 남아 있어요 $i", TeslaRunner.state.value.snap.empty); AppGraph.applyVehicle(tesla); isTesla("다시 테슬라로 $i") }
        AppGraph.disconnect()
    }

    /** 블루투스는 이 차에, 케이블은 옆의 다른 테슬라에: 두 차의 값을 섞지 않아요 */
    @Test fun otherTeslaOnCable() {
        val st = TeslaRunner.state; AppGraph.settings.adapterType = AdapterType.DEMO; AppGraph.disconnect(); TeslaRunner.demoFresh()
        saveAndApplyVehicle(VehicleRecord("swapA", plate = "11가1111", vin = "LRWYGCEK5MC654321", brand = Brand.TESLA, model = "모델 Y", year = 2021, fuel = "전기"))
        val l = TeslaRunner.look(setOf(TeslaItems.BATTERY)); TeslaRunner.connectKey(); until("블루투스 ${st.value.keyError}", 20_000) { st.value.key == TeslaRunner.Key.NEED }; TeslaRunner.pair(); until("열쇠 등록", 20_000) { st.value.key == TeslaRunner.Key.ON && st.value.keyAt > 0 }; assertTrue(st.value.snap.values.values.any { it.ble })
        AppGraph.connect(false); isTesla("케이블로 다른 테슬라에"); until("케이블의 차대번호", 30_000) { AppGraph.currentVehicle.value?.vin == "LRWYGCEK5MC123456" }; Thread.sleep(500)
        assertEquals("앞 차의 블루투스가 붙어 있어요", TeslaRunner.Key.NONE, st.value.key); assertTrue("앞 차의 값이 섞였어요", st.value.snap.values.values.none { it.ble }); assertEquals("두 차가 한 기록에 섞였어요", "LRWYGCEK5MC654321", AppGraph.vehicles.value.first { it.id == "swapA" }.vin)
        TeslaRunner.leave(l); AppGraph.disconnect()
    }

    /** 일반 차에서 일반 차로: 떠난 차의 차대번호 · 고장코드 · 배기량 · 센서 정의 · 대화가 다음 차에 붙으면 안 돼요 */
    @Test fun nextCar() {
        val st = AppGraph.settings
        fun cur() = AppGraph.currentVehicle.value
        fun car(vin: String) = AppGraph.vehicles.value.first { it.vin == vin }
        st.adapterType = AdapterType.DEMO; AppGraph.disconnect(); AppGraph.vehicles.value.forEach { AppGraph.deleteVehicle(it.id) }; AppGraph.demoKeyOff = false; AppGraph.demoVin = null
        java.io.File(AppGraph.app.filesDir, "obdb").apply { mkdirs() }.resolve("Kia-K5.json").writeText("""{"commands":[""" + (1..6).joinToString(",") { """{"hdr":"7E0","rax":"7E8","cmd":{"22":"F19$it"},"signals":[{"id":"K5_$it","path":"Engine","fmt":{"len":8,"unit":"scalar"},"name":"Value $it"}]}""" } + "]}")
        AppGraph.connect(false); val vin = AppGraph.conn.value.vin!!
        saveAndApplyVehicle(cur()!!.copy(brand = Brand.KIA, model = "K5", generation = "", year = 2021, fuel = "가솔린", displacementL = 1.6, cylinders = 4, plate = "11가1111")); assertEquals(vin, cur()?.vin); assertEquals("1.6", st.displacementL)
        until("K5 센서 정의", 10_000) { AppGraph.signalSet.value?.name == "Kia-K5" }
        ScanRunner.run(ScanRunner.Request(quick = true)); assertTrue(AppGraph.lastReport.value != null); DiagRunner.ask("냉각수 온도 정상 범위가 얼마야"); until("답", 20_000) { DiagRunner.state.value.let { it.aiBusy == null && it.chat.size >= 2 } }
        val scan = AppGraph.beforeScan(); assertTrue("이 차의 검색을 못 찾아요", scan != null)
        // 1. 떼고 나서, 다음 차에 꽂기 전에 같은 제조사의 다른 차를 골라요
        AppGraph.disconnect(); assertEquals("떠난 차의 차대번호가 다음 차에 붙어요", "", AppGraph.vinHere())
        saveAndApplyVehicle(VehicleRecord("nextB", vin = AppGraph.vinHere(), brand = Brand.KIA, model = "모하비", year = 2012))
        assertEquals("앞 차의 기록이 다음 차로 바뀌었어요", "K5 11가1111", car(vin).let { it.model + " " + it.plate }); assertEquals("nextB", cur()?.id)
        assertEquals("앞 차의 차대번호", null, AppGraph.conn.value.vin); assertEquals("앞 차의 고장코드", null, AppGraph.lastReport.value); assertEquals("앞 차의 배기량", "", st.displacementL); assertEquals("앞 차의 대화", 0, DiagRunner.state.value.chat.size); assertEquals("앞 차의 검색", null, AppGraph.beforeScan())
        assertTrue("앞 차의 센서 정의가 남았어요", AppGraph.signalSet.value?.name != "Kia-K5")
        // 2. 키를 끈 채 꽂아 차대번호를 못 읽어도 고른 차 그대로예요
        AppGraph.demoKeyOff = true; AppGraph.connect(false); assertEquals("nextB", cur()?.id); assertEquals(null, AppGraph.conn.value.vin); AppGraph.disconnect()
        // 3. 기록에서 첫 차를 고르면, 못 읽어도 그 차의 차대번호로 알아요
        AppGraph.applyVehicle(car(vin)); AppGraph.connect(false); assertEquals(vin, cur()?.vin); assertEquals("$vin ${AppGraph.FROM_RECORD}", AppGraph.conn.value.let { "${it.vin} ${it.vinSource}" }); assertEquals(scan, AppGraph.beforeScan()); AppGraph.disconnect()
        // 4. 고른 차에 꽂아 차대번호를 읽으면 그 기록에 붙어요
        AppGraph.applyVehicle(AppGraph.vehicles.value.first { it.id == "nextB" }); AppGraph.demoKeyOff = false; AppGraph.demoVin = "KNAKN811BCA654321"; AppGraph.connect(false)
        assertEquals("nextB KNAKN811BCA654321 모하비", cur()?.let { "${it.id} ${it.vin} ${it.model}" }); assertEquals("K5", car(vin).model); AppGraph.disconnect()
        // 5. 고르지 않고 첫 차에 다시 꽂아도 차대번호를 따라가요
        AppGraph.demoVin = null; AppGraph.connect(false); assertEquals("K5 $vin", cur()?.let { "${it.model} ${it.vin}" }); assertEquals("1.6", st.displacementL); AppGraph.disconnect()
        // 6. 직접 넣은 차대번호: 아는 차면 그 차로, 모르는 것이면 새 차로. 다른 차를 고르면 그 차에 붙지 않아요
        AppGraph.setManualVin("KNAKN811BCA654321"); assertEquals("nextB", cur()?.id); AppGraph.setManualVin("KNAFK4A67F5123456"); assertEquals(null, cur()); assertEquals("KNAFK4A67F5123456", AppGraph.vinHere())
        AppGraph.applyVehicle(car(vin)); assertEquals("", st.manualVin); AppGraph.demoKeyOff = true; AppGraph.connect(false); assertEquals(vin, AppGraph.conn.value.vin); AppGraph.disconnect(); AppGraph.demoKeyOff = false
        // 7. 앞 차에 붙어 있는 채로 다른 차를 고르면 연결을 놓고, 그대로 다시 붙으면 꽂혀 있는 차로 돌아와요
        AppGraph.demoVin = vin; AppGraph.connect(false); assertEquals(vin, cur()?.vin); val swaps = AppGraph.swaps.value
        AppGraph.applyVehicle(AppGraph.vehicles.value.first { it.id == "nextB" }); assertEquals("앞 차에 붙은 채예요", "false KNAKN811BCA654321", AppGraph.conn.value.let { "${it.connected} ${it.vin}" }); assertEquals(swaps + 1, AppGraph.swaps.value)
        AppGraph.connect(false); assertEquals("K5 $vin", cur()?.let { "${it.model} ${it.vin}" }); assertEquals("모하비", car("KNAKN811BCA654321").model)
        // 붙어 있는 차의 차종을 고쳐 고르는 것은 같은 차라 끊지 않아요
        saveAndApplyVehicle(VehicleRecord("fixA", vin = AppGraph.vinHere(), brand = Brand.KIA, model = "K5 하이브리드", year = 2021)); assertTrue(AppGraph.conn.value.connected); assertEquals("K5 하이브리드", car(vin).model); AppGraph.demoVin = null; AppGraph.disconnect()
    }

    @Test fun whileConnecting() {
        val car = start()
        for (ms in listOf(0L, 5, 20, 40, 60, 90, 130, 180, 260, 400)) {
            AppGraph.disconnect(); AppGraph.applyVehicle(car); thread { AppGraph.connect(false) }; Thread.sleep(ms); AppGraph.applyVehicle(tesla); isTesla("붙는 도중 ${ms}ms 에 테슬라로"); Thread.sleep(500); assertTrue("고른 테슬라가 바뀌었어요 $ms", TeslaRunner.active && TeslaRunner.state.value.wired)
            AppGraph.disconnect(); thread { AppGraph.connect(false) }; Thread.sleep(ms); AppGraph.applyVehicle(car); isCar("붙는 도중 ${ms}ms 에 다른 차로", car.id); Thread.sleep(500); assertEquals("고른 차가 바뀌었어요 $ms", car.id, AppGraph.currentVehicle.value?.id)
        }
        AppGraph.disconnect()
    }
}

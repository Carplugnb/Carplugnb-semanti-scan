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

    @Test fun whileConnecting() {
        val car = start()
        for (ms in listOf(0L, 5, 20, 40, 60, 90, 130, 180, 260, 400)) {
            AppGraph.disconnect(); AppGraph.applyVehicle(car); thread { AppGraph.connect(false) }; Thread.sleep(ms); AppGraph.applyVehicle(tesla); isTesla("붙는 도중 ${ms}ms 에 테슬라로"); Thread.sleep(500); assertTrue("고른 테슬라가 바뀌었어요 $ms", TeslaRunner.active && TeslaRunner.state.value.wired)
            AppGraph.disconnect(); thread { AppGraph.connect(false) }; Thread.sleep(ms); AppGraph.applyVehicle(car); isCar("붙는 도중 ${ms}ms 에 다른 차로", car.id); Thread.sleep(500); assertEquals("고른 차가 바뀌었어요 $ms", car.id, AppGraph.currentVehicle.value?.id)
        }
        AppGraph.disconnect()
    }
}

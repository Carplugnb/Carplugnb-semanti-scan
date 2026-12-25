package dev.semanti.scan.core.sim

import dev.semanti.scan.core.diag.Guide
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * 데모에서 사람 대신 움직이는 손. 안내([Guide.key])를 듣고, 사람처럼 조금 뒤에 시동을 끄거나 걸고 페달을 밟아요.
 * 정해 둔 시각이 아니라 안내에만 반응해서, 안내가 빠지거나 늦으면 데모와 자체 검사에서 바로 드러나요.
 * @param delayMs 듣고 나서 움직일 때까지
 */
class DemoHand(private val car: DemoCar, private val delayMs: Long = 1_200, /** 스타터는 도는데 시동은 안 걸리는 차 */ private val noStart: Boolean = false) {
    private val body = Executors.newSingleThreadExecutor { Thread(it, "demo-hand").apply { isDaemon = true } }
    private var last = ""; private var doing: Future<*>? = null
    /** 들은 안내의 이름들(검사용) */
    val heard: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    fun hear(g: Guide) { if (g.key.isEmpty() || g.key == last) return; last = g.key; heard += g.key; val f = act(g.key) ?: return
        doing?.cancel(true); doing = body.submit { try { Thread.sleep(delayMs); f() } catch (_: InterruptedException) {} } }

    private fun act(key: String): (() -> Unit)? = when (key) {
        "off", "off2" -> ({ car.demoPedal = 0.0; car.demoRest(); car.demoEngine = DemoCar.Engine.OFF; car.ignition = true })
        "wake" -> ({ car.ignition = true })
        "key", "key2" -> ({ car.demoEngine = DemoCar.Engine.OFF; car.ignition = true })
        "start", "again" -> ({ if (car.demoEngine != DemoCar.Engine.RUN) crank(900) })
        "start5" -> ({ crank(4_000) })
        "rev" -> ({ climb(38.0, 4.0) })
        // 다른 말을 들을 때까지 조금씩 맞춰요
        "more" -> ({ while (car.demoPedal < 100) { car.demoPedal += 1.0; Thread.sleep(150) } }); "less" -> ({ while (car.demoPedal > 0) { car.demoPedal = (car.demoPedal - 1).coerceAtLeast(0.0); Thread.sleep(150) } })
        "hold" -> ({})
        "idle", "release" -> ({ car.demoPedal = 0.0 })
        "snap0", "snap1", "snap2" -> ({ car.demoPedal = 60.0; Thread.sleep(700); car.demoPedal = 0.0 })
        "down" -> ({ while (car.demoPedal < 100) { car.demoPedal = (car.demoPedal + 4).coerceAtMost(100.0); Thread.sleep(100) } })
        "up" -> ({ while (car.demoPedal > 0) { car.demoPedal = (car.demoPedal - 5).coerceAtLeast(0.0); Thread.sleep(100) } })
        else -> if (key.startsWith("tap")) ({ car.demoPedal = 18.0 }) else if (key.startsWith("idle")) ({ car.demoPedal = 0.0 }) else null
    }
    private fun climb(to: Double, step: Double) { while (kotlin.math.abs(car.demoPedal - to) > step) { car.demoPedal += if (car.demoPedal < to) step else -step; Thread.sleep(120) } }
    private fun crank(ms: Long) { car.demoCrank(); car.demoEngine = DemoCar.Engine.CRANK
        try { Thread.sleep(ms) } finally { car.demoEngine = if (noStart) DemoCar.Engine.OFF else DemoCar.Engine.RUN } }

    /** 끝나면 발을 떼고 시동을 걸어 둬요 */
    fun close() { doing?.cancel(true); body.shutdownNow(); car.demoPedal = 0.0; if (!noStart) car.demoEngine = DemoCar.Engine.RUN; car.ignition = true }
}

package dev.semanti.scan

import dev.semanti.scan.core.obd.ObdService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * 차가 달리는지 차속으로 알아봐요. 운전 중에 화면을 보거나 만지는 것은 도로교통법 제49조가 막고 있어서, 달리는 동안에는 화면을 가려요.
 * 값 읽기 · 녹화 · 시운전 감시는 그대로 이어지고, 멈추면 저절로 다시 보여요. 운전자가 아닌 사람이 보고 있으면 눌러서 걷어요.
 */
object Driving {
    data class State(val moving: Boolean = false, /** 옆 사람이 보거나 리프트에서 바퀴만 돌리는 중 */ val other: Boolean = false) { val cover get() = moving && !other }
    val state = MutableStateFlow(State())
    private const val GO = 5.0; private const val STOP = 2.0; private const val KEEP = 10 * 60_000L; private const val QUIET = 15_000L
    private var fast = 0; private var slow = 0; private var heardAt = 0L; private var ranAt = 0L

    /** 데모 차량은 가리지 않아요 */
    fun init() { ObdService.onSpeed = { v -> if (AppGraph.demoCar == null) heard(v) } }

    /** 신호가 한 번 튀는 차도 있어서 두 번 이어질 때만 바꿔요 */
    @Synchronized fun heard(kmh: Double, now: Long = System.currentTimeMillis()) {
        heardAt = now
        if (kmh >= GO) { slow = 0; if (++fast >= 2) { ranAt = now; state.update { it.copy(moving = true) } } }
        else if (kmh <= STOP) { fast = 0; if (++slow >= 2) state.update { State(false, it.other && now - ranAt < KEEP) } }
    }
    /** 속도가 한동안 안 들어오면 달리는지 알 수 없으니 가려 둔 채로 두지 않아요 */
    @Synchronized fun tick(now: Long = System.currentTimeMillis()) { if (state.value.moving && now - heardAt > QUIET) { fast = 0; state.update { it.copy(moving = false) } } }
    fun notDriver() = state.update { it.copy(other = true) }
    /** 연결이 끊기면 처음부터 */
    @Synchronized fun reset() { fast = 0; slow = 0; state.value = State() }
}

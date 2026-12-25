package dev.semanti.scan

import android.os.VibrationEffect
import android.os.Vibrator
import dev.semanti.scan.core.diag.Guide
import dev.semanti.scan.core.sim.DemoHand
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * 재는 기능이 사람에게 부탁하는 일([Guide])이 모두 지나가는 곳. 화면에는 지금 할 일을 크게, 말과 진동은 할 일이 바뀔 때마다 한 번씩 내요.
 * 누가 시작했든(화면 · 앱 안 AI · Claude 앱), 어느 화면을 보고 있든 똑같이 나와요.
 */
object Guiding {
    data class Now(val session: Session, val guide: Guide)
    val now = MutableStateFlow<Now?>(null)
    /** 안내를 스스로 그리고 있는 화면들. 여기 없는 안내는 어느 화면에서든 위에 띄워요 */
    val seats = MutableStateFlow<Map<String, Int>>(emptyMap())
    fun sit(seat: String) = seats.update { it + (seat to (it[seat] ?: 0) + 1) }
    fun leave(seat: String) = seats.update { m -> val n = (m[seat] ?: 0) - 1; if (n <= 0) m - seat else m + (seat to n) }

    val voice by lazy { MutableStateFlow(AppGraph.settings.guideVoice != "0") }
    fun setVoice(on: Boolean) { AppGraph.settings.guideVoice = if (on) "1" else "0"; voice.value = on; if (on) Voice.tell("할 일을 이렇게 말해 줄게요") else Voice.hush() }

    /** 지금까지 말한 안내(자체 검사용) */
    val spoken: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    /** 데모 차량에서 안내를 듣고 움직이는 손. 자체 검사에서 '아무도 따라 하지 않을 때'를 볼 때만 꺼요 */
    @Volatile var demoHands = true
    /** 데모 차량의 손이 안내를 듣고 움직일 때까지(ms). 느린 에뮬레이터에서 안내를 눈으로 확인할 때만 늘려요 */
    @Volatile var handDelay = 1_200L
    @Volatile private var active: Session? = null
    val busy: Boolean get() = active != null

    /**
     * 안내를 시작해요. 진단기는 하나라서 한 번에 한 가지만 재요.
     * @param seat 이 안내를 그리는 화면의 이름 · @param stop '멈추기'를 눌렀을 때 · @param skip 건너뛸 수 있는 부탁을 건너뛸 때
     */
    @Synchronized fun open(title: String, seat: String, stop: () -> Unit, skip: (() -> Unit)? = null): Session {
        if (active != null) error("'${active!!.title}'을 하는 중이에요. 끝내고 다시 해 주세요")
        Voice.warm()
        return Session(title, seat, stop, skip, AppGraph.demoCar?.takeIf { demoHands }?.let { DemoHand(it, handDelay) }).also { active = it }
    }

    /** 연결을 끊거나 차를 바꿀 때: 하던 재기를 멈춰요 */
    fun halt() { active?.stop?.invoke() }

    class Session internal constructor(val title: String, val seat: String, val stop: () -> Unit, val skip: (() -> Unit)?, private val hand: DemoHand?) {
        private var key = ""; private var at = 0L; private var step = -1; private var times = 0; private var quiet = false

        fun show(g: Guide) {
            if (active !== this) return
            now.value = Now(this, g); hand?.hear(g)
            // 녹음하는 동안에는 말하던 것도 멈춰요
            if (g.hush) { if (!quiet) { quiet = true; Voice.hush() }; key = g.key; return }
            quiet = false; if (g.key.isEmpty()) return
            val t = System.nanoTime() / 1_000_000; val fresh = g.key != key
            // 페달을 맞추는 동안 '조금 더', '조금 놓으세요'가 번갈아 와도 말이 겹치지 않게 조금 띄워요
            if (fresh && t - at < 1_800 && g.at == step) return
            // 아직 안 했으면 12초마다 다시 말해요
            if (!fresh && (!g.act || t - at < 12_000 || times >= 5)) return
            times = if (fresh) 1 else times + 1; key = g.key; at = t; step = g.at
            if (fresh) { FieldLog.event("안내", g.say + (g.rpm?.let { " · ${it}rpm" } ?: "") + (if (g.value.isBlank()) "" else " · ${g.value}")); spoken += g.say; if (spoken.size > 80) spoken.removeAt(0) }
            if (voice.value) Voice.tell(g.say)
            if (g.act && fresh) runCatching { AppGraph.app.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(250, VibrationEffect.DEFAULT_AMPLITUDE)) }
        }
        /** @param last 끝났다고 하는 말. 운전석에 있는 사람은 화면이 바뀐 걸 못 봐요. 안내를 한 번도 안 했으면 말하지 않아요 */
        fun close(last: String? = null) { if (last != null && key.isNotEmpty()) { spoken += last; if (voice.value) Voice.tell(last) }; synchronized(Guiding) { if (active === this) { active = null; now.value = null } }; hand?.close() }
    }
}

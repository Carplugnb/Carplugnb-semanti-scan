package dev.semanti.scan.core.obd

import dev.semanti.scan.core.diag.Coach
import dev.semanti.scan.core.diag.CrankCoach
import dev.semanti.scan.core.diag.Guide
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ElmException
import dev.semanti.scan.core.elm.ElmTimeout
import dev.semanti.scan.core.heavy.Volts

/**
 * 배터리·시동·충전 시험. 어댑터의 전압 측정(ATRV, OBD 16번 핀)만 써서 아무것도 보내지 않아요.
 * 시동 끈 상태에서 시작 → 안내가 나오면 시동 → 공회전까지 기록해요.
 */
object BatteryTest {
    fun record(elm: ElmConnection, seconds: Double, stop: () -> Boolean = { false }, onSample: (Long, Double) -> Unit = { _, _ -> }): List<Pair<Long, Double>> {
        val out = mutableListOf<Pair<Long, Double>>()
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < seconds * 1000 && !stop()) {
            val v = elm.batteryVoltage(); if (v == null) { Thread.sleep(60); continue }
            val t = System.currentTimeMillis() - t0
            out += t to v; onSample(t, v)
        }
        return out
    }

    /**
     * 안내하며 잰 것. [started] 시동이 걸렸는지(모르면 null) · [dropped] 시동을 거는 순간 진단기가 꺼졌다 켜졌는지 · [why] 끝까지 못 잰 까닭
     */
    data class Run(val samples: List<Pair<Long, Double>>, val started: Boolean?, val dropped: Boolean = false, val why: String? = null) {
        fun result(): Result = analyze(samples, started, dropped)
    }

    /**
     * 할 일을 하나씩 말해 주면서 재요: 시동 끄기 → 쉬는 전압 → 시동 걸기 → 충전 전압. 시동 거는 순간은 전압으로 알아채요.
     * @param relink 시동 거는 순간 진단기가 꺼져 연결이 끊겼을 때 다시 붙이는 일. 새 연결을 돌려줘요
     * @param onSample 화면의 그래프용(처음부터 잰 시각 ms, 전압)
     */
    fun guided(first: ElmConnection, stop: () -> Boolean = { false }, coach: CrankCoach = CrankCoach(), relink: () -> ElmConnection? = { null }, onSample: (Long, Double) -> Unit = { _, _ -> }, onGuide: (Guide) -> Unit = {}): Run {
        var elm = first; val out = mutableListOf<Pair<Long, Double>>(); val t0 = System.currentTimeMillis(); var dropped = false; var asked = -10_000L; val hot = setOf(CrankCoach.At.START, CrankCoach.At.CRANK, CrankCoach.At.CHARGE)
        fun cut() = out.filter { it.first >= coach.from }.map { (it.first - coach.from) to it.second }
        while (!coach.over) {
            if (stop()) return Run(cut(), coach.started, dropped, "멈췄어요")
            var v: Double? = null; var rpm: Double? = null
            try {
                v = elm.batteryVoltage()
                if (elm.lost) { if (coach.at in hot) dropped = true; elm.revive() }
                // 회전수는 시동이 꺼졌는지·걸렸는지 볼 때만 물어요. 시동 거는 동안에는 전압만 촘촘히 재야 가장 낮은 순간을 안 놓쳐요
                val gap = when (coach.at) { CrankCoach.At.OFF -> 300L; CrankCoach.At.START -> 2_500L; CrankCoach.At.CHARGE -> 700L; else -> Long.MAX_VALUE }; val now = System.currentTimeMillis() - t0
                if (elm.heard && !elm.listenOnly && now - asked >= gap) { asked = now; rpm = Coach.rpm(ObdService(elm)) }
            } catch (_: ElmTimeout) { if (coach.at == CrankCoach.At.CRANK) dropped = true   // 전압이 뚝 떨어지면 진단기가 잠깐 멈칫해요
            } catch (e: ElmException) {
                if (!elm.dead) throw e
                val at = coach.at; if (at in hot) dropped = true
                onGuide(coach.guide(System.currentTimeMillis() - t0, null).copy(say = "진단기를 다시 연결하고 있어요", more = if (at in hot) "시동을 거는 순간 전압이 떨어져서 진단기가 꺼졌어요" else "", act = false, key = "relink"))
                elm = relink() ?: return Run(cut(), coach.started, dropped, if (at in hot) DROPPED else "진단기와 연결이 끊겼어요. 다시 연결하고 재 주세요")
            }
            val t = System.currentTimeMillis() - t0
            if (v != null) { out += t to v; onSample(t, v); if (out.size >= 3 && Volts.converted(v)) return Run(out, null) }
            coach.feed(t, v, rpm); onGuide(coach.guide(t, v))
            if (v == null) Thread.sleep(60)
        }
        return Run(cut(), coach.started, dropped, coach.why)
    }
    const val DROPPED = "시동을 거는 순간 진단기가 꺼졌어요. 전압이 크게 떨어질 때(보통 7~9V 아래) 그래요. 배터리 단자에서 멀티미터로 재 보세요"

    data class Result(val rest: Double?, val crankMin: Double?, val crankMs: Long?, val running: Double?, val findings: List<SensorDiagnosis.Finding>) {
        fun toMap() = mapOf("restV" to rest, "crankMinV" to crankMin, "crankMs" to crankMs, "runningV" to running, "findings" to findings.map { it.toMap() })
    }

    /** @param started 시동이 걸렸는지. 알 수 없으면 null · @param dropped 시동을 거는 순간 진단기가 꺼졌는지 */
    fun analyze(s: List<Pair<Long, Double>>, started: Boolean? = true, dropped: Boolean = false): Result {
        val f = mutableListOf<SensorDiagnosis.Finding>()
        if (s.size < 5) return Result(null, null, null, null, listOf(SensorDiagnosis.Finding("배터리", SensorDiagnosis.Level.INFO, "측정값이 너무 적어요", "${s.size}개")))
        val first = s.filter { it.first <= 1500 }.map { it.second }.ifEmpty { s.take(3).map { it.second } }
        val rest = first.sorted()[first.size / 2]
        if (Volts.converted(rest)) return Result(rest, null, null, null, listOf(SensorDiagnosis.Finding("배터리", SensorDiagnosis.Level.INFO, Volts.CONVERTED, "%.2fV".format(rest))))
        val k = Volts.k(rest); fun ref(x: Double) = Volts.t(x, rest)      // 24V 차는 기준을 두 배로
        val minIdx = s.indices.minBy { s[it].second }
        val min = s[minIdx].second
        val cranked = min < rest - 0.8 * k
        val dip = if (cranked) s.filter { it.second < rest - 0.8 * k } else emptyList()
        val crankMs = if (dip.size >= 2) dip.last().first - dip.first().first else null
        val tail = s.filter { it.first >= s.last().first - 2000 && it.first > s[minIdx].first }.map { it.second }
        val running = tail.takeIf { it.size >= 2 && cranked }?.average()

        f += when {
            rest > 13.0 * k -> SensorDiagnosis.Finding("정지 전압", SensorDiagnosis.Level.INFO, "시동이 걸려 있거나 막 끈 상태 같아요. 시동을 끄고 몇 분 뒤에 다시 재면 정확해요", "%.2fV".format(rest))
            rest >= 12.4 * k -> SensorDiagnosis.Finding("정지 전압", SensorDiagnosis.Level.OK, "충분해요", "%.2fV".format(rest))
            rest >= 12.1 * k -> SensorDiagnosis.Finding("정지 전압", SensorDiagnosis.Level.WARN, "조금 낮아요(충전 부족)", "%.2fV — ${ref(12.4)}V 이상이 좋아요".format(rest))
            else -> SensorDiagnosis.Finding("정지 전압", SensorDiagnosis.Level.BAD, "낮아요 — 충전 후 다시 재 보세요", "%.2fV".format(rest))
        }
        // 진단기가 꺼진 순간의 전압은 못 쟀어요. 남은 값으로 '양호'라고 하지 않아요
        if (dropped) f += SensorDiagnosis.Finding("크랭킹 최저 전압", SensorDiagnosis.Level.WARN, DROPPED, if (cranked) "%.2fV 보다 낮음".format(min) else "못 쟀어요")
        else if (!cranked) f += SensorDiagnosis.Finding("크랭킹", SensorDiagnosis.Level.INFO, "시동 구간을 못 찾았어요", if (started == true && charging(s, k) != null) "시동은 걸렸는데 전압이 떨어지는 순간을 놓쳤어요. 측정 간격이 긴 어댑터가 그래요" else "측정 중에 시동을 걸어 주세요. 일부 어댑터는 측정 간격이 길어 놓칠 수 있어요")
        else {
            f += when {
                min >= 10.0 * k -> SensorDiagnosis.Finding("크랭킹 최저 전압", SensorDiagnosis.Level.OK, "배터리·시동 계통 양호", "%.2fV".format(min))
                min >= 9.6 * k -> SensorDiagnosis.Finding("크랭킹 최저 전압", SensorDiagnosis.Level.WARN, "경계선이에요 — 겨울엔 시동이 힘들 수 있어요", "%.2fV (${ref(9.6)}V 아래면 교체 검토)".format(min))
                else -> SensorDiagnosis.Finding("크랭킹 최저 전압", SensorDiagnosis.Level.BAD, "배터리 약함 또는 시동모터·접지 저항 의심", "%.2fV".format(min))
            }
            crankMs?.let { if (it > 2500) f += SensorDiagnosis.Finding("크랭킹 시간", SensorDiagnosis.Level.WARN, "시동이 오래 걸렸어요", "%.1f초".format(it / 1000.0)) }
        }
        if (started == false) f += SensorDiagnosis.Finding("시동", SensorDiagnosis.Level.WARN, if (cranked && min >= 9.6 * k) "스타터는 도는데 시동이 안 걸렸어요. 배터리보다 연료 · 점화 · 도난방지를 먼저 보세요" else "시동이 안 걸렸어요", "충전 전압은 못 쟀어요")
        if (cranked && started != false) {
            running?.let { v ->
                val since = s.last().first - dip.last().first
                f += when {
                    v in 13.5 * k..14.9 * k -> SensorDiagnosis.Finding("충전 전압", SensorDiagnosis.Level.OK, "발전기 정상 범위", "%.2fV".format(v))
                    // 시동 직후에는 발전기가 아직 힘을 내기 전이라, 낮다고 바로 고장으로 보지 않아요
                    v < 13.5 * k && since < 4000 -> SensorDiagnosis.Finding("충전 전압", SensorDiagnosis.Level.INFO, "시동을 걸고 바로 재서 아직 알 수 없어요. 한 번 더 재 보세요", "%.2fV".format(v))
                    v < 13.5 * k && v > rest + 0.3 * k -> SensorDiagnosis.Finding("충전 전압", SensorDiagnosis.Level.WARN, "낮아요 — 스마트 충전 차는 정상일 수 있어요", "%.2fV".format(v))
                    v < rest + 0.3 * k && started == null -> SensorDiagnosis.Finding("충전 전압", SensorDiagnosis.Level.INFO, "시동이 걸렸는지 알 수 없어서 판정하지 않았어요. 걸려 있는데 이 전압이면 발전기 · 벨트 · 퓨즈를 보세요", "%.2fV".format(v))
                    v in 12.3 * k..rest + 0.3 * k -> SensorDiagnosis.Finding("충전 전압", SensorDiagnosis.Level.WARN, "시동을 걸었는데 전압이 안 올라요. 전조등·열선을 켜고 다시 재서, 그래도 그대로면 발전기·벨트·퓨즈를 보세요", "%.2fV".format(v))
                    v < 12.3 * k -> SensorDiagnosis.Finding("충전 전압", SensorDiagnosis.Level.BAD, "충전이 안 되는 것 같아요(발전기·벨트·퓨즈)", "%.2fV".format(v))
                    else -> SensorDiagnosis.Finding("충전 전압", SensorDiagnosis.Level.BAD, "과충전 — 레귤레이터 의심", "%.2fV".format(v))
                }
            }
        }
        // 떨어지는 순간을 놓쳤어도 걸린 것을 봤으면 충전은 판정할 수 있어요
        else if (started == true) charging(s, k)?.let { v -> f += SensorDiagnosis.Finding("충전 전압", if (v in 13.5 * k..14.9 * k) SensorDiagnosis.Level.OK else SensorDiagnosis.Level.WARN, if (v in 13.5 * k..14.9 * k) "발전기 정상 범위" else if (v > 14.9 * k) "높아요. 레귤레이터를 보세요" else "낮아요 — 스마트 충전 차는 정상일 수 있어요", "%.2fV".format(v)) }
        f += SensorDiagnosis.Finding("측정 방식", SensorDiagnosis.Level.INFO, "어댑터 전압(OBD 단자) 기준", "배터리 단자보다 0.1~0.3V 낮게 나올 수 있어요")
        return Result(rest, if (cranked) min else null, crankMs, if (started == false) null else running ?: (if (started == true) charging(s, k) else null), f)
    }
    /** 마지막 2초의 전압. 발전기가 도는 만큼 올라와 있을 때만 */
    private fun charging(s: List<Pair<Long, Double>>, k: Double): Double? = s.filter { it.first >= s.last().first - 2_000 }.map { it.second }.takeIf { it.size >= 2 }?.average()?.takeIf { it > 12.9 * k }
}

package dev.semanti.scan.core.obd

import dev.semanti.scan.core.elm.ElmConnection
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

    data class Result(val rest: Double?, val crankMin: Double?, val crankMs: Long?, val running: Double?, val findings: List<SensorDiagnosis.Finding>) {
        fun toMap() = mapOf("restV" to rest, "crankMinV" to crankMin, "crankMs" to crankMs, "runningV" to running, "findings" to findings.map { it.toMap() })
    }

    fun analyze(s: List<Pair<Long, Double>>): Result {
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
        if (!cranked) f += SensorDiagnosis.Finding("크랭킹", SensorDiagnosis.Level.INFO, "시동 구간을 못 찾았어요", "측정 중에 시동을 걸어 주세요. 일부 어댑터는 측정 간격이 길어 놓칠 수 있어요")
        else {
            f += when {
                min >= 10.0 * k -> SensorDiagnosis.Finding("크랭킹 최저 전압", SensorDiagnosis.Level.OK, "배터리·시동 계통 양호", "%.2fV".format(min))
                min >= 9.6 * k -> SensorDiagnosis.Finding("크랭킹 최저 전압", SensorDiagnosis.Level.WARN, "경계선이에요 — 겨울엔 시동이 힘들 수 있어요", "%.2fV (${ref(9.6)}V 아래면 교체 검토)".format(min))
                else -> SensorDiagnosis.Finding("크랭킹 최저 전압", SensorDiagnosis.Level.BAD, "배터리 약함 또는 시동모터·접지 저항 의심", "%.2fV".format(min))
            }
            crankMs?.let { if (it > 2500) f += SensorDiagnosis.Finding("크랭킹 시간", SensorDiagnosis.Level.WARN, "시동이 오래 걸렸어요", "${it}ms") }
            running?.let { v ->
                val since = s.last().first - dip.last().first
                f += when {
                    v in 13.5 * k..14.9 * k -> SensorDiagnosis.Finding("충전 전압", SensorDiagnosis.Level.OK, "발전기 정상 범위", "%.2fV".format(v))
                    // 시동 직후에는 발전기가 아직 힘을 내기 전이라, 낮다고 바로 고장으로 보지 않아요
                    v < 13.5 * k && since < 4000 -> SensorDiagnosis.Finding("충전 전압", SensorDiagnosis.Level.INFO, "시동을 걸고 바로 재서 아직 알 수 없어요. 시간을 늘려 다시 재 보세요", "%.2fV".format(v))
                    v < 13.5 * k && v > rest + 0.3 * k -> SensorDiagnosis.Finding("충전 전압", SensorDiagnosis.Level.WARN, "낮아요 — 스마트 충전 차는 정상일 수 있어요", "%.2fV".format(v))
                    v in 12.3 * k..rest + 0.3 * k -> SensorDiagnosis.Finding("충전 전압", SensorDiagnosis.Level.WARN, "시동을 걸었는데 전압이 안 올라요. 전조등·열선을 켜고 다시 재서, 그래도 그대로면 발전기·벨트·퓨즈를 보세요", "%.2fV".format(v))
                    v < 12.3 * k -> SensorDiagnosis.Finding("충전 전압", SensorDiagnosis.Level.BAD, "충전이 안 되는 것 같아요(발전기·벨트·퓨즈)", "%.2fV".format(v))
                    else -> SensorDiagnosis.Finding("충전 전압", SensorDiagnosis.Level.BAD, "과충전 — 레귤레이터 의심", "%.2fV".format(v))
                }
            }
        }
        f += SensorDiagnosis.Finding("측정 방식", SensorDiagnosis.Level.INFO, "어댑터 전압(OBD 단자) 기준", "배터리 단자보다 0.1~0.3V 낮게 나올 수 있어요")
        return Result(rest, if (cranked) min else null, crankMs, running, f)
    }
}

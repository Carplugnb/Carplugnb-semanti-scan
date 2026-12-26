package dev.semanti.scan.core.nvh

/**
 * 안내 녹음: AI 가 "어디에 태블릿을 두고, 언제 무엇을 하라"를 화면에 띄우고, 사용자가 '시작'을 누르면
 * 정해진 시점에 큰 글씨로 신호(지금 시동 거세요 등)를 주면서 소리·진동·회전수를 같이 기록해요.
 */
data class GuideCue(val atS: Double, val text: String)
data class GuideRequest(
    val situation: String, val title: String, val steps: List<String>, val cues: List<GuideCue>,
    val seconds: Double, val sound: Boolean, val vibration: Boolean, val needsHelper: Boolean = false,
    /** 녹음하기 직전에 말해 주는 한마디. 녹음하는 동안에는 말소리가 섞이지 않게 화면으로만 알려요 */
    val brief: String = "곧 녹음해요. 그대로 두세요",
)

object GuidePresets {
    val SITUATIONS = listOf("start", "idle", "rev", "drive", "brake", "steering", "custom")

    /** 상황별 기본 안내. AI 가 준 안내(extra)는 기본 안내 뒤에 붙고, 시간 신호를 주면 기본 신호 대신 써요 */
    fun build(situation: String, extra: List<String> = emptyList(), cues: List<GuideCue>? = null, seconds: Double? = null,
              sound: Boolean = true, vibration: Boolean? = null): GuideRequest {
        val s = situation.takeIf { it in SITUATIONS } ?: "custom"
        val (title, steps, defCues, sec) = when (s) {
            "start" -> Quad("시동 걸 때 소리·떨림 녹음", listOf(
                "시동을 끈 상태에서 시작해요. 진단기는 꽂아 둔 채로 두세요(회전수를 같이 읽어요)",
                "소리: 보닛을 열고 기기를 엔진 가까이(펜더 위·흡기 쪽)에 두세요. 실내 떨림은 운전석 시트나 센터 콘솔 위에 평평하게 두세요",
                "'녹음 시작'을 누르고 운전석으로 가세요. 시동을 걸 때까지 기다리니 서두르지 않아도 돼요",
                "'지금 시동을 거세요' 하고 말하면 시동을 걸어 주세요. 걸리면 액셀은 밟지 마세요",
            ), listOf(GuideCue(1.5, "지금 시동을 거세요"), GuideCue(4.5, "그대로 두세요 · 액셀 밟지 마세요")), 9.0)
            "idle" -> Quad("공회전 소리·떨림 녹음", listOf(
                "시동이 걸린 상태로 기어는 P(수동은 중립), 에어컨·히터는 꺼 주세요",
                "소리를 찾을 때: 보닛을 열고 소리 나는 쪽 가까이 두세요. 도는 부품과 뜨거운 곳에서 30cm 넘게 떨어뜨려요",
                "떨림을 찾을 때: 시트나 센터 콘솔 위에 평평하게 두세요",
            ), listOf(GuideCue(0.5, "그대로 두세요")), 10.0)
            "rev" -> Quad("회전수 올릴 때 녹음", listOf(
                "P(중립)에서 시동이 걸린 상태로 시작해요",
                "기기는 그 소리가 잘 들리는 곳에 두세요. 엔진룸에 둘 때는 도는 부품과 뜨거운 곳에서 30cm 넘게 떨어뜨려요",
                "말하는 대로 액셀을 천천히 밟아 약 2,500rpm 까지 올렸다가, 발을 떼라고 하면 떼 주세요",
            ), listOf(GuideCue(1.0, "천천히 밟으세요 (2,500rpm 까지)"), GuideCue(5.0, "놓으세요")), 9.0)
            "drive" -> Quad("주행 중 녹음 (동승자 필요)", listOf(
                "운전자는 운전에만 집중해 주세요. 기기는 동승자가 들고 눌러 주세요",
                "증상이 나는 속도·구간에서 '녹음 시작'을 누르세요",
            ), emptyList(), 10.0)
            "brake" -> Quad("제동할 때 녹음 (동승자 필요)", listOf(
                "운전자는 운전에만 집중하고, 동승자가 눌러 주세요",
                "녹음이 시작되면 평소처럼 서서히 제동해 주세요",
            ), listOf(GuideCue(1.0, "서서히 제동하세요")), 8.0)
            "steering" -> Quad("핸들 돌릴 때 녹음", listOf(
                "정차한 채 시동이 걸린 상태로 시작해요",
                "녹음이 시작되면 핸들을 한쪽 끝까지 천천히 돌렸다가 반대쪽으로 돌려 주세요. 언제 돌릴지는 화면에 나와요",
            ), listOf(GuideCue(1.0, "핸들을 천천히 끝까지 돌리세요"), GuideCue(4.5, "반대로 돌리세요")), 9.0)
            else -> Quad("소리·떨림 녹음", listOf("증상이 나는 상황을 만든 뒤 '녹음 시작'을 누르세요"), emptyList(), 6.0)
        }
        // 소리만 찾을 때는 떨림 이야기를 빼요
        val earOnly = vibration == false; val say = if (earOnly) steps.filter { !it.startsWith("떨림을 찾을 때") }.map { it.removePrefix("소리를 찾을 때: ") } else steps
        return GuideRequest(s, if (earOnly) title.replace("소리·떨림", "소리") else title, say + extra.map { it.trim() }.filter { it.isNotBlank() }.take(4),
            (cues ?: defCues).filter { it.text.isNotBlank() && it.atS >= 0 }.sortedBy { it.atS }.take(6),
            (seconds ?: sec).coerceIn(4.0, 12.0), sound, vibration ?: (s in setOf("start", "idle", "drive", "brake")), s in setOf("drive", "brake"),
            when (s) { "steering" -> "곧 녹음해요. 핸들을 끝까지 천천히 돌렸다가 반대로 돌려 주세요"; "brake" -> "곧 녹음해요. 1초 뒤부터 서서히 제동해 주세요"; "drive" -> "곧 녹음해요. 증상이 나는 속도로 그대로 달려 주세요"
                "rev" -> "곧 녹음해요. 가속 페달을 천천히 밟아 2,500rpm 까지 올렸다가 놓아 주세요"; else -> cues?.firstOrNull()?.text?.let { "곧 녹음해요. $it" } ?: "곧 녹음해요. 그대로 두세요" })
    }
    private data class Quad(val a: String, val b: List<String>, val c: List<GuideCue>, val d: Double)
}

/** 시동 걸 때 회전수 흐름: 크랭킹 → 솟음(플레어) → 공회전 안정 */
object StartAnalysis {
    fun analyze(track: List<OrderTracking.Sample>, cueAtMs: Double? = null): Map<String, Any?> {
        val t = track.sortedBy { it.tMs }
        if (t.size < 4) return mapOf("ok" to false, "note" to "회전수를 충분히 못 읽었어요(진단기 연결·시동 중 통신 끊김 확인). 소리·떨림만 보세요")
        val crankS = t.filter { it.v in 50.0..450.0 }
        val firstRun = t.firstOrNull { it.v >= 500 }
        if (firstRun == null) return mapOf("ok" to false, "maxRpm" to t.maxOf { it.v }.toInt(),
            "note" to if (crankS.isNotEmpty()) "크랭킹(약 ${median(crankS.map { it.v }).toInt()}rpm)은 됐지만 시동이 안 걸렸어요" else "시동이 걸리는 걸 못 봤어요. 녹음 중에 시동을 걸었는지 확인해 주세요")
        val crankStart = crankS.firstOrNull()?.tMs ?: cueAtMs
        val crankTimeS = crankStart?.let { ((firstRun.tMs - it) / 1000).coerceAtLeast(0.0) }
        val after = t.filter { it.tMs >= firstRun.tMs }
        val peak = after.maxBy { it.v }
        val tail = t.filter { it.tMs >= t.last().tMs - 2000 && it.v >= 400 }
        val idle = tail.map { it.v }.takeIf { it.size >= 3 }?.let { median(it) }
        val sd = tail.map { it.v }.takeIf { it.size >= 3 }?.let { v -> val m = v.average(); Math.sqrt(v.sumOf { (it - m) * (it - m) } / v.size) }
        val settle = idle?.let { i -> after.firstOrNull { s -> after.filter { it.tMs >= s.tMs }.all { Math.abs(it.v - i) <= 80 } }?.let { (it.tMs - firstRun.tMs) / 1000 } }
        val notes = buildList {
            crankTimeS?.let { if (it > 2.0) add("크랭킹이 ${"%.1f".format(it)}초로 길어요 → 연료 압력(체크밸브 누설)·점화·흡기 누설·배터리/스타터 점검") }
            if (crankS.isNotEmpty() && median(crankS.map { it.v }) < 150) add("크랭킹 회전수가 낮아요(${median(crankS.map { it.v }).toInt()}rpm) → 배터리 전압 강하·스타터·접지 점검")
            if (idle != null && peak.v - idle > 900) add("시동 직후 회전수가 많이 솟아요(최고 ${peak.v.toInt()}rpm) → 냉간 보정·스로틀/ISC 학습 확인")
            if (sd != null && sd > 35) add("공회전 회전수가 흔들려요(±${sd.toInt()}rpm) → 실화·엔진 마운트·흡기 누설 의심. 실화 카운트(Mode 06)와 같이 보세요")
            if (settle != null && settle > 5) add("공회전이 안정되기까지 ${"%.1f".format(settle)}초 걸려요")
            if (isEmpty()) add("회전수 흐름은 정상 범위예요. 떨림이 느껴졌다면 진동 결과(엔진 차수·마운트)를 같이 보세요")
        }
        return mapOf("ok" to true, "crankRpm" to crankS.takeIf { it.isNotEmpty() }?.let { median(it.map { s -> s.v }).toInt() },
            "crankTimeS" to crankTimeS?.let { Math.round(it * 10) / 10.0 }, "peakRpm" to peak.v.toInt(), "idleRpm" to idle?.toInt(),
            "idleSwingRpm" to sd?.toInt(), "settleS" to settle?.let { Math.round(it * 10) / 10.0 }, "notes" to notes)
    }
    private fun median(v: List<Double>) = v.sorted().let { if (it.isEmpty()) 0.0 else it[it.size / 2] }
}

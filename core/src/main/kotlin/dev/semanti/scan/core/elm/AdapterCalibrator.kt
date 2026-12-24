package dev.semanti.scan.core.elm

import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.vehicle.Vin

/** 어댑터 맞춤의 한 단계 */
data class CalibrationStep(val index: Int, val title: String, val detail: String, val state: State, val chips: List<Pair<String, Boolean>> = emptyList()) {
    enum class State { RUNNING, OK, WARN, FAIL }
}

data class CalibrationReport(
    val steps: List<CalibrationStep>,
    val profile: AdapterProfile,
    val protocol: ObdProtocol,
    val vin: String?,
    val summary: String,
)

/**
 * 처음 연결할 때 한 번 하는 "어댑터 맞춤".
 * 정품/클론 추정 → 명령 지원 검사 → 응답 속도 → 차량 통신 방식 → VIN 순서로 확인하고 프로필을 만들어요.
 * 어떤 명령도 차에 무언가를 쓰지 않아요(AT 설정과 읽기 요청만).
 */
class AdapterCalibrator(private val conn: ElmConnection) {

    /** @param findCar false 면 진단기만 살펴보고 차에는 아무것도 보내지 않아요(24V 상용차는 통신 방식을 HeavySearch 가 따로 찾아요) */
    fun run(linkLabel: String, findCar: Boolean = true, onStep: (CalibrationStep) -> Unit = {}): CalibrationReport {
        val steps = mutableListOf<CalibrationStep>()
        fun emit(s: CalibrationStep) { steps.removeAll { it.index == s.index }; steps += s; onStep(s) }

        emit(CalibrationStep(1, "진단기 연결", linkLabel, CalibrationStep.State.OK))

        // 2. ELM 응답
        emit(CalibrationStep(2, "ELM 응답", "리셋 중…", CalibrationStep.State.RUNNING))
        val version = conn.hello()
        listOf("ATE0", "ATL0", "ATS0", "ATH1").forEach { conn.setting(it) }
        emit(CalibrationStep(2, "ELM 응답", version, CalibrationStep.State.OK))

        // 3. 칩·정품 추정
        val sti = conn.command("STI").lines.firstOrNull().orEmpty()
        val isStn = sti.uppercase().startsWith("STN")
        val ver = Regex("""v?(\d+\.\d+[a-z]?)""", RegexOption.IGNORE_CASE).find(version)?.groupValues?.get(1).orEmpty()
        // ELM327 v1.5 는 정식으로 나온 적이 없는 판이라 클론에서만 보여요.
        var clone = !isStn && (ver == "1.5" || ver.isEmpty())

        // 4. 명령 지원 검사 (전부 설정 명령이고 바로 되돌려요)
        fun supported(cmd: String): Boolean = conn.setting(cmd).lines.none { it.trim() == "?" }
        val headers = supported("ATSH 7DF")
        val cra = supported("ATCRA 7E8")
        val craReset = supported("ATCRA")   // 인자 없이 '필터 풀기' — 클론은 "?" 를 돌려주는 게 있어요
        val fc = supported("ATFCSH 7E0") && supported("ATFCSD 300000") && supported("ATFCSM1")
        if (fc) conn.setting("ATFCSM0")
        conn.flowControlHeader = null
        val mask = supported("ATCF 7E8") && supported("ATCM 7F8")
        // 시험하느라 건 필터가 남으면 통신 방식 찾기부터 막혀요. 풀기 명령이 안 되는 어댑터는 리셋으로 확실히 되돌려요
        if (craReset) conn.setting("ATCRA")
        else if (cra || mask) { conn.command("ATZ", 4000); listOf("ATE0", "ATL0", "ATS0", "ATH1").forEach { conn.setting(it) } }
        val st = supported("ATST 32")
        val al = supported("ATAL")
        if (!isStn && ver.startsWith("2.") && !fc) clone = true  // v2.x 인데 흐름 제어가 없으면 클론
        val chips = listOf("ATSH" to headers, "ATCRA" to cra, "ATFCSH" to fc, "ATCF/CM" to mask, "ATST" to st, "ATAL" to al)
        emit(CalibrationStep(3, "정품 여부 추정",
            when { isStn -> "STN 칩 ($sti) — 정품 계열이에요"; clone -> "클론으로 보여요 — 없는 명령은 다른 방법으로 대신해요"; else -> "정품으로 보여요" },
            if (clone) CalibrationStep.State.WARN else CalibrationStep.State.OK))
        emit(CalibrationStep(4, "명령 지원 검사", chips.count { it.second }.toString() + "/" + chips.size + " 지원",
            if (headers && cra) CalibrationStep.State.OK else CalibrationStep.State.WARN, chips))

        // 5. 응답 속도
        val samples = (1..5).map { conn.command("ATRV").elapsedMs }
        val avg = samples.sorted().let { it[it.size / 2] }.toInt()
        val obdTimeout = (avg * 2 + 60).coerceIn(80, 400)
        emit(CalibrationStep(5, "응답 속도", "평균 ${avg}ms → 대기 시간 ${obdTimeout}ms로 맞춤", CalibrationStep.State.OK))

        var profile = AdapterProfile(
            version = version, chip = if (isStn) sti else "ELM327", cloneSuspected = clone,
            supportsHeaders = headers, supportsRxFilter = cra, supportsFlowControl = fc, supportsMask = mask,
            avgLatencyMs = avg, commandTimeoutMs = (avg * 20L).coerceIn(2_000, 8_000), obdTimeoutMs = obdTimeout,
            grade = when { isStn || (!clone && headers && cra && fc) -> 'A'; headers && cra -> 'B'; else -> 'C' },
        )
        conn.profile = profile
        // 24V 대가 재지면 승용차 방식으로 묻지 않고 상용차 쪽(HeavySearch)에 맡겨요
        if (!findCar || (conn.batteryVoltage() ?: 0.0) > 18.0) { conn.command("ATAT1"); return CalibrationReport(steps.sortedBy { it.index }, profile, ObdProtocol.UNKNOWN, null, summaryOf(profile.grade)) }

        // 6. 차량 통신 방식
        emit(CalibrationStep(6, "차량 통신 방식", "찾는 중… (시동 또는 IG ON 필요)", CalibrationStep.State.RUNNING))
        conn.setting("ATAT1"); conn.setting("ATSP0")
        var probe = conn.search("0100")
        // 답이 깨져서 못 알아본 것이면 한 번 더. 통신 방식은 이미 찾아 둬서 금방 끝나요
        if (probe.lines.isEmpty() || probe.error?.uppercase()?.let { "NO DATA" !in it && "UNABLE" !in it } == true) probe = conn.search("0100")
        val proto = conn.refreshProtocol()
        val protoOk = probe.ok && proto != ObdProtocol.UNKNOWN
        emit(CalibrationStep(6, "차량 통신 방식", if (protoOk) proto.label else "차와 통신하지 못했어요 (${probe.error ?: "응답 없음"})",
            if (protoOk) CalibrationStep.State.OK else CalibrationStep.State.FAIL))
        if (protoOk && !proto.isCan && profile.grade == 'A') profile = profile.copy(grade = 'B')
        conn.profile = profile
        // 전체 스캔 뒤 센서데이터가 막히지 않게: 필터를 걸었다 풀어 보고 실제로 응답이 오는 방법을 맞춤값에 적어 둬요
        if (protoOk && proto.isCan && cra) {
            val how = runCatching { conn.detectRxReset() }.getOrNull()
            profile = profile.copy(rxReset = how?.name ?: "")
            conn.profile = profile
            emit(CalibrationStep(6, "차량 통신 방식", proto.label + (how?.let { " · 필터 풀기 ${it.label}" } ?: ""), CalibrationStep.State.OK))
        }

        // 7. VIN
        var vin: String? = null
        if (protoOk) {
            vin = runCatching { ObdService(conn).readVin() }.getOrNull()
            val brand = vin?.let { Vin.decode(it) }
            emit(CalibrationStep(7, "VIN 읽기", if (vin != null) "$vin → ${brand?.brand?.label ?: "브랜드 모름"}" else "VIN을 주지 않는 차예요 — 직접 골라 주세요",
                if (vin != null) CalibrationStep.State.OK else CalibrationStep.State.WARN))
        } else emit(CalibrationStep(7, "VIN 읽기", "통신 방식을 못 찾아서 건너뛰었어요", CalibrationStep.State.WARN))

        return CalibrationReport(steps.sortedBy { it.index }, profile, proto, vin, summaryOf(profile.grade))
    }

    private fun summaryOf(grade: Char) = when (grade) {
        'A' -> "확장 진단까지 문제없이 쓸 수 있어요"
        'B' -> "확장 진단까지 쓸 수 있어요 · 긴 응답은 조금 느릴 수 있어요"
        else -> "기본 OBD 진단만 돼요 · 제조사 확장 진단은 어려워요"
    }
}

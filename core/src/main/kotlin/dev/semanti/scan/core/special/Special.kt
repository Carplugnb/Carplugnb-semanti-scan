package dev.semanti.scan.core.special

import dev.semanti.scan.core.actuator.ActuatorRunner
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.hexToBytes
import dev.semanti.scan.core.elm.toHex
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.int
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.uds.UdsResponse
import dev.semanti.scan.core.uds.UdsService

/**
 * 특수 기능(서비스 리셋·학습·보정·재생 등).
 *
 * 이런 기능은 차종마다 ECU 주소·루틴 번호·순서가 달라서 앱에는 "메뉴(카탈로그)"만 있고 실제 정의는 비어 있어요.
 * 직접 확인했거나 공개 라이선스로 공유된 정의(JSON)를 불러와서 써요. 정비지침서·제조사 진단기 자료를 그대로 옮기지 마세요.
 *
 * 안전장치(코드로 강제):
 *  - 허용 서비스만: 세션(10 01/03), 읽기(22, 19), 루틴(31 01/02/03),
 *    입출력 제어(2F 03/00), 고장코드 지우기(14), 연결 유지(3E), ECU 리셋(11 01, 마지막 단계에서만)
 *  - 값 쓰기(2E)·보안 접근(27)·플래싱(34~37)·메모리 쓰기(3D)·통신 차단(28·85) 등은 정의에 넣을 수 없어요.
 *    자동차관리법 제35조 제2항(2025-08-14 시행)이 안전 운행에 영향을 줄 수 있는 소프트웨어를 임의로 바꾸는 일을 금지해요
 *  - 에어백(SRS) 주소 차단, 정차·시동 상태·배터리 전압 조건 확인, 단계마다 응답 확인 후 진행
 *  - 사람 확인이 필요한 단계(핸들 돌리기 등)는 화면에서 눌러야 넘어가고, 시작은 길게 눌러 허용
 *  - 끝나면(실패해도) 기본 세션으로 돌아가요
 */
data class SpecialStep(
    val send: String,              // 보낼 UDS 요청(16진수)
    val expect: String = "",       // 기대하는 응답 앞부분(16진수). 비우면 긍정 응답이면 통과
    val note: String = "",
    val prompt: String? = null,    // 보내기 전에 사람이 해야 할 일(확인 눌러야 진행)
    val poll: Boolean = false,     // expect 가 나올 때까지 반복(루틴 결과 확인용)
    val timeoutS: Int = 30,        // poll 최대 시간
    val delayMs: Int = 0,          // 보낸 뒤 기다릴 시간
) {
    fun toMap() = mapOf("send" to send, "expect" to expect, "note" to note, "prompt" to prompt, "poll" to poll, "timeoutS" to timeoutS, "delayMs" to delayMs)
    companion object {
        fun fromMap(m: Map<String, Any?>) = SpecialStep(m.str("send") ?: error("send 없음"), m.str("expect") ?: "", m.str("note") ?: "",
            m.str("prompt"), m["poll"] == true, m.int("timeoutS") ?: 30, m.int("delayMs") ?: 0)
    }
}

data class SpecialFunction(
    val id: String,
    val name: String,
    val category: String,          // Special.CATALOG 의 id
    val ecu: String,
    val rx: String? = null,
    val session: Int = 3,
    val engine: String = "off",    // off | on | any
    val minVoltage: Double = 12.0,
    val steps: List<SpecialStep>,
    val vehicles: String = "",     // 적용 차종(사람이 읽는 글)
    val note: String = "",
    val source: String = "",
) {
    fun toMap() = mapOf("id" to id, "name" to name, "category" to category, "ecu" to ecu, "rx" to rx, "session" to session, "engine" to engine,
        "minVoltage" to minVoltage, "steps" to steps.map { it.toMap() }, "vehicles" to vehicles, "note" to note, "source" to source)
    companion object {
        fun fromMap(m: Map<String, Any?>) = SpecialFunction(m.str("id") ?: error("id 없음"), m.str("name") ?: "이름 없음", m.str("category") ?: "other",
            m.str("ecu") ?: error("ecu 없음"), m.str("rx"), m.int("session") ?: 3, m.str("engine") ?: "off",
            (m["minVoltage"] as? Number)?.toDouble() ?: 12.0, m["steps"].arr().map { SpecialStep.fromMap(it.obj()) },
            m.str("vehicles") ?: "", m.str("note") ?: "", m.str("source") ?: "")
        fun listFrom(json: Any?): List<SpecialFunction> = (json.obj()["functions"] ?: json).arr().map { fromMap(it.obj()) }
    }
}

object Special {
    data class Category(val id: String, val name: String, val desc: String, val when_: String)

    /** 스캐너들이 흔히 갖춘 특수 기능 메뉴. 정의를 불러오면 해당 칸에 나타나요. */
    val CATALOG = listOf(
        Category("oil_reset", "엔진오일 교환 주기 초기화", "계기판 오일 교환 알림·남은 거리 초기화", "오일 교환 뒤"),
        Category("sas", "조향각 센서(SAS) 영점", "핸들 중앙을 0도로 다시 맞춤", "얼라인먼트·조향 부품·ESC 정비 뒤"),
        Category("throttle", "스로틀 바디 학습", "스로틀 닫힘 위치 다시 학습", "스로틀 청소·교체, 배터리 분리 뒤"),
        Category("epb", "전자식 주차브레이크(EPB) 정비 모드", "캘리퍼 피스톤을 풀어 패드 교체 가능하게 / 다시 조임", "뒤 브레이크 패드 교체"),
        Category("dpf", "DPF 강제 재생", "디젤 매연 필터를 정차 상태에서 태워 청소", "DPF 경고·차압 높을 때"),
        Category("injector", "인젝터 코딩(IQA)", "새 인젝터의 보정 코드를 ECU에 입력(값 쓰기가 필요해서 이 앱은 지원하지 않아요)", "인젝터 교체"),
        Category("bms", "배터리 교체 등록(BMS)", "새 배터리 용량·종류를 충전 제어에 등록", "배터리 교체"),
        Category("tpms", "타이어 공기압 센서 학습(TPMS)", "센서 ID 등록·위치 학습", "센서·휠 교체, 위치 교환"),
        Category("abs_bleed", "ABS 공기빼기", "ABS 모듈 펌프·밸브를 돌려 공기 배출", "ABS 모듈·브레이크 라인 정비"),
        Category("tcu_reset", "변속기 학습값 초기화", "변속 학습값 지우고 다시 학습", "변속기 오일 교환·부품 교체"),
        Category("gear_learn", "기어(클러치) 위치 학습", "DCT·AMT 클러치 접점 학습", "클러치·액추에이터 교체"),
        Category("egr", "EGR 학습", "EGR 밸브 위치 학습", "EGR 청소·교체"),
        Category("turbo", "VGT(가변 터보) 학습", "터보 베인 위치 학습", "터보·액추에이터 교체"),
        Category("fuel_pump", "연료 펌프·커먼레일 압력 시험", "레일 압력 상승 시험", "시동 불량·연료 계통 점검"),
        Category("headlamp", "헤드램프 레벨링 영점", "오토 레벨링 기준 높이 맞춤", "서스펜션·램프 정비"),
        Category("immo", "스마트키·이모빌라이저", "키 등록(보안 접근이 필요해서 이 앱은 지원하지 않아요)", "—"),
        Category("other", "기타", "위에 없는 기능", ""),
    )
    val UNSUPPORTED = setOf("immo", "injector")
    /** 지원하지 않는 까닭 */
    fun whyNot(id: String) = if (id == "injector") "제어기에 값을 써 넣어야 해서 지원하지 않아요" else "보안 접근이 필요해서 지원하지 않아요"

    private val BLOCKED_ECU = setOf("7D2", "7DA")
    data class Verdict(val ok: Boolean, val reason: String)

    fun checkStep(s: SpecialStep, last: Boolean): Verdict {
        val b = runCatching { s.send.hexToBytes() }.getOrNull()?.map { it.toInt() and 0xFF } ?: return Verdict(false, "16진수가 아니에요: ${s.send}")
        if (b.isEmpty()) return Verdict(false, "빈 요청")
        val sid = b[0]; val sub = b.getOrNull(1)
        return when (sid) {
            0x10 -> if (sub == 0x01 || sub == 0x03) Verdict(true, "") else Verdict(false, "세션은 기본(01)·확장(03)만 돼요 — 프로그래밍 세션(02) 금지")
            0x22, 0x19, 0x3E, 0x14 -> Verdict(true, "")
            0x2E, 0x3D -> Verdict(false, "제어기에 값을 써 넣는 일(%02X)은 할 수 없어요 — 자동차관리법 제35조 제2항".format(sid))
            0x31 -> if (sub in setOf(0x01, 0x02, 0x03)) Verdict(true, "") else Verdict(false, "루틴은 시작·정지·결과(01/02/03)만 돼요")
            0x2F -> if (b.getOrNull(3) in setOf(0x00, 0x03)) Verdict(true, "") else Verdict(false, "입출력 제어는 03(조정)·00(되돌리기)만 돼요")
            0x11 -> if (sub == 0x01 && last) Verdict(true, "") else Verdict(false, "ECU 리셋은 하드 리셋(11 01)을 마지막 단계에서만 돼요")
            0x27 -> Verdict(false, "보안 접근(27)은 지원하지 않아요")
            in 0x34..0x37 -> Verdict(false, "플래싱(데이터 내려받기)은 지원하지 않아요")
            else -> Verdict(false, "허용 안 된 서비스 %02X".format(sid))
        }
    }

    fun check(f: SpecialFunction): Verdict {
        if (f.category in UNSUPPORTED) return Verdict(false, "이 기능은 " + whyNot(f.category))
        if (f.ecu.uppercase() in BLOCKED_ECU) return Verdict(false, "에어백(SRS) 계통은 막혀 있어요")
        if (f.steps.isEmpty() || f.steps.size > 40) return Verdict(false, "단계는 1~40개여야 해요")
        if (f.session !in setOf(1, 3)) return Verdict(false, "세션은 1 또는 3만 돼요")
        f.steps.forEachIndexed { i, s -> val v = checkStep(s, i == f.steps.lastIndex); if (!v.ok) return Verdict(false, "${i + 1}단계: ${v.reason}") }
        // 2F 03 을 쓰면 같은 DID 의 2F 00 이 뒤에 꼭 있어야 해요
        f.steps.filter { it.send.uppercase().startsWith("2F") && it.send.length >= 8 && it.send.substring(6, 8) == "03" }.forEach { c ->
            val did = c.send.substring(2, 6).uppercase()
            if (f.steps.none { it.send.uppercase().startsWith("2F$did" + "00") }) return Verdict(false, "입출력 제어 $did 를 되돌리는 단계(2F$did" + "00)가 없어요")
        }
        return Verdict(true, "통과")
    }
}

class SpecialRunner(private val elm: ElmConnection) {
    data class Result(val ok: Boolean, val log: List<String>) { fun toMap() = mapOf("ok" to ok, "log" to log) }

    /** confirm: 사람 확인이 필요한 단계에서 불러요(false 면 중단). */
    fun run(f: SpecialFunction, confirm: (String) -> Boolean, onLog: (String) -> Unit = {}): Result {
        val v = Special.check(f); if (!v.ok) throw SecurityException(v.reason)
        dev.semanti.scan.core.actuator.notForTruck(elm, f.ecu); dev.semanti.scan.core.actuator.notForAirbag(elm, f.ecu)
        val log = mutableListOf<String>()
        fun say(s: String) { log += s; onLog(s) }
        val (pre, msgs) = ActuatorRunner(elm).preconditions(f.engine)
        msgs.forEach(::say)
        val volt = runCatching { elm.batteryVoltage() }.getOrNull()
        if (volt != null && volt < f.minVoltage) { say("배터리 %.1fV — %.1fV 이상에서 해요(충전기 연결 권장)".format(volt, f.minVoltage)); return Result(false, log) }
        volt?.let { say("배터리 %.1fV 확인".format(it)) }
        if (!pre) return Result(false, log)
        val uds = UdsService(elm)
        val rx = f.rx ?: uds.defaultRx(f.ecu)
        val pendingRelease = linkedSetOf<String>()
        var ok = false
        try {
            if (f.session == 3) {
                val s = uds.sendRaw(f.ecu, rx, "1003".hexToBytes())
                say("확장 세션: " + if (s.positive) "OK" else "거부 ${s.nrc?.let { UdsResponse.nrcName(it) } ?: s.note}")
                if (!s.positive) return Result(false, log)
            }
            for ((i, st) in f.steps.withIndex()) {
                val label = "${i + 1}/${f.steps.size}" + (st.note.takeIf { it.isNotBlank() }?.let { " $it" } ?: "")
                st.prompt?.let { p -> say("$label · 확인 기다림: $p"); if (!confirm(p)) { say("사람이 중단했어요"); return Result(false, log) } }
                val payload = st.send.hexToBytes()
                val end = System.currentTimeMillis() + st.timeoutS * 1000L
                var r: dev.semanti.scan.core.uds.UdsResponse
                while (true) {
                    r = uds.sendRaw(f.ecu, rx, payload)
                    val got = r.data?.toHex("") ?: ""
                    val pass = r.positive && (st.expect.isEmpty() || got.uppercase().startsWith(st.expect.uppercase().replace(" ", "")))
                    if (pass || !st.poll || System.currentTimeMillis() > end) break
                    Thread.sleep(500); runCatching { uds.sendRaw(f.ecu, rx, "3E00".hexToBytes()) }
                }
                val got = r.data?.toHex(" ") ?: ""
                val pass = r.positive && (st.expect.isEmpty() || got.replace(" ", "").uppercase().startsWith(st.expect.uppercase().replace(" ", "")))
                say("$label · ${st.send} → " + if (pass) "OK $got".trim() else "실패 ${r.nrc?.let { "%02X ".format(it) + UdsResponse.nrcName(it) } ?: got.ifEmpty { r.note ?: "응답 없음" }}")
                val s = st.send.uppercase()
                if (s.startsWith("2F") && s.length >= 8) { if (s.substring(6, 8) == "03") pendingRelease += s.substring(2, 6) else pendingRelease -= s.substring(2, 6) }
                if (!pass) return Result(false, log)
                if (st.delayMs > 0) Thread.sleep(st.delayMs.toLong().coerceAtMost(60_000))
            }
            ok = true; say("완료")
        } finally {
            pendingRelease.forEach { did -> runCatching { uds.sendRaw(f.ecu, rx, "2F${did}00".hexToBytes()) }; say("입출력 $did 제어권 돌려줌") }
            if (f.session == 3) runCatching { uds.sendRaw(f.ecu, rx, "1001".hexToBytes()) }
            elm.exclusive { useFunctionalAddressing() }
        }
        return Result(ok, log)
    }
}

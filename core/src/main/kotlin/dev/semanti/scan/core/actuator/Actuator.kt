package dev.semanti.scan.core.actuator

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ElmException
import dev.semanti.scan.core.elm.hexToBytes
import dev.semanti.scan.core.elm.toHex
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.int
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.Pids
import dev.semanti.scan.core.uds.UdsService

/**
 * 강제구동(액추에이터 테스트).
 *  - 표준 OBD Mode 08: 차가 지원하면 증발가스 누설 검사 같은 내장 시험을 요청해요.
 *  - UDS 0x2F 입출력 제어: 정의 파일(JSON)에 있는 시험만 돌려요. 제조사마다 주소가 달라서 기본 정의는 비어 있고,
 *    직접 확인했거나 공개 라이선스로 공유된 정의를 불러와요.
 *
 * 안전장치(코드로 강제):
 *  - 정차(차속 0)일 때만, 시동 조건(꺼짐/켜짐)이 정의와 맞을 때만
 *  - 최대 30초, 끝나면(오류가 나도) 반드시 "ECU에 제어권 돌려주기"(2F … 00)를 보내요
 *  - 에어백(SRS) 주소는 막음, 0x2F 외의 서비스(쓰기·루틴·보안 접근)는 정의에 넣을 수 없음
 *  - 실행 전 사람이 화면에서 길게 눌러 허용해야 해요(AI 요청이어도)
 */
data class ActuatorTest(
    val id: String,
    val name: String,
    val group: String,
    val ecu: String,               // 요청 주소(예: 7E0)
    val rx: String? = null,
    val session: Int = 3,          // 1 기본, 3 확장
    val control: String,           // 2F DID(2) 03 상태값…  (shortTermAdjustment)
    val release: String,           // 2F DID(2) 00          (returnControlToECU)
    val maxSeconds: Int = 5,
    val engine: String = "off",    // off | on | any
    val note: String = "",
    val source: String = "",       // 정의 출처(사람·링크)
) {
    fun toMap() = mapOf("id" to id, "name" to name, "group" to group, "ecu" to ecu, "rx" to rx, "session" to session,
        "control" to control, "release" to release, "maxSeconds" to maxSeconds, "engine" to engine, "note" to note, "source" to source)

    companion object {
        fun fromMap(m: Map<String, Any?>) = ActuatorTest(
            m.str("id") ?: error("id 없음"), m.str("name") ?: "이름 없음", m.str("group") ?: "기타", m.str("ecu") ?: error("ecu 없음"),
            m.str("rx"), m.int("session") ?: 3, m.str("control") ?: error("control 없음"), m.str("release") ?: error("release 없음"),
            m.int("maxSeconds") ?: 5, m.str("engine") ?: "off", m.str("note") ?: "", m.str("source") ?: "")
        fun listFrom(json: Any?): List<ActuatorTest> = (json.obj()["tests"] ?: json).arr().map { fromMap(it.obj()) }
    }
}

/** 표준 OBD Mode 08 시험 */
data class Mode08Test(val tid: Int, val name: String, val note: String)

object ActuatorSafety {
    private val BLOCKED_ECU = setOf("7D2", "7DA")   // 에어백(SRS) 계통 — 현대·기아 관례 주소
    data class Verdict(val ok: Boolean, val reason: String)

    fun check(t: ActuatorTest): Verdict {
        val c = runCatching { t.control.hexToBytes() }.getOrNull() ?: return Verdict(false, "control 이 16진수가 아니에요")
        val r = runCatching { t.release.hexToBytes() }.getOrNull() ?: return Verdict(false, "release 가 16진수가 아니에요")
        if (t.ecu.uppercase() in BLOCKED_ECU || t.group.contains("에어백") || t.group.uppercase().contains("SRS"))
            return Verdict(false, "에어백(SRS) 계통은 강제구동할 수 없어요")
        if (c.size < 4 || (c[0].toInt() and 0xFF) != 0x2F || (c[3].toInt() and 0xFF) != 0x03)
            return Verdict(false, "control 은 2F DID 03 … (단기 조정) 형식만 돼요")
        if (r.size != 4 || (r[0].toInt() and 0xFF) != 0x2F || (r[3].toInt() and 0xFF) != 0x00 || !r.copyOfRange(1, 3).contentEquals(c.copyOfRange(1, 3)))
            return Verdict(false, "release 는 같은 DID 의 2F DID 00 (제어권 돌려주기) 이어야 해요")
        if (t.maxSeconds !in 1..30) return Verdict(false, "시간은 1~30초만 돼요")
        if (t.session !in setOf(1, 3)) return Verdict(false, "세션은 기본(1) 또는 확장(3)만 돼요")
        return Verdict(true, "통과")
    }

    val MODE08 = listOf(
        Mode08Test(0x01, "증발가스 누설 검사 요청", "연료탱크·캐니스터 누설 시험을 ECU에 요청해요. 지원하는 차가 적고, 연료량·온도 조건이 맞아야 돌아가요."),
    )
}

/** 에어백 제어기의 주소는 제조사마다 달라요. 정의에 적힌 이름과 상관없이, 지금 차에서 그 주소가 에어백이면 보내지 않아요 */
internal fun notForAirbag(elm: ElmConnection, ecu: String) {
    if (elm.truck != null || !dev.semanti.scan.core.uds.EcuHints.isAirbag(ecu, elm.maker)) return
    throw SecurityException(if (elm.maker == null) "제조사에 따라 에어백(SRS)일 수 있는 주소예요. 차종을 먼저 골라 주세요" else "이 주소는 에어백(SRS) 제어기라 움직이거나 바꾸는 명령을 보내지 않아요")
}

/** 승용차 주소(7E0 같은 세 자리)로 만든 정의를 29비트·K라인 상용차에 보내지 않게 막아요. 엉뚱한 제어기가 받을 수 있어요 */
internal fun notForTruck(elm: ElmConnection, ecu: String) {
    if (elm.truck != null && ecu.length <= 3 && (elm.protocol.is29bit || !elm.protocol.isCan)) throw ElmException("이 정의는 승용차 제어기 주소용이라 이 상용차에는 보내지 않아요")
}

class ActuatorRunner(private val elm: ElmConnection) {
    data class Result(val ok: Boolean, val log: List<String>) { fun toMap() = mapOf("ok" to ok, "log" to log) }

    /** 조건 확인: 차속 0, 시동 상태 */
    fun preconditions(engine: String): Pair<Boolean, List<String>> {
        val v = ObdService(elm).readPids(listOfNotNull(Pids.find("speed"), Pids.find("rpm")))
        val speed = v.firstOrNull { it.def.key == "speed" }?.value
        val rpm = v.firstOrNull { it.def.key == "rpm" }?.value ?: 0.0
        val msgs = mutableListOf<String>(); var ok = true
        if (speed == null || speed > 0.5) { ok = false; msgs += "차속 ${speed?.toInt() ?: "?"} km/h — 정차해야 해요" } else msgs += "차속 0 확인"
        when (engine) {
            "off" -> if (rpm > 300) { ok = false; msgs += "시동을 끄고 IG ON 상태에서 해요" } else msgs += "시동 꺼짐 확인"
            "on" -> if (rpm < 300) { ok = false; msgs += "시동을 걸어야 하는 시험이에요" } else msgs += "시동 켜짐 확인"
        }
        return ok to msgs
    }

    fun run(t: ActuatorTest, seconds: Int, onTick: (String) -> Unit = {}): Result {
        val v = ActuatorSafety.check(t)
        if (!v.ok) throw SecurityException(v.reason)
        notForTruck(elm, t.ecu); notForAirbag(elm, t.ecu)
        val (pre, msgs) = preconditions(t.engine)
        val log = msgs.toMutableList()
        if (!pre) return Result(false, log)
        val uds = UdsService(elm)
        val rx = t.rx ?: uds.defaultRx(t.ecu)
        val secs = seconds.coerceIn(1, t.maxSeconds)
        var ok = false
        try {
            if (t.session == 3) {
                val s = uds.sendRaw(t.ecu, rx, "1003".hexToBytes())
                log += "확장 세션: " + (if (s.positive) "OK" else "거부 ${s.nrc?.let { "%02X".format(it) } ?: s.note}")
                if (!s.positive) return Result(false, log)
            }
            val c = uds.sendRaw(t.ecu, rx, t.control.hexToBytes())
            if (!c.positive) { log += "구동 거부: " + (c.nrc?.let { "%02X ".format(it) + dev.semanti.scan.core.uds.UdsResponse.nrcName(it) } ?: c.note); return Result(false, log) }
            log += "구동 시작 (${secs}초)"; onTick("구동 중")
            val end = System.currentTimeMillis() + secs * 1000L
            while (System.currentTimeMillis() < end) {
                Thread.sleep(1000)
                runCatching { uds.sendRaw(t.ecu, rx, "3E00".hexToBytes()) }
                onTick("구동 중 · ${((end - System.currentTimeMillis()) / 1000).coerceAtLeast(0)}초 남음")
            }
            ok = true
        } finally {
            // 무슨 일이 있어도 제어권을 돌려줘요
            val r = runCatching { uds.sendRaw(t.ecu, rx, t.release.hexToBytes()) }.getOrNull()
            log += "제어권 돌려주기: " + (if (r?.positive == true) "OK" else "응답 ${r?.data?.toHex(" ") ?: r?.note ?: "없음"}")
            if (t.session == 3) runCatching { uds.sendRaw(t.ecu, rx, "1001".hexToBytes()) }
            elm.exclusive { useFunctionalAddressing() }
            onTick("끝")
        }
        return Result(ok, log)
    }

    fun runMode08(tid: Int): Result {
        if (ActuatorSafety.MODE08.none { it.tid == tid }) throw SecurityException("등록된 Mode 08 시험만 돼요")
        val (pre, msgs) = preconditions("any")
        if (!pre) return Result(false, msgs)
        val (r, m) = elm.exclusive { useFunctionalAddressing(); request("08%02X0000000000".format(tid), 5000) }
        val pos = m.filter { (it.data.firstOrNull()?.toInt()?.and(0xFF)) == 0x48 }
        return Result(pos.isNotEmpty(), msgs + (if (pos.isNotEmpty()) "ECU ${pos.joinToString { it.source }} 가 시험을 받아들였어요" else "지원 안 함 (${r.error ?: m.joinToString { it.hex }.ifEmpty { "응답 없음" }})"))
    }
}

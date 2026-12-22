package dev.semanti.scan.core.obd

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.uds.BmwExt
import dev.semanti.scan.core.uds.EcuHints
import dev.semanti.scan.core.uds.UdsService

/** 전체 스캔 결과: 시스템(ECU)마다 상태와 고장코드 */
data class SystemResult(val tx: String, val name: String, val state: State, val protocol: String?, val dtcs: List<Dtc>, val note: String? = null) {
    enum class State(val label: String) { FAULT("고장"), OK("정상"), NO_RESPONSE("응답 없음"), ERROR("읽기 실패"), SKIPPED("검색 안 함") }
    fun toMap() = mapOf("ecu" to tx, "name" to name, "state" to state.label, "protocol" to protocol,
        "dtcs" to dtcs.map { it.toMap() }, "note" to note)
}

data class ScanReport(
    val startedAt: Long, val seconds: Double, val vin: String?, val protocol: String,
    val obdDtcs: List<Dtc>, val readiness: List<Readiness>, val systems: List<SystemResult>,
    /** 사용자가 중간에 멈춘 검색인지 */ val stopped: Boolean = false,
) {
    val faultCount get() = systems.count { it.state == SystemResult.State.FAULT }
    val okCount get() = systems.count { it.state == SystemResult.State.OK }
    val silentCount get() = systems.count { it.state == SystemResult.State.NO_RESPONSE }
    fun toMap() = mapOf(
        "startedAt" to startedAt, "seconds" to seconds, "vin" to vin, "protocol" to protocol,
        "summary" to mapOf("fault" to faultCount, "ok" to okCount, "noResponse" to silentCount),
        "obdDtcs" to obdDtcs.map { it.toMap() }, "readiness" to readiness.map { it.toMap() },
        "systems" to systems.map { it.toMap() },
    )
}

/**
 * 진단 홈의 "전체 스캔". 표준 OBD 고장코드 + 레디니스를 읽고,
 * CAN 차면 확장 주소 후보를 훑어서 대답한 ECU마다 UDS/KWP 고장코드를 읽어요.
 */
class FullScan(private val elm: ElmConnection) {
    /**
     * @param only 고른 제어기(11bit 요청 주소)만 검색(지스캔 '시스템 선택'). null 이면 전체.
     *             엔진(7E0)을 고르지 않았으면 표준 OBD 고장코드·레디니스도 건너뛰어 빨라요.
     */
    fun run(vin: String?, quick: Boolean = false, deep: Boolean = false, only: Set<Int>? = null, brandHint: dev.semanti.scan.core.vehicle.Brand? = null,
            exclude: Set<Int> = emptySet(), stop: () -> Boolean = { false }, onSystem: (SystemResult) -> Unit = {},
            onProgress: (String, Float) -> Unit = { _, _ -> }): ScanReport {
        val t0 = System.currentTimeMillis()
        var stopped = false
        fun check() { if (stop()) throw Stopped() }
        val obd = ObdService(elm)
        onProgress("표준 고장코드", 0.05f)
        val withObd = only == null || 0x7E0 in only
        val dtcs = if (!withObd) emptyList() else buildList {
            addAll(runCatching { obd.readDtcs(Dtc.Kind.STORED) }.getOrElse { emptyList() })
            addAll(runCatching { obd.readDtcs(Dtc.Kind.PENDING) }.getOrElse { emptyList() })
            if (!quick) addAll(runCatching { obd.readDtcs(Dtc.Kind.PERMANENT) }.getOrElse { emptyList() })
        }
        onProgress("레디니스", 0.12f)
        val ready = if (!withObd) emptyList() else runCatching { obd.readiness() }.getOrElse { emptyList() }

        val systems = mutableListOf<SystemResult>()
        fun put(r: SystemResult) { systems += r; onSystem(r) }
        val brand = vin?.let { runCatching { dev.semanti.scan.core.vehicle.Vin.decode(it).brand }.getOrNull() }?.takeIf { it != dev.semanti.scan.core.vehicle.Brand.OTHER } ?: brandHint
        if (!quick && elm.protocol.isCan && elm.profile.extendedDiagnostics) {
            val uds = UdsService(elm)
            val hints = EcuHints.forBrand(brand).filter { it.tx !in exclude }.let { h -> if (only == null) h else (h.filter { it.tx in only } + only.filter { t -> h.none { it.tx == t } }.map { EcuHints.Hint(it, EcuHints.nameFor(it, brand) ?: "ECU %03X".format(it)) }) }
            try {
            check()
            val hits = if (elm.protocol.is29bit) uds.scan29 { i, n -> check(); onProgress("ECU 찾기(29bit) $i/$n", 0.15f + 0.3f * i / n) }
                else uds.scan(hints.map { it.tx }, { tx -> hints.firstOrNull { it.tx == tx }?.rxId ?: (tx + 8) }) { i, n -> check(); onProgress("ECU 찾기 $i/$n", 0.15f + 0.3f * i / n) }
            val extra = if (deep && only == null && !elm.protocol.is29bit) uds.sweep(hits.map { it.tx }.toSet()) { i, n -> check(); onProgress("정밀 스캔 $i/$n", 0.45f + 0.15f * i / n) } else emptyList()
            val all = (hits + extra).filter { only == null || elm.protocol.is29bit || (it.tx.toIntOrNull(16) ?: -1) in only }
            all.forEachIndexed { i, h ->
                check()
                val name = if (elm.protocol.is29bit) EcuHints.ADDR29[h.tx.substring(4, 6).toIntOrNull(16) ?: -1]?.let { "$it (29bit ${h.tx.substring(4, 6)})" } ?: "ECU ${h.tx}"
                    else EcuHints.nameFor(h.tx.toInt(16), brand) ?: "ECU ${h.tx}"
                onProgress("$name 고장코드", 0.6f + 0.33f * (i + 1) / all.size)
                put(runCatching {
                    val (proto, list) = uds.readDtcs(h.tx)
                    udsResult(h.tx, name, proto, list)
                }.getOrElse { SystemResult(h.tx, name, SystemResult.State.ERROR, null, emptyList(), it.message) })
            }
            if (only == null && brand == dev.semanti.scan.core.vehicle.Brand.BMW && !elm.protocol.is29bit) {
                onProgress("BMW 확장 주소(실험)", 0.95f)
                BmwExt.scan(elm).forEach { b ->
                    val d = b.dtcs.orEmpty()
                    systems += SystemResult("BMW%02X".format(b.target), "${b.name} (BMW)", if (b.dtcs == null) SystemResult.State.ERROR else if (d.any { isActive(it) }) SystemResult.State.FAULT else SystemResult.State.OK, "BMW 확장 주소", d, b.note)
                }
            }
            if (!elm.protocol.is29bit) {
                val found = all.map { it.tx }.toSet()
                hints.filter { "%03X".format(it.tx) !in found }.forEach {
                    put(SystemResult("%03X".format(it.tx), it.name, SystemResult.State.NO_RESPONSE, null, emptyList()))
                }
            }
            } catch (_: Stopped) {
                // 멈추면 아직 못 본 시스템은 '정상'이 아니라 '검색 안 함'으로 남겨요
                stopped = true
                hints.filter { h -> systems.none { it.tx.equals("%03X".format(h.tx), true) } }.forEach { put(SystemResult("%03X".format(it.tx), it.name, SystemResult.State.SKIPPED, null, emptyList())) }
            }
        } else {
            // 확장 진단이 안 되면 표준 OBD 응답 ECU만 보여줘요
            val ecus = (dtcs.map { it.ecu } + ready.map { it.ecu }).distinct()
            ecus.forEach { e ->
                val mine = dtcs.filter { it.ecu == e }
                systems += SystemResult(e, if (e == "7E8") "엔진(OBD)" else "OBD $e", if (mine.isEmpty()) SystemResult.State.OK else SystemResult.State.FAULT, "OBD-II", mine)
            }
        }
        onProgress(if (stopped) "멈춤" else "완료", 1f)
        return ScanReport(t0, (System.currentTimeMillis() - t0) / 1000.0, vin, elm.protocol.label, dtcs, ready, systems, stopped)
    }

    private class Stopped : RuntimeException()

    companion object {
        /** 시스템 선택 화면에 보여줄 후보: 브랜드별로 알려진 제어기 주소와 이름 */
        fun candidates(brand: dev.semanti.scan.core.vehicle.Brand?): List<Pair<Int, String>> =
            EcuHints.forBrand(brand).reversed().distinctBy { it.tx }.reversed().map { it.tx to it.name }   // 같은 주소가 겹치면 제조사 이름을 남겨요
    }

    /** 시스템 하나만 다시 검색(지스캔 '재검색'). "OBD" 는 표준 OBD 코드 */
    fun scanOne(tx: String, name: String): SystemResult {
        if (tx == "OBD" || tx == "7E8") {
            val obd = ObdService(elm)
            val list = listOf(Dtc.Kind.STORED, Dtc.Kind.PENDING, Dtc.Kind.PERMANENT).flatMap { k -> runCatching { obd.readDtcs(k) }.getOrElse { emptyList() } }
            return SystemResult(tx, name, if (list.isEmpty()) SystemResult.State.OK else SystemResult.State.FAULT, "OBD-II", list)
        }
        return runCatching {
            val (proto, list) = UdsService(elm).readDtcs(tx)
            udsResult(tx, name, proto, list)
        }.getOrElse { SystemResult(tx, name, if (it.message?.contains("응답") == true) SystemResult.State.NO_RESPONSE else SystemResult.State.ERROR, null, emptyList(), it.message) }
    }

    /** 읽은 코드로 시스템 상태 정하기. 응답이 잘려 앞부분만 본 경우 고장이 안 보여도 '정상'이라고 하지 않아요 */
    private fun udsResult(tx: String, name: String, proto: String, list: List<Dtc>): SystemResult {
        val cut = proto == UdsService.PROTO_CUT
        val state = when { list.any { isActive(it) } -> SystemResult.State.FAULT; cut -> SystemResult.State.ERROR; else -> SystemResult.State.OK }
        return SystemResult(tx, name, state, proto, list, if (cut) "뒤쪽 코드는 확인하지 못했어요" else null)
    }

    /** UDS 상태 바이트에서 확정(bit3)·지금 실패(bit0)·임시(bit2)면 고장으로 봐요. 기록만 남은 건 정상 쪽. */
    private fun isActive(d: Dtc): Boolean {
        val s = d.status ?: return true
        return s and 0x0D != 0
    }
}

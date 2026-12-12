package dev.semanti.scan.core.obd

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.uds.EcuHints
import dev.semanti.scan.core.uds.UdsService

/** 전체 스캔 결과: 시스템(ECU)마다 상태와 고장코드 */
data class SystemResult(val tx: String, val name: String, val state: State, val protocol: String?, val dtcs: List<Dtc>, val note: String? = null) {
    enum class State(val label: String) { FAULT("고장"), OK("정상"), NO_RESPONSE("응답 없음"), ERROR("읽기 실패") }
    fun toMap() = mapOf("ecu" to tx, "name" to name, "state" to state.label, "protocol" to protocol,
        "dtcs" to dtcs.map { it.toMap() }, "note" to note)
}

data class ScanReport(
    val startedAt: Long, val seconds: Double, val vin: String?, val protocol: String,
    val obdDtcs: List<Dtc>, val readiness: List<Readiness>, val systems: List<SystemResult>,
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
    fun run(vin: String?, quick: Boolean = false, onProgress: (String, Float) -> Unit = { _, _ -> }): ScanReport {
        val t0 = System.currentTimeMillis()
        val obd = ObdService(elm)
        onProgress("표준 고장코드", 0.05f)
        val dtcs = buildList {
            addAll(runCatching { obd.readDtcs(Dtc.Kind.STORED) }.getOrElse { emptyList() })
            addAll(runCatching { obd.readDtcs(Dtc.Kind.PENDING) }.getOrElse { emptyList() })
            if (!quick) addAll(runCatching { obd.readDtcs(Dtc.Kind.PERMANENT) }.getOrElse { emptyList() })
        }
        onProgress("레디니스", 0.12f)
        val ready = runCatching { obd.readiness() }.getOrElse { emptyList() }

        val systems = mutableListOf<SystemResult>()
        if (!quick && elm.protocol.isCan && !elm.protocol.is29bit && elm.profile.extendedDiagnostics) {
            val uds = UdsService(elm)
            val ids = EcuHints.HKMC.map { it.tx }
            val hits = uds.scan(ids) { i, n -> onProgress("ECU 찾기 $i/$n", 0.15f + 0.45f * i / n) }
            val found = hits.map { it.tx }.toSet()
            hits.forEachIndexed { i, h ->
                val name = EcuHints.nameFor(h.tx.toInt(16)) ?: "ECU ${h.tx}"
                onProgress("$name 고장코드", 0.6f + 0.38f * (i + 1) / hits.size)
                systems += runCatching {
                    val (proto, list) = uds.readDtcs(h.tx)
                    SystemResult(h.tx, name, if (list.any { isActive(it) }) SystemResult.State.FAULT else SystemResult.State.OK, proto, list)
                }.getOrElse { SystemResult(h.tx, name, SystemResult.State.ERROR, null, emptyList(), it.message) }
            }
            EcuHints.HKMC.filter { "%03X".format(it.tx) !in found }.forEach {
                systems += SystemResult("%03X".format(it.tx), it.name, SystemResult.State.NO_RESPONSE, null, emptyList())
            }
        } else {
            // 확장 진단이 안 되면 표준 OBD 응답 ECU만 보여줘요
            val ecus = (dtcs.map { it.ecu } + ready.map { it.ecu }).distinct()
            ecus.forEach { e ->
                val mine = dtcs.filter { it.ecu == e }
                systems += SystemResult(e, if (e == "7E8") "엔진(OBD)" else "OBD $e", if (mine.isEmpty()) SystemResult.State.OK else SystemResult.State.FAULT, "OBD-II", mine)
            }
        }
        onProgress("완료", 1f)
        return ScanReport(t0, (System.currentTimeMillis() - t0) / 1000.0, vin, elm.protocol.label, dtcs, ready, systems)
    }

    /** UDS 상태 바이트에서 확정(bit3)·지금 실패(bit0)·임시(bit2)면 고장으로 봐요. 기록만 남은 건 정상 쪽. */
    private fun isActive(d: Dtc): Boolean {
        val s = d.status ?: return true
        return s and 0x0D != 0
    }
}

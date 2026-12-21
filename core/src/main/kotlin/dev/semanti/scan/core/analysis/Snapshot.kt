package dev.semanti.scan.core.analysis

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.PidDef
import dev.semanti.scan.core.obd.Pids
import dev.semanti.scan.core.obd.SensorDiagnosis
import dev.semanti.scan.core.obd.Stats
import dev.semanti.scan.core.uds.UdsService
import dev.semanti.scan.core.vehicle.SignalSet
import dev.semanti.scan.core.vehicle.Vin
import kotlin.math.roundToInt

/**
 * AI 종합 분석용 데이터 묶음.
 * 제조사가 특수 기능을 막아 둬도 센서 데이터는 대부분 읽혀요. 읽을 수 있는 걸 한 번에 모아
 * AI 가 서로 엮어서(예: 연료 보정 + 공기량 + O2 + 실화 카운트) 원인을 좁히게 해요. 읽기만 해요.
 */
object Snapshot {
    private fun r2(v: Double) = (v * 100).roundToInt() / 100.0

    /** 지원 PID 중 풀 수 있는 것(상태·지원표 PID 제외) */
    fun readable(obd: ObdService): List<PidDef> {
        val sup = runCatching { obd.supportedPids(1) }.getOrElse { emptyMap() }
        val main = sup["7E8"] ?: sup.values.maxByOrNull { it.size } ?: emptySet()
        return Pids.ALL.filter { it.pid in main && it.pid % 0x20 != 0 && it.pid != 0x01 && it.pid != 0x41 }
    }

    /** seconds 동안 기록 → 항목별 통계 + 시간에 따른 값(최대 points 개로 줄임) */
    fun capture(elm: ElmConnection, defs: List<PidDef>, seconds: Double, points: Int = 30, onProgress: (Double) -> Unit = {}): Map<String, Any?> {
        val obd = ObdService(elm)
        val series = LinkedHashMap<String, MutableList<Pair<Long, Double>>>()
        val t0 = System.currentTimeMillis()
        var rounds = 0
        while (System.currentTimeMillis() - t0 < seconds * 1000) {
            val vals = obd.readPids(defs)
            val main = vals.filter { v -> v.ecu == "7E8" || vals.none { it.ecu == "7E8" } }
            val t = System.currentTimeMillis() - t0
            main.forEach { series.getOrPut(it.def.key) { mutableListOf() } += t to it.value }
            rounds++; onProgress((t / 1000.0) / seconds)
            if (vals.isEmpty()) Thread.sleep(200)
        }
        val dur = (System.currentTimeMillis() - t0) / 1000.0
        val items = series.map { (k, s) ->
            val d = Pids.find(k)!!
            val xs = s.map { it.second }
            val st = Stats.of(xs)!!
            val step = maxOf(1, s.size / points)
            mapOf("key" to k, "name" to d.name, "unit" to d.unit, "samples" to xs.size,
                "min" to r2(st.min), "avg" to r2(st.avg), "max" to r2(st.max), "last" to r2(st.last), "std" to r2(Stats.stdev(xs)),
                "series" to s.filterIndexed { i, _ -> i % step == 0 }.map { listOf(r2(it.first / 1000.0), r2(it.second)) })
        }
        return mapOf("seconds" to r2(dur), "rounds" to rounds, "ratePerSec" to r2(rounds / dur.coerceAtLeast(0.1)), "items" to items,
            "seriesFormat" to "[seconds, value]", "_raw" to series.mapValues { (_, s) -> s.map { it.second } })
    }

    /** 한 번에 모으기 */
    fun collect(elm: ElmConnection, seconds: Double = 10.0, displacementL: Double? = null, signalSet: SignalSet? = null, onStep: (String) -> Unit = {}): Map<String, Any?> {
        val obd = ObdService(elm)
        val out = LinkedHashMap<String, Any?>()
        onStep("차량 정보")
        val vin = runCatching { obd.readVin() }.getOrNull()
        out["vehicle"] = mapOf("vin" to vin, "make" to vin?.let { runCatching { Vin.decode(it).brand.label }.getOrNull() },
            "modelYear" to vin?.let { runCatching { Vin.decode(it).modelYear }.getOrNull() }, "protocol" to elm.protocol.label,
            "batteryV" to runCatching { elm.batteryVoltage() }.getOrNull(), "displacementL" to displacementL)
        onStep("고장코드")
        out["dtcs"] = listOf(Dtc.Kind.STORED, Dtc.Kind.PENDING, Dtc.Kind.PERMANENT).flatMap { k -> runCatching { obd.readDtcs(k) }.getOrElse { emptyList() } }.map { it.toMap() }
        onStep("레디니스")
        out["readinessSinceClear"] = runCatching { obd.readiness().map { it.toMap() } }.getOrNull()
        out["readinessThisDrive"] = runCatching { obd.readiness(thisCycle = true).map { it.toMap() } }.getOrNull()
        onStep("프리즈 프레임")
        out["freezeFrame"] = runCatching { obd.freezeFrame().filter { it.values.isNotEmpty() }.map { f -> mapOf("ecu" to f.ecu, "dtc" to f.dtc, "values" to f.values.associate { it.def.name to "${r2(it.value)} ${it.def.unit}" }) } }.getOrNull()
        if (elm.protocol.isCan) {
            onStep("온보드 시험(Mode 06)")
            out["mode06"] = runCatching {
                val all = obd.mode06()
                val misfire = all.filter { it.mid in 0xA2..0xAD && it.tid == 0x0B && it.value > 0 }.map { mapOf("cylinder" to it.mid - 0xA1, "count" to it.value) }
                val flagged = all.filter { m -> !m.pass || (m.max > m.min && minOf(m.value - m.min, m.max - m.value).toDouble() / (m.max - m.min) < 0.1) && m.mid !in 0xA1..0xAD }
                mapOf("tests" to all.size, "failedOrNearLimit" to flagged.map { it.toMap() }, "misfirePerCylinder" to misfire)
            }.getOrNull()
        }
        onStep("보정 정보(Mode 09)")
        out["calibration"] = runCatching { obd.vehicleInfo() }.getOrNull()
        val defs = readable(obd).take(30)
        onStep("센서 ${defs.size}개 ${seconds.toInt()}초 기록")
        val cap = capture(elm, defs, seconds)
        @Suppress("UNCHECKED_CAST") val raw = cap["_raw"] as Map<String, List<Double>>
        out["sensors"] = cap - "_raw"
        out["ruleChecks"] = SensorDiagnosis.analyze(raw, (cap["seconds"] as Number).toDouble(), displacementL, runCatching { obd.engineGuess() }.getOrDefault(dev.semanti.scan.core.obd.EngineGuess.UNKNOWN)).map { it.toMap() }
        signalSet?.let { set ->
            onStep("제조사 신호(OBDb)")
            out["manufacturerSignals"] = runCatching {
                val wanted = set.find("").take(40)
                set.read(UdsService(elm), wanted).filter { it.value != null || it.text != null }.map { it.toMap() }
            }.getOrNull()
        }
        runCatching { elm.exclusive { useFunctionalAddressing() } }
        out["analysisGuide"] = GUIDE
        return out
    }

    const val GUIDE = "Cross-check signals rather than reading them one by one: fuel trims (STFT+LTFT) against MAF/MAP, load and O2 behaviour " +
        "(lean at idle but fine at load → vacuum leak; lean everywhere → fuel delivery/MAF); O2 B1S1 switching vs B1S2 steadiness for the catalyst; " +
        "coolant warm-up and thermostat; idle RPM stability and timing advance with misfire counters per cylinder; charging voltage; readiness that never completes. " +
        "Diesel has no fuel trims or narrowband O2: use rail pressure, idle MAP against barometric, air flow, EGR and aftertreatment readiness instead; on a hybrid the engine being off is normal. " +
        "Compare freeze-frame conditions with live values. ruleChecks are generic thresholds for the detected powertrain (the first item says which and why) — weigh them against the vehicle and manual specs. " +
        "Answer in Korean: most likely causes ranked with the evidence for each, what to measure next to confirm, and what is normal."
}

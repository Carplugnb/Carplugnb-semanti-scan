package dev.semanti.scan.core.tools

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ElmException
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.bool
import dev.semanti.scan.core.json.int
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.obd.FullScan
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.PidValue
import dev.semanti.scan.core.obd.Pids
import dev.semanti.scan.core.uds.EcuHints
import dev.semanti.scan.core.uds.UdsService
import dev.semanti.scan.core.vehicle.SignalSet
import dev.semanti.scan.core.vehicle.Vin

/** 앱이 채워 주는 것들: 지금 연결, 연결하기, 차종 신호 정의, 녹음(NVH) 등 */
interface VehicleHost {
    val elm: ElmConnection?
    val signalSet: SignalSet?
    fun connect(): Map<String, Any?>
    fun status(): Map<String, Any?>
    /** NVH 녹음·분석. 마이크가 없거나 지원 안 하면 null */
    fun nvhCapture(seconds: Double, withRpm: Boolean): Map<String, Any?>? = null
}

/**
 * MCP(B모드)와 앱 안 AI(A모드)가 똑같이 쓰는 진단 도구 모음.
 * 설명은 AI가 읽는 글이라 영어로 쓰고, 결과의 이름·상태는 한국어로 돌려줘요.
 */
object DiagnosticTools {
    fun build(host: VehicleHost, gate: ApprovalGate, observer: ToolObserver? = null): ToolRegistry {
        val reg = ToolRegistry(observer)
        fun elm(): ElmConnection = host.elm ?: throw ElmException("Adapter not connected. Call adapter_connect first (the phone/tablet must be paired with the ELM327 and near the car).")
        fun obd() = ObdService(elm())
        fun uds() = UdsService(elm())

        reg.add(ToolSpec("adapter_status", "어댑터 상태",
            "Show connection state: adapter (ELM327 version, clone/grade profile), vehicle protocol, battery voltage, decoded VIN/brand, and whether an OBDb vehicle signal set is loaded.",
            Schema.obj()) { _ -> host.status() })

        reg.add(ToolSpec("adapter_connect", "어댑터 연결",
            "Connect to the saved ELM327 adapter over Bluetooth and initialise it. Needs ignition ON (engine may be off).",
            Schema.obj()) { _ -> host.connect() })

        reg.add(ToolSpec("vehicle_info", "차량 정보",
            "Read VIN (OBD mode 09) and decode brand/model year, plus protocol and battery voltage.",
            Schema.obj()) { _ ->
            val e = elm(); val vin = obd().readVin()
            mapOf("vin" to vin?.let { Vin.decode(it).toMap() }, "protocol" to e.protocol.label, "batteryV" to e.batteryVoltage())
        })

        reg.add(ToolSpec("full_scan", "전체 스캔",
            "Health check of the whole car (~20-60 s): generic OBD DTCs (stored/pending/permanent), readiness monitors, then on 11-bit CAN cars probes known Hyundai/Kia diagnostic addresses and reads each responding ECU's DTCs via UDS 0x19 (or KWP 0x18). Start here when the user asks what is wrong with the car.",
            Schema.obj("quick" to Schema.bool("true = generic OBD only (fast)"))) { a ->
            val e = elm(); val vin = runCatching { obd().readVin() }.getOrNull()
            FullScan(e).run(vin, a.bool("quick") ?: false).toMap()
        })

        reg.add(ToolSpec("obd_read_dtcs", "고장코드 읽기 (표준)",
            "Read generic OBD-II trouble codes from all emission ECUs. kinds: stored (mode 03), pending (07), permanent (0A).",
            Schema.obj("kinds" to Schema.strList("Any of stored, pending, permanent. Default: all three."))) { a ->
            val kinds = a["kinds"].arr().map { it.toString() }.ifEmpty { listOf("stored", "pending", "permanent") }
            val o = obd()
            kinds.flatMap { k ->
                val kind = when (k) { "pending" -> Dtc.Kind.PENDING; "permanent" -> Dtc.Kind.PERMANENT; else -> Dtc.Kind.STORED }
                runCatching { o.readDtcs(kind) }.getOrElse { emptyList() }
            }.map { it.toMap() }
        })

        reg.add(ToolSpec("obd_readiness", "레디니스",
            "Read MIL (check-engine light) state, DTC count and readiness monitor completion (mode 01 PID 01) per ECU.",
            Schema.obj()) { _ -> obd().readiness().map { it.toMap() } })

        reg.add(ToolSpec("obd_supported_pids", "지원 PID",
            "List which standard mode 01 PIDs each ECU supports, with names for the ones this app can decode.",
            Schema.obj()) { _ ->
            obd().supportedPids(1).mapValues { (_, s) -> s.sorted().map { p -> Pids.get(p)?.let { "%02X %s".format(p, it.key) } ?: "%02X".format(p) } }
        })

        reg.add(ToolSpec("obd_read_pids", "실시간 데이터",
            "Read live standard PIDs. Give pid keys or hex (e.g. rpm, coolant, stft1, ltft1, 0C) or a preset name. samples>1 polls repeatedly and returns min/avg/max per PID. Available keys: " +
                Pids.ALL.joinToString(", ") { it.key } + ". Presets: " + Pids.PRESETS.keys.joinToString(", "),
            Schema.obj("pids" to Schema.strList("PID keys or hex"), "preset" to Schema.str("Preset name", Pids.PRESETS.keys.toList()),
                "samples" to Schema.int("How many polls (1-30)", 1, 30), "interval_ms" to Schema.int("Delay between polls", 0, 5000))) { a ->
            val keys = a["pids"].arr().map { it.toString() } + (a.str("preset")?.let { Pids.PRESETS[it] } ?: emptyList())
            val defs = keys.mapNotNull { Pids.find(it) }.distinct().ifEmpty { Pids.PRESETS.getValue("공회전 점검").mapNotNull { Pids.find(it) } }
            val samples = (a.int("samples") ?: 1).coerceIn(1, 30); val wait = (a.int("interval_ms") ?: 250).toLong()
            val o = obd(); val all = mutableListOf<PidValue>()
            repeat(samples) { i -> all += o.readPids(defs); if (i < samples - 1 && wait > 0) Thread.sleep(wait) }
            if (samples == 1) all.map { it.toMap() } else all.groupBy { it.ecu + "/" + it.def.key }.map { (_, v) ->
                val xs = v.map { it.value }
                mapOf("ecu" to v[0].ecu, "name" to v[0].def.name, "key" to v[0].def.key, "unit" to v[0].def.unit, "n" to xs.size,
                    "min" to PidValue.round(xs.min()), "avg" to PidValue.round(xs.average()), "max" to PidValue.round(xs.max()), "last" to PidValue.round(xs.last()))
            }
        })

        reg.add(ToolSpec("obd_freeze_frame", "프리즈 프레임",
            "Read freeze-frame data (mode 02 frame 0): the DTC that triggered it and sensor values at that moment.",
            Schema.obj()) { _ -> obd().freezeFrame().map { mapOf("ecu" to it.ecu, "dtc" to it.dtc, "values" to it.values.map { v -> v.toMap() }) } })

        reg.add(ToolSpec("obd_mode06", "온보드 테스트 결과 (Mode 06)",
            "Read on-board monitor test results (mode 06, CAN only): value vs min/max limits per monitor. Misfire MIDs A2..AD give per-cylinder misfire counts — use this to localise P0300-type misfires. mids: optional hex list (e.g. A1,A2,A3).",
            Schema.obj("mids" to Schema.strList("Hex MIDs; empty = all supported"))) { a ->
            obd().mode06(a["mids"].arr().mapNotNull { it.toString().toIntOrNull(16) }).map { it.toMap() }
        })

        reg.add(ToolSpec("ecu_scan", "ECU 찾기",
            "Find diagnostic ECUs on 11-bit CAN by sending TesterPresent (3E 00) to each address; read-only. range=hkmc probes ~17 known Hyundai/Kia addresses (fast), full probes 0x700-0x7F7 (~30-60 s).",
            Schema.obj("range" to Schema.str("hkmc or full", listOf("hkmc", "full")))) { a ->
            val ids = if (a.str("range") == "full") EcuHints.fullRange() else EcuHints.HKMC.map { it.tx }
            uds().scan(ids).map { mapOf("ecu" to it.tx, "rx" to it.rx, "guess" to (EcuHints.nameFor(it.tx.toInt(16)) ?: "?"), "reply" to it.response) }
        })

        reg.add(ToolSpec("uds_read_dtcs", "ECU 고장코드",
            "Read manufacturer DTCs from one ECU (e.g. ecu=7D1 for ABS on Hyundai/Kia). Tries UDS 19 02 then KWP 18 02. Returns code, failure-type byte and decoded status flags.",
            Schema.obj("ecu" to Schema.str("Request CAN id, hex (e.g. 7E0, 7D1)"), "status_mask" to Schema.str("Hex status mask, default FF"),
                required = listOf("ecu"))) { a ->
            val (proto, list) = uds().readDtcs(a.str("ecu")!!, a.str("status_mask")?.toIntOrNull(16) ?: 0xFF)
            mapOf("ecu" to a.str("ecu"), "protocol" to proto, "dtcs" to list.map { it.toMap() })
        })

        reg.add(ToolSpec("uds_read_did", "DID 읽기",
            "Read one or more data identifiers (UDS 0x22) from an ECU. Returns hex + ASCII. Common: F190 VIN, F187 part number, F189 software version, F18C serial.",
            Schema.obj("ecu" to Schema.str("Request CAN id, hex"), "dids" to Schema.strList("4-hex-digit DIDs"), "rx" to Schema.str("Optional response id"),
                required = listOf("ecu", "dids"))) { a ->
            val u = uds()
            a["dids"].arr().map { u.request(a.str("ecu")!!, "22" + it.toString().padStart(4, '0'), a.str("rx")).toMap() }
        })

        reg.add(ToolSpec("uds_request", "UDS 요청 (읽기 전용)",
            "Send a raw diagnostic request to one ECU. Only read-only services are allowed (10 01/03, 18, 17, 19, 1A, 21, 22, 3E); writes, routines, security access, IO control, resets and clears are blocked by the app.",
            Schema.obj("ecu" to Schema.str("Request CAN id, hex"), "payload" to Schema.str("Hex bytes, e.g. 2101 or 220101"), "rx" to Schema.str("Optional response id"),
                required = listOf("ecu", "payload"))) { a -> uds().request(a.str("ecu")!!, a.str("payload")!!, a.str("rx")).toMap() })

        reg.add(ToolSpec("obd_clear_dtcs", "고장코드 지우기 (표준)", 
            "Clear generic OBD codes, freeze frames and readiness (mode 04). The person must approve on the device screen within 60 s; vehicle speed must be 0. Ask the user first and explain readiness will reset.",
            Schema.obj("reason" to Schema.str("Why (shown on the approval card)")), risky = true) { a ->
            val o = obd()
            val speed = o.readPids(listOfNotNull(Pids.find("speed"))).firstOrNull()?.value
            val rpm = o.readPids(listOfNotNull(Pids.find("rpm"))).firstOrNull()?.value
            if (speed != null && speed > 0) throw SecurityException("차가 움직이는 중이라(차속 ${speed.toInt()}) 지울 수 없어요")
            val checks = listOf("차속 ${speed?.toInt() ?: "?"} km/h", if ((rpm ?: 0.0) > 0) "시동 켜짐 (끄고 IG ON 권장)" else "시동 꺼짐 · IG ON")
            if (!gate.request("표준 고장코드 지우기", a.str("reason") ?: "AI 요청", checks, 60_000)) throw SecurityException("사람이 허용하지 않았어요")
            mapOf("cleared" to o.clearDtcs())
        })

        reg.add(ToolSpec("uds_clear_dtcs", "ECU 고장코드 지우기",
            "Clear DTCs in one ECU (UDS 14 FFFFFF / KWP 14 FF00). Requires on-screen approval within 60 s and speed 0.",
            Schema.obj("ecu" to Schema.str("Request CAN id, hex"), "reason" to Schema.str("Why"), required = listOf("ecu")), risky = true) { a ->
            val speed = obd().readPids(listOfNotNull(Pids.find("speed"))).firstOrNull()?.value
            if (speed != null && speed > 0) throw SecurityException("차가 움직이는 중이라 지울 수 없어요")
            val ecu = a.str("ecu")!!
            val name = EcuHints.nameFor(ecu.toInt(16)) ?: "ECU $ecu"
            if (!gate.request("$name 고장코드 지우기", a.str("reason") ?: "AI 요청", listOf("차속 ${speed?.toInt() ?: "?"} km/h"), 60_000)) throw SecurityException("사람이 허용하지 않았어요")
            uds().clearDtcs(ecu).toMap()
        })

        reg.add(ToolSpec("vehicle_signals_search", "차종 신호 찾기",
            "Search the loaded OBDb signal set for this car model (manufacturer data such as tire pressure, doors, transmission temp, EV battery SoC/SOH/cell voltages). Returns signal ids to read with vehicle_signals_read.",
            Schema.obj("query" to Schema.str("Words in id/name/path, e.g. tire, battery, door"), "limit" to Schema.int("Max results", 1, 200))) { a ->
            val ss = host.signalSet ?: throw ElmException("No OBDb signal set loaded for this car. Ask the user to pick the model in Settings > 차종 데이터.")
            ss.find(a.str("query") ?: "").take(a.int("limit") ?: 50).map { (c, s) ->
                mapOf("id" to s.id, "name" to s.name, "path" to s.path, "ecu" to c.hdr, "request" to c.request, "unit" to SignalSet.unitLabel(s.fmt.unit))
            }
        })

        reg.add(ToolSpec("vehicle_signals_read", "차종 신호 읽기",
            "Read manufacturer signals from the loaded OBDb signal set by id (or all matches of a query, max 60). Requests are read-only UDS 0x22/0x21.",
            Schema.obj("ids" to Schema.strList("Signal ids"), "query" to Schema.str("Alternative: read everything matching this text"))) { a ->
            val ss = host.signalSet ?: throw ElmException("No OBDb signal set loaded")
            val ids = a["ids"].arr().map { it.toString() }.toSet()
            val wanted = if (ids.isNotEmpty()) ss.find("").filter { it.second.id in ids } else ss.find(a.str("query") ?: "").take(60)
            ss.read(uds(), wanted).map { it.toMap() }
        })

        reg.add(ToolSpec("nvh_capture", "소리 분석 (NVH)",
            "Record cabin/engine-bay sound with the device microphones and analyse it: dominant frequencies, loudness, and (if the car is connected) which engine or wheel order each peak matches, plus left/right direction when the device has 2+ mics. Ask the user to hold the device where the noise is.",
            Schema.obj("seconds" to Schema.int("Recording length 1-10 s", 1, 10), "with_rpm" to Schema.bool("Also read RPM/speed for order analysis (default true)"))) { a ->
            host.nvhCapture((a.int("seconds") ?: 4).toDouble(), a.bool("with_rpm") ?: true) ?: throw ElmException("이 기기에서는 녹음을 쓸 수 없어요 (마이크 권한을 확인해 주세요)")
        })

        reg.add(ToolSpec("adapter_log", "통신 기록",
            "Show the last raw ELM327 traffic lines (commands and replies) for debugging odd results.",
            Schema.obj("lines" to Schema.int("How many lines (max 200)", 1, 200))) { a -> elm().log.tail((a.int("lines") ?: 40).coerceIn(1, 200)) })

        return reg
    }
}

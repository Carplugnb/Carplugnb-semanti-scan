package dev.semanti.scan.core.tools

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.json.obj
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
    fun nvhCapture(seconds: Double, withRpm: Boolean, situation: String = "idle"): Map<String, Any?>? = null
    /** 가속도 센서 진동 분석. 센서가 없으면 null */
    fun vibrationCapture(seconds: Double): Map<String, Any?>? = null
    /** 방금 소리를 저장된 기준 녹음과 비교(label 비면 가장 최근 기준) */
    fun soundCompare(baseLabel: String?): Map<String, Any?>? = null
    /** 안내 녹음: 화면에 녹음 방법을 띄우고 사용자가 시작하면 소리·진동·회전수를 기록. 지원 안 하면 null */
    fun guidedCapture(req: dev.semanti.scan.core.nvh.GuideRequest): Map<String, Any?>? = null
    /** 배터리 시험을 화면과 말소리로 하나씩 안내하며 재기. 화면이 없으면 null — 그러면 도구가 정한 시간 동안 재기만 해요 */
    fun batteryTest(): Map<String, Any?>? = null
    /** 스캔 기록 저장소 */
    val history: dev.semanti.scan.core.history.ScanHistory? get() = null
    /** 시운전 감시 기록(최근 것부터). 앱이 아니면 비어 있어요 */
    fun testDrives(): List<Map<String, Any?>> = emptyList()
    /** 정비지침서(사용자가 넣은 자료) 검색 */
    val manual: dev.semanti.scan.core.manual.ManualIndex? get() = null
    /** 불러온 강제구동 정의 */
    fun actuators(): List<dev.semanti.scan.core.actuator.ActuatorTest> = emptyList()
    /** 커뮤니티 수리 사례 검색(다리 서버). 연결 안 돼 있으면 null */
    fun communitySearch(code: String, wmi: String?): Any? = null
    /** AI 가 직접 다루는 정비지침서 브라우저. 앱이 아니면 null */
    fun manualBrowser(): ManualBrowser? = null
    /** 사용자가 정비지침서 브라우저에서 'AI 정리'를 누른 화면(제목, 주소, 글, 시각). 없으면 null */
    fun manualPage(): Map<String, Any?>? = null
    /** 인터넷 GET(공개 API용). 없으면 null */
    val httpGet: dev.semanti.scan.core.data.Nhtsa.Get? get() = null
    /** 말투: true 면 정비소 현장용어 */
    val shopTerms: Boolean get() = false
    /** 일반인용으로 쓰는 중인지. true 면 부품을 움직이거나 학습값을 바꾸는 도구를 거절하고, 진단 결과에 누구에게 말하는지를 붙여요 */
    val owner: Boolean get() = false
    /** AI 진단 기록 저장(정비 기록에서 채점해요). 저장소가 없으면 false */
    fun recordDiagnosis(d: dev.semanti.scan.core.community.AiDiagnosis): Boolean = false
    /** 제조사 고장코드 한 줄 설명을 이 기기에 저장(다음부터 화면에 그대로 나와요) */
    fun saveDtcNote(code: String, text: String, source: String): Boolean = false
    /** 진단 흐름(앱 화면의 'AI 진단'과 같은 것). 화면이 없으면 null — 그러면 도구가 스스로 한 건을 들고 있어요 */
    fun diagnose(action: String, a: Map<String, Any?>): Map<String, Any?>? = null
    /** VIN(알면) */
    val vin: String? get() = null
    /** 앱의 고장코드 검색: 고른 제조사와 지난번에 찾아 둔 제어기를 쓰고, 화면과 기록에도 남아요. 앱이 아니면 null — 그러면 도구가 스스로 훑어요 */
    fun scan(quick: Boolean, deep: Boolean): dev.semanti.scan.core.obd.ScanReport? = null
    /** 테슬라에서 읽은 것(배터리·센서·경고·판정). 테슬라가 아니거나 앱이 아니면 null. fresh 면 지금 다시 들어요 */
    fun tesla(fresh: Boolean): Map<String, Any?>? = null
    /** 사용자 PID */
    fun customPids(): List<dev.semanti.scan.core.obd.CustomPid> = emptyList()
    /** 불러온 특수 기능 정의 */
    fun specials(): List<dev.semanti.scan.core.special.SpecialFunction> = emptyList()
    /** 커뮤니티 수리 DB 를 쓸지(기본 꺼짐) — 꺼져 있으면 AI 에게 search_fixes 도구를 보여주지 않아요 */
    val communityEnabled: Boolean get() = false
    /** 배기량(L) — 센서 진단 기준에 써요 */
    val displacementL: Double? get() = null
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
            "Health check of the whole car (~20-90 s): generic OBD DTCs (stored/pending/permanent), readiness monitors, then asks the other control units at the addresses and in the transport the car's make uses (52 makes: Hyundai/Kia, Renault-Nissan, Toyota, Honda, Ford, GM, VW group, BMW, Mercedes, Stellantis, Volvo and others) and reads each responding ECU's DTCs via UDS 0x19 (or KWP 0x18). A make without public addresses is swept once (about a minute) and its units are remembered. deep=true sweeps every diagnostic address on any car (slower, finds modules missing from the lists). Start here when the user asks what is wrong with the car.",
            Schema.obj("quick" to Schema.bool("true = generic OBD only (fast)"), "deep" to Schema.bool("true = also sweep every diagnostic address"))) { a ->
            val quick = a.bool("quick") ?: false; val deep = a.bool("deep") ?: false; val shown = host.scan(quick, deep)
            if (shown != null) shown.toMap() + mapOf("savedAs" to "scan_${shown.startedAt}") else {
                val e = elm(); val vin = runCatching { obd().readVin() }.getOrNull()
                val rep = FullScan(e).run(vin, quick, deep).toMap()
                // 차가 답하지 않은 검색은 기록에 남기지 않아요('고장 없음' 기록처럼 보여서)
                val id = if (dev.semanti.scan.core.history.ScanHistory.silent(rep)) null else runCatching { host.history?.save(rep) }.getOrNull()
                rep + mapOf("savedAs" to id)
            }
        })

        reg.add(ToolSpec("sensor_diagnose", "센서 데이터 진단",
            "Sample the key engine sensors for N seconds and judge each against general norms for this car's powertrain: OK / warning / fault with evidence. Gasoline/LPG: fuel trims, O2 sensors, idle vacuum, timing. Diesel: rail pressure, idle MAP vs barometric, air flow (no fuel trims). Hybrid: engine-off time is not a fault. EV: 12 V system only. The first finding says which rule set was used and why. Run it warm at idle for best results; tell the user to keep the car parked.",
            Schema.obj("seconds" to Schema.int("Sampling time 5-30 s (default 10)", 5, 30))) { a ->
            val e = elm(); val o = ObdService(e)
            val sup = o.supportedPids(1).values.flatten().toSet()
            val guess = o.engineGuess()
            val defs = dev.semanti.scan.core.obd.SensorDiagnosis.keysFor(guess.kind).mapNotNull { Pids.find(it) }.filter { sup.isEmpty() || it.pid in sup }
            val secs = (a.int("seconds") ?: 10).coerceIn(5, 30)
            val series = HashMap<String, MutableList<Double>>()
            val t0 = System.currentTimeMillis()
            while (System.currentTimeMillis() - t0 < secs * 1000L) {
                ObdService.engineOnly(o.readPids(defs)).forEach { series.getOrPut(it.def.key) { mutableListOf() }.add(it.value) }
            }
            val real = (System.currentTimeMillis() - t0) / 1000.0
            mapOf("seconds" to real, "engine" to guess.kind.label, "samples" to series.mapValues { it.value.size },
                "findings" to dev.semanti.scan.core.obd.SensorDiagnosis.analyze(series, real, host.displacementL, guess).map { it.toMap() })
        })

        reg.add(ToolSpec("scan_history", "스캔 기록",
            "List saved full-scan reports on the device (newest first) with their ids, time, VIN and fault count.",
            Schema.obj("limit" to Schema.int("Max items", 1, 50))) { a ->
            val h = host.history ?: throw ElmException("스캔 기록을 쓸 수 없어요")
            h.list().take(a.int("limit") ?: 10).map { mapOf("id" to it.id, "at" to it.at, "vin" to it.vin, "faults" to it.faults) }
        })

        reg.add(ToolSpec("test_drive", "시운전 기록",
            "What the app caught by itself while the car was being driven (시운전 감시): the moments when fuel trim, rail or boost pressure, charging voltage, temperature, misfire counts or a sensor signal went wrong, each with speed, rpm, load and how often it repeated. " +
            "Read it for complaints that come and go or only happen while driving. Without arguments: the last drives and their events. With event=<kind> (and drive=0 for the latest): the values second by second around that moment. " +
            "Empty means nobody has recorded a drive yet: ask the user to start 시운전 감시 in the app and drive with a passenger holding the tablet.",
            Schema.obj("drive" to Schema.int("0 = latest", 0, 19), "event" to Schema.str("event kind from the list"))) { a ->
            val all = host.testDrives(); val kind = a.str("event")
            fun events(d: Map<String, Any?>) = d["events"].arr().map { it.obj() }
            if (kind == null) mapOf("count" to all.size, "drives" to all.take(5).mapIndexed { i, d -> d - "events" + mapOf("drive" to i, "events" to events(d).map { it - "clip" - "weights" }) })
            else { val d = all.getOrNull(a.int("drive") ?: 0) ?: throw ElmException("시운전 기록이 없어요"); val e = events(d).firstOrNull { it["kind"] == kind } ?: throw ElmException("그 시운전에 없는 이상이에요: $kind (있는 것: ${events(d).joinToString { it["kind"].toString() }})")
                val c = e["clip"].arr(); val step = (c.size / 40).coerceAtLeast(1); e - "weights" + ("clip" to c.filterIndexed { i, _ -> i % step == 0 }) }
        })
        reg.add(ToolSpec("scan_compare", "스캔 비교 (수리 전후)",
            "Compare two saved scans by (ECU, code): cleared / unchecked (that ECU was not read in the newer scan, so unknown — do NOT call it fixed) / new / remaining. Defaults to the two newest scans (older = before).",
            Schema.obj("before_id" to Schema.str("Older scan id"), "after_id" to Schema.str("Newer scan id"))) { a ->
            val h = host.history ?: throw ElmException("스캔 기록을 쓸 수 없어요")
            val list = h.list()
            val after = a.str("after_id") ?: list.getOrNull(0)?.id ?: throw ElmException("비교할 스캔이 2개 이상 필요해요")
            val before = a.str("before_id") ?: list.getOrNull(1)?.id ?: throw ElmException("비교할 스캔이 2개 이상 필요해요")
            dev.semanti.scan.core.history.ScanHistory.compare(h.load(before) ?: error("없는 기록: $before"), h.load(after) ?: error("없는 기록: $after"))
        })

        if (host.communityEnabled) reg.add(ToolSpec("search_fixes", "커뮤니티 수리 사례",
            "Search the open community repair database (CC BY-SA 4.0) for cases with this trouble code, optionally the same manufacturer/model prefix (WMI or first 8-11 VIN chars). Results include what was checked, parts replaced, the confirmed root cause and whether the fix was verified by a later rescan. Treat as hints, not proof.",
            Schema.obj("code" to Schema.str("DTC, e.g. P0300"), "vin_prefix" to Schema.str("Optional VIN prefix (3-11 chars)"), required = listOf("code"))) { a ->
            host.communitySearch(a.str("code")!!.uppercase(), a.str("vin_prefix")) ?: throw ElmException("커뮤니티 서버가 설정돼 있지 않아요(환경설정 › AI 다리 주소)")
        })

        reg.add(ToolSpec("actuator_list", "강제구동 목록",
            "List available actuator tests: standard OBD mode 08 tests and the user's loaded UDS 0x2F I/O-control definitions (with safety check result). Nothing runs.",
            Schema.obj()) { _ ->
            mapOf("mode08" to dev.semanti.scan.core.actuator.ActuatorSafety.MODE08.map { mapOf("tid" to "%02X".format(it.tid), "name" to it.name, "note" to it.note) },
                "io" to host.actuators().map { t -> t.toMap() + mapOf("safety" to dev.semanti.scan.core.actuator.ActuatorSafety.check(t).reason) })
        })

        reg.add(ToolSpec("actuator_run", "강제구동 실행",
            "Run one actuator test from actuator_list (by id, or mode08 tid). Needs on-device press-and-hold approval within 60 s, vehicle stopped, correct engine state; output is auto-released after at most the defined seconds. Explain to the user what will move/turn on before asking.",
            Schema.obj("id" to Schema.str("Test id from actuator_list"), "mode08_tid" to Schema.str("Hex TID for a mode 08 test, e.g. 01"),
                "seconds" to Schema.int("Run time (≤ test maximum)", 1, 30), "reason" to Schema.str("Why (shown on the approval card)")), risky = true) { a ->
            if (host.owner) throw SecurityException(dev.semanti.scan.core.diag.Plain.PRO_ONLY)
            val runner = dev.semanti.scan.core.actuator.ActuatorRunner(elm())
            val tid = a.str("mode08_tid")?.toIntOrNull(16)
            if (tid != null) {
                val t = dev.semanti.scan.core.actuator.ActuatorSafety.MODE08.firstOrNull { it.tid == tid } ?: throw SecurityException("없는 Mode 08 시험")
                if (!gate.request("강제구동: ${t.name}", a.str("reason") ?: "AI 요청", listOf("정차 확인 후 실행"), 60_000)) throw SecurityException("사람이 허용하지 않았어요")
                return@ToolSpec runner.runMode08(tid).toMap()
            }
            val t = host.actuators().firstOrNull { it.id == a.str("id") } ?: throw ElmException("없는 시험 id: ${a.str("id")}")
            val v = dev.semanti.scan.core.actuator.ActuatorSafety.check(t); if (!v.ok) throw SecurityException(v.reason)
            val secs = (a.int("seconds") ?: t.maxSeconds).coerceIn(1, t.maxSeconds)
            if (!gate.request("강제구동: ${t.name}", a.str("reason") ?: "AI 요청", listOf("${t.ecu} · ${secs}초", if (t.engine == "on") "시동 켠 상태" else "시동 끈 상태(IG ON)", "정차"), 60_000)) throw SecurityException("사람이 허용하지 않았어요")
            runner.run(t, secs).toMap()
        })

        reg.add(ToolSpec("can_monitor", "CAN 모니터",
            "Listen to raw CAN traffic for 1-10 s (ELM ATMA, read-only) and summarise frame ids, rates and whether data changes. Useful for finding unknown signals. Cheap clones may overflow (bufferFull).",
            Schema.obj("seconds" to Schema.int("1-10", 1, 10), "id" to Schema.str("Optional single CAN id filter"))) { a ->
            elm().monitor((a.int("seconds") ?: 3).toDouble(), a.str("id"))
        })

        reg.add(ToolSpec("shop_notes", "정비 수첩",
            "Search the app's built-in shop notebook (about 250 short notes in Korean, works offline). Each note gives the bottom line, why, what to check first and what each result means, the usual wrong replacement, and typical judgement values. " +
                "Read it before you explain how to check or repair something. The numbers are typical figures, so a service manual value wins.",
            Schema.obj("query" to Schema.str("Symptom, part or test in Korean, e.g. '연료 보정 공회전에서만 높음' or a fault code"), "k" to Schema.int("Max notes", 1, 6), required = listOf("query"))) { a ->
            val q = a.str("query")!!; val craft = dev.semanti.scan.core.diag.Craft.default; val kind = dev.semanti.scan.core.obd.EngineKind.current; val k = a.int("k") ?: 3
            val code = Regex("[PCBU][0-9A-F]{4}", RegexOption.IGNORE_CASE).find(q)?.value ?: dev.semanti.scan.core.j1939.SpnText.findIn(q).firstOrNull()
            (code?.let { craft.forCode(it, kind = kind) }.orEmpty() + craft.search(q, k, kind).map { it.note }).distinct().take(k)
                .map { mapOf("title" to it.title, "area" to it.area, "bottomLine" to it.key, "why" to it.why, "steps" to it.shop, "trap" to it.trap, "values" to it.spec) }
                .ifEmpty { throw ElmException("맞는 글이 없어요. 부품이나 증상 이름으로 다시 찾아 주세요") }
        })

        reg.add(ToolSpec("search_manual", "정비지침서 검색",
            "Search the service documents the user imported on this device (their own PDFs/notes) and return matching pages with snippets. Cite document and page when you use them.",
            Schema.obj("query" to Schema.str("Words to look for, e.g. 'P0300 점화코일 점검' or a component name"), "k" to Schema.int("Max hits", 1, 20), required = listOf("query"))) { a ->
            val m = host.manual ?: throw ElmException("지침서를 넣지 않았어요(첫 화면 › 정비지침서)")
            if (m.size == 0) throw ElmException("지침서를 넣지 않았어요(첫 화면 › 정비지침서)")
            m.search(a.str("query")!!, a.int("k") ?: 6).map { it.toMap() }
        })

        reg.add(ToolSpec("obd_read_dtcs", "고장코드 읽기 (표준)",
            "Read generic OBD-II trouble codes from all emission ECUs. kinds: stored (mode 03), pending (07), permanent (0A).",
            Schema.obj("kinds" to Schema.strList("Any of stored, pending, permanent. Default: all three."))) { a ->
            val kinds = a["kinds"].arr().map { it.toString() }.ifEmpty { listOf("stored", "pending", "permanent") }
            val o = obd()
            val c = o.allDtcs(kinds.map { k -> when (k) { "pending" -> Dtc.Kind.PENDING; "permanent" -> Dtc.Kind.PERMANENT; else -> Dtc.Kind.STORED } }.distinct(), runCatching { o.readiness() }.getOrElse { emptyList() })
            c.list.map { it.toMap() }.let { l -> if (c.unread.isEmpty()) l else mapOf("codes" to l, "unread" to c.unread, "note" to "Some kinds could not be read to the end. Do not say there are no codes; ask to check the adapter and read again.") }
        })

        reg.add(ToolSpec("obd_readiness", "레디니스",
            "Read MIL (check-engine light) state, DTC count and readiness monitor completion (mode 01 PID 01) per ECU.",
            Schema.obj("this_cycle" to Schema.bool("true = monitors for the current drive cycle only (PID 41); default = since codes were last cleared (PID 01)"))) { a ->
            obd().readiness(a["this_cycle"] == true).map { it.toMap() } })

        reg.add(ToolSpec("obd_vehicle_info", "ECU 보정 정보 (Mode 09)",
            "Read mode 09 vehicle info per ECU: calibration IDs (software), CVNs and ECU name. Useful to check whether a software update/TSB reflash was applied.",
            Schema.obj()) { _ -> obd().vehicleInfo() })

        reg.add(ToolSpec("ecu_info", "ECU 식별 정보",
            "Read standard UDS identification DIDs (part number, software/hardware version, supplier, serial, system name) from one ECU. Read-only.",
            Schema.obj("ecu" to Schema.str("Request CAN id, hex (e.g. 7E0)"), required = listOf("ecu"))) { a ->
            mapOf("ecu" to a.str("ecu"), "ident" to dev.semanti.scan.core.uds.UdsExtras.ident(uds(), a.str("ecu")!!)) })

        reg.add(ToolSpec("uds_dtc_detail", "고장코드 상세 (스냅샷·발생 횟수)",
            "For one manufacturer DTC: read the snapshot recorded when it set (UDS 19 04) and extended data such as occurrence/aging counters (19 06). Record layouts are manufacturer-specific; raw hex is returned when they cannot be split.",
            Schema.obj("ecu" to Schema.str("Request CAN id, hex"), "code" to Schema.str("DTC, e.g. P0171 or P0171-00"), required = listOf("ecu", "code"))) { a ->
            val code = a.str("code")!!.uppercase(); val ftb = code.substringAfter('-', "00")
            mapOf("ecu" to a.str("ecu"), "code" to code, "description" to dev.semanti.scan.core.obd.DtcText.describe(code),
                "snapshot" to dev.semanti.scan.core.uds.UdsExtras.snapshot(uds(), a.str("ecu")!!, code, ftb),
                "extended" to dev.semanti.scan.core.uds.UdsExtras.extended(uds(), a.str("ecu")!!, code, ftb)) })

        reg.add(ToolSpec("tesla_read", "테슬라 읽기",
            "Tesla only. Teslas do not answer OBD-II, so full_scan reads warning numbers here and every other OBD/UDS tool is refused. Returns everything the app has heard so far, read-only: battery (cell spread, health, isolation, contactors), charging, 12V/16V system, cooling, motors, tyres, doors; the app's findings with thresholds already applied; and active alerts with their public numbers (BMS_a035). " +
                "Values come from the published Bluetooth key protocol and/or from listening on an adapter cable. fresh=true listens again (up to a minute). Never suggest touching orange high-voltage wiring; send that work to trained staff.",
            Schema.obj("fresh" to Schema.bool("Listen again now instead of using what was already heard (default false)"))) { a ->
            host.tesla(a.bool("fresh") == true) ?: mapOf("note" to "The selected vehicle is not a Tesla, or nothing has been read yet. Ask the user to pick the car and open the Tesla screen to connect.") })

        reg.add(ToolSpec("j1939_scan", "대형 상용차 스캔 (J1939)",
            "Raw SAE J1939 view of a heavy truck/bus. NOT the first step: when a 24 V commercial vehicle is selected (or the adapter reads over 16 V) the app already finds its protocol by itself, and full_scan, sensor_diagnose, data_capture, clear tools and diagnose all work on it like on a car (codes look like 'SPN 3251 FMI 0'). Use this for lamps, component IDs or every broadcasting module. If the user has not connected yet, warn in Korean: heavy vehicles are 24 V and a 12 V-only adapter can be destroyed — use a 24 V-rated adapter or a 24→12 V OBD converter. Listens to broadcasts and returns active faults (DM1: SPN + FMI + occurrence count with lamp status), previous faults (DM2), VIN, component IDs, responding modules and key values (rpm, coolant, oil pressure, battery, boost, fuel, DEF level, engine hours). Restores normal OBD mode afterwards. Use this when normal OBD scans find nothing on a commercial vehicle.",
            Schema.obj("seconds" to Schema.int("Listen time 1-10 s (default 3)", 1, 10))) { a ->
            dev.semanti.scan.core.j1939.J1939.scan(elm(), (a.int("seconds") ?: 3).toDouble()) })

        reg.add(ToolSpec("j1939_live", "대형 상용차 실시간 값 (J1939)",
            "Read current broadcast values from a J1939 vehicle for about 1.5 s: rpm, speed, coolant/oil temperatures, oil and boost pressure, battery voltage, fuel rate and level, DEF level, engine hours, odometer.",
            Schema.obj()) { _ -> dev.semanti.scan.core.j1939.J1939.live(elm()) })

        reg.add(ToolSpec("j1939_clear", "대형 상용차 고장코드 소거 (DM11)",
            "Clear active J1939 diagnostic codes (DM11 global request). Needs on-device press-and-hold approval within 60 s. Only after the user confirms the repair is done; emissions/derate faults return if the cause remains.",
            Schema.obj("reason" to Schema.str("Why (shown on the approval card)")), risky = true) { a ->
            if (!gate.request("상용차 고장코드 소거 (DM11)", a.str("reason") ?: "AI 요청", listOf("시동 끔(키 ON)", "정차", "후처리(DPF/SCR) 학습값은 지워지지 않아요"), 60_000)) throw SecurityException("사람이 허용하지 않았어요")
            mapOf("result" to dev.semanti.scan.core.j1939.J1939.clear(elm())) })

        reg.add(ToolSpec("special_list", "부가기능 목록",
            "List service functions (oil service reset, steering angle zero, throttle relearn, EPB service mode, DPF regeneration, injector coding, battery registration, TPMS, ABS bleed, transmission adaptations, …): the catalogue and which ones have a loaded vehicle-specific definition (with safety check). Nothing runs.",
            Schema.obj()) { _ ->
            val defs = host.specials()
            mapOf("catalog" to dev.semanti.scan.core.special.Special.CATALOG.map { c -> mapOf("category" to c.id, "name" to c.name, "what" to c.desc, "when" to c.when_,
                "definitions" to defs.filter { it.category == c.id }.map { f -> mapOf("id" to f.id, "name" to f.name, "ecu" to f.ecu, "engine" to f.engine, "vehicles" to f.vehicles,
                    "steps" to f.steps.size, "humanSteps" to f.steps.mapNotNull { it.prompt }, "safety" to dev.semanti.scan.core.special.Special.check(f).reason) }) },
                "note" to "No definitions ship with the app; the user loads verified ones. Functions needing security access (27) are not supported.")
        })

        reg.add(ToolSpec("special_run", "부가기능 실행",
            "Run one loaded special function by id. Needs on-device press-and-hold approval, vehicle stopped, correct engine state and battery voltage; any step that needs a human action (e.g. turn the wheel) asks for another on-device approval. Explain what will happen and what the user must do before calling.",
            Schema.obj("id" to Schema.str("Definition id from special_list"), "reason" to Schema.str("Why (shown on the approval card)"), required = listOf("id")), risky = true) { a ->
            if (host.owner) throw SecurityException(dev.semanti.scan.core.diag.Plain.PRO_ONLY)
            val f = host.specials().firstOrNull { it.id == a.str("id") } ?: throw ElmException("없는 부가기능 id: ${a.str("id")}")
            val v = dev.semanti.scan.core.special.Special.check(f); if (!v.ok) throw SecurityException(v.reason)
            if (!gate.request("부가기능: ${f.name}", a.str("reason") ?: "AI 요청", listOf("${f.ecu} · ${f.steps.size}단계", if (f.engine == "on") "시동 켠 상태" else "시동 끈 상태(IG ON)", "정차") + f.steps.mapNotNull { it.prompt }, 60_000))
                throw SecurityException("사람이 허용하지 않았어요")
            dev.semanti.scan.core.special.SpecialRunner(elm()).run(f, { p -> gate.request("${f.name}: 사람 확인", p, listOf(p), 120_000) }).toMap()
        })

        reg.add(ToolSpec("vehicle_snapshot", "차 전체 값 모으기",
            "Collect everything readable in one go (read-only) for a whole-vehicle analysis: VIN/make, battery voltage, all DTCs, readiness (since clear and this drive), freeze frame, Mode 06 failures/near-limit tests and per-cylinder misfire counts, Mode 09 calibration IDs, every supported sensor sampled for N seconds (stats + time series), generic rule checks and OBDb manufacturer signals if loaded. Works even when the manufacturer blocks service functions. Use this as the main input when the user asks for a diagnosis; then reason across the signals as analysisGuide describes. Ask the user for the driving condition (idle, warm/cold, revving) before calling.",
            Schema.obj("seconds" to Schema.int("Sensor recording length 5-60 (default 10)", 5, 60))) { a ->
            dev.semanti.scan.core.analysis.Snapshot.collect(elm(), (a.int("seconds") ?: 10).toDouble(), host.displacementL, host.signalSet) })

        reg.add(ToolSpec("data_capture", "센서 기록(분석용)",
            "Record chosen sensors (or all supported, up to 30) for 5-90 s while the user does something specific (rev to 3000 rpm, accelerate, idle with AC on, cold start) and return per-sensor stats plus a downsampled time series for spotting transients and lag between signals.",
            Schema.obj("seconds" to Schema.int("5-90", 5, 90), "pids" to Schema.strList("PID keys or names (empty = all supported)"), "points" to Schema.int("Series points per sensor (10-120, default 40)", 10, 120))) { a ->
            val e = elm(); val o = ObdService(e)
            @Suppress("UNCHECKED_CAST") val asked = (a["pids"] as? List<String>).orEmpty().flatMap { Pids.findAll(it) }
            val defs = asked.ifEmpty { dev.semanti.scan.core.analysis.Snapshot.readable(o).take(30) }
            dev.semanti.scan.core.analysis.Snapshot.capture(e, defs, (a.int("seconds") ?: 20).toDouble(), a.int("points") ?: 40) - "_raw" })

        reg.add(ToolSpec("manual_page", "보여 준 정비지침서 화면",
            "The single service-manual page the user explicitly chose to show you from the app's manual browser (text only, their own login). " +
            "Use it to answer about that procedure/spec, quote only the few lines that matter, and do not reproduce the page at length. Empty if they have not shared one.",
            Schema.obj()) { _ -> host.manualPage() ?: mapOf("shared" to false, "note" to "아직 보여 준 화면이 없어요. 앱 첫 화면 › 정비지침서에서 화면을 열고 'AI 정리'를 눌러 달라고 해 주세요.") })

        val guard = ManualGuard()
        reg.add(ToolSpec("manual_browser", "정비지침서 탐색",
            "Drive the service-manual browser inside the app (e.g. Hyundai/Kia GSW) where the USER has already logged in, while they watch. " +
            "action=read: current page text + numbered elements. open: an https URL on a registered manual site. click: element id. " +
            "type: search text into an input id (submit=true to search). back. Typical flow: read → type the DTC or part name into the site's search box → read → click the matching item → read. " +
            "Rate-limited; account, purchase, save and login controls are blocked; never ask for or type credentials. Summarize what matters and quote only short spec lines.",
            Schema.obj("action" to Schema.str("read | open | click | type | back", listOf("read", "open", "click", "type", "back")),
                "url" to Schema.str("for open"), "id" to Schema.int("element id for click/type", 0, 100000), "text" to Schema.str("for type"),
                "submit" to Schema.bool("for type: press enter/search"), required = listOf("action"))) { a ->
            val b = host.manualBrowser() ?: throw IllegalStateException("정비지침서 브라우저를 쓸 수 없어요(앱 첫 화면 › 정비지침서)")
            guard.tick()?.let { throw IllegalStateException(it) }
            val action = a.str("action") ?: "read"
            val res: Map<String, Any?> = when (action) {
                "read" -> b.read()
                "open" -> { val u = a.str("url") ?: throw IllegalArgumentException("url 이 필요해요"); guard.checkOpen(u, b.allowedHosts())?.let { throw IllegalStateException(it) }; b.open(u) }
                "click" -> { val id = a.int("id") ?: throw IllegalArgumentException("id 가 필요해요"); guard.checkClick(id)?.let { throw IllegalStateException(it) }; b.click(id) }
                "type" -> { val id = a.int("id") ?: throw IllegalArgumentException("id 가 필요해요"); val t = a.str("text") ?: ""; guard.checkType(id, t)?.let { throw IllegalStateException(it) }; b.type(id, t, a["submit"] == true) }
                "back" -> b.back()
                else -> throw IllegalArgumentException("모르는 action: $action")
            }
            if (res.containsKey("elements")) guard.remember(res)
            res })

        reg.add(ToolSpec("dtc_info", "고장코드 흔한 원인",
            "Offline reference for generic OBD-II codes from the CC0 OBDex database: common causes ranked by likelihood, symptoms, repair difficulty and related codes (English). " +
            "Use it to ground your diagnosis, then verify with live data. For Hyundai/Kia/Genesis it also returns manufacturer codes and `bulletins`: " +
            "links to the manufacturer's own service bulletins published by NHTSA (US market) that mention the code — tell the user the number and link when one fits this car.",
            Schema.obj("codes" to Schema.strList("DTCs, e.g. P0301"), required = listOf("codes"))) { a ->
            @Suppress("UNCHECKED_CAST") val codes = (a["codes"] as? List<Any?>).orEmpty().map { it.toString() }.take(15)
            codes.map { c ->
                val b = dev.semanti.scan.core.data.HkDtc.bulletins(c, dev.semanti.scan.core.obd.DtcText.now).take(5).map { it.toMap() }
                (dev.semanti.scan.core.data.ObdEx.get(c)?.toMap()?.plus("korean" to dev.semanti.scan.core.obd.DtcText.describe(c))
                    ?: mapOf("code" to c, "korean" to dev.semanti.scan.core.obd.DtcText.describe(c), "korean_source" to dev.semanti.scan.core.obd.DtcText.source(c),
                        "note" to "OBDex 에 없는 코드(제조사 전용일 수 있어요)")) + (if (b.isEmpty()) emptyMap() else mapOf("bulletins" to b)) } })

        reg.add(ToolSpec("save_dtc_note", "고장코드 설명 저장",
            "Save a short Korean one-line description for a DTC on this tablet, typically a manufacturer code (P1xxx, B1xxx, C1xxx, U1xxx) whose meaning you just found " +
            "in the service manual or confirmed with the user. Write it in your own words (max 80 characters, no copied manual text). It then shows in scan results from now on.",
            Schema.obj("code" to Schema.str("DTC, e.g. P1326"), "description" to Schema.str("Korean one-liner in your own words"),
                "source" to Schema.str("Where it came from, e.g. 기아 정비지침서 · 2021 K5"), required = listOf("code", "description"))) { a ->
            val code = (a.str("code") ?: "").uppercase().trim()
            val spn = dev.semanti.scan.core.j1939.SpnText.of(code) != null
            require(spn || Regex("[PCBU][0-9A-F]{4}").matches(code.take(5)) && code.length in 5..8) { "고장코드 형식이 아니에요: $code" }
            val text = (a.str("description") ?: "").trim().take(80)
            require(text.length >= 4) { "설명이 너무 짧아요" }
            val key = dev.semanti.scan.core.obd.DtcText.key(code)
            mapOf("saved" to host.saveDtcNote(key, text, (a.str("source") ?: "AI").take(60)), "code" to key, "description" to text)
        })

        reg.add(ToolSpec("recall_lookup", "리콜·결함 신고 조회",
            "US NHTSA public data for a vehicle: safety recalls and owner complaints (filtered by DTC/keywords), plus VIN decoding. Korean-market cars must be looked up by their US model name " +
            "(e.g. K5→K5 or Optima, Sonata, Tucson, Sorento). For Korean recalls the tool points to the official Korean recall center. Needs internet.",
            Schema.obj("vin" to Schema.str("VIN (optional, decodes make/model/year for US-spec VINs)"), "make" to Schema.str("e.g. HYUNDAI, KIA, GENESIS"),
                "model" to Schema.str("US model name"), "year" to Schema.int("Model year", 1990, 2035), "keywords" to Schema.strList("DTCs or component words to filter complaints"))) { a ->
            val http = host.httpGet ?: throw IllegalStateException("인터넷 조회를 쓸 수 없어요")
            val decoded = (a.str("vin") ?: host.vin)?.takeIf { it.length == 17 }?.let { runCatching { dev.semanti.scan.core.data.Nhtsa.decodeVin(http, it) }.getOrNull() }.orEmpty()
            val make = a.str("make") ?: decoded["Make"] ?: throw IllegalArgumentException("make 를 알려 주세요(미국 VIN 이 아니면 자동으로 못 찾아요)")
            val model = a.str("model") ?: decoded["Model"] ?: throw IllegalArgumentException("model(미국 판매명)을 알려 주세요")
            val year = a.int("year") ?: decoded["ModelYear"]?.toIntOrNull() ?: throw IllegalArgumentException("year 를 알려 주세요")
            @Suppress("UNCHECKED_CAST") val kw = (a["keywords"] as? List<Any?>).orEmpty().map { it.toString() }
            mapOf("vehicle" to mapOf("make" to make, "model" to model, "year" to year) + decoded,
                "recalls" to runCatching { dev.semanti.scan.core.data.Nhtsa.recalls(http, make, model, year) }.getOrElse { listOf(mapOf("error" to it.message)) },
                "complaints" to runCatching { dev.semanti.scan.core.data.Nhtsa.complaints(http, make, model, year, kw) }.getOrElse { mapOf("error" to it.message) },
                "korea" to dev.semanti.scan.core.data.KoreaRecall.NOTE, "source" to "NHTSA (미국 도로교통안전국) 공개 API") })

        reg.add(ToolSpec("shop_terms", "현장용어 사전",
            "Korean repair-shop jargon (찐빠, 스베루, 기리까이, 야마, 쇼바, 미션, 데후, 미미…) with standard meanings, and whether the user wants you to talk that way. " +
            "Call it once at the start of a session; if `useShopTerms` is true, keep answering in standard Korean but add the shop term in parentheses the first time, as `style` says.",
            Schema.obj()) { _ ->
            mapOf("useShopTerms" to host.shopTerms, "style" to if (host.shopTerms) dev.semanti.scan.core.obd.Jargon.AI_STYLE else "표준어로만 말해 주세요.",
                "terms" to dev.semanti.scan.core.obd.Jargon.TERMS.map { mapOf("field" to it.field, "standard" to it.standard, "meaning" to it.meaning) }) })

        var desk: dev.semanti.scan.core.diag.DiagSession? = null   // 화면이 없는 곳(시험·서버)에서 쓰는 진단 한 건
        reg.add(ToolSpec("diagnose", "진단 흐름",
            "The workshop diagnosis engine. START HERE for any 'what is wrong' question: it scans codes, reads sensors, freeze frame and on-board tests, groups codes into problems, ranks likely causes with evidence, and proposes the next check that best separates them. " +
            "action=start (optional symptom text, note = customer's words) | state | answer (problem, test, outcome from nextTests.outcomes) | measure (problem, test with byApp=true: the app measures it live and the tablet tells the user what to do, one step at a time, in big text and by voice) | undo. " +
            "start and measure wait for the user (switch the key on, start the engine, press the pedal). pending=true means they are still doing it: say what it is waiting for and call again with the same arguments. " +
            "If a part was already replaced, answer with test='swap:<causes.key>' and outcome=same (no change) or fixed. " +
            "Ask the user to do manual checks one at a time, then send the outcome with answer. You may disagree with the ranking: say why, using the values.",
            Schema.obj("action" to Schema.str("start | state | answer | measure | undo"), "symptom" to Schema.str("증상(말로)"), "note" to Schema.str("손님 말"),
                "problem" to Schema.str("problem id"), "test" to Schema.str("test id"), "outcome" to Schema.str("outcome key"), required = listOf("action"))) { a ->
            val act = (a["action"] as? String ?: "start").trim().lowercase()
            val out = host.diagnose(act, a) ?: run {
                val kb = dev.semanti.scan.core.diag.Kb.default
                fun need() = desk ?: throw IllegalArgumentException("먼저 action=start 로 진단을 시작해 주세요")
                when (act) {
                    "start" -> { val note = listOfNotNull(a["symptom"] as? String, a["note"] as? String).joinToString(" ").trim()
                        val f = dev.semanti.scan.core.diag.Collector.collect(host.elm ?: throw IllegalStateException("진단기가 연결되지 않았어요"), null, "", host.displacementL, null,
                            note.takeIf { it.isNotBlank() }?.let { dev.semanti.scan.core.diag.Router.symptomOf(it, kb)?.id }, note, seconds = 5.0)
                        desk = dev.semanti.scan.core.diag.DiagSession(f) }
                    "answer" -> { val pid = a["problem"] as? String ?: need().problems.first().id; val t = kb.test(a["test"].toString()) ?: throw IllegalArgumentException("없는 시험이에요: ${a["test"]}")
                        val o = t.outcomes.firstOrNull { it.key == a["outcome"] || it.label == a["outcome"] } ?: throw IllegalArgumentException("결과는 ${t.outcomes.joinToString { it.key + "=" + it.label }} 가운데 하나예요")
                        desk = need().answer(dev.semanti.scan.core.diag.Answer(pid, t.id, o.key)) }
                    "measure" -> { val pid = a["problem"] as? String ?: need().problems.first().id; val t = kb.test(a["test"].toString())?.takeIf { it.auto } ?: throw IllegalArgumentException("앱이 재는 시험이 아니에요: ${a["test"]}")
                        val r = dev.semanti.scan.core.diag.Measure.run(host.elm ?: throw IllegalStateException("진단기가 연결되지 않았어요"), t, need().facts, timeoutS = 30)
                        if (r.outcome == null) return@run mapOf("measured" to false, "reason" to r.detail)
                        desk = need().copy(facts = r.facts ?: need().facts).answer(dev.semanti.scan.core.diag.Answer(pid, t.id, r.outcome, r.detail)) }
                    "undo" -> desk = need().undo()
                    else -> need()
                }
                desk!!.toMap()
            }
            if (host.owner) out + mapOf("audience" to dev.semanti.scan.core.diag.Plain.AUDIENCE) else out })

        reg.add(ToolSpec("record_diagnosis", "AI 진단 남기기",
            "Call this ONCE after you give the user a diagnosis, so it can be reviewed later against the real repair. " +
            "Give the DTCs you diagnosed, a one-paragraph summary, and likely causes ranked most-likely first. " +
            "Put your own exact model name in `model` (e.g. claude-opus-5-6); if you do not know it, say so. Stored on the tablet only.",
            Schema.obj("codes" to Schema.strList("DTCs this diagnosis covers, e.g. P0301"), "summary" to Schema.str("Diagnosis summary in Korean"),
                "likely_causes" to Schema.strList("Likely causes, most likely first (Korean)"), "model" to Schema.str("Your exact model name"),
                required = listOf("summary", "likely_causes"))) { a ->
            val caller = dev.semanti.scan.core.community.AiCaller.current
            @Suppress("UNCHECKED_CAST") val codes = (a["codes"] as? List<Any?>).orEmpty().map { it.toString().trim().uppercase() }.filter { it.length >= 5 }.distinct().take(20)
            @Suppress("UNCHECKED_CAST") val causes = (a["likely_causes"] as? List<Any?>).orEmpty().map { it.toString().trim() }.filter { it.isNotEmpty() }.take(8)
            val d = dev.semanti.scan.core.community.AiDiagnosis("dx_${System.currentTimeMillis()}", System.currentTimeMillis(),
                model = caller?.first ?: (a["model"] as? String)?.trim()?.takeIf { it.isNotEmpty() }?.take(60) ?: "알 수 없음",
                via = caller?.second ?: "claude_app", selfReported = caller == null,
                vin11 = host.vin?.take(11) ?: "", codes = codes, summary = (a["summary"] as? String).orEmpty().take(2000), causes = causes)
            if (d.summary.isBlank() || causes.isEmpty()) throw IllegalArgumentException("summary 와 likely_causes 가 필요해요")
            if (!host.recordDiagnosis(d)) throw IllegalStateException("이 기기에는 진단 기록 저장소가 없어요")
            mapOf("saved" to true, "model" to d.model, "note" to "수리가 끝나면 사용자가 정비 기록에서 이 진단이 맞았는지 채점해요.") })

        reg.add(ToolSpec("emission_precheck", "배출가스 검사 준비 확인",
            "Pre-check for a periodic emissions/OBD inspection: MIL state, confirmed/permanent DTCs and incomplete readiness monitors, with a pass/warn/fail estimate. Rules differ by country, model year and fuel — present it as a pre-check.",
            Schema.obj()) { _ ->
            val o = obd()
            val ready = o.readiness(); val read = o.allDtcs(ready = ready); val dtcs = read.list
            dev.semanti.scan.core.obd.Emission.check(ready, dtcs, read.unread).toMap() + mapOf("pendingCodes" to dtcs.filter { it.kind == Dtc.Kind.PENDING }.map { it.code }) })

        reg.add(ToolSpec("obd_o2_test", "O2 센서 시험 (Mode 05)",
            "Oxygen sensor monitor test results (mode 05) for older non-CAN vehicles: switch voltages and times per sensor. On CAN vehicles use obd_mode06 instead.",
            Schema.obj()) { _ -> obd().o2Tests() })

        reg.add(ToolSpec("custom_pid_read", "사용자 PID 읽기",
            "Read the user's custom PIDs (manufacturer DIDs or extra standard PIDs defined in the app with a byte formula). Optional ids to limit; empty = all.",
            Schema.obj("ids" to Schema.strList("Custom PID ids (empty = all)"))) { a ->
            @Suppress("UNCHECKED_CAST") val ids = (a["ids"] as? List<String>).orEmpty()
            host.customPids().filter { ids.isEmpty() || it.id in ids }.map { p ->
                mapOf("id" to p.id, "name" to p.name, "unit" to p.unit) + runCatching { mapOf("value" to Math.round(p.read(elm()) * 1000) / 1000.0) }.getOrElse { mapOf("error" to it.message) } } })

        reg.add(ToolSpec("battery_test", "배터리·시동·충전 시험",
            "Battery, starter and charging test. The tablet itself tells the user what to do, one step at a time, in big text and by voice (switch the engine off, wait, start it NOW, leave it idling), and moves on when it sees them do it in the voltage and RPM, so do not count seconds for them: just tell them to sit in the driver's seat and follow the tablet. " +
            "Returns resting voltage, minimum cranking voltage, cranking time and charging voltage with judgements, or why it could not finish. Returns pending=true when the user is still getting ready: call it again to get the result. Sends nothing to the car. " +
            "Without the tablet screen it only records for N seconds.",
            Schema.obj("seconds" to Schema.int("Only without the tablet screen: recording length in seconds", 5, 30))) { a ->
            host.batteryTest()?.let { return@ToolSpec it }
            val secs = ((a["seconds"] as? Number)?.toDouble() ?: 15.0).coerceIn(5.0, 30.0)
            dev.semanti.scan.core.obd.BatteryTest.analyze(dev.semanti.scan.core.obd.BatteryTest.record(elm(), secs)).toMap() })

        reg.add(ToolSpec("obd_supported_pids", "지원 PID",
            "List which standard mode 01 PIDs each ECU supports, with names for the ones this app can decode.",
            Schema.obj()) { _ ->
            obd().supportedPids(1).mapValues { (_, s) -> s.sorted().map { p -> Pids.of(p).takeIf { it.isNotEmpty() }?.let { d -> "%02X %s".format(p, d.joinToString("+") { it.key }) } ?: "%02X".format(p) } }
        })

        reg.add(ToolSpec("obd_read_pids", "실시간 데이터",
            "Read live standard PIDs. Give pid keys or hex (e.g. rpm, coolant, stft1, ltft1, 0C) or a preset name. samples>1 polls repeatedly and returns min/avg/max per PID. Available keys: " +
                Pids.ALL.joinToString(", ") { it.key } + ". Presets: " + Pids.PRESETS.keys.joinToString(", "),
            Schema.obj("pids" to Schema.strList("PID keys or hex"), "preset" to Schema.str("Preset name", Pids.PRESETS.keys.toList()),
                "samples" to Schema.int("How many polls (1-30)", 1, 30), "interval_ms" to Schema.int("Delay between polls", 0, 5000))) { a ->
            val o = obd(); val all = mutableListOf<PidValue>()
            // 묶음은 이 차의 엔진 종류에 맞는 항목으로(디젤에 연료 보정을 물으면 빈 결과만 와요)
            val kind = runCatching { o.engineKind() }.getOrDefault(dev.semanti.scan.core.obd.EngineKind.UNKNOWN)
            val keys = a["pids"].arr().map { it.toString() } + (a.str("preset")?.let { Pids.preset(it, kind) } ?: emptyList())
            val defs = keys.flatMap { Pids.findAll(it) }.distinct().ifEmpty { Pids.preset("공회전 점검", kind).mapNotNull { Pids.find(it) } }
            val samples = (a.int("samples") ?: 1).coerceIn(1, 30); val wait = (a.int("interval_ms") ?: 250).toLong()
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
            "Find diagnostic ECUs by sending TesterPresent (3E 00); read-only. range=brand asks the addresses that make is known to use, in its own transport: 11-bit (7E0), 29-bit (18DA10F1, 14DA11F1, 17FC0076, 1DD01630), extended addressing (BMW/MINI 6F112 = CAN 6F1 + ECU 12, Toyota 7502A) and VW-group TP 2.0 (20003 = unit 03, 2003-2012 cars). range=full also sweeps every diagnostic address (~1 min); use it for makes without address data. Pass the returned ecu string unchanged to the uds_* tools.",
            Schema.obj("range" to Schema.str("brand or full", listOf("brand", "full")))) { a ->
            val brand = host.status()["brand"]?.toString()?.let { b -> dev.semanti.scan.core.vehicle.Brand.entries.firstOrNull { it.label == b || it.name == b } }
            // 상용차는 통신 방식이 달라서 예전처럼 정해진 주소를, 승용차는 제조사에 맞는 길로
            val hints = EcuHints.forBrand(brand); val full = a.str("range") == "full"; val e = host.elm ?: throw ElmException("Adapter not connected")
            val hits = if (e.truck == null) uds().find(brand, sweep = full).hits else if (full) uds().sweep() else uds().scan(hints.map { it.tx }, { tx -> hints.firstOrNull { it.tx == tx }?.rxId ?: (tx + 8) })
            hits.map { mapOf("ecu" to it.tx, "rx" to it.rx, "guess" to (it.tx.toIntOrNull(16)?.let { t -> EcuHints.nameFor(t, brand) } ?: "?"), "reply" to it.response) }
        })

        reg.add(ToolSpec("uds_read_dtcs", "ECU 고장코드",
            "Read manufacturer DTCs from one ECU (e.g. ecu=7D1 for ABS on Hyundai/Kia; use the ecu string from ecu_scan or the scan report on other makes). Tries the methods that make uses (UDS 19 02, KWP 18/17/13, GMLAN A9). Returns code, failure-type byte and decoded status flags. Codes like 'BMW 480A12' or 'VAG 01314' are maker-native numbers, not P/C/B/U codes.",
            Schema.obj("ecu" to Schema.str("ECU address, hex (e.g. 7E0, 7D1, 18DA10F1, 6F112)"), "status_mask" to Schema.str("Hex status mask, default FF"),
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

        reg.add(ToolSpec("obd_clear_dtcs", "고장코드 소거 (표준)", 
            "Clear generic OBD codes, freeze frames and readiness (mode 04). The person must approve on the device screen within 60 s; vehicle speed must be 0. Ask the user first and explain readiness will reset.",
            Schema.obj("reason" to Schema.str("Why (shown on the approval card)")), risky = true) { a ->
            val o = obd()
            val speed = o.readPids(listOfNotNull(Pids.find("speed"))).firstOrNull()?.value
            val rpm = o.readPids(listOfNotNull(Pids.find("rpm"))).firstOrNull()?.value
            if (speed != null && speed > 0) throw SecurityException("차가 움직이는 중이라(차속 ${speed.toInt()}) 지울 수 없어요")
            val checks = listOf("차속 ${speed?.toInt() ?: "?"} km/h", if ((rpm ?: 0.0) > 0) "시동 켜짐 (끄고 IG ON 권장)" else "시동 꺼짐 · IG ON")
            if (!gate.request("표준 고장코드 소거", a.str("reason") ?: "AI 요청", checks, 60_000)) throw SecurityException("사람이 허용하지 않았어요")
            mapOf("cleared" to o.clearDtcs())
        })

        reg.add(ToolSpec("uds_clear_dtcs", "ECU 고장코드 소거",
            "Clear DTCs in one ECU (UDS 14 FFFFFF / KWP 14 FF00). Requires on-screen approval within 60 s and speed 0.",
            Schema.obj("ecu" to Schema.str("Request CAN id, hex"), "reason" to Schema.str("Why"), required = listOf("ecu")), risky = true) { a ->
            val speed = obd().readPids(listOfNotNull(Pids.find("speed"))).firstOrNull()?.value
            if (speed != null && speed > 0) throw SecurityException("차가 움직이는 중이라 지울 수 없어요")
            val ecu = a.str("ecu")!!
            val name = EcuHints.nameFor(ecu.toInt(16), host.elm?.maker) ?: "ECU $ecu"
            if (!gate.request("$name 고장코드 소거", a.str("reason") ?: "AI 요청", listOf("차속 ${speed?.toInt() ?: "?"} km/h"), 60_000)) throw SecurityException("사람이 허용하지 않았어요")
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
            "Record engine-bay or cabin sound with the device microphone and say what it sounds like. Start from verdict.findings: each has a title, why, suspected causes and how to confirm, with strength 뚜렷함 (clear) or 약함 (weak). " +
            "verdict.rhythm compares the beat with the crankshaft: oncePerCycle or a high spike with hitsPerCycle 1 = once per two crank turns (valve train or one cylinder), oncePerRev = crankshaft side, evenFiring = normal combustion. Belt squeal and air hiss come from the tone, not the beat. " +
            "Misfires are often not audible: use misfire counts and vibration for those. A verdict of even/none only means nothing was heard in this recording. peaks and orderPeaks are the raw numbers; an engine order in 'match' is a normal harmonic, not a fault. RPM is read during the recording and time-aligned. Ask the user to hold the device near the noise with the engine idling.",
            Schema.obj("seconds" to Schema.int("Recording length 4-12 s (default 8; the beat needs several engine cycles)", 4, 12), "with_rpm" to Schema.bool("Also read RPM/speed (default true)"),
                "situation" to Schema.str("What the car is doing: idle (default) / rev / drive / brake / steering", listOf("idle", "rev", "drive", "brake", "steering")))) { a ->
            host.nvhCapture((a.int("seconds") ?: 8).toDouble(), a.bool("with_rpm") ?: true, a.str("situation") ?: "idle") ?: throw ElmException("이 기기에서는 녹음을 쓸 수 없어요 (마이크 권한을 확인해 주세요)")
        })

        reg.add(ToolSpec("nvh_compare", "소리 기준 비교",
            "Compare the most recent nvh_capture recording with a saved baseline recording of the same car (e.g. recorded when it was fine, or right after a repair). " +
            "Calibration-free: band shapes are normalised so mic gain and distance cancel out; lists frequency bands that got louder. Same mic + similar RPM/speed gives the best result.",
            Schema.obj("baseline" to Schema.str("Baseline label (empty = latest)"))) { a ->
            host.soundCompare(a.str("baseline")) ?: throw IllegalStateException("비교할 기준 녹음이나 방금 녹음이 없어요. 앱 › 소리 분석에서 기준을 저장해 주세요")
        })

        reg.add(ToolSpec("guided_capture", "안내 녹음 (시동·공회전·주행 소리/떨림)",
            "Use this for noise, shake or vibration complaints (e.g. 'shakes when starting'). It shows the user step-by-step instructions on the tablet " +
            "(where to place the device) and waits until they press start. Then the tablet says what to do and when ('start the engine now', 'raise it slowly to 2,500 rpm'), waits until it sees or hears them do it, and records sound, " +
            "accelerometer vibration and live RPM together. sound.verdict.findings says what the noise is closest to (same fields as nvh_capture). Do not count seconds for them. Returns pending=true when the user is still getting ready: call it again with the same situation to get the result. situation=start also returns the start-up RPM profile (crank time, flare, idle settle/swing). " +
            "Add 'extra_steps' for car-specific advice (short Korean sentences). drive/brake need a passenger to hold the tablet. Returns cancelled=true if the user cancels.",
            Schema.obj("situation" to Schema.str("start / idle / rev / drive / brake / steering / custom", dev.semanti.scan.core.nvh.GuidePresets.SITUATIONS),
                "extra_steps" to Schema.strList("Extra instructions to show (Korean, short)"),
                "seconds" to Schema.int("Recording length 4-12 s (default per situation)", 4, 12),
                "vibration" to Schema.bool("Also record vibration (default: start/idle/drive/brake)"),
                required = listOf("situation"))) { a ->
            val extra = (a["extra_steps"] as? List<*>)?.mapNotNull { it as? String } ?: emptyList()
            val req = dev.semanti.scan.core.nvh.GuidePresets.build(a.str("situation") ?: "custom", extra, null, a.int("seconds")?.toDouble(), true, a.bool("vibration"))
            host.guidedCapture(req) ?: throw IllegalStateException("이 기기에서는 안내 녹음을 쓸 수 없어요")
        })

        reg.add(ToolSpec("vibration_capture", "진동 분석 (가속도 센서)",
            "Measure vibration with the phone/tablet accelerometer (no gyroscope needed) while it lies firmly on the seat, steering wheel or body, and match peaks to engine/wheel orders using live RPM/speed. " +
            "Sensor rate varies by device (usually 100–500 Hz), so this covers low-frequency shakes (about 5–200 Hz). Returns an error if the device has no usable accelerometer.",
            Schema.obj("seconds" to Schema.int("2-20 s", 2, 20))) { a ->
            host.vibrationCapture((a.int("seconds") ?: 8).toDouble()) ?: throw IllegalStateException("이 기기에서는 진동 센서를 쓸 수 없어요")
        })

        reg.add(ToolSpec("adapter_log", "통신 기록",
            "Show the last raw ELM327 traffic lines (commands and replies) for debugging odd results.",
            Schema.obj("lines" to Schema.int("How many lines (max 200)", 1, 200))) { a -> dev.semanti.scan.core.agent.Outgoing.cleanLog(elm().log.tail((a.int("lines") ?: 40).coerceIn(1, 200))) })

        return reg
    }
}

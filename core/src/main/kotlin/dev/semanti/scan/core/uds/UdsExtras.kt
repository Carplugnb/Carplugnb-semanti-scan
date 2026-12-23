package dev.semanti.scan.core.uds

import dev.semanti.scan.core.obd.Dtc

/**
 * 스캐너의 "ECU 정보"와 "고장코드 상세"에 쓰는 표준 UDS 읽기.
 * 전부 읽기 전용(22, 19 04, 19 06)이라 안전 목록 안에 있어요.
 */
object UdsExtras {
    /** ISO 14229-1 표준 식별자(DID). 제조사마다 채우는 항목은 달라요. */
    val IDENT_DIDS = linkedMapOf(
        0xF187 to "부품 번호", 0xF18A to "공급사", 0xF18B to "제조일", 0xF18C to "ECU 일련번호",
        0xF189 to "소프트웨어 버전", 0xF191 to "하드웨어 번호", 0xF193 to "하드웨어 버전", 0xF195 to "소프트웨어 버전(공급사)",
        0xF197 to "시스템 이름", 0xF190 to "VIN", 0xF1A0 to "제조사 정보",
    )

    fun ascii(d: ByteArray): String = d.map { it.toInt() and 0xFF }.filter { it in 0x20..0x7E }.map { it.toChar() }.joinToString("").trim()

    /** ECU 하나의 식별 정보. 대답하지 않는 항목은 빼요. */
    fun ident(uds: UdsService, tx: String): List<Map<String, Any?>> = IDENT_DIDS.mapNotNull { (did, name) ->
        val r = runCatching { uds.request(tx, "22%04X".format(did)) }.getOrNull() ?: return@mapNotNull null
        val raw = r.data?.takeIf { r.positive && it.size > 3 } ?: return@mapNotNull null
        val body = raw.copyOfRange(3, raw.size)
        val text = ascii(body)
        mapOf("did" to "%04X".format(did), "name" to name,
            "value" to (if (text.length >= body.size / 2 && text.isNotEmpty()) text else body.joinToString(" ") { "%02X".format(it) }))
    }

    /** 제어기가 스스로 적어 둔 시스템 이름(F197 등)으로 무슨 제어기인지 */
    private val KINDS = listOf(
        "에어백" to "SRS|AIR ?BAG|\\bACU\\b|\\bORC\\b|\\bSDM\\b|\\bRCM\\b", "전동 조향" to "\\bC?-?EPS\\b|STEER|MDPS", "ABS" to "\\bABS\\d*\\b|\\bESC\\d*\\b|\\bESP\\d*\\b|\\bVDC\\b|\\bVSC\\b|\\bVSA\\b|BRAKE|IBOOST|\\bEBCM\\b", "계기판" to "CLUSTER|KOMBI|\\bIPC?K?\\b|METER|\\bIC\\b",
        "바디" to "\\bBCM\\b|\\bBDC\\b|BODY|\\bVDC-?L?\\b", "공조" to "HVAC|CLIMATE|AIR ?CON|\\bATC\\b|\\bACC?U\\b|A/C", "구동 배터리" to "\\bBMS\\b|BATT|\\bBMU\\b|\\bBECM\\b|\\bBPCM\\b", "충전기" to "\\bOBC\\b|CHARG|\\bCCU\\b", "DC-DC 변환기" to "DC-?/?DC",
        "구동 모터" to "\\bMCU\\b|INVERT|MOTOR|\\bPEU\\b|\\bIPU\\b", "변속기" to "\\bTCU\\b|\\bTCM\\b|TRANSM|\\bDCT\\b|\\bCVT\\b|GEARBOX", "차량 제어" to "\\bVCU\\b|\\bHCU\\b|\\bPDCM\\b", "엔진" to "\\bECM\\b|\\bPCM\\b|\\bEMS\\b|ENGINE|\\bDME\\b|\\bDDE\\b",
        "전방 레이더" to "RADAR|\\bACC\\b|\\bMRR\\b|\\bFRM\\b", "전방 카메라" to "CAMERA|\\bLDWS?\\b|\\bMPC\\b|\\bFCM\\b|\\bLKAS?\\b", "주차 보조" to "PARK|\\bPAS\\b|\\bPDC\\b|\\bAVM\\b|\\bAPA\\b", "게이트웨이" to "GATEWAY|\\bC?GW\\b", "텔레매틱스" to "T-?BOX|TELEMAT|\\bTCAM\\b", "스마트키" to "PEPS|KEYLESS|\\bSMK\\b|\\bKESSY\\b|\\bIMMO",
        "타이어 공기압" to "TPMS|TYRE|TIRE", "사륜구동" to "\\bAWD\\b|\\b4WD\\b|\\bTOD\\b", "오디오 화면" to "INFOTAIN|\\bIVI\\b|\\bHUT?\\b|RADIO|AUDIO|MULTIMEDIA|\\bNAVI", "시트" to "SEAT", "도어" to "DOOR|\\bDDM\\b|\\bPDM\\b", "전조등" to "HEADL|\\bAFS\\b|\\bLAMP", "주차 브레이크" to "\\bEPB\\b",
    ).map { it.first to Regex(it.second) }
    fun kindOf(text: String): String? = text.uppercase().replace('_', ' ').let { t -> KINDS.firstOrNull { it.second.containsMatchIn(t) }?.first }

    /** 목록에 없는 제어기의 이름: 제어기에 시스템 이름을 물어서 정해요. 못 알아내면 null */
    fun nameOf(uds: UdsService, tx: String): String? {
        if (Route.of(tx) == Route.TP20) {
            val d = runCatching { uds.request(tx, "1A9B") }.getOrNull()?.data ?: return null
            // 5A 9B 부품번호(12) 버전(4) … 부품 이름. 글자가 이어지는 토막 가운데 뒤쪽 것이 이름이에요
            val runs = Regex("[\\x20-\\x7E]{4,}").findAll(d.drop(2).map { (it.toInt() and 0xFF).toChar() }.joinToString("")).map { it.value.trim() }.filter { it.length >= 3 }.toList()
            val part = if (runs.size > 1) runs.drop(1).joinToString(" ") else runs.firstOrNull()?.drop(16)?.trim().orEmpty()
            return Tp20.nameOf(part) ?: part.takeIf { it.any(Char::isLetter) }?.replace(Regex("\\s+"), " ")?.take(24)
        }
        for (did in listOf("22F197", "22F187")) {
            val r = runCatching { uds.request(tx, did) }.getOrNull() ?: return null
            if (!r.positive && r.nrc == null) return null
            val t = r.data?.takeIf { it.size > 3 }?.let { ascii(it.copyOfRange(3, it.size)) }?.takeIf { x -> x.length >= 3 && x.any(Char::isLetter) } ?: continue
            kindOf(t)?.let { return it }
            if (did == "22F197") return t.take(24)
        }
        return null
    }

    private fun dtcHex(code: String, ftb: String?): String {
        val (hi, lo) = Dtc.encode(code)
        return "%02X%02X%s".format(hi, lo, (ftb ?: "00").padStart(2, '0'))
    }

    /**
     * 고장 시점 스냅샷(19 04 DTC FF) — 코드가 생길 때 ECU가 찍어 둔 값.
     * 안의 DID 길이는 제조사 자료가 있어야 정확히 나눠요. 하나짜리 레코드는 DID+값으로, 나머지는 원본으로 돌려줘요.
     */
    fun snapshot(uds: UdsService, tx: String, code: String, ftb: String?): Map<String, Any?> {
        if (code.startsWith("SPN")) return mapOf("ok" to false, "reason" to "상용차(SPN) 코드는 이 방식으로 읽지 않아요")
        if (MakerCode.of(code) != null) return mapOf("ok" to false, "reason" to "제조사 고유 번호라 고장 시점 값을 읽는 방법이 달라요")
        val r = uds.request(tx, "1904" + dtcHex(code, ftb) + "FF")
        val d = r.data?.map { it.toInt() and 0xFF } ?: return mapOf("ok" to false, "reason" to (r.nrc?.let { UdsResponse.nrcName(it) } ?: r.note))
        // 59 04 DTC(3) 상태 [레코드번호 식별자개수 DID(2) 데이터…]…
        val recs = mutableListOf<Map<String, Any?>>()
        if (d.size > 6) {
            val rest = d.drop(6)
            val n = rest.getOrNull(1) ?: 0
            if (n == 1 && rest.size >= 4) recs += mapOf("record" to "%02X".format(rest[0]), "did" to "%02X%02X".format(rest[2], rest[3]),
                "data" to rest.drop(4).joinToString(" ") { "%02X".format(it) }, "ascii" to ascii(rest.drop(4).map { it.toByte() }.toByteArray()).takeIf { it.length >= 4 })
            else recs += mapOf("record" to "%02X".format(rest[0]), "identifiers" to n, "raw" to rest.drop(2).joinToString(" ") { "%02X".format(it) })
        }
        return mapOf("ok" to true, "status" to d.getOrNull(5)?.let { "%02X".format(it) }, "records" to recs,
            "note" to if (recs.isEmpty()) "저장된 스냅샷이 없어요" else "DID 뜻·길이는 제조사마다 달라요")
    }

    /**
     * 확장 데이터(19 06 DTC FF) — 보통 발생 횟수·에이징 카운터 같은 숫자.
     * 레코드 번호가 1,2,3… 순서로 1바이트씩이면 그렇게 나눠요. 레코드 뜻은 제조사마다 달라요.
     */
    fun extended(uds: UdsService, tx: String, code: String, ftb: String?): Map<String, Any?> {
        if (code.startsWith("SPN")) return mapOf("ok" to false, "reason" to "상용차(SPN) 코드는 이 방식으로 읽지 않아요")
        if (MakerCode.of(code) != null) return mapOf("ok" to false, "reason" to "제조사 고유 번호라 발생 횟수를 읽는 방법이 달라요")
        val r = uds.request(tx, "1906" + dtcHex(code, ftb) + "FF")
        val d = r.data?.map { it.toInt() and 0xFF } ?: return mapOf("ok" to false, "reason" to (r.nrc?.let { UdsResponse.nrcName(it) } ?: r.note))
        val rest = d.drop(6)
        val pairs = rest.chunked(2)
        val split = pairs.all { it.size == 2 } && pairs.mapIndexed { i, p -> p[0] == i + 1 }.all { it } && pairs.isNotEmpty()
        return mapOf("ok" to true, "status" to d.getOrNull(5)?.let { "%02X".format(it) },
            "records" to if (split) pairs.map { mapOf("record" to "%02X".format(it[0]), "value" to it[1]) } else emptyList(),
            "raw" to rest.joinToString(" ") { "%02X".format(it) },
            "note" to "레코드 01 은 많은 차에서 발생 횟수예요. 정확한 뜻은 제조사 자료 기준이에요.")
    }
}

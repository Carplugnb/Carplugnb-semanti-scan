package dev.semanti.scan.core.obd

/** 약어 사전(지스캔 유틸리티): 센서데이터·고장코드·정비지침서에서 자주 보는 약어 */
object Abbrev {
    data class Entry(val abbr: String, val full: String, val ko: String)
    private fun e(a: String, f: String, k: String) = Entry(a, f, k)
    val ALL = listOf(
        e("AAF", "Ambient Air Flap", "외기 유입 플랩"), e("ABS", "Anti-lock Brake System", "잠김 방지 브레이크"),
        e("ACU", "Airbag Control Unit", "에어백 제어기"), e("AFS", "Air Flow Sensor", "공기유량센서(현대·기아 표기)"),
        e("APS", "Accelerator Position Sensor", "가속 페달 위치센서"), e("ATF", "Automatic Transmission Fluid", "자동변속기 오일"),
        e("BARO", "Barometric Pressure", "대기압"), e("BCM", "Body Control Module", "바디 제어기"),
        e("BMS", "Battery Management System", "고전압 배터리 관리 제어기"), e("BPS", "Brake Pressure Sensor", "브레이크 압력센서"),
        e("CAN", "Controller Area Network", "차량 통신망"), e("CKP", "Crankshaft Position Sensor", "크랭크축 위치센서"),
        e("CMP", "Camshaft Position Sensor", "캠축 위치센서"), e("CRDI", "Common Rail Direct Injection", "커먼레일 디젤 직분사"),
        e("CVVT", "Continuously Variable Valve Timing", "연속 가변 밸브 타이밍"), e("DOC", "Diesel Oxidation Catalyst", "디젤 산화 촉매"),
        e("DPF", "Diesel Particulate Filter", "매연 저감 필터"), e("DTC", "Diagnostic Trouble Code", "고장코드"),
        e("EBD", "Electronic Brake-force Distribution", "전자식 제동력 분배"), e("ECM", "Engine Control Module", "엔진 제어기"),
        e("ECT", "Engine Coolant Temperature", "냉각수 온도"), e("EGR", "Exhaust Gas Recirculation", "배기가스 재순환"),
        e("EGT", "Exhaust Gas Temperature", "배기가스 온도"), e("EOT", "Engine Oil Temperature", "엔진 오일 온도"),
        e("EPB", "Electronic Parking Brake", "전자식 주차 브레이크"), e("ESC", "Electronic Stability Control", "차체 자세 제어"),
        e("ETC", "Electronic Throttle Control", "전자식 스로틀"), e("EVAP", "Evaporative Emission", "증발가스 제어"),
        e("FRP", "Fuel Rail Pressure", "연료 레일 압력"), e("FTB", "Failure Type Byte", "고장 유형(코드 뒤 두 자리)"),
        e("GDI", "Gasoline Direct Injection", "가솔린 직분사"), e("HCU", "Hybrid Control Unit", "하이브리드 제어기"),
        e("HO2S", "Heated Oxygen Sensor", "가열식 산소센서"), e("HPFP", "High Pressure Fuel Pump", "고압 연료펌프"),
        e("HSG", "Hybrid Starter Generator", "하이브리드 시동 발전기"), e("IAT", "Intake Air Temperature", "흡기 온도"),
        e("IG", "Ignition", "점화(키 ON)"), e("IGPM", "Integrated Gateway & Power control Module", "통합 게이트웨이·전원 제어기"),
        e("IPM", "Intelligent Power Module", "통합 전원 제어기"), e("ISC", "Idle Speed Control", "공회전 속도 제어"),
        e("KOEO", "Key On Engine Off", "키 ON · 시동 꺼짐"), e("KOER", "Key On Engine Running", "시동 걸린 상태"),
        e("LDC", "Low voltage DC-DC Converter", "저전압 직류 변환기"), e("LIN", "Local Interconnect Network", "저속 통신망"),
        e("LNT", "Lean NOx Trap", "질소산화물 흡장 촉매"), e("LPFP", "Low Pressure Fuel Pump", "저압 연료펌프"),
        e("LTFT", "Long Term Fuel Trim", "장기 연료 보정"), e("MAF", "Mass Air Flow", "공기유량센서"),
        e("MAP", "Manifold Absolute Pressure", "흡기 다기관 절대압력"), e("MCU", "Motor Control Unit", "구동 모터 제어기"),
        e("MDPS", "Motor Driven Power Steering", "전동식 조향"), e("MIL", "Malfunction Indicator Lamp", "엔진 경고등"),
        e("MPI", "Multi Point Injection", "포트 분사"), e("NOx", "Nitrogen Oxides", "질소산화물"),
        e("O2S", "Oxygen Sensor", "산소센서"), e("OBC", "On-Board Charger", "완속 충전기"),
        e("OCV", "Oil Control Valve", "오일 컨트롤 밸브(CVVT)"), e("PCM", "Powertrain Control Module", "엔진·변속기 통합 제어기"),
        e("PCSV", "Purge Control Solenoid Valve", "퍼지 컨트롤 솔레노이드 밸브"), e("PID", "Parameter ID", "센서데이터 항목 번호"),
        e("PWM", "Pulse Width Modulation", "펄스폭 변조(듀티 제어)"), e("SAS", "Steering Angle Sensor", "조향각 센서"),
        e("SCR", "Selective Catalytic Reduction", "요소수 촉매(선택적 환원)"), e("SRS", "Supplemental Restraint System", "에어백 시스템"),
        e("STFT", "Short Term Fuel Trim", "단기 연료 보정"), e("TCM", "Transmission Control Module", "변속기 제어기"),
        e("TCS", "Traction Control System", "구동력 제어"), e("TPMS", "Tire Pressure Monitoring System", "타이어 공기압 경보"),
        e("TPS", "Throttle Position Sensor", "스로틀 위치센서"), e("VCU", "Vehicle Control Unit", "차량 통합 제어기(EV·HEV)"),
        e("VDC", "Vehicle Dynamic Control", "차체 자세 제어(구 명칭)"), e("VGT", "Variable Geometry Turbo", "가변 형상 터보"),
        e("VIN", "Vehicle Identification Number", "차대번호"), e("VVT", "Variable Valve Timing", "가변 밸브 타이밍"),
        e("WOT", "Wide Open Throttle", "스로틀 전개"), e("YRS", "Yaw Rate Sensor", "요레이트 센서"),
    )
    fun search(q: String): List<Entry> {
        val s = q.trim()
        if (s.isEmpty()) return ALL
        return ALL.filter { it.abbr.contains(s, true) || it.full.contains(s, true) || it.ko.contains(s) }
            .sortedBy { if (it.abbr.equals(s, true)) 0 else if (it.abbr.startsWith(s, true)) 1 else 2 }
    }
}

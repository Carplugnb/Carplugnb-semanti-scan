package dev.semanti.scan.core.obd

/**
 * 시스템을 파워트레인 · 샤시 · 바디 · 네트워크로 나눠요(지스캔 전체 고장진단처럼 색으로 구분하려고).
 * 이름과 주소로 판단해요. 고장코드 첫 글자(P·C·B·U)와 같은 묶음이에요.
 */
enum class SystemGroup(val label: String, val letter: Char) {
    POWERTRAIN("파워트레인", 'P'), CHASSIS("샤시", 'C'), BODY("바디", 'B'), NETWORK("네트워크·기타", 'U');

    companion object {
        private val PT = Regex("엔진|변속기|미션|하이브리드|VCU|모터|MCU|BMS|배터리|OBC|충전|EV|연료|DPF|OBD", RegexOption.IGNORE_CASE)
        private val CH = Regex("ABS|ESC|ESP|VSC|EBCM|조향|MDPS|서스|레이더|SCC|주행 보조|주차 보조|TPMS|타이어|EPB|브레이크|4WD|사륜", RegexOption.IGNORE_CASE)
        private val BD = Regex("BCM|바디|계기판|IPC|공조|HVAC|스마트키|IGPM|정션|에어백|SRS|SDM|오디오|도어|시트|UCH|램프|와이퍼|전장", RegexOption.IGNORE_CASE)
        fun of(name: String, tx: String = ""): SystemGroup = when {
            BD.containsMatchIn(name) -> BODY
            CH.containsMatchIn(name) -> CHASSIS
            PT.containsMatchIn(name) -> POWERTRAIN
            tx.uppercase() in setOf("7E0", "7E1", "7E2", "7E3", "7E4", "7E5", "7E8") -> POWERTRAIN
            else -> NETWORK
        }
        fun ofCode(code: String): SystemGroup = when (code.firstOrNull()?.uppercaseChar()) { 'P' -> POWERTRAIN; 'C' -> CHASSIS; 'B' -> BODY; else -> NETWORK }
    }
}

package dev.semanti.scan.core.obd

/**
 * 시스템을 파워트레인 · 샤시 · 바디 · 네트워크로 나눠요(색으로 구분하려고).
 * 이름과 주소로 판단해요. 고장코드 첫 글자(P·C·B·U)와 같은 묶음이에요.
 */
enum class SystemGroup(val label: String, val letter: Char) {
    POWERTRAIN("파워트레인", 'P'), CHASSIS("샤시", 'C'), BODY("바디", 'B'), NETWORK("네트워크·기타", 'U');

    companion object {
        private val PT = Regex("엔진|변속기|미션|하이브리드|VCU|모터|MCU|BMS|배터리|OBC|충전|EV|연료|DPF|SCR|후처리|NOx|터보|리타더|배기|OBD", RegexOption.IGNORE_CASE)
        private val CH = Regex("ABS|EBS|ESC|ESP|VSC|EBCM|조향|MDPS|서스|레이더|SCC|AEBS|주행 보조|주차 보조|TPMS|타이어|EPB|브레이크|제동|구동축|조향축|섀시|4WD|사륜", RegexOption.IGNORE_CASE)
        private val BD = Regex("BCM|바디|ETACS|계기판|IPC|공조|에어컨|HVAC|스마트키|IGPM|정션|에어백|SRS|SDM|오디오|도어|시트|UCH|램프|와이퍼|전장|캡 |운행기록계", RegexOption.IGNORE_CASE)
        /** 상용차 코드는 번호로 갈라요: 통신 끊김은 네트워크, 브레이크·공기압은 섀시, 나머지는 엔진 쪽 */
        private fun ofSpn(code: String): SystemGroup = (dev.semanti.scan.core.j1939.SpnText.of(code)?.first ?: 0).let { s ->
            if (s in 2000..2255 || s in setOf(639, 625, 1231, 1235, 1668)) NETWORK else if (s in setOf(46, 70, 117, 118, 521, 561, 563, 597, 904, 1086, 1087, 1088, 1121)) CHASSIS else POWERTRAIN }
        fun of(name: String, tx: String = ""): SystemGroup = when {
            BD.containsMatchIn(name) -> BODY
            CH.containsMatchIn(name) -> CHASSIS
            PT.containsMatchIn(name) -> POWERTRAIN
            tx.uppercase() in setOf("7E0", "7E1", "7E2", "7E3", "7E4", "7E5", "7E8") -> POWERTRAIN
            else -> NETWORK
        }
        fun ofCode(code: String): SystemGroup = if (code.startsWith("SPN")) ofSpn(code) else when (code.firstOrNull()?.uppercaseChar()) { 'P' -> POWERTRAIN; 'C' -> CHASSIS; 'B' -> BODY; else -> NETWORK }
    }
}

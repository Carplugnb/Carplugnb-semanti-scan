package dev.semanti.scan.core.uds

/**
 * 제어기에 닿는 길. 요청 주소의 글자 모양만 보고 알 수 있게 정했어요. 주소는 모두 16진수라 숫자로도 담을 수 있어요.
 *  - "7E0"       11비트 CAN
 *  - "18DA10F1"  29비트 CAN
 *  - "6F112"     확장 주소. CAN ID 6F1 로 보내고 첫 바이트에 제어기 번호(12)를 적어요 — BMW·미니의 전 제어기, 토요타 "7502A" 처럼 게이트웨이 뒤에 있는 제어기
 *  - "20001"     폭스바겐 그룹 TP 2.0(대략 2003~2012년 차). 끝 두 자리가 제어기 번호예요
 */
enum class Route { CAN11, CAN29, EXT, TP20;
    companion object {
        fun of(tx: String): Route = when {
            tx.length == 8 -> CAN29
            tx.length == 5 && tx.startsWith("200") -> TP20
            tx.length == 5 -> EXT
            else -> CAN11
        }

        /** 제조사가 따로 정하지 않았을 때의 응답 주소 */
        fun rxOf(tx: String): String {
            val t = tx.uppercase()
            return when (of(t)) {
                CAN29 -> when {
                    t.startsWith("17FC") -> "17FE" + t.substring(4)                                                    // 폭스바겐 그룹 전기차
                    t.startsWith("1DD0") -> "%08X".format(0x1C000E80 or (t.substring(4).toInt(16) shl 13))              // 볼보·폴스타 (2015~)
                    else -> t.substring(0, 4) + t.substring(6, 8) + t.substring(4, 6)                                  // 18DA[대상][진단기] ↔ 18DA[진단기][대상]
                }
                EXT -> if (t.startsWith("6F1")) "6" + t.substring(3) else "%03X".format(t.substring(0, 3).toInt(16) + 8)
                TP20 -> "300"
                CAN11 -> "%03X".format(t.toInt(16) + 8)
            }
        }

        /** 확장 주소에서 CAN ID 를 뗀 제어기 번호 */
        fun node(tx: String): Int = tx.takeLast(2).toInt(16)

        /** 화면에 적을 짧은 주소 */
        fun shown(tx: String): String = when (of(tx)) {
            CAN29 -> if (tx.startsWith("17FC") || tx.startsWith("1DD0")) tx.takeLast(if (tx.startsWith("1DD0")) 4 else 2) else tx.substring(4, 6)
            EXT, TP20 -> tx.takeLast(2)
            CAN11 -> tx
        }
    }
}

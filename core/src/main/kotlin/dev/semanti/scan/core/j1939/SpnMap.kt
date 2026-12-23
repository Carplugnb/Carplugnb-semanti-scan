package dev.semanti.scan.core.j1939

/**
 * 상용차 코드(SPN+FMI)와 뜻이 같은 승용차 표준 코드(P·U 코드). 정비 지식·점검 순서가 P 코드로 정리돼 있어서,
 * 같은 부품의 같은 고장이면 그 지식을 이어 써요. 뜻이 정확히 맞지 않는 것은 넣지 않았어요(예: SPN 636 은 차마다 캠이기도 크랭크이기도 해요).
 */
object SpnMap {
    // FMI 묶음: H 회로 전압 높음(3) · L 회로 전압 낮음(4) · R 값이 이상함(2·8·10·13·20·21) · O 단선·전류(5·6) · + 너무 높음(0·15·16) · - 너무 낮음(1·17·18) · * 아무거나
    private fun group(f: Int): Char = when (f) { 3 -> 'H'; 4 -> 'L'; 2, 8, 10, 13, 20, 21 -> 'R'; 5, 6 -> 'O'; 0, 15, 16 -> '+'; 1, 17, 18 -> '-'; else -> '?' }
    private fun m(s: String): Map<Char, String> = s.split(' ').associate { it[0] to it.substring(1) }

    private val MAP: Map<Int, Map<Char, String>> = mapOf(
        100 to m("HP0523 LP0522 RP0521 OP0520 -P0524"), 110 to m("+P0217 HP0118 LP0117 RP0116 -P0128"), 111 to m("-P2560"),
        102 to m("+P0234 -P0299 HP0238 LP0237 RP0236"), 1127 to m("+P0234 -P0299 HP0238 LP0237 RP0236"), 105 to m("HP0113 LP0112 RP0111 OP0110"), 2630 to m("HP007D LP007C RP007B OP007A"),
        108 to m("HP2229 LP2228 RP2227 OP2226"), 132 to m("HP0103 LP0102 RP0101 OP0100"), 171 to m("HP0073 LP0072 RP0071 OP0070"), 174 to m("HP0183 LP0182 RP0181 OP0180"), 175 to m("HP0198 LP0197 RP0196 OP0195"),
        91 to m("HP2123 LP2122 RP2121 OP2120"), 29 to m("HP2128 LP2127 RP2126 OP2125"), 190 to m("+P0219"), 84 to m("RP0501 *P0500"),
        157 to m("+P0088 -P0087 HP0193 LP0192 RP0191 OP0190"), 1347 to m("HP0004 LP0003 OP0001 *P0002"), 97 to m("+P2269 HP2267 LP2266 RP2265 OP2264 *P2269"),
        651 to m("*P0201"), 652 to m("*P0202"), 653 to m("*P0203"), 654 to m("*P0204"), 655 to m("*P0205"), 656 to m("*P0206"), 657 to m("*P0207"), 658 to m("*P0208"),
        1322 to m("*P0300"), 1323 to m("*P0301"), 1324 to m("*P0302"), 1325 to m("*P0303"), 1326 to m("*P0304"), 1327 to m("*P0305"), 1328 to m("*P0306"),
        27 to m("HP0406 LP0405 *P0404"), 2791 to m("OP0403 HP0403 LP0403 *P0404"), 2659 to m("-P0401 +P0402"), 641 to m("*P0045"), 2795 to m("*P2563"), 1209 to m("HP0473 LP0472 RP0471 OP0470"),
        1761 to m("-P203F HP203D LP203C RP203B OP203A"), 3031 to m("HP205D LP205C RP205B OP205A"), 3364 to m("*P207F"), 3516 to m("*P207F"), 3521 to m("*P207F"), 4094 to m("*P207F"), 4096 to m("*P203F"),
        3361 to m("*P2047"), 5394 to m("*P2047"), 4334 to m("-P20E8 +P20E9 HP204D LP204C RP204B OP204A"), 4364 to m("*P20EE"), 4792 to m("*P20EE"),
        3216 to m("HP2203 LP2202 OP2200 *P2201"), 3226 to m("HP22A1 LP22A0 OP229E *P229F"), 3251 to m("+P2463 HP2455 LP2454 RP2453 OP2452"), 3719 to m("+P2463"), 3720 to m("+P242F"), 5397 to m("*P2459"), 5298 to m("*P0420"),
        4765 to m("HP0546 LP0545 RP2080 OP0544"), 3242 to m("HP2033 LP2032 RP2084 OP2031"), 3246 to m("HP242D LP242C RP242B OP242A"),
        167 to m("+P0563 HP0563 -P0562 LP0562"), 168 to m("+P0563 HP0563 -P0562 LP0562"), 1079 to m("*P0641"), 1080 to m("*P0651"), 3509 to m("*P0641"), 3510 to m("*P0651"), 1485 to m("*P0685"),
        629 to m("*P0606"), 628 to m("*P0601"), 677 to m("*P0615"), 676 to m("*P0670"), 647 to m("*P0480"), 597 to m("*P0571"), 598 to m("*P0704"),
        639 to m("*U0001"), 2000 to m("*U0100"), 2003 to m("*U0101"), 2011 to m("*U0121"), 2023 to m("*U0155"), 2033 to m("*U0140"),
    )

    /** 뜻이 같은 P·U 코드. 없으면 null */
    fun toP(spn: Int, fmi: Int?): String? = MAP[spn]?.let { m -> (fmi?.let { m[group(it)] }) ?: m['*'] }

    /** 정비 지식을 찾을 때 쓸 코드: 상용차 코드면 같은 뜻의 P 코드, 승용차 코드는 그대로 */
    fun alias(code: String): String = SpnText.of(code)?.let { (s, f) -> toP(s, f) } ?: code
    fun all(): List<Triple<Int, Char, String>> = MAP.flatMap { (s, m) -> m.map { (g, p) -> Triple(s, g, p) } }
}

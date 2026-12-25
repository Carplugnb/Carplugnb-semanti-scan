package dev.semanti.scan.core.tesla

import dev.semanti.scan.core.diag.Need
import dev.semanti.scan.core.diag.ReadOut
import dev.semanti.scan.core.diag.Row
import dev.semanti.scan.core.obd.SensorDiagnosis.Level

/** "셀 차이 괜찮아?" "공기압 얼마야?" 처럼 물으면 이미 들은 값에서 그 묶음만 골라 답해요. 새로 묻거나 보내는 것은 없어요 */
object TeslaAsk {
    private val WORDS = listOf(
        TeslaItems.WHEEL to listOf("타이어", "공기압", "바람", "디스크 온도", "브레이크액", "브레이크 온도"),
        TeslaItems.LOW to listOf("12v", "16v", "저전압", "보조배터리", "보조 배터리", "dc-dc", "dcdc", "컨버터"),
        TeslaItems.CHARGE to listOf("충전기", "충전 상태", "충전 전류", "충전 속도", "완속", "급속", "충전구", "충전 중"),
        TeslaItems.BATTERY to listOf("배터리", "셀", "절연", "soh", "건강", "용량", "릴레이", "주행가능", "충전량", "몇 퍼", "몇퍼", "회생", "인터락"),
        TeslaItems.HEAT to listOf("냉각", "온도", "에어컨", "압축기", "히터", "라디에이터"), TeslaItems.MOTOR to listOf("모터", "인버터"),
        TeslaItems.DRIVE to listOf("속도", "누적", "몇 키로", "몇 km", "주행거리"), TeslaItems.BODY to listOf("잠금", "잠겨", "잠겼", "문 열", "문이", "트렁크", "감시"), TeslaItems.CAR to listOf("차대번호", "vin", "업데이트", "소프트웨어"))
    private val ALERT = Regex("(?<![A-Za-z0-9])([A-Za-z0-9]{2,7})[_ ]?[aA](\\d{1,3})(?!\\d)")

    /** 글 속의 경고 번호("bms a35", "BMS_a035") */
    fun codes(text: String): List<String> = ALERT.findAll(text).mapNotNull { m -> TeslaCheck.alertOf(m.groupValues[1] + "_a" + m.groupValues[2].padStart(3, '0'))?.code }.distinct().toList()
    fun groups(q: String): Set<String> { val t = q.lowercase(); return WORDS.filter { (_, w) -> w.any { it in t } }.map { it.first }.toSet() }

    /** 답할 것이 없으면 null(값을 묻는 말이 아니에요). 아직 아무것도 안 들었으면 [ReadOut.rows] 가 비어요 */
    fun read(q: String, need: Need?, s: TeslaSnap): ReadOut? {
        val g = groups(q).toMutableSet(); if (need == Need.BATTERY && g.none { it in setOf(TeslaItems.LOW, TeslaItems.CHARGE) }) g += TeslaItems.BATTERY; if (need == Need.VEHICLE) g += TeslaItems.CAR
        return when {
            need == Need.CODE || need == Need.DIAGNOSE || need == null && g.isEmpty() -> null
            need in setOf(Need.EMISSION, Need.MISFIRE, Need.FREEZE) -> ReadOut(need!!.label, "테슬라에는 없는 항목이에요", emptyList())
            need == Need.CODES -> alerts(s)
            else -> { val look = TeslaCheck.look(s); val by = TeslaCheck.byValue(look); val up = s.alerts.filter { it.level > 0 }
                if (g.isEmpty()) { val bad = look.filter { it.level > 0 }; val say = listOfNotNull(if (up.isEmpty()) null else "떠 있는 경고 ${up.size}개", if (bad.isEmpty()) null else "살펴볼 것 ${bad.size}개: " + bad.take(4).joinToString(", ") { it.title })
                    ReadOut("테슬라 점검", if (s.empty) NONE else if (say.isEmpty()) (listOf("읽은 값에서는 살펴볼 것이 없어요") + unseen(s, null)).joinToString(". ") else say.joinToString(". "), rows(up) + look.map { Row(it.title, "", level(it.level), it.detail) }) }
                else { val items = TeslaItems.ALL.filter { it.group in g && it.key in s.values }; val bad = look.filter { it.level > 0 && it.groups.any { x -> x in g } }; val on = up.filter { TeslaItems.PLACE[it.family] in g }
                    ReadOut(g.joinToString("·"), when {
                        bad.isNotEmpty() || on.isNotEmpty() -> (bad.map { "${it.title}: ${it.detail}" } + if (on.isEmpty()) emptyList() else listOf("떠 있는 경고: " + on.joinToString(", ") { "${it.code} ${it.text}" }) + unseen(s, g)).joinToString(". ")
                        items.isEmpty() -> if (s.empty) NONE else if (!s.wired) "블루투스로는 나오지 않는 값이에요. 어댑터 케이블로 연결하면 읽을 수 있어요" else "이 차에서 아직 들리지 않은 값이에요"
                        // 물어본 것 가운데 못 본 것이 있으면 그것부터 말해요
                        else -> unseen(s, g).let { m -> if (m.isEmpty()) "읽은 값에서는 벗어난 것이 없어요" else (m + "지금 읽은 값에서는 벗어난 것이 없어요").joinToString(". ") } },
                        rows(on) + items.sortedBy { -(by[it.key]?.level ?: 0) }.map { x -> Row(x.name, x.text(s.values.getValue(x.key)), by[x.key]?.let { level(it.level) }, by[x.key]?.takeIf { it.level > 0 }?.detail ?: x.note) }) } }
        }
    }
    private fun alerts(s: TeslaSnap): ReadOut { val up = s.alerts.filter { it.level > 0 }
        return ReadOut("테슬라 경고", when { s.alertsAt == 0L -> if (s.empty) NONE else if (s.body == TeslaCan.Body.SX) "이 연식의 모델 S·X 는 경고 번호를 내보내는 자리가 공개돼 있지 않아요" else "경고 번호는 어댑터 케이블로 연결해야 들려요"
            else -> (if (up.isEmpty()) "떠 있는 경고가 없어요" else "떠 있는 경고 ${up.size}개") + TeslaCheck.unheard(s).let { if (it.isEmpty()) "" else ". 아직 못 들은 제어기: " + TeslaCheck.names(it) } + TeslaCheck.otherLine(s).let { if (it.isEmpty()) "" else ". 이 케이블로 안 들리는 제어기: " + TeslaCheck.names(it) } }, rows(up)) }
    private fun rows(l: List<TAlert>) = l.map { Row(it.code, it.text, level(it.level), it.unit) }
    /** 아직 못 본 것을 함께 말해요. 본 것만으로 '괜찮다'고 들리지 않게. 공기압은 블루투스로, 배터리 속과 경고는 케이블로만 나와요 */
    private fun unseen(s: TeslaSnap, g: Set<String>?): List<String> { val cable = if (s.wired) emptyList() else if (g == null) listOf("셀 전압 · 절연 · 저전압 배터리 · 경고 번호는") else g.mapNotNull { MORE[it] }
        val old = s.body == TeslaCan.Body.SX   // 2020년까지의 S·X 는 블루투스로도 안 돼요
        val air = (if (g == null) !old else TeslaItems.WHEEL in g) && listOf("fl", "fr", "rl", "rr").none { s.v("tp_$it") != null }
        return listOfNotNull(if (!air) null else if (old) "이 연식의 타이어 공기압은 차 화면에서 봐 주세요" else "타이어 공기압은 블루투스로 연결해야 나와요") + cable.map { "$it 어댑터 케이블로 연결해야 나와요" } }
    private val MORE = mapOf(TeslaItems.BATTERY to "셀 전압 · 배터리 건강 · 절연은", TeslaItems.HEAT to "냉각수 양과 흐름, 배터리 온도는", TeslaItems.CHARGE to "완속 입력 전압과 차 안 충전기 상태는", TeslaItems.WHEEL to "브레이크액은")
    private fun level(l: Int) = when (l) { 0 -> Level.OK; 1 -> Level.WARN; else -> Level.BAD }
    const val NONE = "아직 테슬라에서 읽은 값이 없어요"
}

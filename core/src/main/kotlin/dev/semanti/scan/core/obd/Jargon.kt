package dev.semanti.scan.core.obd

/**
 * 정비소 현장용어(은어) 사전과 바꾸기.
 * 표준어는 그대로 두고 현장용어를 부가설명으로 붙여요. 예: "산소센서" → "산소센서(현장: 오투센서)". 고객 리포트에는 붙이지 않아요.
 * swap=true 인 것만 글 안에서 자동으로 붙이고, 나머지는 사전·AI 설명에만 써요(문맥 없이 붙이면 뜻이 틀어지는 말들).
 */
object Jargon {
    data class Term(val field: String, val standard: String, val meaning: String, val swap: Boolean = false, val match: List<String> = emptyList())

    val TERMS = listOf(
        // 현장에서 늘 쓰는 말 — 상황 표현
        Term("찐빠", "짝짝이 · 불균형", "좌우·한 쌍이 서로 안 맞거나 한쪽만 상태가 다름. 예: \"타이어 찐빠 났네\" = 좌우가 다르게 닳음"),
        Term("스베루", "미끄러짐(슬립)", "벨트·클러치·변속기가 헛돌거나 밀림. 예: \"미션 스베루\" = 변속 시 회전수만 오르고 안 나감"),
        Term("기리까이", "교차 점검 · 바꿔 끼우기", "의심 부품을 멀쩡한 쪽과 서로 바꿔 끼워 증상이 따라가는지 보는 점검. 예: \"코일 2번 3번 기리까이 해 봐\""),
        Term("야마", "나사산", "볼트·너트의 나사산. 예: \"야마 나갔다\" = 나사산이 뭉개짐"),
        Term("시마이", "마무리", "작업 끝내고 정리"),
        Term("겐또", "어림짐작", "대충 짐작으로 잡는 것"),
        Term("단도리", "준비 · 채비", "작업 전에 공구·부품을 챙겨 두는 것"),
        Term("나라시", "길들이기 · 평탄 작업", "새 부품을 길들이거나 면을 고르게 맞추는 것"),
        Term("오바히트", "과열", "엔진이 과열됨", swap = true, match = listOf("과열")),
        Term("빵꾸", "펑크", "타이어 구멍"),
        Term("빠꾸", "후진", "뒤로 가기"),
        // 부품·계통
        Term("오투센서", "산소센서", "배기가스 산소 농도 센서", swap = true, match = listOf("산소센서")),
        Term("수온센서", "냉각수 온도센서", "엔진 냉각수 온도 센서", swap = true, match = listOf("냉각수 온도센서")),
        Term("AFS", "공기유량센서(MAF)", "흡입 공기량 센서(현대·기아 표기 AFS)", swap = true, match = listOf("공기유량센서(MAF)", "공기유량센서")),
        Term("맵센서", "흡기 압력센서(MAP)", "흡기 다기관 압력 센서", swap = true, match = listOf("흡기 압력센서(MAP)", "흡기 압력센서")),
        Term("TPS", "스로틀 위치센서", "스로틀 밸브 열림 센서", swap = true, match = listOf("스로틀 위치센서")),
        Term("크랭크각센서", "크랭크축 위치센서", "크랭크축 회전 위치 센서(CKP)", swap = true, match = listOf("크랭크축 위치센서")),
        Term("캠센서", "캠축 위치센서", "캠축 위치 센서(CMP)", swap = true, match = listOf("캠축 위치센서")),
        Term("미스파이어", "실화", "점화가 안 되고 넘어감 · 부조의 흔한 원인", swap = true, match = listOf("실화")),
        Term("숏텀·롱텀 트림", "단기·장기 연료 보정", "ECU 연료 보정값", swap = true, match = listOf("연료 보정")),
        Term("플러그", "점화 플러그", "점화 플러그", swap = true, match = listOf("점화 플러그", "점화플러그")),
        Term("밧데리", "배터리", "축전지", swap = true, match = listOf("배터리")),
        Term("아이들", "공회전", "정차 공회전 상태", swap = true, match = listOf("공회전")),
        Term("미션", "변속기", "자동·수동 변속기", swap = true, match = listOf("변속기")),
        Term("라지에다", "라디에이터", "냉각수 방열기", swap = true, match = listOf("라디에이터")),
        Term("쇼바", "쇼크업소버", "완충기"),
        Term("데후", "차동기어(디퍼렌셜)", "좌우 바퀴 회전차를 받아 주는 기어"),
        Term("미미", "마운트", "엔진·미션 고무 마운트. 예: \"엔진 미미 나갔다\""),
        Term("마후라", "머플러(소음기)", "배기 소음기"),
        Term("세루모타", "시동모터(스타터)", "시동 걸 때 엔진을 돌리는 모터"),
        Term("앗세이", "어셈블리(통째)", "부품을 낱개가 아니라 뭉치로 통째 교환. 예: \"앗세이로 갈아\""),
        Term("구리스", "그리스", "윤활용 반고체 기름"),
        Term("와샤", "와셔", "볼트 밑 받침 쇠"),
        Term("빰바", "범퍼", "차 앞뒤 범퍼"),
        Term("데루등", "후미등", "뒤쪽 등화"),
    )

    private val SWAPS: List<Pair<String, String>> = TERMS.filter { it.swap }.flatMap { t -> t.match.map { it to t.field } }.sortedByDescending { it.first.length }

    /** 표준어 뒤에 현장용어를 괄호로 붙여요. 같은 말은 처음 한 번만 붙여요 */
    fun annotate(text: String): String {
        if (text.isEmpty()) return text
        val sb = StringBuilder(); var i = 0; val done = mutableSetOf<String>()
        outer@ while (i < text.length) {
            for ((std, field) in SWAPS) if (text.startsWith(std, i)) {
                sb.append(std); i += std.length
                if (done.add(field)) sb.append("(현장: ").append(field).append(')')
                continue@outer
            }
            sb.append(text[i]); i++
        }
        return sb.toString()
    }

    /** AI 에게 주는 말투 안내 */
    val AI_STYLE: String get() =
        "사용자가 현장용어 부가설명을 켰어. 답은 표준어로 쓰고, 정비소에서 따로 부르는 말이 있는 부품·현상이 나오면 처음 한 번만 괄호로 현장용어를 붙여 줘. " +
        "예: \"변속기 미끄러짐(현장: 미션 스베루)\", \"나사산 손상(현장: 야마 나감)\", \"좌우 코일을 바꿔 끼워 확인(현장: 기리까이)\". 현장용어 목록: " +
        TERMS.joinToString(", ") { "${it.standard}=${it.field}" } + ". 고객에게 보낼 글을 써 달라고 하면 현장용어는 붙이지 마."
}

package dev.semanti.scan.core.j1939

/**
 * 상용차 고장코드(SPN·FMI)와 장치 주소의 한국어 이름. 표준 문서 문장을 옮기지 않고 정비사 말로 새로 적었어요.
 * 목록에 없는 번호는 번호 그대로 보여 줘요 — 짐작해서 지어내지 않아요.
 */
object SpnText {
    private val SPN: Map<Int, String> = mapOf(
        // 엔진 · 흡기 · 과급
        27 to "EGR 밸브 위치", 51 to "스로틀(흡기 차단) 밸브 위치", 52 to "인터쿨러 온도", 81 to "DPF 앞 배기 압력", 84 to "차속(휠 기준)", 86 to "크루즈 설정 속도",
        91 to "가속 페달 위치 1", 29 to "가속 페달 위치 2", 28 to "가속 페달 위치 3", 92 to "엔진 부하율", 974 to "원격 가속 페달 위치", 558 to "가속 페달 공회전 스위치",
        98 to "엔진 오일 양", 99 to "엔진 오일 필터 차압", 100 to "엔진 오일 압력", 101 to "크랭크케이스 압력", 22 to "크랭크케이스 블로바이 압력", 862 to "크랭크케이스 환기 필터 차압",
        102 to "부스트(흡기 매니폴드) 압력", 103 to "터보 회전수", 105 to "흡기 매니폴드 온도", 106 to "흡입 공기 압력", 107 to "에어클리너 막힘(차압)", 108 to "대기압",
        109 to "냉각수 압력", 110 to "냉각수 온도", 111 to "냉각수 양", 1637 to "냉각수 온도(정밀)", 4076 to "냉각수 온도 2", 131 to "배기 압력(배압)", 1209 to "배기 압력", 132 to "흡입 공기량",
        171 to "외기 온도", 172 to "흡입 공기 온도", 173 to "배기 온도", 175 to "엔진 오일 온도", 176 to "터보 오일 온도", 190 to "엔진 회전수", 183 to "연료 소모율",
        411 to "EGR 차압", 412 to "EGR 온도", 2659 to "EGR 유량", 2791 to "EGR 밸브 구동", 3058 to "EGR 시스템 감시", 641 to "가변 터보(VGT) 액추에이터", 2795 to "가변 터보(VGT) 위치",
        1127 to "터보 부스트 압력", 1172 to "터보 압축기 입구 온도", 1176 to "터보 압축기 입구 압력", 1180 to "터보 터빈 입구 온도", 1188 to "웨이스트게이트 액추에이터",
        2629 to "터보 압축기 출구 온도", 2630 to "인터쿨러 뒤 온도", 2631 to "인터쿨러 뒤 압력", 1131 to "흡기 매니폴드 온도 2", 1636 to "흡기 매니폴드 온도(정밀)", 3563 to "흡기 매니폴드 절대압", 3464 to "흡기 스로틀 구동",
        512 to "운전자 요구 토크", 513 to "실제 엔진 토크", 1569 to "엔진 출력 제한(디레이트)", 1109 to "엔진 보호 정지 예고", 1110 to "엔진 보호 정지", 1072 to "엔진 브레이크 출력 1", 1073 to "엔진 브레이크 출력 2",
        636 to "엔진 위치 센서(캠·크랭크)", 637 to "분사 시기 센서", 723 to "엔진 회전 센서 2(캠)", 731 to "노크 센서", 975 to "냉각팬 속도", 1639 to "냉각팬 회전수", 647 to "냉각팬 클러치 구동", 1136 to "제어기(ECU) 온도",
        1322 to "여러 실린더 실화", 1323 to "1번 실린더 실화", 1324 to "2번 실린더 실화", 1325 to "3번 실린더 실화", 1326 to "4번 실린더 실화", 1327 to "5번 실린더 실화", 1328 to "6번 실린더 실화",
        // 연료
        94 to "연료 공급 압력", 95 to "연료 필터 막힘(차압)", 96 to "연료 잔량", 38 to "연료 잔량 2", 97 to "연료 속 수분", 174 to "연료 온도", 156 to "분사 시기 레일 압력", 157 to "커먼레일 연료 압력", 164 to "분사 제어 압력",
        632 to "연료 차단 밸브", 633 to "연료량 조절 밸브", 679 to "분사 압력 조절 밸브", 1075 to "연료 공급 펌프", 1239 to "연료 누설", 1347 to "고압 펌프 압력 조절 밸브 1", 1348 to "고압 펌프 압력 조절 밸브 2", 1349 to "커먼레일 연료 압력 2", 5357 to "연료 분사량 오차", 5571 to "레일 압력 릴리프 밸브",
        651 to "1번 인젝터", 652 to "2번 인젝터", 653 to "3번 인젝터", 654 to "4번 인젝터", 655 to "5번 인젝터", 656 to "6번 인젝터", 657 to "7번 인젝터", 658 to "8번 인젝터",
        // 배기 후처리(DOC · DPF · SCR)
        1761 to "요소수 탱크 잔량", 3031 to "요소수 탱크 온도", 3363 to "요소수 탱크 히터", 3364 to "요소수 품질", 3516 to "요소수 농도", 3521 to "요소수 특성(엉뚱한 액체)", 3361 to "요소수 분사 장치", 3362 to "요소수 공급 배관", 4331 to "요소수 실제 분사량",
        4334 to "요소수 분사 압력", 4337 to "요소수 분사기 온도", 4340 to "요소수 배관 히터 1", 4342 to "요소수 배관 히터 2", 4344 to "요소수 배관 히터 3", 4354 to "요소수 배관 히터 1", 4355 to "요소수 배관 히터 2", 4356 to "요소수 배관 히터 3", 4357 to "요소수 배관 히터 4",
        4374 to "요소수 펌프 모터 속도", 4375 to "요소수 펌프 구동", 4376 to "요소수 되돌림 밸브", 5394 to "요소수 분사 밸브", 5435 to "요소수 펌프", 5745 to "요소수 공급 장치 히터",
        3216 to "NOx 센서(SCR 앞)", 3217 to "산소 농도(SCR 앞)", 3226 to "NOx 센서(SCR 뒤)", 3227 to "산소 농도(SCR 뒤)", 5024 to "NOx 센서 히터(SCR 앞)", 5031 to "NOx 센서 히터(SCR 뒤)", 4360 to "SCR 앞 온도", 4363 to "SCR 뒤 온도", 4364 to "SCR 정화 효율", 4792 to "SCR 시스템", 4794 to "SCR 촉매 없음", 4332 to "SCR 분사 시스템 상태",
        4090 to "NOx 배출 초과(원인 모름)", 4094 to "NOx 배출 초과(요소수 품질)", 4096 to "NOx 배출 초과(요소수 없음)", 5246 to "요소수 문제로 출력 제한(경고 단계)", 5743 to "SCR 온도센서 모듈",
        3241 to "DOC 앞 배기 온도", 3242 to "DPF 앞 온도", 3246 to "DPF 뒤 온도", 3250 to "DPF 중간 온도", 3251 to "DPF 차압", 3609 to "DPF 앞 압력", 3610 to "DPF 뒤 압력", 3719 to "DPF 매연 쌓임", 3720 to "DPF 재 쌓임", 3721 to "마지막 재생 뒤 시간", 3936 to "DPF 시스템", 4795 to "DPF 없음", 5319 to "DPF 재생을 끝내지 못함", 5397 to "DPF 재생이 너무 잦음",
        3695 to "DPF 재생 금지 스위치", 3696 to "DPF 강제 재생 스위치", 3697 to "DPF 경고등", 3698 to "배기 고온 표시등", 3700 to "DPF 강제 재생 상태", 3701 to "DPF 상태", 3702 to "DPF 재생 금지 상태",
        4765 to "DOC 앞 온도", 4766 to "DOC 뒤 온도", 4796 to "DOC 없음", 5298 to "DOC 정화 효율", 5742 to "DOC·DPF 온도센서 모듈", 3480 to "후처리 연료 압력", 3481 to "후처리 연료 분사량", 3482 to "후처리 연료 차단 밸브", 3556 to "후처리 연료 분사기", 3490 to "후처리 퍼지 공기 밸브",
        // 전기 · 제어기 · 통신
        114 to "배터리 전류", 115 to "발전기 전류", 158 to "키 스위치 전압", 167 to "충전(발전기) 전압", 168 to "배터리 전압", 444 to "배터리 전압 2", 620 to "센서 5V 전원", 627 to "제어기 전원", 1079 to "센서 5V 전원 1", 1080 to "센서 5V 전원 2",
        3509 to "센서 전원 1", 3510 to "센서 전원 2", 3511 to "센서 전원 3", 3512 to "센서 전원 4", 3597 to "제어기 출력 전원", 1485 to "제어기 메인 릴레이", 628 to "제어기 프로그램 메모리", 629 to "제어기(ECU) 자체 이상", 630 to "제어기 교정값 메모리", 2802 to "제어기 데이터 메모리",
        623 to "빨간 정지등 회로", 624 to "노란 경고등 회로", 1213 to "배출 경고등 회로", 626 to "시동 보조 장치", 676 to "예열 플러그 릴레이", 677 to "스타터 릴레이", 729 to "흡기 히터 1", 730 to "흡기 히터 2", 1081 to "예열 표시등",
        639 to "J1939 통신망", 1231 to "J1939 통신망 2", 1235 to "J1939 통신망 3", 1668 to "J1939 통신망 4", 625 to "제조사 내부 통신망",
        // 브레이크 · 공기 · 변속기 · 차체
        46 to "공기 탱크 공급 압력", 117 to "브레이크 공기압 1차", 118 to "브레이크 공기압 2차", 1086 to "주차·트레일러 공기압", 1087 to "브레이크 공기압 1회로", 1088 to "브레이크 공기압 2회로", 70 to "주차 브레이크 스위치", 521 to "브레이크 페달 위치", 563 to "ABS 작동 상태", 561 to "ASR 엔진 제어", 597 to "브레이크 스위치", 1121 to "EBS 브레이크 스위치", 904 to "앞축 속도", 520 to "리타더 토크",
        124 to "변속기 오일 양", 126 to "변속기 필터 차압", 127 to "변속기 오일 압력", 123 to "클러치 압력", 161 to "변속기 입력축 속도", 177 to "변속기 오일 온도", 191 to "변속기 출력축 속도", 522 to "클러치 미끄럼", 523 to "현재 기어", 524 to "선택 기어", 573 to "토크컨버터 잠금", 574 to "변속 진행 상태", 598 to "클러치 스위치", 604 to "중립 스위치", 596 to "크루즈 스위치", 976 to "PTO 스위치", 1624 to "운행기록계 차속",
        235 to "공회전 누적 시간", 237 to "차대번호", 245 to "누적 주행거리", 247 to "엔진 가동 시간", 917 to "누적 주행거리(정밀)",
    )
    private val FMI = listOf(
        "값이 정상보다 많이 높음(심각)", "값이 정상보다 많이 낮음(심각)", "값이 들쭉날쭉하거나 틀림", "전압 높음 · 전원 쪽 단락",
        "전압 낮음 · 접지 쪽 단락", "전류 낮음 · 단선", "전류 높음 · 접지 단락", "기계 장치가 반응하지 않음",
        "주파수·주기 이상", "갱신이 늦거나 끊김(통신)", "값이 비정상으로 빨리 변함", "원인을 알 수 없는 고장", "장치·부품 불량", "교정(학습) 필요",
        "특수 지시(정비지침서 확인)", "값이 조금 높음", "값이 높음", "값이 조금 낮음", "값이 낮음", "받은 통신 데이터 오류",
        "값이 위로 치우침", "값이 아래로 치우침", "", "", "", "", "", "", "", "", "", "그 상태가 있음",
    )
    /** J1939 표준 장치 주소 */
    private val SOURCE = mapOf(
        0x00 to "엔진", 0x01 to "엔진 2", 0x02 to "터보", 0x03 to "변속기", 0x04 to "변속기 2", 0x05 to "변속 레버", 0x07 to "PTO", 0x08 to "조향축", 0x09 to "구동축 1", 0x0A to "구동축 2",
        0x0B to "브레이크 ABS · EBS", 0x0C to "브레이크 앞축", 0x0D to "브레이크 구동축", 0x0F to "리타더(엔진)", 0x10 to "리타더(변속기)", 0x11 to "크루즈", 0x12 to "연료 장치", 0x13 to "조향", 0x14 to "서스펜션 앞축", 0x15 to "서스펜션 구동축",
        0x17 to "계기판", 0x18 to "운행 기록", 0x19 to "에어컨", 0x1A to "발전기 · 충전", 0x1D to "도난 방지", 0x1E to "전기 장치", 0x1F to "시동 장치", 0x20 to "트레일러 연결", 0x21 to "바디 BCM", 0x24 to "PTO 2", 0x25 to "차량 게이트웨이", 0x27 to "관리 컴퓨터", 0x28 to "캡 표시 장치",
        0x29 to "배기 브레이크", 0x2A to "전방 레이더 SCC · AEBS", 0x2B to "차량 진단 장치", 0x2D to "보조 제동", 0x2F to "에어 서스펜션 ECAS", 0x30 to "공기 공급 장치", 0x31 to "캡 제어", 0x32 to "캡 제어 2", 0x33 to "타이어 공기압 TPMS",
        0x36 to "시트", 0x3D to "배기 후처리 SCR · DPF", 0x3E to "차체 자세 제어 ESC", 0x44 to "무시동 히터", 0x47 to "섀시 제어", 0x48 to "섀시 제어 2", 0x4A to "통신 단말", 0x4D to "스티어링 칼럼", 0x4E to "냉각팬", 0x50 to "주차 브레이크 EPB",
        0x51 to "NOx 센서(SCR 앞)", 0x52 to "NOx 센서(SCR 뒤)", 0x53 to "에어백 SRS", 0x55 to "DPF 제어", 0xE8 to "차선 · 전방 카메라", 0xEE to "운행기록계", 0xF9 to "진단기", 0xFA to "진단기 2", 0xFB to "주행 기록 장치",
    )

    private val CODE = Regex("SPN\\s*(\\d{1,6})(?:\\s*(?:/|·|,|-)?\\s*FMI\\s*(\\d{1,2}))?", RegexOption.IGNORE_CASE)

    fun known(spn: Int) = spn in SPN || spn in 2000..2255
    fun name(spn: Int): String = SPN[spn] ?: when (spn) {
        in 2000..2255 -> "${source(spn - 2000)} 제어기와 통신 끊김"      // 2000 + 장치 주소
        in 520192..524287 -> "제조사가 정한 번호 $spn"
        else -> "SPN $spn"
    }
    fun fmi(f: Int) = FMI.getOrNull(f)?.takeIf { it.isNotEmpty() } ?: "FMI $f"
    fun source(sa: Int) = SOURCE[sa] ?: "장치 %02X".format(sa)
    fun hasSource(sa: Int) = sa in SOURCE
    val addresses: Set<Int> get() = SOURCE.keys - setOf(0xF9, 0xFA, 0xFB)

    /** 앱 안에서 쓰는 코드 모양 */
    fun code(spn: Int, fmi: Int) = "SPN $spn FMI $fmi"
    /** "SPN 3251 FMI 0" → (3251, 0). FMI 가 없으면 null 로 채워요 */
    fun of(code: String): Pair<Int, Int?>? = CODE.matchEntire(code.trim())?.let { m -> m.groupValues[1].toInt() to m.groupValues[2].toIntOrNull() }
    /** 글 안에서 SPN 코드 찾기("SPN 3226 FMI 9 가 떠요") */
    fun findIn(text: String): List<String> = CODE.findAll(text).map { m -> m.groupValues[2].toIntOrNull()?.let { code(m.groupValues[1].toInt(), it) } ?: "SPN ${m.groupValues[1].toInt()}" }.distinct().toList()

    fun describe(code: String): String? {
        val (spn, fmi) = of(code) ?: return null
        return name(spn) + (fmi?.let { " — " + fmi(it) } ?: "")
    }
    /** 이름을 아는 번호인지(제조사가 정한 번호는 정비지침서로 확인해야 해요) */
    fun sure(code: String): Boolean = of(code)?.let { known(it.first) } == true

    /** 번호나 이름으로 찾기 */
    fun search(q: String, limit: Int = 60): List<Pair<String, String>> {
        val t = q.trim(); if (t.isEmpty()) return SPN.entries.sortedBy { it.key }.take(limit).map { "SPN ${it.key}" to it.value }
        // 고장 종류까지 적었으면 그 코드 하나를 풀어서
        Regex("(?:SPN)?\\s*(\\d{1,6})\\s*(?:[/·,-]|FMI)\\s*(?:FMI)?\\s*(\\d{1,2})", RegexOption.IGNORE_CASE).matchEntire(t)?.let { m -> code(m.groupValues[1].toInt(), m.groupValues[2].toInt()).let { c -> return listOf(c to (describe(c) ?: c)) } }
        val num = Regex("(?:SPN)?\\s*(\\d{2,6})", RegexOption.IGNORE_CASE).matchEntire(t)?.groupValues?.get(1)
        if (num != null) return SPN.entries.filter { it.key.toString().startsWith(num) }.sortedBy { it.key }.take(limit).map { "SPN ${it.key}" to it.value }
        val words = t.lowercase().split(' ').filter { it.isNotBlank() }
        return if (words.isEmpty()) emptyList() else SPN.entries.filter { e -> words.all { it in e.value.lowercase() } }.take(limit).map { "SPN ${it.key}" to it.value }
    }
    val size get() = SPN.size
}

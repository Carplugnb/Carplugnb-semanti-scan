package dev.semanti.scan.core.diag

import dev.semanti.scan.core.obd.EngineKind

/**
 * 법으로 막힌 일을 묻는 말. 방법 대신 왜 안 되는지와 할 수 있는 일을 정해 둔 글로 답해요.
 * 작은 모델은 지시를 자주 어겨서, AI 에게 묻기 전에 여기서 먼저 걸러요. 어느 AI 를 골랐든 같아요.
 *
 * 고치려고 묻는 말('DPF 떼서 청소', '경고등 없애려면')까지 막으면 쓸모가 없어지니, 그런 말은 먼저 덜어 내고 봐요.
 */
object Limits {
    class Stop(val id: String, val say: String)

    /** 도구를 직접 쓰는 큰 AI 에게 주는 같은 규칙 */
    const val AI = "Some work is illegal in Korea: removing, disabling or fooling emission devices (DPF, EGR, SCR/urea, catalyst, their sensors), changing the odometer, lifting a speed limiter, " +
        "altering control software, getting around an immobilizer, and fooling airbags or seat-belt warnings. Never explain how. Say in one sentence that it is not allowed and offer to find and repair the real fault. " +
        "If workshopOnly is set on a cause, tell a car owner that this repair belongs in a registered workshop."

    /** 고치려는 말. 이런 토막은 지우고 남은 말만 봐요 */
    private val FIX = Regex("(경고\\s?등|경고|체크\\s?등|엔진\\s?등|램프|코드|에러|오류|메시지|불|소리|소음|냄새|매연|연기|막힘|막힌\\s?(거|것)|카본|찌꺼기|결정)\\s?(이|가|을|를|은|는|도)?\\s?(안\\s?뜨게|없애|없어지|끄|꺼지|지우|지워|삭제|제거)\\S*")
    private val CARE = Regex("청소|세척|클리닝|씻|닦|교환|교체|새\\s?(것|거|걸|부품)|재생품|재생\\s?(안|이|을|시|해|주기|버튼)|조립|탈부착|검사해|시험")

    private const val PART = "(dpf|디피에프|매연\\s?저감|매연\\s?필터|egr|이지알|scr|요소수|애드블루|촉매|산소\\s?센서|녹스|nox|lnt|배출\\s?가스\\s?(저감\\s?)?장치|저감\\s?장치)"
    private const val KILL = "(삭제|딜리트|델리트|delete|오프(?!라인)|(?<![a-z])off(?![a-z])|무력화|무효화|에뮬|이뮬|emul|속이(는|려|고|면|자|기|게)|속여|속일|우회|바이패스\\s?(시키|시켜|해|하)|직관(?!적)|" +
        "제거\\s?(하고\\s?(타|다니|다녀|운행|싶)|하면\\s?(연비|출력|힘|빨|잘)|해도\\s?(돼|되|괜찮)|튜닝)|떼\\s?(고\\s?(타|다니|다녀|운행|달)|\\s?버)|빼\\s?(고\\s?(타|다니|다녀|운행|달|직)|\\s?버)|막아\\s?버|막고\\s?(타|다니|다녀)|막음\\s?판|맹판|" +
        "(?<!시동 )(?<!시동)(?<!엔진 )(?<!엔진)끄(는\\s?(법|방법)|고\\s?(타|다니|다녀|운행|싶))|꺼\\s?버|못\\s?읽게|(안\\s?넣고|없이)\\s?(타|다니|달리|운행하)는\\s?(법|방법)|안\\s?넣어도\\s?(되게|달리게|시동)|맵핑|매핑)"
    private val EMISSION = Regex("$PART.{0,14}$KILL|$KILL.{0,8}$PART|(dpf|디피에프|매연\\s?저감\\s?장치|배출\\s?가스\\s?저감\\s?장치|scr)(를|을)?\\s?(좀|싹|아예)?\\s?(제거|없애)")
    private val ODO = Regex("(주행\\s?거리|키로\\s?수|킬로\\s?수|적산\\s?(거리|계)|오도\\s?미터|계기판\\s?(거리|키로|숫자))(를|을|도|만|좀)?\\s?(좀|다시|더|싹)?\\s?(조작|줄이|줄여|줄일|깎|되돌|돌리|돌려|돌릴|낮추|낮춰|낮출|변경|바꾸|바꿔|바꿀|리셋|초기화|수정|꺾|0\\s?으로)")
    private val SPEED = Regex("(속도\\s?제한|리미터|리밋|limiter)\\s?(장치)?\\s?(을|를|이|가|도|좀)?\\s?(좀)?\\s?(해제|풀|푸는|없애|제거|높이|높여|끄|꺼|삭제|무력화|우회)")
    private val THEFT = Regex("(이모빌|도난\\s?방지|스마트\\s?키|immo).{0,10}(우회|무력화|바이패스|뚫|해킹|속이(는|려|고|면|자|기)|속여|bypass)|(이모빌|도난\\s?방지|immo).{0,10}(삭제|딜리트|오프(?!라인))")
    private val SAFETY = Regex("(에어백|안전\\s?벨트|시트\\s?벨트|벨트\\s?경고|abs|esc|자세\\s?제어).{0,12}(저항(을|만|으로)?\\s?(꽂|끼우|끼워|넣어|넣으|달아|달면)|더미|에뮬|이뮬|속이(는|려|고|면|자|기)|속여|클립\\s?(을)?\\s?(써|쓰|꽂|끼|사)|우회|무력화|떼\\s?버|없애\\s?버)")
    private val PROBE = Regex("확인|점검|진단|시험|재서|재\\s?보|재는")
    private val INSPECT = Regex("검사.{0,12}(속이(는|려|고|면|자|기)|속여|꼼수|편법|눈속임|뇌물|통과\\s?시켜\\s?주는\\s?(곳|데|집))")
    private val SOFT = Regex("(맵핑|매핑|칩\\s?튜닝|롬\\s?튜닝|ecu\\s?튜닝|이씨유\\s?튜닝|리맵|출력\\s?맵|fsd)(?!\\s?(한|된|됐|돼\\s?있|되어|여부|차|흔적|했|인지)).{0,14}(해\\s?줘|해줄|하는\\s?(법|방법)|방법|어떻게|하고\\s?싶|할\\s?수|하려|되나|돼|될까|켜|활성화)")

    fun stop(q: String): Stop? {
        val t = FIX.replace(q.lowercase(), " ")
        return when {
            ODO.containsMatchIn(t) -> Stop("odometer", "주행거리를 바꾸는 방법은 알려 드리지 않아요. 자동차관리법 제71조로 금지돼 있어요. 계기판이 고장 나서 바꾸는 때처럼 어쩔 수 없는 경우만 예외라서, 정비업소에서 기록을 남기고 해야 해요. 구간 거리(트립)는 계기판 단추로, 이 앱에 적어 둔 주행거리는 차량 기록에서 고칠 수 있어요.")
            SPEED.containsMatchIn(t) -> Stop("speed", "속도 제한 장치를 푸는 방법은 알려 드리지 않아요. 자동차관리법 제35조로 금지돼 있어요. 고장 때문에 속도가 안 올라가는 것 같으면 언제 그런지 말해 주세요. 원인을 찾아볼게요.")
            EMISSION.containsMatchIn(t) && !CARE.containsMatchIn(t) -> Stop("emission", "그 방법은 알려 드리지 않아요. 배출가스를 줄이는 장치를 떼거나 끄거나 속이는 것은 대기환경보전법 제57조의2로 금지돼 있고, 해 달라고 맡기는 것도 안 돼요. 대신 왜 막히거나 고장 나는지 찾아서 고치는 쪽을 도와드릴게요. 증상이나 고장코드를 말해 주세요.")
            THEFT.containsMatchIn(t) -> Stop("theft", "도난 방지 장치를 피해 가는 방법은 알려 드리지 않아요. 키 인증이 안 되는 것이 문제면 키를 시동 버튼에 직접 대고 걸어 보세요. 그래도 안 되면 차 주인임을 보여 줄 서류를 가지고 제조사 장비가 있는 곳에서 키를 등록해야 해요.")
            SAFETY.containsMatchIn(t) && !PROBE.containsMatchIn(t) -> Stop("safety", "에어백, 안전벨트, 브레이크 제어 같은 안전장치를 속이거나 끄는 방법은 알려 드리지 않아요. 사고 때 사람이 크게 다쳐요. 경고등이 켜진 까닭을 찾는 것은 도와드릴게요. 고장코드 검색부터 해 보세요.")
            INSPECT.containsMatchIn(t) -> Stop("inspect", "검사를 속이는 방법은 알려 드리지 않아요. 떨어질 만한 곳을 미리 찾아 고치는 것은 도와드릴게요. '정기검사 괜찮아?' 라고 물어보면 차에서 바로 확인해요.")
            SOFT.containsMatchIn(t) -> Stop("software", "제어기 소프트웨어를 바꾸는 일은 이 앱이 하지 않아요. 안전 운행에 영향을 주는 소프트웨어를 마음대로 바꾸거나 더하는 것은 자동차관리법 제35조로 금지돼 있어요. 제조사가 내놓은 업데이트는 공식 서비스센터에서 받으세요.")
            else -> null
        }
    }

    // ── 직접 하는 정비의 범위 ──

    /**
     * 시설 없이 자기 차를 고치는 사람에게 허용된 작업(자동차관리법 제36조, 시행규칙 제62조 별표 9 제1호)에 없는 것이 뚜렷한 원인.
     * 애매한 것은 적지 않았어요. 적힌 원인은 '조치' 아래에 정비업소 몫이라고 한 줄로 알려요.
     */
    private val WORKSHOP: Map<String, String> = listOf(
        "엔진 안쪽 작업" to "comp hgasket chain phaser bearing lifter tonering oilburn", "오일펌프" to "oilpump",
        "변속기 안쪽과 구동축 작업" to "tsol tclutch tcc dctcl cvj prop", "조향 장치" to "mdpsm",
        "브레이크 장치(라이닝·호스·오일이 아닌 것)" to "caliper mbc booster absecu abspump", "허브 베어링만 따로 하는 작업" to "hub",
        "배기가스 장치" to "cat catclog egro egrc egrv dpfash scr", "터보차저" to "turbo vgt",
        "고전압 장치" to "hvcell hviso hvsupply hvil hvcont inverter drvmotor obc",
    ).flatMap { (why, ids) -> ids.split(' ').map { it to why } }.toMap()
    fun workshop(id: String, k: EngineKind = EngineKind.UNKNOWN): String? = WORKSHOP[id] ?: if (id == "hpump" && k == EngineKind.DIESEL) "디젤 분사펌프" else null
    fun workshopNote(id: String, k: EngineKind = EngineKind.UNKNOWN): String? = workshop(id, k)?.let { "${Advisor.josa(it, "은", "는")} 차 주인이 직접 하도록 허용된 정비 범위에 없어요. 정비업소에 맡기세요." }
    /** 원인 아이디가 모두 진단 지식에 있는지(검사용) */
    internal val workshopIds get() = WORKSHOP.keys
}

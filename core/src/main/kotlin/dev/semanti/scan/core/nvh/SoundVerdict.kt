package dev.semanti.scan.core.nvh

import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.nvh.SoundScan.r1
import dev.semanti.scan.core.nvh.SoundScan.r2
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 녹음한 소리가 어떤 고장의 소리에 가까운지 정해요.
 *
 * 문턱값은 휴대폰으로 녹음한 실제 차 소리(공개 자료 321개: 정상 · 밸브 · 벨트 · 실화)로 맞추고, 다른 곳에서 모은 소리로 다시 봤어요. 결과는 docs/TESTING.md 에 있어요.
 * 소리만으로 부품 하나를 못 박을 수는 없어서, 의심할 자리와 가려내는 방법을 같이 줘요. 원인 이름은 진단 지식(diag_kb.txt)의 아이디라 증상 진단의 근거로도 그대로 쓰여요.
 */
object SoundVerdict {
    /**
     * @property id 판정 이름. 증상 진단(listen_* 시험)의 결과 이름과 같아요 · @property easy 일반인용 제목 · @property why 그렇게 본 까닭 · @property causes 의심할 원인(진단 지식의 아이디)
     * @property check 가려내는 방법 · @property strong 뚜렷한지. 아니면 '그럴 수도 있어요' · @property fine 고장 소리가 아닌지
     */
    data class Finding(val id: String, val title: String, val easy: String, val why: String, val causes: List<String>, val check: List<String>, val strong: Boolean, val fine: Boolean = false)

    /** @property notes 이 녹음에서 조심할 점 · @property wave 엔진 한 사이클(크랭크 720도) 동안의 세기 */
    class Report(val findings: List<Finding>, val notes: List<String>, val rhythm: SoundScan.Rhythm?, val tone: SoundScan.Tone) {
        fun toMap(): Map<String, Any?> = mapOf(
            "findings" to findings.map { f -> mapOf("id" to f.id, "title" to f.title, "easy" to f.easy, "why" to f.why, "causes" to f.causes, "check" to f.check, "strength" to if (f.strong) "뚜렷함" else "약함", "fine" to f.fine) },
            "notes" to notes,
            "rhythm" to rhythm?.let { r -> mapOf("rpm" to r.rpm.roundToInt(), "rpmFromSound" to r.byEar, "clear" to r1(r.score), "oncePerCycle" to r2(peak(r.one)), "oncePerRev" to r2(peak(r.two)), "evenFiring" to r2(peak(r.fire)), "hitsPerCycle" to r.hits, "spike" to r2(r.spike.high), "wave" to r.wave.map(::r2)) },
            "tone" to mapOf("highOverLowDb" to r1(tone.highOverLow), "singleToneShare" to r2(tone.tonal), "toneHz" to tone.peakHz.roundToInt(), "toneDb" to r1(tone.peakDb), "momentDb" to r1(tone.moment)),
        )
    }
    /** 현장 기록에 남길 한 줄: 판정과 그 근거 숫자. 소리는 남기지 않아요 */
    fun brief(sound: Map<String, Any?>): String { val v = sound["verdict"].obj(); fun flat(k: String) = v[k].obj().filterKeys { it != "wave" }.entries.joinToString(" ") { "${it.key}=${it.value}" }
        return v["findings"].arr().map { it.obj() }.joinToString("+") { "${it["id"]}(${it["strength"]})" }.ifEmpty { "판정 없음" } + " · level=${sound["levelDbfs"]} · ${flat("rhythm")} · ${flat("tone")}" + (sound["error"]?.let { " · $it" } ?: "") }
    /** 이 소리로 이어서 진단할 증상(진단 지식의 아이디) */
    fun symptomOf(id: String, situation: String): String = when {
        id == "chatter" -> "s_nocrank"; id == "wheel" || situation == "drive" -> "s_drivenoise"; situation == "brake" -> "s_brakenoise"; id == "clunk" || situation == "steering" -> "s_bump"; id == "rough" -> "s_idleshake"
        else -> "s_enginenoise"
    }
    /** 쇠가 부딪는 소리는 3kHz 위에서 가장 또렷해요 */
    private fun peak(v: List<Double>) = max(v[3], v[4])

    /**
     * @param situation 무엇을 하며 녹음했는지([GuidePresets.SITUATIONS]). 모르면 "idle" 로 봐요
     * @param rpmAt 녹음 시작부터 잰 때(ms)의 회전수. 못 읽었으면 null · @param speedAt 차속(km/h) · @param engine 엔진이 있는 차인지
     * @param diesel 디젤은 멀쩡해도 딱딱거려서 더 뚜렷할 때만 말해요
     */
    fun judge(x: FloatArray, sr: Int, situation: String = "idle", cylinders: Int = 4, rpmAt: ((Double) -> Double?)? = null, speedAt: ((Double) -> Double?)? = null, tireCircM: Double = 2.0, engine: Boolean = true, diesel: Boolean = false): Report {
        // 시동이 잘 걸렸으면 스타터가 도는 동안은 빼고, 걸린 뒤의 엔진 소리로 봐요
        if (situation == "start" && rpmAt != null) { val all = x.size * 1000L / sr; val last = (0..all step 50).lastOrNull { (rpmAt(it.toDouble()) ?: 0.0) < 500 } ?: -1L
            if (last >= 0 && all - last > 4_000) { val from = last + 800; return judge(x.copyOfRange((from * sr / 1000).toInt(), x.size), sr, "idle", cylinders, { t -> rpmAt(t + from) }, null, tireCircM, engine, diesel) } }
        val env = SoundScan.envelope(x, sr); val tone = SoundScan.tone(x, sr); val ms = x.size * 1000.0 / sr; val out = ArrayList<Finding>(); val notes = ArrayList<String>()
        val level = Dsp.rmsDbfs(x); val loud = x.count { kotlin.math.abs(it) > 0.985f }
        // 조용한 방에서는 마이크 자체의 쉭 소리만 남아요. 그걸 새는 소리라고 하면 안 돼요
        val faint = level < -62
        if (faint) notes += "소리가 아주 작게 녹음됐어요. 소리 나는 쪽에 더 가까이 두고 다시 녹음하세요"
        if (loud > x.size / 500) notes += "소리가 너무 커서 찢어졌어요. 조금 떨어져서 다시 녹음하세요"
        if (sr < 24_000) notes += "블루투스 통화 마이크는 높은 소리를 못 들어요. 끼익 소리나 바람 소리는 기기 마이크로 녹음하세요"
        fun many(f: ((Double) -> Double?)?) = f?.let { g -> (0..20).mapNotNull { g(it / 20.0 * ms) } }.orEmpty()
        val rpms = many(rpmAt); val running = rpms.count { it > 400 } > rpms.size / 2; val turning = if (rpms.isEmpty()) engine else engine && running
        val steady = rpms.isEmpty() || rpms.max() < rpms.min() * 1.25

        // ── 시동 걸 때: 스타터 스위치 ──
        val hits = SoundScan.knocks(env)
        if (situation == "start" && !running) SoundScan.chatter(hits)?.let { n ->
            out += Finding("chatter", "스타터 스위치가 1초에 ${n.roundToInt()}번 붙었다 떨어져요", "시동 모터가 못 돌고 '따다다닥' 소리만 나요", "따다다닥 소리는 스타터가 돌 만큼 전기가 모자랄 때 나요. 스위치가 붙으면 전압이 떨어져 다시 놓쳐요",
                listOf("batt", "ground", "starter"), listOf("배터리 전압부터 재요. 12.2V 아래면 충전하거나 점프해서 다시 걸어 봐요", "단자를 손으로 돌려 보고 녹과 하얀 가루를 닦아요", "배터리와 단자가 멀쩡하면 스타터 B 단자까지 전압이 오는지 재요"), true)
        }

        // ── 박자: 엔진 한 사이클에 몇 번인지 ──
        val beat = if (!turning || situation == "start" && !running || situation == "rev" && rpms.isEmpty()) null else SoundScan.rhythm(env, cylinders, rpmAt = rpmAt.takeIf { rpms.isNotEmpty() })?.takeIf { it.score >= 6 }
        val squeal = !faint && tone.highOverLow >= 9 && tone.moment >= 12.8; val whistle = tone.tonal >= 0.25 && tone.peakDb >= 12 && tone.moment >= 12.8   // 부딪는 소리 한 번이 아니라 내내 이어지는 음
        val more = if (diesel) 1.4 else 1.0; val connect = "진단기를 연결해 회전수와 같이 녹음하면 밸브 쪽인지 크랭크 쪽인지 갈려요"
        fun tick(per: Double, strong: Boolean) = Finding("tick", "크랭크 두 바퀴에 한 번 딱딱거려요", "엔진 위쪽에서 일정하게 '딱딱' 소리가 나요",
            "1초에 ${r1(per)}번으로 캠축과 같은 박자예요. 밸브 쪽이나 기통 하나에서 나는 소리가 이래요", listOf("lifter", "inj", "exleak"),
            listOf("오일 양과 색부터 봐요. 모자라거나 묽으면 리프터가 두드려요", "찬 엔진에서 크다가 데워지면 줄어드는 소리는 리프터, 배기 매니폴드 틈, 피스톤 쪽이에요", "인젝터를 한 기통씩 끊어 봐서 소리가 바뀌는 기통을 찾아요", "로커커버 위와 오일 팬 옆을 '두 곳 비교'로 견줘 봐요"), strong)
        fun knock(per: Double, strong: Boolean) = Finding("knock", "크랭크 한 바퀴에 한 번 나는 소리예요", "엔진 아래쪽 회전축과 같은 박자로 소리가 나요",
            "1초에 ${r1(per * 2)}번으로 크랭크와 같은 박자예요. 크랭크 풀리나 플라이휠, 커넥팅로드 베어링에서 나는 소리가 이래요", listOf("bearing", "pulley", "oil"),
            listOf("오일 압력과 양을 먼저 봐요. 쿵쿵 소리가 밟을 때 커지면 더 달리지 마세요", "벨트를 벗기고 잠깐 걸어 봐서 없어지면 풀리와 보기류 쪽이에요", "플라이휠(플렉스 플레이트) 볼트와 커버가 닿는지 봐요"), strong)
        if (beat != null) {
            val one = peak(beat.one); val two = peak(beat.two); val per = beat.rpm / 120; val k = beat.spike
            // 한 자리에서만 높이 솟으면 두 바퀴에 한 번, 마주 보는 두 자리에서 솟으면 한 바퀴에 한 번.
            // 직분사 엔진은 멀쩡해도 인젝터와 고압 펌프가 딱딱거려요. 그때는 여러 자리가 비슷하게 솟으니, 가장 높은 곳이 나머지보다 뚜렷이 높은지를 같이 봐요
            val rest = max(k.across, k.next) / k.high.coerceAtLeast(1e-6); val alone = k.high >= 2.2 * more && rest < 0.5; val twice = k.high >= 1.5 && k.across > k.high * 0.6 && k.next < k.high * 0.45
            val once = one >= 0.15 * more && one > peak(beat.fire) * 0.55
            if (beat.byEar) notes += "회전수를 못 읽어서 공회전이라고 보고 소리로 찾았어요(약 ${(beat.rpm / 10).roundToInt() * 10}rpm). 진단기를 연결하고 녹음하면 더 정확해요"
            if (alone && !(squeal && k.high < 3)) out += tick(per, k.high >= 2.5 && rest < 0.4)
            else if (once && !squeal && k.high >= 1.4 * more && rest < 0.65) out += tick(per, false)
            else if (!beat.byEar && steady && (twice || two >= 0.18 * more && k.next < k.high * 0.6)) out += knock(per, twice && k.high >= 2.5)
            else if (!squeal && !whistle && (once && rest < 0.75 || listOf(1, 2).any { beat.one[it] >= (if (it == 1) 0.17 else 0.12) && beat.one[it] > beat.fire[it] * 1.2 })) out += Finding("rough", "폭발 소리가 고르지 않아요", "엔진이 고르게 돌지 않는 소리예요",
                "한 사이클에 한 번씩 소리가 달라져요. 한 기통이 약할 때 이래요", listOf("coil", "plug", "inj", "vleak"), listOf("실화 횟수(모드 06)를 읽어 어느 기통인지 봐요", "떨림도 같이 재서 0.5차가 보이는지 견줘요"), false)
        }

        // ── 엔진 박자는 묻혔어도 똑같이 되풀이되는 딱딱 소리 ──
        if (turning && situation !in setOf("start", "rev") && steady && out.none { it.id == "tick" || it.id == "knock" }) SoundScan.pulse(env)?.takeIf { p -> p.same >= 0.35 && p.spike.high >= (if (squeal) 3.0 else 2.1 * more) && max(p.spike.next, p.spike.across) < p.spike.high * 0.5 }?.let { p ->
            // 읽은 회전수가 없으면 소리로 찾은 것이라도 써서, 폭발과 고압 펌프(한 사이클에 3~4번)를 고장 소리로 세지 않아요
            val known = rpms.isNotEmpty(); val turns = (if (known) rpms.average() else beat?.rpm)?.let { p.hz / (it / 120) }; val clear = p.spike.high >= 2.6 && p.same >= 0.5; fun near(n: Double) = turns != null && kotlin.math.abs(turns - n) < n * 0.07
            val many = beat != null && beat.spike.high >= 2 && max(beat.spike.across, beat.spike.next) >= beat.spike.high * 0.6   // 여러 기통이 비슷하게 딱딱거리는 엔진
            val f = when {
                near(1.0) || turns == null && p.hz in 4.2..9.7 -> if (many) null else tick(p.hz, clear)
                known && near(2.0) -> knock(p.hz / 2, clear)
                p.same < 0.6 || listOf(3.0, 4.0, cylinders.toDouble(), cylinders * 2.0).any(::near) -> null
                else -> Finding("beat", "1초에 ${r1(p.hz)}번 일정하게 딱딱거려요", "일정한 박자로 '딱딱' 소리가 나요", if (!known) "똑같은 소리가 고르게 되풀이돼요. 회전수를 몰라서 엔진의 어느 축인지는 못 가렸어요" else "똑같은 소리가 고르게 되풀이되는데 엔진 박자와는 달라요. 벨트가 한 바퀴 돌거나 팬이 닿는 소리일 수 있어요",
                    if (!known) listOf("lifter", "bearing", "inj") else listOf("belt", "pulley", "fan"), listOf(if (!known) connect else "벨트 겉면에 들뜨거나 뜯긴 곳이 있는지, 팬 날개에 닿는 것이 있는지 봐요", "로커커버 위와 오일 팬 옆을 '두 곳 비교'로 견줘 봐요"), false)
            }
            if (f != null) { out.removeAll { it.id == "rough" }; out += f; if (!known && f.id == "tick" && notes.none { "공회전이라고" in it }) notes += "회전수를 못 읽어서 공회전이라고 보고 소리로 찾았어요(약 ${(p.hz * 12).roundToInt() * 10}rpm). 진단기를 연결하고 녹음하면 더 정확해요" }
        }

        // ── 음: 끼익 · 쉭 ──
        if (squeal || whistle) out += squealOf(situation, tone, tone.highOverLow >= 13 && tone.moment >= 15 || tone.tonal >= 0.3 && tone.peakDb >= 14)
        else if (!faint && tone.highOverLow >= 9) out += Finding("hiss", "쉭 하고 바람 새는 소리가 커요", "바람 새는 듯한 '쉭' 소리가 나요", "높은 소리가 낮은 소리보다 ${tone.highOverLow.roundToInt()}dB 큰데 한 음으로 튀지 않고 넓게 퍼져 있어요",
            if (situation == "drive") listOf("tire", "boostleak") else listOf("vleak", "exleak", "boostleak"),
            if (situation == "drive") listOf("창문을 닫고 열어 봐서 달라지면 바람 소리예요", "밟을 때만 나면 터보 호스를, 늘 나면 타이어와 문 고무를 봐요")
            else listOf("흡기 호스와 진공 호스를 하나씩 손으로 막아 소리가 변하는 곳을 찾아요", "연료 보정이 + 쪽으로 커져 있으면 흡기 누설이 맞을 가능성이 커요", "찬 엔진에서 매니폴드 쪽이 크면 배기 누설이에요"), false)

        // ── 회전수나 차속을 따라 높아지는 음 ──
        if (situation == "rev" && rpms.isNotEmpty()) SoundScan.follow(x, sr) { rpmAt!!(it)?.div(60) }?.let { f ->
            out += if (f.slope > 0.5) Finding("whine", "회전수를 따라 높아지는 음이 있어요", "엔진이 빨라질수록 높아지는 '윙' 소리가 나요", "크랭크가 한 바퀴 돌 때 약 ${r1(f.order)}번 울리는 음이에요. 엔진이나 벨트로 도는 부품에서 나요", listOf("pulley", "alt", "wpump", "chain"),
                listOf("벨트를 벗기고 잠깐 걸어 봐서 없어지면 벨트로 도는 부품이에요. 풀리를 하나씩 손으로 돌려 거친 것을 찾아요", "전기를 많이 켰을 때 커지면 발전기예요"), f.share >= 0.65)
            else Finding("steady", "회전수와 상관없이 그대로인 음이 있어요", "엔진 회전과 상관없이 늘 같은 '윙' 소리가 나요", "약 ${f.hz.roundToInt()}Hz 로 그대로예요. 전기로 도는 부품이나 어디가 울리는 소리예요", listOf("fan", "lpump", "exhang"),
                listOf("냉각팬과 송풍기를 끄고 켜며 견줘요", "시동을 끄고 키만 켰을 때도 나면 연료펌프나 전동 펌프예요"), f.share >= 0.65)
        }
        val speeds = many(speedAt)
        if (situation == "drive" && speeds.isNotEmpty() && speeds.min() > 21) {
            // 바퀴가 도는 박자. 바퀴 둘레는 대략이라 넓게 찾아요
            SoundScan.rhythm(env, 2, slack = 0.09) { t -> speedAt!!(t)?.let { it / 3.6 / tireCircM * 120 } }?.takeIf { it.score >= 8 && max(it.one[1], max(it.one[2], it.one[3])) >= 0.15 }?.let { w ->
                out += Finding("wheel", "바퀴 한 바퀴에 한 번 나는 소리예요", "바퀴가 도는 것과 같은 박자로 소리가 나요", "1초에 ${r1(w.rpm / 120)}번으로 바퀴와 같은 박자예요. 바퀴 하나가 도는 동안 한 곳에서 닿거나 부딪히는 소리예요", listOf("tire", "rotor", "cvj", "hub"),
                    listOf("타이어 겉면에 혹이나 한쪽만 닳은 곳, 박힌 돌과 못이 있는지 봐요", "앞뒤 타이어를 바꿔 달아 소리가 옮겨 가는지 봐요", "핸들을 꺾고 출발할 때 커지면 등속 조인트예요"), max(w.one[2], w.one[3]) >= 0.22)
            }
        }
        // ── 부딪는 소리: 박자 없이 툭툭 ──
        if (situation in setOf("steering", "drive", "brake") && out.none { it.id == "wheel" } && beat?.let { peak(it.one) >= 0.15 } != true) hits.filter { it.over > 18 }.takeIf { it.size in 1..40 }?.let { h ->
            out += Finding("clunk", "부딪는 소리가 ${h.size}번 났어요", "'툭' 하고 부딪는 소리가 나요", "둘레보다 열 배 넘게 큰 짧은 소리예요. 한 박자로 이어지지 않아서 헐거운 자리가 닿는 소리에 가까워요",
                if (situation == "brake") listOf("caliper", "link", "pad") else listOf("link", "strut", "mdpsm", "cvj"), listOf("들어 올려 지렛대로 로어암과 활대 링크의 유격을 봐요", "제자리에서 핸들을 돌릴 때 나면 쇽업소버 위 마운트와 핸들 기둥을 봐요"), h.size >= 3)
        }
        if (!faint && beat == null && turning && situation in setOf("idle", "custom") && out.isEmpty()) notes += "엔진 박자를 못 찾았어요. 소리 나는 곳 가까이에서 시동을 건 채 8초 넘게 녹음해 주세요"
        if (out.isEmpty() && situation != "start") out += if (beat != null) Finding("even", "고르게 도는 소리예요", "엔진이 고르게 도는 소리예요", "기통마다 비슷하게 터지고, 따로 튀는 소리가 없어요(약 ${(beat.rpm / 10).roundToInt() * 10}rpm)", emptyList(),
            listOf("이 녹음에서 못 찾았다는 뜻이에요. 소리가 났다 안 났다 하면 날 때 녹음하세요", "실화는 소리로 잘 안 들려요. 떨리거나 힘이 없으면 실화 횟수(모드 06)와 떨림으로 봐요", "직분사 엔진은 멀쩡해도 인젝터와 고압 펌프가 고르게 딱딱거려요"), true, fine = true)
        else Finding("none", if (faint) "소리가 너무 작아서 판정하지 못했어요" else "고장 소리로 볼 만한 것을 못 찾았어요", if (faint) "소리가 너무 작게 들렸어요" else "이상한 소리를 못 찾았어요", if (faint) "마이크에 들어온 소리가 거의 없어요" else "튀는 음도, 일정한 박자의 딱딱 소리도 없어요", emptyList(), listOf("시동을 건 채 소리 나는 쪽 30cm 쯤에서 다시 녹음해 보세요"), false, fine = true)
        return Report(out.sortedByDescending { it.strong }, notes, beat, tone)
    }

    private fun squealOf(situation: String, t: SoundScan.Tone, strong: Boolean): Finding {
        val hz = if (t.tonal >= 0.25) t.peakHz else t.momentHz; val why = if (t.highOverLow >= 9) "높은 소리가 낮은 소리보다 ${t.highOverLow.roundToInt()}dB 커요. 보통 엔진 소리는 낮은 쪽이 더 커요" else "약 ${(hz / 100).roundToInt() * 100}Hz 한 음이 둘레보다 ${t.peakDb.roundToInt()}dB 튀어요"
        return when (situation) {
            "brake" -> Finding("squeal", "제동할 때 끼익 소리가 나요", "브레이크에서 '끼익' 소리가 나요", why, listOf("pad", "rotor", "caliper"), listOf("패드 두께를 재요. 3mm 아래면 쇠 알림판이 긁는 소리예요", "두께가 남았으면 패드 면이 번들거리는지, 디스크에 녹과 턱이 있는지 봐요", "슬라이드 핀이 잘 움직이는지 봐요"), strong)
            "steering" -> Finding("squeal", "핸들을 돌릴 때 끼익 소리가 나요", "핸들을 돌리면 '끼익' 소리가 나요", why, listOf("belt", "mdpsm", "strut"), listOf("유압식이면 벨트 장력과 오일 양을 봐요", "전동식이면 기둥 쪽과 쇽업소버 위 마운트를 봐요"), strong)
            "drive" -> Finding("squeal", "달릴 때 높은 음이 나요", "달릴 때 '끼익'이나 '삐' 소리가 나요", why, listOf("pad", "hub", "belt"), listOf("브레이크를 살짝 밟아 멎으면 패드 쪽이에요", "중립으로 굴러가도 나면 바퀴 쪽, 엔진을 올릴 때만 나면 벨트 쪽이에요"), strong)
            else -> Finding("squeal", "벨트나 풀리의 끼익 소리예요", "엔진 앞쪽에서 '끼익' 하는 높은 소리가 나요", why, listOf("belt", "pulley", "wpump"), listOf("벨트 안쪽에 물을 조금 뿌려 봐요. 소리가 커지면 장력이 모자라 미끄러지는 것이고, 잠깐 멎었다 다시 나면 풀리 줄이 안 맞는 거예요", "벨트를 벗기고 텐셔너와 풀리를 하나씩 손으로 돌려 거친 것을 찾아요", "전기를 많이 켰을 때 커지면 발전기 쪽이에요"), strong)
        }
    }
}

package dev.semanti.scan.core.diag

import dev.semanti.scan.core.heavy.Volts

import dev.semanti.scan.core.data.ObdEx
import dev.semanti.scan.core.obd.EngineKind
import kotlin.math.abs

/** 근거 하나: 화면에 보일 글과, 원인마다 의심을 얼마나 키우거나 줄이는지(로그 가중치). 키 "_wire" 는 묶음 안 모든 배선, "_wire@maf" 는 그 묶음만 */
data class Ev(val text: String, val w: Map<String, Double>)

/** 차에서 읽은 값 → 근거. 숫자를 그대로 글에 넣어 왜 그렇게 봤는지 보이게 해요 */
object Rules {
    private fun f0(v: Double) = "%.0f".format(v)
    private fun f1(v: Double) = "%.1f".format(v)
    private fun pct(v: Double) = "%+.0f%%".format(v)
    private fun w(vararg p: Pair<String, Double>) = mapOf(*p)

    /** 통신 끊김 코드 → 신호가 끊긴 상대 제어기 주소(현대·기아) */
    val LOST = mapOf("U0100" to "7E0", "C1611" to "7E0", "C1613" to "7E0", "U0101" to "7E1", "C1612" to "7E1", "C1646" to "7E1", "U0121" to "7D1", "C1687" to "7D1", "C1688" to "7D1", "C1692" to "7D1", "C1835" to "7D1",
        "U0140" to "7A0", "U0151" to "7D2", "B2617" to "7D2", "U0155" to "7C6", "C1628" to "7C6", "U0131" to "7D4", "U0126" to "7D4", "C1623" to "7D4", "U0293" to "7E2", "U0110" to "7E3", "U0111" to "7E4")

    fun of(f: Facts, p: Problem): List<Ev> {
        val out = mutableListOf<Ev>()
        f.tesla?.let { out += dev.semanti.scan.core.tesla.TeslaCheck.evidence(it) }
        val spark = f.kind.spark; val diesel = f.kind == EngineKind.DIESEL
        val has = p.families.map { it.id }.toSet()
        val idleNow = f.running && (f.idle["speed"]?.avg ?: 0.0) < 3 && (f.rpm ?: 0.0) < 1200

        // 연료 보정
        if (spark && f.running && f.warm) f.worstTrim()?.let { t ->
            val txt = "공회전 연료 보정 합 ${pct(t)}"
            out += when {
                t > 20 -> Ev("$txt — 많이 희박해요(정상 ±10%)", w("vleak" to 1.2, "pcv" to 0.8, "maf" to 0.8, "lpump" to 0.9, "ffilter" to 0.6, "inj" to 0.2, "purge" to -0.8, "injleak" to -1.4))
                t > 10 -> Ev("$txt — 희박 쪽이에요(정상 ±10%)", w("vleak" to 0.7, "pcv" to 0.4, "maf" to 0.4, "lpump" to 0.5, "ffilter" to 0.3, "purge" to -0.5, "injleak" to -0.9))
                t < -20 -> Ev("$txt — 많이 농후해요(정상 ±10%)", w("injleak" to 1.1, "purge" to 1.0, "maf" to 0.6, "railreg" to 0.6, "vleak" to -1.4, "lpump" to -1.2))
                t < -10 -> Ev("$txt — 농후 쪽이에요(정상 ±10%)", w("injleak" to 0.7, "purge" to 0.7, "maf" to 0.3, "railreg" to 0.3, "vleak" to -1.0, "lpump" to -0.8))
                else -> Ev("$txt — 정상 범위예요", w("vleak" to -0.9, "pcv" to -0.5, "lpump" to -0.6, "ffilter" to -0.5, "maf" to -0.6, "injleak" to -0.9, "purge" to -0.7))
            }
        }
        val t1 = f.trim(1); val t2 = f.trim(2)
        if (spark && f.running && t1 != null && t2 != null && (abs(t1) > 10 || abs(t2) > 10)) out += if (t1 * t2 > 0 && minOf(abs(t1), abs(t2)) > 7)
            Ev("양쪽 뱅크가 같이 벗어나요(${pct(t1)} / ${pct(t2)}) — 공통 부품 쪽이에요", w("maf" to 0.8, "lpump" to 0.8, "vleak" to 0.3, "o2f" to -1.2, "exleak" to -0.8))
        else Ev("한쪽 뱅크만 벗어나요(${pct(t1)} / ${pct(t2)})", w("maf" to -1.2, "lpump" to -1.2, "exleak" to 0.6, "vleak" to 0.4, "o2f" to 0.4))

        // 실화 분포
        val sum = f.misfire.values.sum(); val cyl = f.misfireCyl
        val apart = has.any { it in Cluster.ENGINE_OFF } && has.none { it == "misfire" || it == "misfired" } && Cluster.oneCylinder(f)
        if (apart) out += Ev("실화가 ${cyl ?: f.codes.first { it.code.startsWith("P03") }.code.takeLast(2).trimStart('0')}번 실린더에만 있어요 — 한 실린더 때문에 시동이 안 걸리거나 꺼지지는 않아요", w("coil" to -1.4, "plug" to -1.3, "inj" to -1.0, "comp" to -0.8, "coilw" to -0.8, "injw" to -0.6))
        else if (f.misfire.isNotEmpty()) when {
            cyl != null -> Ev("실화가 ${cyl}번 실린더에 몰려 있어요(${cyl}번 ${f.misfire[cyl]}회, 나머지 합 ${sum - f.misfire.getValue(cyl)}회)",
                w("coil" to 0.9, "plug" to 0.7, "inj" to 0.7, "comp" to 0.5, "coilw" to 0.4, "injw" to 0.3, "retflow" to 0.5, "plugoil" to 0.3,
                    "vleak" to -0.9, "lpump" to -1.3, "ffilter" to -0.9, "fair" to -0.6, "fquality" to -1.1, "egro" to -0.8, "purge" to -0.7, "chain" to -0.7, "thr" to -0.7, "railreg" to -0.8, "pcv" to -0.6, "mount" to -0.8, "ground" to -1.0, "catclog" to -0.9, "ckplearn" to -0.5))
            sum >= 10 -> Ev("실화가 여러 실린더에 퍼져 있어요(합 ${sum}회)",
                w("vleak" to 0.6, "lpump" to 0.7, "ffilter" to 0.4, "fquality" to 0.6, "egro" to 0.4, "purge" to 0.3, "coil" to -0.6, "inj" to -0.4, "comp" to -0.7, "coilw" to -0.4, "mount" to -0.5, "ground" to 0.3, "catclog" to 0.3, "ckplearn" to 0.2))
            has.any { it == "misfire" || it == "misfired" } -> Ev("지금 저장된 실화 수는 거의 없어요(${sum}회) — 가끔 나는 고장이에요", w("coilw" to 0.4, "injw" to 0.3, "comp" to -0.7, "chain" to -0.5))
            has.any { it.startsWith("s_") && it.endsWith("shake") } -> Ev("실화 기록이 거의 없어요(${sum}회)", w("coil" to -1.2, "plug" to -1.0, "inj" to -0.9, "comp" to -0.9, "mount" to 0.7))
            else -> null
        }?.let { out += it }

        // 터보가 없는 차인데 과급 쪽을 의심하지 않게(모르면 조금만 줄여요)
        if (spark && has.any { it == "s_lowpower" || it == "s_black" }) { if (f.turbo == false) out += Ev("터보가 없는 엔진이에요", w("boostleak" to -4.0, "wgate" to -4.0, "turbo" to -4.0, "boosts" to -4.0)) else if (f.turbo == null) out += Ev("터보 차인지 아직 몰라요", w("boostleak" to -0.9, "wgate" to -0.9, "turbo" to -0.9, "boosts" to -0.9)) }
        // 엔진 제어기가 답하는지: 안 걸리는 차에서 제일 먼저 갈리는 곳
        if (has.any { it == "s_nostart" || it == "s_nocrank" || it == "s_stall" || it == "immo" }) {
            if ("7E0" in f.silent && f.answered.isNotEmpty() && f.idle.isEmpty()) out += Ev("다른 제어기는 답하는데 엔진 제어기만 답이 없어요 — 제어기 전원과 접지부터 봐요", w("ecupow" to 2.6, "ecm" to 1.9, "modpow" to 1.0, "lpump" to -1.0, "cranksens" to -0.8, "plug" to -1.0, "coil" to -1.0, "comp" to -1.0, "chain" to -1.0, "fquality" to -0.8, "starter" to -1.0, "batt" to -0.8, "thr" to -1.0))
            else if ("7E0" in f.answered) out += Ev("엔진 제어기는 답해요", w("ecupow" to -0.5, "ecm" to -2.0))
        }

        // 휠 센서 여러 개가 한꺼번에: 센서가 동시에 나가는 일은 드물어요
        val wheels = f.codes.mapNotNull { wheel(it.code) }.distinct().size
        if (wheels >= 2) out += Ev("바퀴 ${wheels}곳의 속도 신호 코드가 한꺼번에 떠 있어요 — 모듈·접지 같은 공통 원인이나, 네 바퀴에 같이 붙은 쇳가루·녹을 봐요", w("absecu" to if (wheels >= 3) 1.9 else 1.2, "wss" to -0.7, "wsdirt" to 0.5, "wring" to -0.4, "_wire@wss" to 0.2))
        // 두 뱅크의 캠이 모두 크랭크와 안 맞으면 캠 쪽 부품보다 공통인 크랭크 쪽을 봐요
        val cc = p.codes.map { it.code }.toSet()
        if (listOf("P0016", "P0017").any { it in cc } && listOf("P0018", "P0019").any { it in cc }) out += Ev("두 뱅크의 캠이 모두 크랭크와 어긋나요 — 캠 쪽보다 공통인 크랭크 톤 휠과 1차 체인을 먼저 봐요", w("tonering" to 1.5, "chain" to 0.5, "phaser" to -0.9, "ocv" to -0.9, "camsens" to -0.5))

        // 공회전 안정
        f.idle["rpm"]?.takeIf { idleNow && it.n >= 5 && f.kind != EngineKind.HYBRID }?.let { r ->
            if (r.std > 40) out += Ev("공회전이 ±${f0(r.std)}rpm 흔들려요", w("coil" to 0.4, "plug" to 0.4, "inj" to 0.4, "thr" to 0.5, "vleak" to 0.4, "egro" to 0.4, "purge" to 0.2, "mount" to -0.9))
            else if (r.std < 20 && has.any { it == "s_idleshake" || it == "idlelow" || it == "idlehigh" }) out += Ev("공회전 회전수는 고르게 유지돼요(±${f0(r.std)}rpm)", w("mount" to 0.9, "coil" to -0.6, "plug" to -0.6, "inj" to -0.5, "thr" to -0.5, "vleak" to -0.4))
        }

        // 흡기 압력·공기량
        if (idleNow && spark && f.kind != EngineKind.HYBRID) f.idle["map"]?.avg?.let { m ->
            if (m > 64) out += Ev("공회전 흡기 압력 ${f0(m)}kPa — 진공이 거의 없어요(보통 20~45). 배기가 막혔거나 밸브 타이밍이 크게 어긋났을 때 이래요", w("catclog" to 1.8, "chain" to 1.3, "vleak" to 0.5, "comp" to 0.4, "egro" to 0.6, "ocv" to 0.3))
            else if (m > 50) out += Ev("공회전 흡기 압력 ${f0(m)}kPa — 진공이 약해요(보통 20~45)", w("vleak" to 0.6, "chain" to 0.6, "comp" to 0.3, "ocv" to 0.3, "egro" to 0.5, "catclog" to 0.4))
            else if (m in 18.0..42.0) out += Ev("공회전 흡기 압력 ${f0(m)}kPa — 정상이에요", w("vleak" to -0.2, "chain" to -0.4, "comp" to -0.2, "maps" to -0.6))
        }
        val disp = f.displacementL?.takeIf { it > 0.5 }
        if (idleNow && disp != null) f.idle["maf"]?.avg?.let { g ->
            val per = g / disp
            if (spark && f.kind != EngineKind.HYBRID) when {
                per < 1.2 -> out += Ev("공회전 공기량 ${f1(g)}g/s — ${disp}L 엔진치고 적게 재져요", w("maf" to 0.9, "vleak" to 0.5, "pcv" to 0.2, "afilter" to 0.2))
                per <= 4.5 -> out += Ev("공회전 공기량 ${f1(g)}g/s — 엔진 크기에 맞아요", w("maf" to -0.4))
            }
            if (diesel) when {
                per < 2.5 -> out += Ev("공회전 공기량 ${f1(g)}g/s — ${disp}L 디젤치고 적어요", w("egro" to 0.9, "maf" to 0.5, "afilter" to 0.4, "acv" to 0.4, "boostleak" to 0.2))
                per <= 8.0 -> out += Ev("공회전 공기량 ${f1(g)}g/s — 엔진 크기에 맞아요", w("egro" to -0.5, "maf" to -0.5, "afilter" to -0.4))
            }
        }
        if (idleNow && diesel) {
            f.idle["frp"]?.avg?.let { k -> val mpa = k / 1000; val b = "${f0(mpa)}MPa(${f0(mpa * 10)}bar)"
                out += when {
                    mpa < 20 -> Ev("공회전 레일 압력 $b — 낮아요(보통 25~40MPa)", w("ffilter" to 0.6, "lpump" to 0.5, "hpump" to 0.6, "railreg" to 0.6, "retflow" to 0.8, "fair" to 0.4, "railsens" to 0.2))
                    mpa > 50 -> Ev("공회전 레일 압력 $b — 너무 높아요", w("railreg" to 1.0, "railsens" to 0.5))
                    else -> Ev("공회전 레일 압력 $b — 정상이에요", w("ffilter" to -0.4, "hpump" to -0.6, "retflow" to -0.7, "lpump" to -0.4, "railsens" to -0.3, "fair" to -0.4))
                } }
            f.idle["map"]?.avg?.let { m -> val d = m - (f.idle["baro"]?.avg ?: 100.0)
                if (d > 30) out += Ev("공회전인데 과급압이 대기압보다 ${f0(d)}kPa 높아요", w("vgt" to 1.0, "boosts" to 0.9, "boostleak" to -0.8))
                else if (d < -15) out += Ev("공회전 흡기 압력이 대기압보다 ${f0(-d)}kPa 낮아요", w("acv" to 0.8, "afilter" to 0.5, "boosts" to 0.5)) }
        }

        if (diesel) diesel(f, idleNow, out)

        // 공연비 제어 상태 · 실제 공연비(광역 산소센서가 있는 차)
        if (spark && f.running && f.warm) {
            when (f.idle["fuel_sys1"]?.takeIf { it.min == it.max }?.min?.toInt()) {
                8 -> out += Ev("공연비 제어가 고장 때문에 개루프로 빠져 있어요", w("o2f" to 0.7, "_wire@o2front" to 0.5, "_sensor@o2heat" to 0.5))
                1 -> out += Ev("엔진이 데워졌는데 공연비 제어가 아직 개루프예요", w("o2f" to 0.4, "_sensor@o2heat" to 0.4, "ect" to 0.3, "thermo" to 0.3))
            }
            (f.idle["lambda_b1s1"] ?: f.idle["lambda_c_b1s1"])?.avg?.let { x -> val s = "실제 공연비 λ ${"%.2f".format(x)}"
                if (x > 1.06) out += Ev("$s — 희박하게 타고 있어요", w("vleak" to 0.4, "lpump" to 0.4, "ffilter" to 0.3, "exleak" to 0.3, "injleak" to -0.6))
                else if (x < 0.94) out += Ev("$s — 농후하게 타고 있어요", w("injleak" to 0.5, "purge" to 0.5, "railreg" to 0.3, "vleak" to -0.6, "lpump" to -0.5)) }
        }

        // 온도
        f.coolant?.let { c ->
            val rt = f.idle["runtime"]?.avg ?: 0.0
            when {
                c <= -35 -> out += Ev("냉각수온이 ${f0(c)}℃ 로 나와요 — 센서선이 끊긴 값이에요", w("_wire@ect" to 1.4, "ect" to 0.8, "thermo" to -2.0, "coolow" to -1.5))
                c >= 135 -> out += Ev("냉각수온이 ${f0(c)}℃ 로 나와요 — 센서선이 단락된 값이에요", w("_wire@ect" to 1.2, "ect" to 1.0, "thermo" to -2.0, "coolow" to -1.0, "fan" to -1.0))
                c > 108 -> out += Ev("냉각수온 ${f0(c)}℃ — 과열이에요. 시동을 끄고 식히세요", w("coolow" to 0.5, "fan" to 0.6, "thermc" to 0.6, "wpump" to 0.4, "hgasket" to 0.4, "thermo" to -2.5))
                f.running && rt > 900 && c < 70 -> out += Ev("시동 후 ${f0(rt / 60)}분인데 냉각수온이 ${f0(c)}℃ 예요", w("thermo" to 1.5, "coolow" to 0.3, "ect" to 0.3, "thermc" to -2.0))
                f.running && c in 80.0..104.0 && has.any { it == "thermo" || it == "ect" || it == "overheat" || it == "s_overheat" || it == "s_fuel" } ->
                    out += Ev("지금 냉각수온은 ${f0(c)}℃ 로 정상이에요", w("thermo" to -1.0, "ect" to -0.4, "thermc" to -0.8, "fan" to -0.4, "coolow" to -0.4))
            }
        }
        f.idle["iat"]?.avg?.let { t -> if (t <= -35) out += Ev("흡기 온도가 ${f0(t)}℃ 로 나와요 — 센서선이 끊긴 값이에요", w("_wire@iat" to 1.4, "_sensor@iat" to 0.6)) else if (t >= 125) out += Ev("흡기 온도가 ${f0(t)}℃ 로 나와요 — 센서선이 단락된 값이에요", w("_wire@iat" to 1.2, "_sensor@iat" to 0.8)) }

        // 전압
        // 24V 상용차는 반으로 나눠 12V 기준과 견줘요. 변환 젠더가 만든 전압은 배터리 상태를 말해 주지 않으니 근거로 쓰지 않아요
        f.voltage?.takeUnless { Volts.converted(it) }?.let { real ->
            val s = "${f1(real)}V"; val v = real / Volts.k(real); fun ref(x: Double) = Volts.t(x, real)
            when {
                f.running && v > 15.0 -> out += Ev("시동 중 전압 $s — 과충전이에요", w("alt" to 2.4, "batt" to -0.5, "belt" to -1.5))
                f.running && v < 12.8 -> out += Ev("시동 중 전압 $s — 충전이 모자라요(보통 ${ref(13.5)}~${ref(14.8)}V)", w("alt" to 1.4, "belt" to 0.7, "ground" to 0.4, "ibs" to 0.5, "hvsupply" to 1.0, "parasit" to -0.8))
                f.running && v >= 13.2 -> out += Ev("시동 중 전압 $s — 충전은 정상이에요", w("alt" to -1.8, "belt" to -1.0, "hvsupply" to -1.6, "ibs" to -0.4, "batt" to 0.3, "parasit" to 0.3))
                !f.running && v < 12.1 -> out += Ev("시동 끈 전압 $s — 배터리가 약해요(${ref(12.4)}V 이상이 좋아요)", w("batt" to 1.2, "parasit" to 0.5, "lowv" to 0.8, "starter" to -0.4))
                !f.running && v >= 12.4 -> out += Ev("시동 끈 전압 $s — 충분해요", w("batt" to -0.6))
            }
        }

        // 산소센서·촉매
        val o2f = f.idle["o2_b1s1"]; val o2r = f.idle["o2_b1s2"]
        if (spark && f.running && f.warm) {
            if (o2f != null && o2f.n >= 6) { if (o2f.span > 0.4) out += Ev("앞 산소센서가 ${"%.2f".format(o2f.min)}~${"%.2f".format(o2f.max)}V 를 잘 오가요", w("o2f" to -1.0, "_wire@o2front" to -0.8))
                else if (o2f.span < 0.1 && "o2front" in has) out += Ev("앞 산소센서가 ${"%.2f".format(o2f.avg)}V 에 멈춰 있어요", w("o2f" to 0.8, "_wire@o2front" to 0.6)) }
            if (o2r != null && o2r.n >= 6 && "cat" in has) { if (o2r.span > 0.35 && (o2f == null || o2r.span > o2f.span * 0.7)) out += Ev("뒤 산소센서가 ${"%.2f".format(o2r.min)}~${"%.2f".format(o2r.max)}V 로 크게 흔들려요 — 촉매가 산소를 못 잡아요", w("cat" to 1.0, "exleak" to 0.3))
                else if (o2r.span < 0.2) out += Ev("뒤 산소센서는 잔잔해요(${"%.2f".format(o2r.avg)}V)", w("cat" to -0.9, "o2r" to 0.4, "exleak" to 0.2)) }
        }
        // 온보드 시험
        f.mode06.filter { it.mid !in 0xA1..0xAD && (!it.pass || (it.max > it.min && minOf(it.value - it.min, it.max - it.value).toDouble() / (it.max - it.min) < 0.08)) }.take(3).forEach { m ->
            val nm = dev.semanti.scan.core.obd.Mode06Names.mid(m.mid)
            val eff = when (m.mid) { 0x21, 0x22 -> w("cat" to 0.7); in 0x01..0x08 -> w("o2f" to 0.4, "o2r" to 0.3); 0x31 -> w("egrc" to 0.6, "egrv" to 0.4); in 0x39..0x3D -> w("evhose" to 0.4, "cap" to 0.3, "purge" to 0.3); in 0x41..0x48 -> w("_sensor@o2heat" to 0.8); 0x81, 0x82 -> w("vleak" to 0.2, "lpump" to 0.2, "injleak" to 0.2); 0xB0 -> w("dpfclog" to 0.6); else -> emptyMap() }
            if (eff.isNotEmpty()) out += Ev("온보드 시험 '$nm' 이 " + (if (m.pass) "합격선에 가까워요" else "불합격이에요") + "(${m.value}, 범위 ${m.min}~${m.max})", eff)
        }

        // 고장 순간
        if (f.freeze.isNotEmpty() && (f.freezeDtc == null || p.codes.any { it.code == f.freezeDtc })) {
            val r = f.freeze["rpm"]; val l = f.freeze["load"]; val c = f.freeze["coolant"]; val s = f.freeze["speed"]
            val where = listOfNotNull(r?.let { "${f0(it)}rpm" }, l?.let { "부하 ${f0(it)}%" }, s?.let { "${f0(it)}km/h" }, c?.let { "냉각수 ${f0(it)}℃" }).joinToString(" · ")
            val eff = HashMap<String, Double>(); fun add(vararg x: Pair<String, Double>) = x.forEach { (k, v) -> eff[k] = (eff[k] ?: 0.0) + v }
            var tag = ""
            if (r != null && s != null && s < 3 && r < 1100) { tag = " — 공회전에서 떴어요"; add("vleak" to 0.4, "thr" to 0.3, "egro" to 0.3, "purge" to 0.2, "pcv" to 0.2) }
            else if ((l ?: 0.0) > 70 || (r ?: 0.0) > 3000) { tag = " — 힘을 쓸 때 떴어요"; add("coil" to 0.4, "plug" to 0.5, "lpump" to 0.6, "ffilter" to 0.5, "boostleak" to 0.3, "hpump" to 0.4, "catclog" to 0.2, "vleak" to -0.6) }
            if (c != null && c < 45) { tag += if (tag.isEmpty()) " — 식어 있을 때 떴어요" else " (식은 상태)"; add("injleak" to 0.3, "comp" to 0.2, "glow" to 0.4, "ect" to 0.2, "ivcarbon" to 0.5, "lifter" to 0.2) }
            if (where.isNotEmpty() && eff.isNotEmpty()) out += Ev("고장 순간: $where$tag", eff)
            freezeTrim(f, spark, l)?.let { out += it }
        }
        air(f, idleNow, out)
        // 지운 지 얼마 안 돼서 다시 뜬 코드는 우연히 한 번 뜬 게 아니에요
        val since = f.idle["clr_distance"]?.avg; val warm = f.idle["warmups"]?.avg
        if (p.codes.any { it.live } && since != null && since < 60 && (warm ?: 0.0) <= 4) out += Ev("지운 뒤 ${f0(since)}km 만에 다시 떴어요 — 지금도 있는 고장이에요", w("lowv" to -1.3, "_wire" to 0.1, "follow" to -0.2))

        // 코드 모양(회로 낮음·높음·단선 / 성능)
        p.families.filter { !it.symptom }.forEach { fam ->
            val c = p.codes.firstOrNull { fam.hits(it.code) } ?: return@forEach
            val t = ObdEx.get(c.code)?.title?.lowercase() ?: ""
            when {
                t.contains("circuit low") || t.contains("circuit high") || t.contains("/open") || t.contains("circuit open") || t.contains("shorted") || Regex("low (input|voltage)|high (input|voltage)").containsMatchIn(t) ->
                    out += Ev("${c.code} 코드는 전기 신호가 끊기거나 눌렸다는 뜻이에요", w("_wire@${fam.id}" to 0.6, "_sensor@${fam.id}" to 0.3, "_power@${fam.id}" to 0.3) + MECH[fam.id].orEmpty().associateWith { -0.8 })
                t.contains("range/performance") || t.contains("performance") || t.contains("slow") || t.contains("stuck") ->
                    out += Ev("${c.code} 코드는 신호는 오는데 값이 맞지 않는다는 뜻이에요", w("_wire@${fam.id}" to -0.5) + MECH[fam.id].orEmpty().associateWith { 0.4 })
                t.contains("intermittent") || t.contains("erratic") -> out += Ev("${c.code} 코드는 신호가 가끔 끊긴다는 뜻이에요", w("_wire@${fam.id}" to 0.9))
            }
        }
        // 지금 고장인지
        if (p.codes.isNotEmpty() && p.codes.none { it.live }) out += Ev("지금은 정상이고 기록만 남은 코드예요(${p.codes.first().state})", w("_wire" to 0.5, "coilw" to 0.3, "injw" to 0.3, "lowv" to 0.8, "can" to 0.3, "modecu" to -0.6, "_ecu" to -0.6))

        // 통신
        if ("can" in has || "canbus" in has) {
            val lost = p.codes.filter { "can" in has && Kb.default.byId.getValue("can").hits(it.code) }
            val who = lost.map { it.tx }.distinct()
            if (who.size >= 3) out += Ev("제어기 ${who.size}개가 함께 통신 끊김을 알려요 — 공통 원인이에요", w("can" to 0.8, "lowv" to 0.7, "modpow" to 0.3, "modecu" to -0.2))
            else if (who.size == 1) out += Ev("통신 끊김을 알린 제어기는 ${lost.first().system} 하나예요", w("can" to -0.4, "lowv" to 0.4))
            lost.mapNotNull { c -> LOST[c.code]?.let { c to it } }.distinctBy { it.second }.take(3).forEach { (c, tx) ->
                val name = dev.semanti.scan.core.uds.EcuHints.nameFor(tx.toInt(16), dev.semanti.scan.core.vehicle.Brand.KIA) ?: tx
                if (tx in f.answered) out += Ev("${c.code} 의 상대인 ${Advisor.josa(name, "은", "는")} 지금 정상으로 응답해요", w("modpow" to -1.2, "can" to -0.5, "modecu" to -0.9, "lowv" to 1.0))
                else if (tx in f.silent) out += Ev("${c.code} 의 상대인 ${Advisor.josa(name, "이", "가")} 지금도 응답이 없어요", w("modpow" to 1.2, "can" to 0.8, "modecu" to 0.5, "lowv" to -1.4))
            }
        }

        // 주행거리·연료 잔량
        f.mileageKm?.let { k ->
            if (k >= 100_000) out += Ev("주행거리 ${"%,d".format(k)}km", w("plug" to 0.4, "chain" to 0.3, "cat" to 0.4, "mount" to 0.4, "dpfash" to 0.8, "o2f" to 0.2, "thermo" to 0.2, "phaser" to 0.2, "link" to 0.3, "strut" to 0.3))
            else if (k <= 40_000) out += Ev("주행거리 ${"%,d".format(k)}km 로 짧아요", w("plug" to -0.7, "chain" to -0.9, "cat" to -0.9, "mount" to -0.6, "dpfash" to -1.6, "phaser" to -0.5, "turbo" to -0.4, "comp" to -0.4, "bearing" to -0.3))
        }
        f.idle["fuel_level"]?.avg?.let { l -> if (l < 8 && p.families.any { it.causes.containsKey("fquality") || it.causes.containsKey("lpump") }) out += Ev("연료가 ${f0(l)}% 밖에 없어요", w("fquality" to 1.0, "lpump" to 0.3)) }
        return out
    }

    /** 고장이 난 순간의 연료 보정. 지금은 정상이어도 그때 무엇이 모자랐는지 남아 있어요 */
    private fun freezeTrim(f: Facts, spark: Boolean, load: Double?): Ev? {
        if (!spark) return null
        val t = listOf(1, 2).mapNotNull { b -> val s = f.freeze["stft$b"]; val l = f.freeze["ltft$b"]; if (s == null && l == null) null else (s ?: 0.0) + (l ?: 0.0) }.maxByOrNull { abs(it) } ?: return null
        val now = f.worstTrim(); val s = "고장 순간 연료 보정 합 ${pct(t)}"; val high = (load ?: 0.0) > 55
        // 지금 공회전도 같은 쪽으로 치우쳐 있으면 새 단서가 아니라 같은 단서예요. 두 번 세면 한 실린더 실화를 흡기 누설로 몰아요
        if (now != null && !high && abs(now) > 9 && abs(t) > 9 && (now > 0) == (t > 0)) return Ev("$s — 지금과 같아요", if (t > 0) w("vleak" to 0.1, "lpump" to 0.1, "maf" to 0.1, "coil" to -0.1) else w("injleak" to 0.1, "purge" to 0.1, "vleak" to -0.1))
        return when {
            t > 13 && high && now != null && now < 9 -> Ev("$s, 지금 공회전은 ${pct(now)} — 힘을 쓸 때만 연료가 모자라요", w("lpump" to 1.1, "ffilter" to 0.9, "fprelay" to 0.3, "maf" to 0.5, "hpump" to 0.4, "vleak" to -1.0, "pcv" to -0.7))
            t > 13 -> Ev("$s — 희박했어요", w("vleak" to 0.5, "pcv" to 0.2, "lpump" to 0.6, "ffilter" to 0.4, "maf" to 0.5, "exleak" to 0.2, "coil" to -0.5, "plug" to -0.4, "purge" to -0.5, "injleak" to -0.8))
            t < -13 -> Ev("$s — 농후했어요", w("injleak" to 0.8, "purge" to 0.8, "maf" to 0.4, "railreg" to 0.4, "vleak" to -0.8, "lpump" to -0.7))
            abs(t) < 8 -> Ev("$s — 그때도 연료는 맞았어요", w("vleak" to -0.6, "pcv" to -0.4, "lpump" to -0.5, "ffilter" to -0.4, "maf" to -0.4, "injleak" to -0.4, "purge" to -0.4, "coil" to 0.3, "plug" to 0.3))
            else -> null
        }
    }

    /** 흡기압·회전수·온도로 계산한 공기량과 센서가 잰 공기량 견주기. 두 센서가 서로를 검산해요 */
    fun airModel(rpm: Double, mapKpa: Double, iatC: Double, liters: Double): Double = rpm / 120 * liters * mapKpa * 28.97 / (8.314 * (iatC + 273.15))
    private fun air(f: Facts, idleNow: Boolean, out: MutableList<Ev>) {
        if (!f.kind.spark || f.kind == EngineKind.HYBRID || !f.warm) return
        val d = f.displacementL?.takeIf { it > 0.5 } ?: return; val iat = f.idle["iat"]?.avg?.takeIf { it in -20.0..90.0 } ?: 30.0
        fun ratio(m: Map<String, Stat>): Double? { val g = m["maf"]?.avg ?: return null; val p = m["map"]?.avg ?: return null; val r = m["rpm"]?.avg ?: return null; return if (r < 500 || p < 15 || g <= 0) null else g / airModel(r, p, iat, d) }
        val hi = ratio(f.rev)
        // 회전수를 올린 구간이 있으면 그쪽이 더 믿을 만해요(흡기 누설의 영향이 작아요)
        if (hi != null) { val s = "2500rpm 에서 공기량 센서 값이 계산값의 ${f0(hi * 100)}%"
            if (hi < 0.55) out += Ev("$s — 적게 재요", w("maf" to 1.3, "vleak" to -0.4, "maps" to 0.4)) else if (hi > 1.15) out += Ev("$s — 많게 재요", w("maf" to 1.4, "maps" to 0.6, "injleak" to -0.5, "purge" to -0.5)) else out += Ev("$s — 두 센서가 서로 맞아요", w("maf" to -1.1, "maps" to -0.9)) }
        else if (idleNow) f.idle["map"]?.avg?.takeIf { it < 50 }?.let { ratio(f.idle) }?.let { x -> val s = "공회전 공기량이 흡기압으로 계산한 값의 ${f0(x * 100)}%"
            if (x < 0.42) out += Ev("$s — 센서를 안 거친 공기가 있거나 적게 재요", w("vleak" to 0.5, "maf" to 0.7, "maps" to 0.3)) else if (x > 1.08) out += Ev("$s — 많게 재요", w("maf" to 1.2, "maps" to 0.5, "injleak" to -0.4, "purge" to -0.4)) }
    }

    /** 디젤 전용 값: 목표와 실제를 나란히 보내는 차에서는 '못 따라가는 것'이 바로 보여요 */
    private fun diesel(f: Facts, idleNow: Boolean, out: MutableList<Ev>) {
        fun v(k: String) = f.idle[k]?.avg
        val rc = v("rail_cmd"); val ra = v("rail_act") ?: v("frp")
        if (f.running && rc != null && ra != null && rc > 5000) { val r = ra / rc; val s = "레일 압력 목표 ${f0(rc / 1000)} · 실제 ${f0(ra / 1000)}MPa"
            if (r < 0.88) out += Ev("$s — 목표에 못 미쳐요", w("ffilter" to 0.7, "lpump" to 0.5, "hpump" to 0.7, "railreg" to 0.7, "retflow" to 0.9, "fair" to 0.5, "railsens" to 0.2))
            else if (r > 1.12) out += Ev("$s — 목표보다 높아요", w("railreg" to 1.2, "railsens" to 0.5))
            else out += Ev("$s — 잘 따라가요", w("ffilter" to -0.5, "hpump" to -0.7, "railreg" to -0.7, "retflow" to -0.7, "lpump" to -0.5, "railsens" to -0.2)) }
        val vc = v("vgt_cmd"); val va = v("vgt_act")
        if (f.running && vc != null && va != null) { val d = abs(vc - va); val s = "VGT 목표 ${f0(vc)}% · 실제 ${f0(va)}%"
            if (d > 12) out += Ev("$s — 날개가 명령을 못 따라가요", w("vgt" to 1.6, "_wire@boostckt" to 0.3, "boostleak" to -0.4)) else if (d < 5) out += Ev("$s — 잘 따라가요", w("vgt" to -0.8, "boostleak" to 0.2)) }
        val bc = v("boost_cmd"); val ba = v("boost_act")
        if (f.running && bc != null && ba != null) { val d = ba - bc; val s = "과급압 목표 ${f0(bc)} · 실제 ${f0(ba)}kPa"
            if (d < -12) out += Ev("$s — 모자라요", w("boostleak" to 0.8, "vgt" to 0.6, "wgate" to 0.5, "turbo" to 0.3, "boosts" to 0.3)) else if (d > 15) out += Ev("$s — 넘쳐요", w("vgt" to 0.9, "wgate" to 0.6, "boosts" to 0.6, "boostleak" to -0.8)) }
        val ec = v("egr_a_cmd"); val ea = v("egr_a_act")
        if (f.running && ec != null && ea != null) { val d = ea - ec; val s = "EGR 밸브 목표 ${f0(ec)}% · 실제 ${f0(ea)}%"
            if (ec < 4 && ea > 8) out += Ev("$s — 닫으라고 했는데 열려 있어요", w("egro" to 1.6, "egrv" to 0.5, "egrc" to -0.6)) else if (abs(d) > 12) out += Ev("$s — 명령을 못 따라가요", w("egrv" to 1.3, "egro" to 0.5, "_wire@egrckt" to 0.3))
            else if (abs(d) < 5) out += Ev("$s — 잘 따라가요", w("egrv" to -0.8, "egro" to -0.6)) }
        if (idleNow) v("dpf_dp")?.let { p -> val s = "공회전 DPF 차압 ${"%.1f".format(p)}kPa"
            when { p > 3 -> out += Ev("$s — 많이 막혔어요(보통 1.5 아래)", w("dpfclog" to 1.4, "dpfash" to 0.8, "dpfs" to 0.2, "shorttrip" to 0.4))
                p > 1.8 -> out += Ev("$s — 조금 높아요(보통 1.5 아래)", w("dpfclog" to 0.7, "dpfash" to 0.4, "shorttrip" to 0.3))
                p < -0.15 -> out += Ev("$s — 거꾸로 나와요. 호스가 바뀌었거나 센서가 틀어졌어요", w("dpfs" to 1.6, "dpfclog" to -0.8, "dpfash" to -0.8))
                f.running && p < 0.02 -> out += Ev("$s — 시동 중인데 0 이에요. 호스가 빠졌거나 막혔을 수 있어요", w("dpfs" to 1.2, "dpfclog" to -0.6, "dpfash" to -0.6))
                f.running -> out += Ev("$s — 정상 범위예요", w("dpfclog" to -1.1, "dpfash" to -0.7, "dpfs" to 0.2)) } }
        v("dpf_regen_pct")?.let { p -> if (p >= 90) out += Ev("DPF 재생 필요도 ${f0(p)}% — 재생할 때가 됐어요", w("dpfclog" to 0.7, "shorttrip" to 0.5)) else if (p < 50) out += Ev("DPF 재생 필요도 ${f0(p)}% — 아직 여유 있어요", w("dpfclog" to -0.8, "shorttrip" to -0.5)) }
        v("dpf_regen_km")?.let { k -> if (k in 1.0..180.0) out += Ev("DPF 를 평균 ${f0(k)}km 마다 재생해요 — 간격이 짧아요(보통 300km 이상)", w("dpfash" to 0.7, "dpfclog" to 0.4, "shorttrip" to 0.6, "egro" to 0.3, "inj" to 0.3)) else if (k > 300) out += Ev("DPF 재생 간격 평균 ${f0(k)}km — 정상이에요", w("dpfash" to -0.6, "shorttrip" to -0.6)) }
        if ((f.idle["dpf_regen"]?.max ?: 0.0) == 1.0) out += Ev("지금 DPF 재생 중이라 공회전 값이 평소와 달라요", w("dpfclog" to 0.2, "egro" to -0.2, "maf" to -0.2))
        v("def_level")?.let { l -> if (l < 8) out += Ev("요소수가 ${f0(l)}% 밖에 없어요", w("def" to 1.6)) else out += Ev("요소수 잔량 ${f0(l)}%", w("def" to -0.4)) }
        val e1 = v("egt_1"); val e2 = v("egt_2")
        listOf(1 to e1, 2 to e2).forEach { (n, t) -> if (t != null && (t < -30 || t > 1200)) out += Ev("배기 온도 $n 번 센서가 ${f0(t)}℃ 로 나와요 — 선이 끊기거나 단락된 값이에요", w("egts" to 1.4, "_wire@egt" to 0.8, "dpfclog" to -0.3)) }
    }

    /** 묶음마다 '기계 쪽' 원인(회로형 코드면 덜 의심) */
    /** 휠 속도 코드가 가리키는 바퀴(제조사마다 번호가 달라서 '서로 다른 바퀴인지'만 알면 돼요) */
    private fun wheel(code: String): Int? { val n = code.takeIf { it.length == 5 && it[0] == 'C' }?.drop(1)?.toIntOrNull(16) ?: return null
        return when (n) { in 0x30..0x32 -> 0; in 0x33..0x35 -> 1; in 0x36..0x38 -> 2; in 0x39..0x3B -> 3; in 0x3C..0x3E -> 7; 0x40 -> 4; 0x45 -> 5; 0x50 -> 6; in 0x500..0x505 -> 0; in 0x506..0x50B -> 1; in 0x50C..0x511 -> 2; in 0x512..0x517 -> 3; in 0x1200..0x120B -> 10 + (n - 0x1200) / 3; else -> null } }

    private val MECH = mapOf("maf" to listOf("afilter", "vleak", "boostleak", "egro"), "map" to listOf("vleak", "egro"), "ect" to listOf("coolow", "thermo"), "o2front" to listOf("exleak", "vleak"), "o2rear" to listOf("exleak", "cat"),
        "etc" to listOf("thr"), "evpress" to listOf("evhose", "ccv"), "evpurge" to listOf("evhose"), "evvent" to listOf("evhose"), "egrckt" to listOf("egro"), "cam" to listOf("chain"), "crank" to listOf("tonering"), "knock" to listOf("knockreal"),
        "wss" to listOf("wring", "wsdirt"), "railsens" to listOf("railreg"), "railreg" to listOf("ffilter", "hpump", "lpump"), "dpfs" to listOf("dpfclog"), "tsol" to listOf("atf", "tclutch"), "ttemp" to listOf("atf"), "oilp" to listOf("oil", "bearing"))
}

package dev.semanti.scan.core.diag

import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.Jargon

/** AI 에게 한 번 묻는 데 필요한 것 전부. schema 가 있으면 그 모양의 JSON 으로만 답하게 해요 */
data class AiAsk(val system: String, val user: String, val schema: Map<String, Any?>? = null, val maxTokens: Int = 400, /** 같이 볼 사진(JPEG) */ val image: ByteArray? = null)

/** 사진을 본 결과. outcome 이 있으면 지금 하던 확인 시험의 그 결과로 보인다는 뜻이에요(사람이 눌러야 답으로 들어가요) */
data class PhotoRead(val text: String, val outcome: Outcome? = null)

/** AI 소견: 앱이 고른 후보 중에서 고른 순서와 이유, 한 단락 설명 */
data class Opinion(val picks: List<Pair<String, String>>, val summary: String, val model: String = "", val seconds: Double = 0.0)

/**
 * AI 에게 줄 글을 만드는 곳. AI 는 차를 직접 다루지 않고, 앱이 읽은 값과 규칙이 고른 후보를 보고 판단·설명만 해요.
 * 그래서 작은 모델도 "값을 알려 주세요" 라고 되묻지 않고 바로 이 차 이야기를 해요.
 */
object Advisor {
    const val SYSTEM = "너는 자동차 정비 진단 보조야. 아래에 적힌 '차에서 읽은 값'과 '원인 후보'만 보고 판단해. 적혀 있지 않은 값이나 부품을 지어내지 마. 한국어로 짧게 써."

    fun letters(v: ProblemView, n: Int = 5): List<Pair<String, Candidate>> = v.shown.take(n).mapIndexed { i, c -> ('A' + i).toString() to c }

    private fun kindName(k: EngineKind) = if (k == EngineKind.UNKNOWN) "" else k.label

    fun factsBlock(s: DiagSession, v: ProblemView, maxEv: Int = 9): String = buildString {
        val f = s.facts
        val car = listOf(f.vehicle, kindName(f.kind).takeIf { it !in f.vehicle } ?: "", f.displacementL?.let { "${it}L" } ?: "", f.mileageKm?.let { "${"%,d".format(it)}km" } ?: "").filter { it.isNotBlank() }.distinct().joinToString(" ")
        if (car.isNotBlank()) appendLine("차: $car")
        f.symptom?.let { id -> s.kb.byId[id]?.let { appendLine("손님이 말한 증상: ${it.title}") } }
        if (f.note.isNotBlank()) appendLine("손님 말: ${f.note.take(160)}")
        appendLine("[차에서 읽은 값]")
        v.problem.codes.take(6).forEach { appendLine("- 고장코드 ${it.code} ${it.desc.take(50)} (${it.state})") }
        if (v.problem.codes.isEmpty()) appendLine(if (f.codes.isEmpty() && f.answered.isNotEmpty()) (if (f.missed.isEmpty()) "- 고장코드 없음" else "- 읽은 곳에는 고장코드 없음") else "- 이 증상과 이어지는 고장코드 없음")
        if (f.missed.isNotEmpty()) appendLine("- 고장코드를 끝까지 못 읽은 곳: ${f.missed.take(4).joinToString(", ")}. 여기에 고장이 있는지는 몰라요")
        v.evidence.take(maxEv).forEach { appendLine("- ${it.text.replace(" — ", ", ")}") }
        v.done.forEachIndexed { i, (t, o) -> appendLine("- 확인 시험 '${t.title}' 결과: ${o.label}" + v.doneDetail.getOrElse(i) { "" }.let { if (it.isBlank()) "" else " ($it)" }) }
        val others = s.problems.filter { it.id != v.problem.id }.flatMap { it.codes }.map { it.code }.distinct().take(5)
        if (others.isNotEmpty()) appendLine("- 따로 볼 다른 코드: ${others.joinToString(", ")}")
    }.trimEnd()

    fun candidatesBlock(v: ProblemView, n: Int = 5): String = letters(v, n).joinToString("\n") { (l, c) -> "$l. ${c.name}" }

    /** 앱이 계산한 순서와 이유(작은 모델은 이걸 풀어 쓰기만 해요) */
    private fun rankedBlock(v: ProblemView, n: Int): String = v.shown.take(n).mapIndexed { i, c ->
        val up = c.reasons.filter { it.weight >= 0.3 }.take(3).joinToString(" / ") { it.text.replace(" — ", ", ") }
        val down = c.reasons.filter { it.weight <= -0.5 }.take(1).joinToString { it.text.replace(" — ", ", ") }
        "${i + 1}위 ${c.name} ${c.pct}%" + (if (up.isBlank()) "" else " · 근거: $up") + (if (down.isBlank()) "" else " · 반대 근거: $down")
    }.joinToString("\n")

    /**
     * 소견 부탁. 실제 모델로 재 보니 E2B 이하는 후보 순서를 자주 뒤집어서(값이 정상인데 고장으로 읽음) 순서는 규칙에 맡기고 설명만 시켜요.
     * 3 이상(E4B·Claude 등)은 후보 고르기까지 맡기고 그 표를 조금 반영해요.
     * @param owner 일반인용: 설명을 차 주인이 알아듣는 말로 쓰게 해요
     */
    fun opinion(s: DiagSession, v: ProblemView, smart: Int, owner: Boolean = false): AiAsk {
        val next = v.tests.firstOrNull()?.takeIf { !v.settled }
        if (smart <= 2) {
            val user = buildString {
                val car = listOf(s.facts.vehicle, s.facts.mileageKm?.let { "${"%,d".format(it)}km" } ?: "").filter { it.isNotBlank() }.joinToString(" ")
                if (car.isNotBlank()) appendLine("차: $car")
                s.facts.symptom?.let { id -> s.kb.byId[id]?.let { appendLine("손님이 말한 증상: ${it.title}") } }
                if (s.facts.note.isNotBlank()) appendLine("손님 말: ${s.facts.note.take(120)}")
                v.problem.codes.take(4).forEach { appendLine("고장코드 ${it.code} ${it.desc.take(46)}") }
                appendLine("[앱이 계산한 원인 순서]"); appendLine(rankedBlock(v, if (smart == 1) 1 else 3))
                v.done.forEachIndexed { i, (t, o) -> appendLine("확인 결과: ${t.title} → ${o.label} ${v.doneDetail.getOrElse(i) { "" }}".trim()) }
                if (v.top.why.isNotBlank()) appendLine("[1위 원리] ${v.top.why}")
                next?.let { appendLine("[다음에 할 확인] ${it.title}: ${it.test.how.take(110)}") } ?: appendLine("[조치] ${v.top.fix}")
                v.note?.let { appendLine("[참고] $it") }
                appendLine()
                append(if (smart == 1) "위 내용만 가지고, 1위 원인이 왜 의심되는지 정비사가 손님에게 말하듯 해요체 두 문장으로 써. 숫자는 위에 있는 것만 써."
                    else "위 순서를 그대로 따라. 1위 원인이 왜 가장 의심되는지, 다음 확인으로 무엇이 갈리는지 해요체 세 문장으로 써. 숫자는 위에 있는 것만 써.\n말투 예: \"왼쪽 앞바퀴 센서가 제일 의심돼요. 다른 바퀴는 속도가 같이 나오는데 여기만 0으로 나오거든요. 센서를 닦아 보고 그대로면 배선을 봐야 해요.\"")
            }
            val props = linkedMapOf<String, Any?>("summary" to mapOf("type" to "string", "maxLength" to (if (smart == 1) 240 else 340)))
            return AiAsk("너는 손님에게 차 상태를 설명하는 자동차 정비사야. 아래 적힌 내용만 쓰고, 적혀 있지 않은 값이나 부품을 지어내지 마. 한국어로 써." + (if (owner) " $EASY" else ""), user,
                mapOf("type" to "object", "properties" to props, "required" to props.keys.toList(), "additionalProperties" to false), if (smart == 1) 240 else 360)
        }
        val l = letters(v, 6)
        val user = buildString {
            appendLine(factsBlock(s, v, 10))
            appendLine("[원인 후보와 앱이 계산한 의심 정도]"); appendLine(l.joinToString("\n") { (k, c) -> "$k. ${c.name} ${c.pct}%" })
            next?.let { appendLine("[다음 확인] ${it.title}") }
            v.note?.let { appendLine("[참고] $it") }
            if (owner) s.kb.drive(v.problem.families.map { it.id })?.let { appendLine("[계속 타도 되나] ${it.label}: ${it.text}") }
            appendLine()
            append("정상이라고 적힌 값은 고장 근거로 쓰지 마. 후보 가운데 가능성 높은 순서로 ${minOf(3, l.size)}개를 골라 이유를 읽은 값의 숫자로 써. summary 에는 1위가 왜 의심되고 무엇으로 가를지 정비사가 손님에게 말하듯 해요체 세 문장으로 써." + (if (owner) " summary 는 지금 타도 되는지부터 말해. $EASY" else ""))
        }
        val schema: Map<String, Any?> = mapOf("type" to "object", "properties" to linkedMapOf(
            "top" to mapOf("type" to "array", "minItems" to 1, "maxItems" to minOf(3, l.size), "items" to mapOf("type" to "object",
                "properties" to linkedMapOf("id" to mapOf("type" to "string", "enum" to l.map { it.first }), "why" to mapOf("type" to "string", "maxLength" to 120)), "required" to listOf("id", "why"), "additionalProperties" to false)),
            "summary" to mapOf("type" to "string", "maxLength" to 340)), "required" to listOf("top", "summary"), "additionalProperties" to false)
        return AiAsk(SYSTEM, user, schema, 560)
    }

    /** 답 읽기. 모양이 깨졌거나 후보에 없는 걸 골랐으면 그 부분만 버려요 */
    fun parse(text: String, v: ProblemView, n: Int = 6): Opinion? {
        val l = letters(v, n).toMap()
        val body = text.substringAfter("```json", text).substringBefore("```").let { t -> val a = t.indexOf('{'); val b = t.lastIndexOf('}'); if (a in 0 until b) t.substring(a, b + 1) else if (a >= 0) close(t.substring(a)) else return text.trim().takeIf { it.length > 10 && !it.startsWith("[") }?.let { Opinion(emptyList(), tidy(it, 400)) } }
        val m = runCatching { Json.parse(body).obj() }.getOrElse { runCatching { Json.parse(close(body)).obj() }.getOrNull() } ?: return null
        val picks = m["top"].arr().mapNotNull { x -> val o = x.obj(); val c = l[o.str("id")?.trim()?.uppercase()] ?: return@mapNotNull null; c.key to tidy(o.str("why") ?: "", 120) }.distinctBy { it.first }
        val sum = tidy(m.str("summary") ?: "", 340)
        if (picks.isEmpty() && sum.isBlank()) return null
        return Opinion(picks, sum)
    }
    /** 끊긴 JSON 을 닫아 봐요 */
    private fun close(t: String): String { var q = false; var esc = false; val st = ArrayDeque<Char>()
        t.forEach { c -> if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') q = !q else if (!q) when (c) { '{' -> st.addLast('}'); '[' -> st.addLast(']'); '}', ']' -> st.removeLastOrNull() } }
        return t + (if (q) "\"" else "") + st.reversed().joinToString("") }

    private val MATH = listOf("\\Omega" to "Ω", "\\omega" to "ω", "\\pm" to "±", "\\times" to "×", "\\cdot" to "·", "\\approx" to "약 ", "\\circ" to "°", "\\sim" to "~", "\\leq" to "≤", "\\geq" to "≥", "\\le" to "≤", "\\ge" to "≥", "\\rightarrow" to "→", "\\to" to "→", "\\mu" to "µ", "\\%" to "%", "\\," to "", "\\ " to " ")
    /** 작은 모델이 숫자와 단위를 수식 기호($0.79\\ \\Omega$)로 쓰는 버릇을 보통 글로 되돌려요 */
    fun unmath(s: String): String {
        if ('$' !in s && '\\' !in s) return s
        var t = s.replace(Regex("\\\\(?:text|mathrm|mathbf|rm)\\{([^}]*)\\}"), "$1"); MATH.forEach { (a, b) -> t = t.replace(a, b) }
        return t.replace(Regex("\\^\\{?°\\}?"), "°").replace(Regex("\\\\[A-Za-z]+"), "").replace(Regex("\\$+"), "").replace(Regex("[ \\t]{2,}"), " ").replace("° C", "°C")
    }

    /** 제일 작은 모델은 한 줄로 끝내는 일이 잦아요. 짧게 끝났으면 수첩에 적힌 현장 요령을 그대로 덧붙여요 */
    fun fill(text: String, notes: List<CraftNote>, smart: Int): String = notes.firstOrNull()?.takeIf { smart < 2 && text.isNotBlank() && text.length < 60 }?.let { "$text\n\n${it.shop}\n\n**헛교환·주의** ${it.trap}" } ?: text
    /** 글 다듬기: 후보 글자(A·B)를 말로 쓴 것, 마크다운, 문장 가운데서 끊긴 꼬리를 정리해요 */
    fun tidy(s: String, max: Int): String {
        var t = unmath(s).replace("**", "").replace(Regex("\\s+"), " ").trim().trim('"')
        val cut = t.length >= max - 2
        if (cut || (t.isNotEmpty() && t.last() !in ".!?。요다음함됨" && t.length > max * 0.9)) { val i = t.lastIndexOfAny(charArrayOf('.', '!', '?')); if (i > t.length / 3) t = t.substring(0, i + 1) else if (cut) t = t.take(max - 1).substringBeforeLast(' ') + "…" }
        return t
    }

    /** 줄이 살아 있어야 하는 글(지침서 정리) 다듬기 */
    fun lines(s: String): String = unmath(s).replace("**", "").replace("#", "").lines().map { it.trim().replace(Regex("^[*•]\\s*"), "- ") }.filter { it.isNotBlank() }.joinToString("\n").take(1600)

    /** AI 없이 규칙만으로 쓰는 한 단락(모델이 없거나 답이 이상할 때도 이걸 보여 줘요) */
    fun plain(s: DiagSession, v: ProblemView): String = buildString {
        val t = v.top; val good = t.reasons.filter { it.weight >= 0.3 && !it.text.startsWith("주행거리") && !it.text.startsWith("코드·증상") }.take(2)
        val second = v.candidates.getOrNull(1)?.takeIf { it.p > t.p * 0.6 && !t.confirmed }
        append(when { t.confirmed && t.p >= 0.5 -> "${josa(t.name, "이", "가")} 원인으로 확인됐어요. "; t.p >= 0.4 -> "${josa(t.name, "이", "가")} 가장 의심돼요. "; else -> "아직 하나로 좁혀지지 않았어요. 지금은 ${josa(t.name, "이", "가")} 제일 앞이에요. " })
        if (good.isNotEmpty()) append(good.joinToString(" ") { sentence(it.text) } + " ")
        if (t.why.isNotBlank() && (t.p >= 0.3 || t.confirmed)) append(t.why.trimEnd('.') + ". ")
        if (second != null) append("${josa(second.name, "도", "도")} 비슷하게 의심돼요. ")
    }.trim()
    private fun sentence(t: String) = t.replace(" — ", ", ").trimEnd('.') + "."
    fun josa(w: String, a: String, b: String): String { val c = w.trimEnd(')').last(); val has = if (c in '가'..'힣') (c - '가') % 28 != 0 else c in "013678LMNR"; return w + if (has) a else b }

    /** 답에 나온 숫자 가운데 앱이 준 적 없는 것(지어냈을 수 있음). 한 자리 수와 번호 매기기는 봐줘요 */
    fun strangeNumbers(answer: String, given: String): List<String> {
        val re = Regex("\\d[\\d,]*(?:\\.\\d+)?"); fun norm(x: String) = x.replace(",", "").trimEnd('.').let { it.toDoubleOrNull()?.let { v -> if (v == Math.rint(v)) v.toLong().toString() else v.toString() } ?: it }
        val known = re.findAll(given).map { norm(it.value) }.toSet()
        return re.findAll(answer).map { it.value }.filter { x -> val n = norm(x); n !in known && (n.toDoubleOrNull() ?: 0.0) >= 10 && !known.any { k -> k.startsWith(n) && k.contains('.') } }.distinct().toList()
    }

    /**
     * 사진 보기. 지금 하던 확인(플러그 빼서 보기, 패드 보기…)이 있으면 그 결과 가운데 어느 것으로 보이는지 고르게 해요.
     * 사진에서 안 보이는 것을 짐작으로 채우면 헛교환이 되니, 안 보이면 안 보인다고 하게 해요.
     */
    fun photo(s: DiagSession?, v: ProblemView?, q: String, test: NextTest?, smart: Int, image: ByteArray, owner: Boolean = false): AiAsk {
        val opts = test?.test?.outcomes?.filter { it.effects.isNotEmpty() }.orEmpty().mapIndexed { i, o -> ('A' + i).toString() to o }
        val sys = "너는 정비소에서 사진을 같이 보는 자동차 정비사야. 사진에 실제로 보이는 것만 말해. 흐리거나 안 보이면 안 보인다고 하고, 어디를 어떻게 다시 찍으면 되는지 말해. 보이지 않는 부품이나 숫자를 지어내지 마. 한국어 해요체로 짧게 써." + (if (owner) " $EASY" else "")
        val user = buildString {
            if (s != null && v != null) { val f = s.facts; appendLine("차: ${f.vehicle}"); appendLine("지금 보는 문제: ${v.problem.title}" + v.problem.codes.take(4).joinToString("") { " · ${it.code}" }); appendLine("의심 순서: " + v.shown.take(3).joinToString(", ") { it.name }) }
            if (opts.isNotEmpty()) { appendLine("지금 하는 확인: ${test!!.title} — ${test.test.how}"); appendLine("고를 수 있는 결과:"); opts.forEach { (l, o) -> appendLine("$l. ${o.label}") }; appendLine("Z. 이 사진으로는 알 수 없음") }
            append(if (q.isBlank()) "이 사진에 무엇이 보이고, 정상인지 아닌지 말해 줘." else "질문: ${q.take(300)}")
            if (opts.isNotEmpty()) append("\nseen 에는 사진에 보이는 것과 그렇게 본 까닭을 두세 문장으로, pick 에는 위 결과 가운데 하나의 글자를 써. 확실하지 않으면 Z.") else append("\n세 문장 안에 답해.")
        }
        val schema = if (opts.isEmpty()) null else mapOf("type" to "object", "properties" to linkedMapOf("seen" to mapOf("type" to "string", "maxLength" to 400), "pick" to mapOf("type" to "string", "enum" to opts.map { it.first } + "Z")), "required" to listOf("seen", "pick"), "additionalProperties" to false)
        return AiAsk(sys, user, schema, if (smart >= 4) 600 else 320, image)
    }
    fun parsePhoto(text: String, test: NextTest?): PhotoRead {
        val opts = test?.test?.outcomes?.filter { it.effects.isNotEmpty() }.orEmpty().mapIndexed { i, o -> ('A' + i).toString() to o }.toMap()
        if (opts.isEmpty()) return PhotoRead(tidy(text, 700))
        val a = text.indexOf('{'); val m = if (a < 0) null else runCatching { Json.parse(text.substring(a, (text.lastIndexOf('}') + 1).takeIf { it > a } ?: text.length)).obj() }.getOrElse { runCatching { Json.parse(close(text.substring(a))).obj() }.getOrNull() }
        return PhotoRead(tidy(m?.str("seen") ?: text, 500).ifBlank { "사진에서 알아볼 만한 것을 찾지 못했어요. 더 가까이, 밝게 찍어 주세요." }, m?.str("pick")?.trim()?.uppercase()?.let { opts[it.take(1)] })
    }

    /** 손님에게 보낼 설명문 부탁(문자·카톡용) */
    fun customerNote(s: DiagSession, v: ProblemView): AiAsk = AiAsk("너는 손님에게 문자로 차 상태를 알려 주는 정비사야. 아래 내용만 쓰고, 적혀 있지 않은 값·부품·가격을 지어내지 마. 어려운 말은 풀어 써. 해요체로 써.",
        factsBlock(s, v, 4) + "\n[판단] ${plain(s, v)}\n[운행] ${s.kb.drive(v.problem.families.map { it.id })?.text ?: ""}\n[다음에 할 일] ${v.tests.firstOrNull()?.takeIf { !v.settled }?.title ?: ("수리: " + v.top.fix)}\n\n위 내용을 손님이 읽을 문자로 네 문장 안에 써. 인사말과 맺음말은 빼.", null, 320)

    /** AI 가 없을 때 쓰는 손님 설명문 */
    fun plainCustomer(s: DiagSession, v: ProblemView): String = listOfNotNull(
        (if (v.problem.codes.isNotEmpty()) "점검해 보니 '${v.problem.title}' 문제가 나왔어요." else "말씀하신 '${v.problem.title}' 증상을 봤어요."), plain(s, v),
        s.kb.drive(v.problem.families.map { it.id })?.text, if (v.settled) "수리는 이렇게 해요: ${v.top.fix.substringBefore(". ")}" else v.tests.firstOrNull()?.let { "다음으로 '${it.title}' 확인을 해 볼게요." }).joinToString(" ") { it.trim().trimEnd('.') + "." }

    /** 고치는 법을 묻는 말인지 */
    fun asksRepair(q: String): Boolean { val t = q.replace(" ", ""); return listOf("고쳐", "고치", "수리", "교환", "교체", "바꿔", "바꾸", "조치", "해결", "고칠").any { it in t } && "언제" !in t }

    /**
     * AI 에게 쓰게 하지 않고 수첩을 그대로 보여 줄 질문. 제일 작은 모델은 "점화코일부터 갈아도 돼?" 에 수첩을 읽고도 "갈아도 돼요" 라고 해서,
     * 부품을 바꿀지 묻는 말은 수첩의 글이 답해요(헛교환을 권하면 안 돼요)
     */
    fun verbatim(q: String, smart: Int): Boolean = smart < 2 && (asksRepair(q) || listOf("갈아", "갈면", "갈까", "갈래").any { it in q.replace(" ", "") } && "언제" !in q)

    private fun asksWhy(q: String): Boolean { val t = q.replace(" ", ""); return listOf("어떻게돼", "어떻게되", "어떻게알", "왜", "원리", "이유", "역할", "차이", "증상", "으면", "나가면", "지면", "나갔는지", "아니야?", "뭐부터").any { it in t } || Router.how(q) }

    /** 이 질문에 읽힐 정비 수첩. 값만 물은 질문(전압 얼마야)에는 붙이지 않아요 */
    fun notesFor(q: String, v: ProblemView?, reading: ReadOut?, smart: Int, s: DiagSession? = null, craft: Craft = Craft.default, before: String? = null): List<CraftNote> {
        // "그걸 안 갈면 어떻게 돼?" 처럼 앞 질문을 이어 묻는 말은 앞 질문까지 붙여서 찾아요
        if (before != null && follows(q) && craft.search(q, 1, kindOf(q, s)).none { it.named }) return notesFor("$before $q", v, reading, smart, s, craft)
        val read = reading?.takeUnless { it.nothing && asksWhy(q) }; val kind = kindOf(q, s)
        // 코드 질문은 그 코드의 장(첫 확인과 함정)을 꼭 넣어요
        (CODE.find(q)?.value?.uppercase() ?: dev.semanti.scan.core.j1939.SpnText.findIn(q).firstOrNull())?.let { code -> return (craft.forCode(code, kind = kind, n = 1) + craft.search(q.replace(CODE, " "), 1, kind).filter { it.named }.map { it.note }).distinct().take(if (smart >= 2) 2 else 1) }
        // "이대로 타도 돼?" 는 운행 안내로 답해요
        if (v != null && listOf("타도", "몰아도", "운행", "달려도").any { it in q }) return emptyList()
        val room = when { read != null && !asksWhy(q) -> 0; read != null -> 1; smart >= 3 -> 3; smart == 2 -> 2; else -> 1 }
        return if (room == 0) emptyList() else craft.pick(q, room, kind, v?.shown?.take(2)?.map { it.id }.orEmpty())
    }

    /** 수첩에 제목이나 찾는 말이 그대로 있는 질문인지. 이런 질문은 차를 읽을 필요 없이 수첩으로 답해요 */
    fun knows(q: String, craft: Craft = Craft.default): Boolean = craft.search(q, 1, kindOf(q, null)).any { it.named }

    private val FOLLOW = Regex("그걸|그거|그게|그건|그럼|그러면|그렇게|그 ?다음|그래도|이걸|이거|이건|이게|저거|아까|방금|거기|그 ?부품|그 ?코드|그 ?센서|그 ?값|안 하면|하면 ?돼|왜 ?그래|왜요|얼마나|언제")
    /** 무엇인지 말하지 않고 앞 이야기를 이어 묻는 말인지 */
    fun follows(q: String): Boolean = q.replace(" ", "").length <= 6 || FOLLOW.containsMatchIn(q)

    private val CODE = Regex("(?<![A-Za-z0-9])[PCBU][0-3][0-9A-F]{3}(?![0-9A-Za-z])", RegexOption.IGNORE_CASE)

    /** "코일 갈았는데 그대로야" 의 코일 */
    private val DONE = Regex("([0-9A-Za-z가-힣]{2,12}?)(?:을|를|만|도|은|는|이랑)?\\s?(?:새\\s?거로 |새것으로 )?(?:갈았는데|갈았더니|바꿨는데|교환했는데|교체했는데|(?:갈아도|바꿔도|교환해도|교체해도)(?!\\s?(?:돼|되|될|괜찮|좋|상관|문제)))")
    private val CYL = Regex("(?<!\\d)[1-8]번(?!\\s?(정도|넘게|이상|쯤|씩))")

    /** 현장에서 차를 앞에 두고 말하는 순서로 답하게 해요. 경력담을 지어내지는 않게 해요 */
    private const val SHOP = "너는 정비소에서 동료 정비사와 차를 같이 보는 정비사야. 아래에 적힌 정비 수첩과 이 차에서 읽은 값이 근거야. 그 내용만으로 답해.\n" +
        "첫 문장은 물어본 것에 대한 결론이야. 수첩의 '핵심'에서 이 질문에 맞는 부분을 답으로 써. " +
        "그다음은 어떻게 확인하고 어떤 결과면 무엇인지. 마지막 문장은 수첩의 '조심할 것'에 적힌 내용 하나.\n" +
        "수첩 가운데 질문과 상관있는 부분만 써. '핵심은', '수첩에 따르면' 같은 말은 쓰지 말고, 뜻풀이 없이 옆 사람에게 말하듯 네 문장 안에 써. 문장 끝은 꼭 '~해요, ~예요, ~세요' 같은 존댓말로 써. " +
        "적혀 있지 않은 숫자·고장코드·가격이나 네 경력을 지어내지 마. 모르면 모른다고 해."
    private const val PLAIN = "너는 자동차 정비사를 돕는 진단 보조야. 아래에 적힌 내용이 이 차에서 방금 읽은 진짜 값과 정비 지식이야. 그 내용만으로 질문에 바로 답해. 적혀 있지 않은 숫자·고장코드·가격을 지어내지 마. 모르면 모른다고 해. 해요체로 세 문장 안에 답해."

    /** 일반인용: 차를 조금 아는 차 주인에게 하는 말 */
    private const val EASY = "읽는 사람은 정비사가 아니라 차를 조금 아는 차 주인이야. 부품 이름을 처음 쓸 때는 무슨 일을 하는 부품인지 짧게 풀어 말하고 약어와 영어는 쓰지 마. 부품을 빼거나 배선을 만지거나 차 밑에 들어가라고 하지 마."
    private const val OWNER = "너는 차 주인의 질문에 답하는 친절한 정비사야. 아래에 적힌 값과 정비 지식이 근거야. 그 내용만으로 답해.\n첫 문장은 물어본 것에 대한 결론이야. " +
        "차 주인이 공구 없이 해 볼 수 있는 일과 정비소에 맡길 일을 나눠 말해. $EASY\n적혀 있지 않은 숫자·고장코드·가격을 지어내지 마. 모르면 모른다고 해. 해요체로 세 문장 안에 답해."
    /** 일반인용에서 AI 에게 주는 이 차 이야기: 화면에 보여 준 말 그대로라 답과 화면이 어긋나지 않아요 */
    private fun ownerBlock(s: DiagSession, v: ProblemView, repair: Boolean): String = buildString {
        val p = Plain.default; val c = p.card(s, v)
        appendLine(factsBlock(s, v, 3))
        appendLine("[화면에 보여 준 결과] ${c.title}. ${c.text}"); appendLine("[지금 타도 되나] ${c.urgency.title}. ${c.ride}")
        if (c.suspects.isNotEmpty()) appendLine("[의심되는 곳] " + c.suspects.joinToString(" / ") { "${it.part.name}: ${it.part.text} (${it.part.sizeWord}, ${it.level})" })
        c.tries.forEach { appendLine("[차 주인이 해 볼 것] ${it.text}") }; p.next(v, 1).forEach { (_, k) -> appendLine("[차 주인이 할 수 있는 확인] ${k.title}: ${k.how}") }
        if (repair || v.settled) appendLine("[정비소에서 고치는 법] ${v.top.fix}")
        appendLine("[정비소에서 할 말] ${p.ask(v, c)}")
    }.trimEnd()

    /** 이 차 이야기를 하는 질문·답. read = 질문 때문에 방금 읽은 값, notes = 읽힐 정비 수첩, owner = 일반인용 */
    fun question(s: DiagSession?, v: ProblemView?, q: String, reading: ReadOut?, car: String, smart: Int, before: List<Pair<String, String>> = emptyList(), kb: Kb = Kb.default, manual: List<Pair<String, String>> = emptyList(),
                 notes: List<CraftNote> = notesFor(q, v, reading, smart, s), owner: Boolean = false): AiAsk {
        // 이치를 묻는 말인데 이 차가 그 값을 안 보내면 '못 읽음'은 빼고 지식으로만 답해요
        val read = reading?.takeUnless { it.nothing && asksWhy(q) }
        // 고치는 법은 물어봤거나 원인이 정해졌을 때만 넣어요(작은 모델은 글이 짧아야 덜 헷갈려요)
        val repair = asksRepair(q)
        val user = buildString {
            if (owner && s != null && v != null) appendLine(ownerBlock(s, v, repair))
            else if (s != null && v != null) {
                appendLine(factsBlock(s, v, if (smart >= 2) 6 else 3))
                appendLine("[앱이 계산한 원인 순서]"); v.shown.take(3).forEachIndexed { i, c -> appendLine("${i + 1}위 ${c.name} ${c.pct}%" + if (smart >= 2) " · 원리: ${c.why} · 확인: ${c.how}" else if (i == 0) " · 확인: ${c.how}" else "") }
                if (repair || v.settled) appendLine("[1위를 고치는 법] ${v.top.fix}. 고친 뒤에는 ${v.top.after}")
                v.tests.take(2).forEachIndexed { i, t -> appendLine(if (i == 0) "[다음 확인] ${t.title}: ${t.test.how}" else "[그다음 확인] ${t.title}") }
                kb.drive(v.problem.families.map { it.id })?.let { appendLine("[계속 타도 되나] ${it.label}: ${it.text}") }
                if (smart >= 2) Trip.advice(v, s.facts)?.let { appendLine("[달리면서 잡기] $it") }
            } else if (EngineKind.current.spark && Craft.kindIn(q, EngineKind.current) == EngineKind.DIESEL) appendLine("(질문은 지금 연결된 차가 아니라 디젤 차 이야기야. 아래 정비 지식은 디젤 차에 맞는 내용이야)")
            else if (car.isNotBlank()) appendLine("차: $car")
            if (read != null) { appendLine("[방금 읽은 값]"); appendLine(read.text(if (smart >= 2) 12 else 7)) }
            // 값을 읽은 질문이라도 "낮으면 어떻게 돼", "나갔는지 어떻게 알아"처럼 이치를 묻는 말이면 지식도 같이 줘요
            // 수첩이 있으면 그쪽이 더 자세하니 부품 지식은 하나만 보태요
            val room = if (read == null) (if (notes.isNotEmpty()) (if (repair || smart >= 3) 1 else 0) else if (smart >= 2) 3 else 2) else if (asksWhy(q) && !CODE.matches(read.title)) (if (notes.isNotEmpty() || smart < 2) 1 else 2) else 0
            val kind = kindOf(q, s)
            val topic = if (room == 0) null else kb.topic(q, kind)?.takeIf { f -> v?.problem?.families?.none { it.id == f.id } ?: true }
            if (notes.isNotEmpty()) { appendLine("[정비 수첩]"); notes.forEach { appendLine(it.text(smart >= 2)) } }
            val know = (if (room == 0) emptyList() else kb.search(q, if (topic != null) room - 1 else room, kind)).filter { c -> v?.shown?.take(3)?.none { it.id == c.id } ?: true }
            if (know.isNotEmpty() || topic != null) { appendLine("[정비 지식]"); topic?.let { appendLine("- " + kb.gist(it)) }; know.forEach { appendLine("- ${it.name}: ${it.why} 확인: ${it.how}" + if (repair) ". 고치는 법: ${it.fix}. 고친 뒤에는 ${it.after}" else "") } }
            if (manual.isNotEmpty()) { appendLine("[정비지침서에서 찾은 글 — 답에 쓰면 몇 쪽인지 말해]"); manual.take(if (smart >= 2) 3 else 1).forEach { (src, t) -> appendLine("- ($src) ${t.replace(Regex("\\s+"), " ").take(if (smart >= 2) 600 else 350)}") } }
            before.takeLast(if (smart >= 2) 2 else 0).forEach { (a, b) -> appendLine("[앞 질문] ${a.take(80)}"); appendLine("[앞 답] ${b.take(200)}") }
            // 확정 전에 부품부터 사게 하지 않아요
            if (repair && v != null && !v.settled) v.tests.firstOrNull()?.let { appendLine("[지켜야 할 것] 아직 원인이 확정되지 않았어. 답의 첫 문장에서 부품을 바꾸기 전에 '${it.title}'부터 하라고 말하고, 그 결과 1위가 맞으면 어떻게 고치는지 이어서 말해.") }
            Jargon.glossary(q).takeIf { it.isNotEmpty() }?.let { appendLine("[질문에 나온 현장용어] ${it.take(5).joinToString(", ")}") }
            // "실화 3번만 나" 를 세 번으로 읽는 일이 있어서 실린더 번호라고 짚어 줘요
            CYL.find(q)?.takeIf { listOf("실화", "코일", "플러그", "인젝터", "실린더", "부조").any { w -> w in q } }?.let { appendLine("(질문의 '${it.value}' 은 ${it.value} 실린더를 말해)") }
            appendLine(); append("질문: ${q.trim().take(300)}")
            // 작은 모델은 맨 끝에 적힌 말을 제일 잘 지켜요
            DONE.find(q)?.groupValues?.get(1)?.let { append("\n(${josa(it, "은", "는")} 이미 새것으로 갈았어. $it 말고 그다음에 볼 것을 순서대로 말해)") }
        }
        return AiAsk(if (owner) OWNER else if (notes.isNotEmpty()) SHOP else PLAIN, user, null, if (notes.isNotEmpty()) 340 else 280)
    }
    private fun kindOf(q: String, s: DiagSession?): EngineKind = Craft.kindIn(q, s?.facts?.kind ?: EngineKind.current)

    /** 정비지침서 화면을 읽고 필요한 절차·규정값만 뽑아 달라는 부탁. 긴 쪽은 찾는 말이 많이 나온 토막만 넣어요 */
    fun page(title: String, text: String, want: List<String>, room: Int = 3000): AiAsk {
        val parts = text.split(Regex("\\n\\s*\\n")).flatMap { it.trim().chunked(700) }.filter { it.isNotBlank() }
        val body = if (text.length <= room) text.trim() else {
            val score = parts.mapIndexed { i, p -> val t = p.lowercase(); Triple(i, p, want.count { it.length >= 2 && it.lowercase() in t } * 10 + Regex("\\d+(\\.\\d+)?\\s*(v|a|ω|옴|kω|mpa|bar|kpa|n·?m|kgf|mm|℃|°c|rpm|초|%)", RegexOption.IGNORE_CASE).findAll(t).count().coerceAtMost(5)) }
            var left = room; val pick = sortedSetOf<Int>(); for ((i, p, _) in score.sortedWith(compareByDescending<Triple<Int, String, Int>> { it.third }.thenBy { it.first })) { if (p.length > left) continue; pick += i; left -= p.length }
            pick.joinToString("\n") { parts[it] }
        }
        return AiAsk("너는 정비지침서를 읽어 주는 정비 보조야. 아래 글에 있는 내용만 써. 없는 숫자나 절차를 지어내지 마. 해요체로 짧게 써.",
            "[지침서 화면] $title\n$body\n\n" + (if (want.isNotEmpty()) "찾는 것: ${want.joinToString()}\n" else "") + "위 글에서 ① 핵심 절차 ② 규정값(숫자와 단위) ③ 주의할 점만 줄을 나눠 정리해. 글에 없는 항목은 빼.", null, 420)
    }
}

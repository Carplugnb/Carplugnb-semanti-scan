package dev.semanti.scan.core.uds

import dev.semanti.scan.core.elm.toHex
import dev.semanti.scan.core.vehicle.Brand

/**
 * 항목 찾기: 공개된 정의가 없는 차에서, 제어기가 어떤 읽기 항목(22 DID · 21 로컬 ID)에 답하는지 훑어요.
 * 읽기 요청만 보내고(쓰기·세션 전환·보안 접근 없음) 답한 항목과 원시 바이트만 모아요. 뜻은 [DidGuess] 로 추정해요.
 */
object DidScan {
    class Hit(val request: String, val data: ByteArray) {
        /** 요청 메아리(서비스+ID)를 뗀 값 바이트 */
        val body: ByteArray get() { val skip = request.length / 2; return if (data.size > skip) data.copyOfRange(skip, data.size) else ByteArray(0) }
        fun toMap() = mapOf("request" to request, "data" to data.toHex(""))
    }
    data class Outcome(val hits: List<Hit>, val sent: Int, val note: String?)

    enum class Mode(val label: String) { QUICK("빠르게"), WIDE("넓게"), FULL("전부") }

    /** 현대·기아·제네시스 공개 정의(OBDb)에서 실제로 쓰이는 DID 윗자리 */
    private val HK = listOf("E0", "01", "ED", "BC", "C0", "B0", "C1", "40", "21", "02", "E1", "F0")
    private val GENERIC = listOf("00", "01", "02", "03", "04", "10", "11", "12", "20", "21", "22", "24", "28", "30", "40", "D0", "D1", "DD", "E0", "F0", "F1", "F4")

    /** 보낼 요청 목록(16진수). 21 xx 를 먼저, 그다음 22 xxxx */
    fun plan(brand: Brand?, mode: Mode): List<String> {
        val hi = when (mode) {
            Mode.FULL -> (0..255).map { "%02X".format(it) }
            Mode.WIDE -> (HK + GENERIC).distinct()
            Mode.QUICK -> if (brand == Brand.HYUNDAI || brand == Brand.KIA || brand == Brand.GENESIS) HK.take(6) else GENERIC.take(8) + listOf("E0", "F1")
        }
        return (1..255).map { "21%02X".format(it) } + hi.flatMap { h -> (0..255).map { "22$h%02X".format(it) } }
    }

    fun run(uds: UdsService, tx: String, requests: List<String>, onProgress: (done: Int, total: Int, hits: Int) -> Unit = { _, _, _ -> },
            cancelled: () -> Boolean = { false }, pauseMs: Long = 0, onHit: (Hit) -> Unit = {}): Outcome {
        val hits = mutableListOf<Hit>()
        var sent = 0; var quietRun = 0; var everAnswered = false; var note: String? = null
        val skipService = mutableSetOf<String>()
        for (req in requests) {
            if (cancelled()) { note = "멈췄어요"; break }
            val svc = req.take(2)
            if (svc in skipService) continue
            var r = runCatching { uds.request(tx, req) }.getOrElse { e -> if (e is SecurityException) throw e; null }
            if (r?.nrc == 0x21) { Thread.sleep(200); r = runCatching { uds.request(tx, req) }.getOrNull() }   // 바쁨 → 한 번 더
            sent++
            when {
                r?.data != null -> { everAnswered = true; quietRun = 0; Hit(req, r.data).let { hits += it; onHit(it) } }
                r?.nrc != null -> { everAnswered = true; quietRun = 0
                    // 서비스 자체를 모름(11) · 이 세션에선 서비스 안 됨(7F) → 그 서비스는 그만 물어요
                    if (r.nrc == 0x11 || r.nrc == 0x7F) skipService += svc }
                else -> quietRun++
            }
            if (!everAnswered && quietRun >= 8) { note = "이 제어기($tx)가 답하지 않아요. 시동 키 ON 인지, 주소가 맞는지 확인해 주세요."; break }
            if (everAnswered && quietRun >= 25) { note = "중간에 응답이 끊겼어요(키 OFF 이거나 제어기가 쉬는 중). 여기까지 찾은 것만 남겨요."; break }
            onProgress(sent, requests.size, hits.size)
            if (pauseMs > 0) Thread.sleep(pauseMs)
        }
        return Outcome(hits, sent, note)
    }
}

/**
 * 찾은 항목의 뜻 추정: 같은 순간에 읽은 표준 센서 값(냉각수 온도·회전수 등)과 흔한 환산식으로 맞아떨어지는 바이트를 찾아요.
 * 여러 번 읽어 매번 맞아야 하고, 그 사이 값이 변했으면 '강함', 안 변했으면 우연일 수 있어 '약함'이에요.
 */
object DidGuess {
    /** 한 순간: 표준 값(key→값)과 그때 각 항목의 값 바이트 */
    class Sample(val refs: Map<String, Double>, val bodies: Map<String, ByteArray>)
    data class Guess(val request: String, val byteIndex: Int, val bytes: Int, val formula: String, val refKey: String, val refName: String, val unit: String, val strong: Boolean) {
        val label get() = "$refName 추정" + if (strong) "" else " (약함)"
    }

    private class Enc(val refKey: String, val name: String, val unit: String, val bytes: Int, val expr: String, val tol: (Double) -> Double, val min: Double, val f: (Int, Int) -> Double)
    private val ENC = listOf(
        Enc("coolant", "냉각수 온도", "°C", 1, "%s-40", { 1.5 }, -30.0) { a, _ -> a - 40.0 },
        Enc("coolant", "냉각수 온도", "°C", 1, "%s*0.75-48", { 1.5 }, -30.0) { a, _ -> a * 0.75 - 48 },
        Enc("iat", "흡기 온도", "°C", 1, "%s-40", { 1.5 }, -30.0) { a, _ -> a - 40.0 },
        Enc("iat", "흡기 온도", "°C", 1, "%s*0.75-48", { 1.5 }, -30.0) { a, _ -> a * 0.75 - 48 },
        Enc("rpm", "엔진 회전수", "rpm", 2, "(%s*256+%s)/4", { maxOf(40.0, it * 0.04) }, 300.0) { a, b -> (a * 256 + b) / 4.0 },
        Enc("rpm", "엔진 회전수", "rpm", 2, "%s*256+%s", { maxOf(40.0, it * 0.04) }, 300.0) { a, b -> a * 256.0 + b },
        Enc("speed", "차속", "km/h", 1, "%s", { 1.5 }, 5.0) { a, _ -> a.toDouble() },
        Enc("voltage", "배터리 전압", "V", 1, "%s*0.1", { 0.35 }, 6.0) { a, _ -> a * 0.1 },
        Enc("voltage", "배터리 전압", "V", 1, "%s*0.08", { 0.35 }, 6.0) { a, _ -> a * 0.08 },
        Enc("voltage", "배터리 전압", "V", 2, "(%s*256+%s)/1000", { 0.35 }, 6.0) { a, b -> (a * 256 + b) / 1000.0 },
        Enc("map", "흡기 압력", "kPa", 1, "%s", { 2.0 }, 15.0) { a, _ -> a.toDouble() },
        Enc("throttle", "스로틀 열림", "%", 1, "%s*100/255", { 1.5 }, 3.0) { a, _ -> a * 100.0 / 255 },
    )

    fun letter(i: Int): String? = if (i in 0..25) ('A' + i).toString() else null

    fun guess(samples: List<Sample>): List<Guess> {
        if (samples.size < 2) return emptyList()
        val out = mutableListOf<Guess>()
        val reqs = samples.first().bodies.keys.filter { k -> samples.all { it.bodies[k] != null } }
        for (req in reqs) {
            val len = samples.minOf { it.bodies.getValue(req).size }
            for (e in ENC) {
                val refs = samples.map { it.refs[e.refKey] ?: Double.NaN }
                if (refs.any { it.isNaN() || it < e.min }) continue
                val varied = refs.max() - refs.min() > e.tol(refs.max()) * 2
                for (i in 0..(len - e.bytes).coerceAtMost(25)) {
                    val ok = samples.indices.all { s ->
                        val b = samples[s].bodies.getValue(req)
                        val v = e.f(b[i].toInt() and 0xFF, if (e.bytes > 1) b[i + 1].toInt() and 0xFF else 0)
                        Math.abs(v - refs[s]) <= e.tol(refs[s])
                    }
                    if (!ok) continue
                    val a = letter(i) ?: continue; val b = letter(i + 1) ?: a
                    out += Guess(req, i, e.bytes, e.expr.format(a, b), e.refKey, e.name, e.unit, varied)
                }
            }
        }
        // 같은 자리에 여러 식이 맞으면 강한 것·먼저 나온 것 하나만
        return out.sortedByDescending { it.strong }.distinctBy { Triple(it.request, it.byteIndex, it.refKey) }
            .groupBy { it.request to it.byteIndex }.map { (_, l) -> l.first() }
    }
}

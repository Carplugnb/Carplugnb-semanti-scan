package dev.semanti.scan.core.vehicle

import dev.semanti.scan.core.elm.toHex
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.bool
import dev.semanti.scan.core.json.int
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.uds.UdsService

/**
 * OBDb(https://github.com/OBDb) 차종별 신호 정의(signalsets/v3/default.json)를 읽고 풀어요.
 * 데이터 라이선스: CC BY-SA 4.0 — 화면에 출처를 표시해요.
 *
 * 한 command = (요청 주소 hdr, 응답 주소 rax, 서비스 22/21 + DID) 이고
 * 응답에서 서비스 바이트와 DID를 뗀 나머지의 비트 위치(bix)로 신호를 꺼내요.
 */
class SignalSet(val name: String, val commands: List<Command>) {

    data class Format(
        val bix: Int, val len: Int, val blsb: Boolean, val signed: Boolean,
        val mul: Double, val div: Double, val add: Double, val min: Double?, val max: Double?,
        val nullMin: Double?, val nullMax: Double?, val unit: String, val map: Map<String, String>?,
    )
    data class Signal(val id: String, val name: String, val path: String, val fmt: Format)
    data class Command(val hdr: String, val rax: String?, val service: Int, val param: String, val signals: List<Signal>) {
        val request: String get() = "%02X".format(service) + param
        val key: String get() = "$hdr.${rax ?: "?"}.$request"
    }
    data class Reading(val signal: Signal, val value: Double?, val text: String?) {
        fun toMap() = mapOf("id" to signal.id, "name" to signal.name, "path" to signal.path,
            "value" to (text ?: value?.let { Math.round(it * 1000) / 1000.0 }), "unit" to unitLabel(signal.fmt.unit))
    }

    val signalCount: Int get() = commands.sumOf { it.signals.size }

    fun find(query: String): List<Pair<Command, Signal>> {
        val q = query.trim().lowercase()
        return commands.flatMap { c -> c.signals.map { c to it } }.filter { (_, s) ->
            q.isEmpty() || s.id.lowercase().contains(q) || s.name.lowercase().contains(q) || s.path.lowercase().contains(q)
        }
    }

    /** 고른 신호들을 읽어요. 같은 요청은 한 번만 보내요. */
    fun read(uds: UdsService, wanted: List<Pair<Command, Signal>>): List<Reading> {
        val out = mutableListOf<Reading>()
        for ((cmd, sigs) in wanted.groupBy({ it.first }, { it.second })) {
            val r = runCatching { uds.request(cmd.hdr, cmd.request, cmd.rax) }.getOrNull()
            val data = r?.data
            if (data == null) { sigs.forEach { out += Reading(it, null, r?.note ?: r?.nrc?.let { n -> "거부 %02X".format(n) } ?: "응답 없음") }; continue }
            val skip = 1 + cmd.param.length / 2
            val body = if (data.size > skip) data.copyOfRange(skip, data.size) else ByteArray(0)
            sigs.forEach { out += decode(it, body) }
        }
        return out
    }

    companion object {
        fun parse(name: String, json: String): SignalSet {
            val root = Json.parse(json).obj()
            val cmds = root["commands"].arr().mapNotNull { c0 ->
                val c = c0.obj()
                val cmd = c["cmd"].obj().entries.firstOrNull() ?: return@mapNotNull null
                val service = cmd.key.toIntOrNull(16) ?: return@mapNotNull null
                if (service != 0x22 && service != 0x21) return@mapNotNull null   // 확장 진단 읽기만
                val signals = c["signals"].arr().map { s0 ->
                    val s = s0.obj(); val f = s["fmt"].obj()
                    fun d(k: String) = (f[k] as? Number)?.toDouble()
                    Signal(s.str("id") ?: "", s.str("name") ?: s.str("id") ?: "", s.str("path") ?: "",
                        Format(f.int("bix") ?: 0, f.int("len") ?: 8, f.bool("blsb") ?: false, f.bool("sign") ?: false,
                            d("mul") ?: 1.0, d("div") ?: 1.0, d("add") ?: 0.0, d("min"), d("max"), d("nullmin"), d("nullmax"),
                            f.str("unit") ?: "", f["map"]?.obj()?.mapValues { (_, v) -> (v.obj()["description"] ?: v).toString() }))
                }
                Command(c.str("hdr") ?: return@mapNotNull null, c.str("rax"), service, cmd.value.toString().uppercase(), signals)
            }
            return SignalSet(name, cmds)
        }

        fun decode(s: Signal, data: ByteArray): Reading {
            val f = s.fmt
            if (f.bix + f.len > data.size * 8) return Reading(s, null, "데이터 부족")
            val bytes = data.copyOf()
            if (f.blsb && f.len > 8) {
                val sb = f.bix / 8; val cnt = (f.len + 7) / 8; val eb = minOf(sb + cnt, bytes.size)
                bytes.copyOfRange(sb, eb).reversed().forEachIndexed { i, b -> bytes[sb + i] = b }
            }
            var raw = 0L
            for (i in f.bix until f.bix + f.len) {
                val bit = (bytes[i / 8].toInt() shr (7 - i % 8)) and 1
                raw = (raw shl 1) or bit.toLong()
            }
            if (f.signed && f.len < 64 && (raw shr (f.len - 1)) and 1L == 1L) raw -= 1L shl f.len
            f.map?.let { m -> return Reading(s, raw.toDouble(), m[raw.toString()] ?: raw.toString()) }
            var v = raw * f.mul / f.div + f.add
            val mn = f.min ?: 0.0; val mx = f.max
            if (mx != null && mx > mn) v = v.coerceIn(mn, mx)
            if (f.nullMin != null && v <= f.nullMin + 1e-12) return Reading(s, null, "값 없음")
            if (f.nullMax != null && v >= f.nullMax - 1e-12) return Reading(s, null, "값 없음")
            if (f.unit == "noyes") return Reading(s, v, if (v >= 1) "예" else "아니요")
            if (f.unit == "offon") return Reading(s, v, if (v >= 1) "켜짐" else "꺼짐")
            return Reading(s, v, null)
        }

        fun unitLabel(u: String) = when (u) {
            "volts" -> "V"; "celsius" -> "°C"; "kilometersPerHour" -> "km/h"; "amps" -> "A"; "degrees" -> "°"
            "milliseconds" -> "ms"; "percent" -> "%"; "kilometers" -> "km"; "rpm" -> "rpm"; "bars" -> "bar"; "psi" -> "psi"
            "kilopascal" -> "kPa"; "liters" -> "L"; "kilowattHours" -> "kWh"; "newtonMeters" -> "N·m"; "seconds" -> "s"
            "kilowatts" -> "kW"; "minutes" -> "min"; "hours" -> "h"; "noyes", "offon", "scalar", "unknown" -> ""; else -> u
        }

        /** OBDb 저장소 이름(예: Kia-K5) → 원본 주소 */
        fun sourceUrl(repo: String) = "https://raw.githubusercontent.com/OBDb/$repo/main/signalsets/v3/default.json"
    }
}

@Suppress("unused") private fun ByteArray.hexDump() = toHex(" ")

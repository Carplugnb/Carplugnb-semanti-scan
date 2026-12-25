package dev.semanti.scan

import dev.semanti.scan.core.diag.Facts
import dev.semanti.scan.core.diag.Shot
import dev.semanti.scan.core.diag.Usual
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.put
import java.io.File

/** 차마다 남겨 둔 평소 값. AI 진단을 할 때마다 저절로 쌓이고, 이 기기 밖으로 나가지 않아요 */
object UsualBook {
    private fun file() = File(AppGraph.app.filesDir, "usual.json")
    private var list: List<Shot>? = null
    @Synchronized private fun all(): List<Shot> = list ?: runCatching { Json.parse(file().readText()).arr().mapNotNull { Shot.of(it.obj()) } }.getOrElse { emptyList() }.also { list = it }
    private fun save(l: List<Shot>) { list = l; runCatching { file().put(Json.stringify(l.map { it.toMap() })) }.onFailure { FieldLog.event("오류", "평소 값 저장: ${it.message}") } }

    /** 이 차의 이름표와, 같은 차종·엔진끼리 같은 이름표. 데모 차량은 진짜 차와 섞이지 않게 따로 둬요 */
    private fun tags(): Pair<String, String> {
        val v = AppGraph.currentVehicle.value; val vin = AppGraph.conn.value.vin ?: v?.vin?.ifBlank { null }; val demo = if (AppGraph.demoCar != null) "demo:" else ""
        val group = if (v != null && v.model.isNotBlank()) listOf(v.brand.name, v.model, v.generation, v.engine).joinToString("|") else vin?.take(8).orEmpty()
        return demo + (vin ?: v?.id.orEmpty()) to if (group.isBlank()) "" else demo + group
    }

    /** 평소 값과 견준 다음, 이번 값도 남겨요 */
    @Synchronized fun meet(f: Facts): Facts = runCatching {
        val (car, group) = tags(); val now = System.currentTimeMillis(); val old = all()
        val out = f.copy(usual = Usual.compare(f, old, car, group, now))
        Usual.shot(out, car, group, now)?.let { save(Usual.add(old, it)) }
        if (out.usual.isNotEmpty()) FieldLog.event("AI 진단", "평소와 다름: " + out.usual.joinToString(" / ") { "${it.title} ${it.detail}" })
        out
    }.getOrElse { FieldLog.event("오류", "평소 값: ${it.message}"); f }

    /** "이게 정상이에요": 지금 값을 이 차의 새 평소 값으로 */
    @Synchronized fun accept(f: Facts) { val (car, group) = tags(); save(Usual.accept(all(), f, car, group, System.currentTimeMillis())) }

    /** 차량 기록을 지우면 그 차의 평소 값도 지워요 */
    @Synchronized fun forget(vararg car: String) { val l = all(); val left = l.filter { s -> s.car.removePrefix("demo:") !in car.filter { it.isNotBlank() } }; if (left.size != l.size) save(left) }
}

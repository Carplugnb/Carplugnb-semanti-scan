package dev.semanti.scan.core

import dev.semanti.scan.core.elm.AdapterCalibrator
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ElmTransport
import dev.semanti.scan.core.obd.FullScan
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.Pids
import dev.semanti.scan.core.sim.FakeElm327

/** 통신 줄 수 세기: 전체 검색 한 번, 센서값 한 바퀴에 명령을 몇 개 보내는지. 개발용 */
object LinkBench {
    class Count(private val t: ElmTransport) : ElmTransport by t { val sent = ArrayList<String>(); override fun write(data: ByteArray) { sent += String(data).trim(); t.write(data) } }
    fun kinds(l: List<String>) = l.groupingBy { c -> val u = c.replace(" ", "").uppercase(); if (u.startsWith("AT")) Regex("^AT[A-Z]+").find(u)!!.value.take(6) else if (u.startsWith("3E")) "3E" else u.take(4) }.eachCount().entries.sortedByDescending { it.value }.joinToString { "${it.key}×${it.value}" }
    /**
     * 걸리는 시간 어림. 실차에서 잰 게 아니라 모형이에요: 설정 명령 한 번 = 왕복, 제어기에 묻기 = 왕복 + 제어기 12ms + 줄마다 2ms + (줄 수를 안 붙이면) 어댑터가 더 기다리는 시간
     */
    fun millis(sent: List<String>, round: Int, tail: Int): Int = sent.sumOf { s -> if (s.startsWith("AT")) round else round + 12 + 6 + if (s.length % 2 == 1) 0 else tail }
    @JvmStatic fun main(a: Array<String>) {
        listOf(true, false).forEach { clone ->
            val car = FakeElm327(clone = clone); val c = Count(car); val e = ElmConnection(c); AdapterCalibrator(e).run("벤치") {}
            c.sent.clear(); val r = FullScan(e).run(car.vin); println("${if (clone) "클론" else "정품"} 전체 검색: 명령 ${c.sent.size}개 · 답한 제어기 ${r.systems.count { it.state.answered }} · 없는 제어기 ${r.silentCount}\n   ${kinds(c.sent)}")
            val known = r.systems.filter { it.state.answered }.associate { it.tx to ("%03X".format(it.tx.toInt(16) + 8) to it.name) }
            c.sent.clear(); FullScan(e).run(car.vin, known = known); println("   두 번째: ${c.sent.size}개\n   ${kinds(c.sent)}")
            if (a.isNotEmpty()) println(c.sent.joinToString(" / "))
            val o = ObdService(e); val defs = listOf("rpm", "speed", "load", "coolant", "map", "maf", "stft1", "ltft1", "timing", "throttle", "ecu_voltage", "iat").mapNotNull { Pids.find(it) }
            o.readPids(defs); val plain = c.sent.takeLast(2).toList(); o.readPids(defs); c.sent.clear(); o.readPids(defs); println("   센서 12개 한 바퀴: ${c.sent.size}개 ${c.sent}")
            listOf(18 to 35, 30 to 60).forEach { (r, t) -> println("   모형(왕복 ${r}ms, 더 기다림 ${t}ms): 예전 초당 ${"%.1f".format(1000.0 / millis(plain, r, t))}바퀴 → 지금 ${"%.1f".format(1000.0 / millis(c.sent, r, t))}바퀴") }
        }
    }
}

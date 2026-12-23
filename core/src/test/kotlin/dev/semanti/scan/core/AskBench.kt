package dev.semanti.scan.core

import dev.semanti.scan.core.diag.Advisor
import dev.semanti.scan.core.diag.Craft
import dev.semanti.scan.core.diag.Router
import dev.semanti.scan.core.obd.EngineKind

/** 질문이 어디로 가고 어떤 수첩을 읽히는지 한 줄씩 보여 주는 개발용 도구. AskBench 질문파일(한 줄에 하나, 앞 질문은 " << " 뒤에) */
object AskBench {
    @JvmStatic fun main(a: Array<String>) {
        EngineKind.current = EngineKind.GASOLINE
        val qs = java.io.File(a[0]).readLines().filter { it.isNotBlank() }
        qs.forEach { line -> val (q, before) = line.split(" << ").let { it[0] to it.getOrNull(1) }; val r = Router.route(q)
            println("$q\n   갈래 ${r?.need} · 방법 ${Router.how(q)} · 이어 묻기 ${Advisor.follows(q)} · 수첩 ${Advisor.notesFor(q, null, null, 2, before = before).map { it.title }} · 후보 ${Craft.default.search(q, 4).map { "${it.note.title} %.1f%s".format(it.score, if (it.named) "*" else "") }}") }
    }
}

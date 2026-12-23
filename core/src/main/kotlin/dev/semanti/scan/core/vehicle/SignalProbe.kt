package dev.semanti.scan.core.vehicle

import dev.semanti.scan.core.uds.UdsService

/**
 * 확장 센서 정의가 이 차에서 실제로 응답하는지 한 번 훑어요(읽기 요청 22·21 만).
 * OBDb 정의는 주로 북미·유럽 사양 기준이고, 형제 차종 정의를 빌려 쓸 때도 있어서 응답 없는 항목을 걸러 내는 데 써요.
 */
object SignalProbe {
    data class Result(val alive: Set<String>, val dead: Set<String>, val silentEcus: Set<String>, val stopped: Boolean) {
        val checked get() = alive.size + dead.size
    }

    /** 거부 응답 중 "있긴 한데 지금은 못 읽음"으로 보는 것: 조건 불충족(22)·바쁨(21)·처리 중(78) */
    private val SOFT = setOf(0x22, 0x21, 0x78)

    fun run(uds: UdsService, set: SignalSet, onProgress: (done: Int, total: Int, alive: Int) -> Unit = { _, _, _ -> },
            cancelled: () -> Boolean = { false }): Result {
        val alive = linkedSetOf<String>(); val dead = linkedSetOf<String>(); val silent = linkedSetOf<String>()
        val cmds = set.commands.distinctBy { it.key }
        var done = 0; var stopped = false
        for ((hdr, list) in cmds.groupBy { it.hdr }) {
            var quiet = 0; var answered = false
            for (c in list) {
                if (cancelled()) { stopped = true; break }
                if (!answered && quiet >= 3) { dead += c.key; done++; continue }   // 이 제어기는 응답이 없어요 → 나머지는 건너뜀
                val r = runCatching { uds.read(c.hdr, c.request, c.rax, c.session) }.getOrNull()
                when {
                    r?.data != null -> { alive += c.key; answered = true }
                    r?.nrc != null -> { answered = true; if (r.nrc in SOFT) alive += c.key else dead += c.key }
                    else -> { dead += c.key; quiet++ }
                }
                done++; onProgress(done, cmds.size, alive.size)
            }
            if (!answered && quiet >= 3) silent += hdr
            if (stopped) break
        }
        return Result(alive, dead, silent, stopped)
    }
}

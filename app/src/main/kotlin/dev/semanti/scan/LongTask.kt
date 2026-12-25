package dev.semanti.scan

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * AI 가 부른, 사람을 기다려야 하는 일(배터리 시험 · 안내 녹음 · 확인 시험). Claude 앱과 잇는 다리는 110초까지만 기다려서,
 * 그 전에 '아직 하는 중'이라고 답하고 일은 그대로 이어 가요. 같은 일을 다시 부르면 처음부터 하지 않고 이어 받아요.
 */
object LongTask {
    private class Job(val key: String) { val done = CountDownLatch(1); @Volatile var result: Result<Map<String, Any?>?>? = null; @Volatile var at = 0L; @Volatile var taken = false }
    private var job: Job? = null

    fun run(key: String, budgetMs: Long = 95_000, work: () -> Map<String, Any?>?): Map<String, Any?>? {
        val j = synchronized(this) {
            job?.takeIf { it.key == key && !it.taken && (it.done.count > 0 || System.currentTimeMillis() - it.at < 10 * 60_000) }
                ?: Job(key).also { n -> job = n; kotlin.concurrent.thread(name = "long-$key") { n.result = runCatching(work); n.at = System.currentTimeMillis(); n.done.countDown() } }
        }
        if (!j.done.await(budgetMs, TimeUnit.MILLISECONDS)) return mapOf("pending" to true,
            "now" to (Guiding.now.value?.guide?.say ?: "사용자가 준비하는 중"), "note" to "The tablet is still guiding the user. Tell them what it is waiting for, then call the same tool again with the same arguments to get the result; it continues, it does not start over.")
        j.taken = true; return j.result!!.getOrThrow()
    }
}

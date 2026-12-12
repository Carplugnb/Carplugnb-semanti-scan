package dev.semanti.scan

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.semanti.scan.core.tools.ApprovalGate
import dev.semanti.scan.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * AI가 위험한 작업(고장코드 지우기)을 하려 할 때 사람이 직접 허용하는 곳.
 * 허용은 앱 화면에서 "길게 눌러 허용"으로만 돼요. 알림에서는 거부만 할 수 있어요.
 */
object ApprovalCenter : ApprovalGate {
    data class Pending(val id: Int, val title: String, val detail: String, val checks: List<String>, val deadline: Long)
    val current = MutableStateFlow<Pending?>(null)
    private var latch: CountDownLatch? = null
    @Volatile private var answer = false
    private var seq = 0

    @Synchronized override fun request(title: String, detail: String, checks: List<String>, timeoutMs: Long): Boolean {
        val p = Pending(++seq, title, detail, checks, System.currentTimeMillis() + timeoutMs)
        val l = CountDownLatch(1); latch = l; answer = false
        current.value = p
        notify(p)
        val got = l.await(timeoutMs, TimeUnit.MILLISECONDS)
        current.value = null
        cancelNotification()
        return got && answer
    }

    fun resolve(id: Int, ok: Boolean) {
        if (current.value?.id != id) return
        answer = ok; latch?.countDown()
    }

    private fun notify(p: Pending) {
        val ctx = AppGraph.app
        val open = PendingIntent.getActivity(ctx, 1, Intent(ctx, MainActivity::class.java).putExtra("tab", "ai").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val deny = PendingIntent.getBroadcast(ctx, 2, Intent(ctx, ApprovalReceiver::class.java).putExtra("id", p.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, App.CH_APPROVAL)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("AI 승인 요청: ${p.title}")
            .setContentText("앱을 열어 길게 눌러 허용해요 · ${p.checks.joinToString(" · ")}")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(0, "거부", deny)
            .build()
        runCatching { ctx.getSystemService(NotificationManager::class.java).notify(NOTIFY_ID, n) }
    }

    private fun cancelNotification() { runCatching { AppGraph.app.getSystemService(NotificationManager::class.java).cancel(NOTIFY_ID) } }
    private const val NOTIFY_ID = 4401
}

class ApprovalReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) { ApprovalCenter.resolve(intent.getIntExtra("id", -1), false) }
}

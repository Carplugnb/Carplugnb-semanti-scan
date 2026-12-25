package dev.semanti.scan

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dev.semanti.scan.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** 달리는 동안 내비게이션을 켜거나 화면을 꺼도 시운전 감시가 이어지게 붙들어 둬요. 알림에서 잡은 이상을 보고 바로 끝낼 수도 있어요 */
class TripService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { TripRunner.finish(); return START_NOT_STICKY }
        val ok = runCatching { ServiceCompat.startForeground(this, ID, note(TripRunner.state.value), if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0) }
        // 권한이 없어 못 붙들어도 화면을 켜 둔 동안에는 감시가 돼요
        if (ok.isFailure) { FieldLog.event("시운전", "뒤에서 돌기 안 됨: ${ok.exceptionOrNull()?.message?.take(160)}"); stopSelf(); return START_NOT_STICKY }
        scope.launch { TripRunner.state.map { Triple(it.running, it.waiting, it.events.size to (it.km * 2).toInt()) }.distinctUntilChanged().collect { (running, _, _) ->
            if (!running) { ServiceCompat.stopForeground(this@TripService, ServiceCompat.STOP_FOREGROUND_REMOVE); stopSelf() } else runCatching { getSystemService(NotificationManager::class.java).notify(ID, note(TripRunner.state.value)) } } }
        return START_NOT_STICKY
    }

    private fun note(s: TripRunner.State): Notification {
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java).putExtra("tab", "trip"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val end = PendingIntent.getService(this, 3, Intent(this, TripService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, App.CH_TRIP).setSmallIcon(R.drawable.ic_stat_car).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open).addAction(0, "끝내기", end)
            .setContentTitle(if (s.events.isEmpty()) "시운전 감시 중" else "시운전 감시 중 · 이상 ${s.events.size}")
            .setContentText(s.waiting ?: s.events.lastOrNull()?.title ?: "%.1fkm 달리는 동안 잡은 이상이 없어요".format(s.km)).build()
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        private const val STOP = "stop"; private const val ID = 78
        /** 화면이 떠 있을 때만 불러요(그때는 그냥 시작해도 돼요) */
        fun start(ctx: Context) { runCatching { ctx.startService(Intent(ctx, TripService::class.java)) }.onFailure { FieldLog.event("시운전", "뒤에서 돌기 안 됨: ${it.message?.take(160)}") } }
    }
}

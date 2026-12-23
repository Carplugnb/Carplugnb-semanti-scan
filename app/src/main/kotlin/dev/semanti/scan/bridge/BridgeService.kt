package dev.semanti.scan.bridge

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dev.semanti.scan.App
import dev.semanti.scan.AppGraph
import dev.semanti.scan.BridgeState
import dev.semanti.scan.Http
import dev.semanti.scan.core.bridge.BridgeProtocol
import dev.semanti.scan.ui.MainActivity
import kotlinx.coroutines.flow.update
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * B모드: 태블릿이 Cloudflare 다리에 WebSocket 으로 붙어 있고, Claude 앱이 MCP 로 도구를 부르면 여기서 실행해요.
 * 분할 화면에서 Claude 를 쓰는 동안에도 끊기지 않게 포그라운드 서비스로 돌아요.
 */
class BridgeService : Service() {
    private val sched = Executors.newSingleThreadScheduledExecutor()
    private var ws: WebSocket? = null
    private var proto: BridgeProtocol? = null
    private var backoff = 2L
    private var pinger: ScheduledFuture<*>? = null
    @Volatile private var stopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        ServiceCompat.startForeground(this, 77, notification("연결하는 중…"), type)
        stopping = false
        AppGraph.bridge.update { BridgeState(running = true, connected = false, detail = "연결하는 중…") }
        connect()
        return START_STICKY
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).putExtra("tab", "ai"), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, BridgeService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, App.CH_BRIDGE)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("AI 연결 유지 중")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "끄기", stop)
            .build()
    }

    private fun update(connected: Boolean, detail: String) {
        AppGraph.bridge.update { BridgeState(running = !stopping, connected = connected, detail = detail) }
        runCatching { getSystemService(android.app.NotificationManager::class.java).notify(77, notification(detail)) }
    }

    private fun connect() {
        val s = AppGraph.settings
        val base = s.bridgeUrl.trim().trimEnd('/')
        if (base.isEmpty() || s.phoneToken.isEmpty()) { update(false, "설정에서 다리 주소와 폰 토큰을 넣어 주세요"); return }
        val url = base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/phone"
        val req = Request.Builder().url(url).header("Authorization", "Bearer ${s.phoneToken}").build()
        val client = Http.client.newBuilder().pingInterval(25, TimeUnit.SECONDS).build()
        // 서비스가 두 번 시작돼도 연결은 하나만. 앞 연결이 남아 있으면 다리가 둘을 번갈아 끊어서 계속 다시 붙어요
        val old = ws; ws = null; old?.cancel()
        ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                backoff = 2
                val p = BridgeProtocol(AppGraph.tools, Build.MANUFACTURER + " " + Build.MODEL, { webSocket.send(it) })
                proto = p; p.onOpen()
                p.status(AppGraph.host.status())
                pinger?.cancel(false)
                pinger = sched.scheduleWithFixedDelay({ runCatching { p.ping(); p.status(AppGraph.host.status()) } }, 30, 30, TimeUnit.SECONDS)
                update(true, "Claude 가 이 기기의 진단기를 쓸 수 있어요")
            }
            override fun onMessage(webSocket: WebSocket, text: String) { proto?.onMessage(text) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { if (webSocket === ws) retry(if (response?.code == 401) "폰 토큰이 다리와 달라요" else "끊김: ${t.message ?: response?.code}") }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { if (webSocket === ws) retry("닫힘 ($code)") }
        })
    }

    private fun retry(why: String) {
        pinger?.cancel(false); proto?.shutdown(); proto = null
        if (stopping) return
        update(false, "$why · ${backoff}초 뒤 다시 연결")
        sched.schedule({ if (!stopping) connect() }, backoff, TimeUnit.SECONDS)
        backoff = (backoff * 2).coerceAtMost(60)
    }

    override fun onDestroy() {
        stopping = true
        ws?.close(1000, "bye"); proto?.shutdown(); sched.shutdownNow()
        AppGraph.bridge.update { BridgeState(running = false, connected = false, detail = "꺼짐") }
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "stop"
        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, BridgeService::class.java))
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, BridgeService::class.java)) }
    }
}

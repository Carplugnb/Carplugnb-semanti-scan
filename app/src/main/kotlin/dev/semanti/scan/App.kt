package dev.semanti.scan

import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Bundle

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        AppGraph.init(this)
        FieldLog.init(this, AppGraph.settings.fieldLog != "0")
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(applicationContext)
        if (!BuildConfig.SHOTS) Thread({ runCatching { AppUpdater.autoCheck() } }, "update-check").start()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_BRIDGE, "AI 연결 유지", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_TRIP, "시운전 감시", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_APPROVAL, "AI 승인 요청", NotificationManager.IMPORTANCE_HIGH))
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) { AppGraph.foreground++ }
            override fun onActivityStopped(a: Activity) { AppGraph.foreground-- }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }
    companion object {
        const val CH_BRIDGE = "bridge"
        const val CH_TRIP = "trip"
        const val CH_APPROVAL = "approval"
    }
}

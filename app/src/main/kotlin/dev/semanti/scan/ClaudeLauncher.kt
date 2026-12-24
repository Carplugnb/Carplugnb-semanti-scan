package dev.semanti.scan

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent

/**
 * "Claude 옆에 띄우기": Claude 앱을 분할 화면 옆 칸으로 열어요(로그인은 Claude 앱 것 그대로).
 * 질문이 있으면 공유로 넘기고, Claude 앱이 없으면 Chrome 사이드 시트로 claude.ai 를 띄워요.
 */
object ClaudeLauncher {
    private const val PKG = "com.anthropic.claude"

    fun open(activity: Activity, text: String? = null) {
        val pm = activity.packageManager; val question = text?.let { dev.semanti.scan.core.agent.Outgoing.clean(it) }   // 차대번호 뒤쪽과 차량번호는 넘기지 않아요
        val adjacent = Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_NEW_TASK
        if (question != null) {
            val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, question).setPackage(PKG).addFlags(adjacent)
            if (share.resolveActivity(pm) != null) { activity.startActivity(share); return }
            copy(activity, question)
        }
        val launch = pm.getLaunchIntentForPackage(PKG)
        if (launch != null) { activity.startActivity(launch.addFlags(adjacent)); return }
        val tab = CustomTabsIntent.Builder()
            .setInitialActivityWidthPx((activity.resources.displayMetrics.widthPixels * 0.42).toInt())   // 넓은 화면이면 오른쪽 사이드 시트
            .setInitialActivityHeightPx((activity.resources.displayMetrics.heightPixels * 0.7).toInt())  // 좁은 화면이면 아래 시트
            .build()
        tab.launchUrl(activity, Uri.parse("https://claude.ai/new"))
    }

    private fun copy(activity: Activity, text: String) {
        activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("질문", text))
        Toast.makeText(activity, "질문을 복사했어요 · Claude 에 붙여 넣어 주세요", Toast.LENGTH_LONG).show()
    }
}

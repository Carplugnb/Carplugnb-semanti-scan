package dev.semanti.scan

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.core.content.FileProvider
import dev.semanti.scan.core.update.UpdateInfo
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/**
 * 앱 자체 업데이트: GitHub 릴리스 'latest' 의 latest.json 을 보고, 새 빌드면 APK 를 받아 시스템 설치 창을 열어요.
 * - 받은 파일은 크기·SHA-256 을 확인한 뒤에만 설치 창으로 넘겨요(중간에 끊기거나 바뀐 파일 막기)
 * - 설치는 언제나 사용자가 시스템 창에서 직접 눌러요. 앱이 몰래 깔지 않아요
 * - 서명이 같아야 덮어 깔려요(CI 공개 디버그 키). 기록·설정은 그대로 남아요
 */
object AppUpdater {
    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val info: UpdateInfo) : State
        data class Downloading(val info: UpdateInfo, val done: Long, val total: Long) : State
        data class Ready(val info: UpdateInfo, val file: File) : State
        data class Failed(val message: String, val info: UpdateInfo? = null) : State
    }

    val state = MutableStateFlow<State>(State.Idle)
    val current get() = "#${BuildConfig.BUILD_NUMBER} · ${BuildConfig.GIT_SHA.take(7)}"

    private fun dir(ctx: Context) = File(ctx.cacheDir, "updates").apply { mkdirs() }

    /** 새 버전 확인. 네트워크를 쓰니 IO 스레드에서 부르세요. quiet 면 실패해도 화면에 오류를 안 띄워요(자동 확인) */
    fun check(quiet: Boolean = false): UpdateInfo? {
        if (state.value is State.Downloading) return null
        state.value = State.Checking
        val info = runCatching { UpdateInfo.parse(Http.get(UpdateInfo.LATEST_URL)) }.getOrNull()
        AppGraph.settings.updateChecked = System.currentTimeMillis().toString()
        state.value = when {
            info == null -> if (quiet) State.Idle else State.Failed("업데이트 정보를 못 받았어요. 인터넷을 확인하거나 잠시 뒤 다시 해 주세요 (방금 새 빌드가 올라가는 중일 수도 있어요)")
            info.newerThan(BuildConfig.BUILD_NUMBER, BuildConfig.GIT_SHA) -> State.Available(info)
            else -> State.UpToDate
        }
        if (info != null) FieldLog.event("업데이트", "확인: 지금 $current, 최신 #${info.build} · ${info.short}")
        return (state.value as? State.Available)?.info
    }

    /** 하루 한 번 조용히 확인(설정에서 끌 수 있어요) */
    fun autoCheck() {
        val s = AppGraph.settings
        if (s.autoUpdate == "0") return
        val last = s.updateChecked.toLongOrNull() ?: 0L
        if (System.currentTimeMillis() - last < 12 * 3600_000L) return
        check(quiet = true)
    }

    /** APK 받기. IO 스레드에서. */
    fun download(ctx: Context, info: UpdateInfo) {
        val out = File(dir(ctx), "semanti-scan-${info.build}.apk")
        val tmp = File(out.path + ".part")
        try {
            dir(ctx).listFiles()?.filter { it.name != out.name && it.name != tmp.name }?.forEach { it.delete() }   // 지난 빌드 파일 정리
            if (out.exists() && verify(out, info)) { state.value = State.Ready(info, out); return }
            state.value = State.Downloading(info, 0, info.size)
            val req = Request.Builder().url(UpdateInfo.APK_BASE + info.apk).build()
            Http.client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) error("HTTP ${r.code}")
                val body = r.body ?: error("빈 응답")
                val total = body.contentLength().takeIf { it > 0 } ?: info.size
                var done = 0L; var lastShown = 0L
                body.byteStream().use { inp ->
                    tmp.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = inp.read(buf); if (n < 0) break
                            o.write(buf, 0, n); done += n
                            if (done - lastShown > 512 * 1024) { lastShown = done; state.value = State.Downloading(info, done, total) }
                        }
                    }
                }
            }
            if (!verify(tmp, info)) { tmp.delete(); error("받은 파일이 올라온 파일과 달라요(크기·SHA-256 불일치). 다시 받아 주세요") }
            out.delete(); tmp.renameTo(out)
            FieldLog.event("업데이트", "받음 #${info.build} (${out.length() / 1024}KB)")
            state.value = State.Ready(info, out)
        } catch (e: Exception) {
            tmp.delete()
            FieldLog.event("오류", "업데이트 받기 실패: ${e.message}")
            state.value = State.Failed("받기 실패: ${e.message}", info)
        }
    }

    private fun verify(f: File, info: UpdateInfo): Boolean {
        if (info.size > 0 && f.length() != info.size) return false
        if (info.sha256.isBlank()) return true
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) } == info.sha256
    }

    /** '출처를 알 수 없는 앱' 허용 여부(이 앱에서 설치) */
    fun canInstall(ctx: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(ctx: Context) {
        ctx.startActivity(Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** 시스템 설치 창 열기. 사용자가 '업데이트'를 누르면 앱이 다시 시작돼요 */
    fun install(ctx: Context, file: File) {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
        FieldLog.event("업데이트", "설치 창 열기 ${file.name}"); FieldLog.flush()
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

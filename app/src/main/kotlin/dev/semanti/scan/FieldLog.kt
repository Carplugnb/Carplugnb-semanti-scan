package dev.semanti.scan

import android.content.Context
import android.os.Build
import dev.semanti.scan.core.agent.Outgoing
import dev.semanti.scan.core.elm.TrafficLog
import dev.semanti.scan.core.util.LogSummary
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 현장 기록 — PC 를 연결하지 않고도 차에서 생긴 문제를 그대로 보내기 위한 기록.
 *  - 어댑터와 주고받은 모든 명령·응답(걸린 시간 포함), 앱에서 일어난 일(연결·스캔·화면 이동·캡처·마커), 앱이 꺼진 이유를 태블릿 안 파일에 남겨요.
 *  - 파일은 4MB 두 개를 번갈아 써요(약 8MB). 밖으로는 사용자가 '기록 보내기'를 누를 때만 나가요.
 *  - 보내기는 요약 텍스트(오류 앞뒤·명령별 응답 시간 통계·사건) 하나로 만들어 Claude 채팅에 바로 붙일 수 있게 해요.
 *  - 비밀번호·API 키는 기록하지 않아요(통신은 차와 어댑터 사이의 OBD 명령뿐). 차대번호는 기기 안에만 그대로 남고, 보낼 때 뒤 6자리를 가려요.
 */
object FieldLog {
    private const val MAX = 4L * 1024 * 1024
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "fieldlog").apply { isDaemon = true } }
    private val ts = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.KOREA)
    private lateinit var dir: File
    private var writer: FileWriter? = null
    private var size = 0L
    @Volatile var enabled = true
        set(v) { field = v; TrafficLog.tap = if (v) ::traffic else null }

    fun init(ctx: Context, on: Boolean) {
        dir = File(ctx.filesDir, "fieldlog").apply { mkdirs() }
        enabled = on
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val text = "앱이 꺼졌어요 (${ts.format(Date())}, 스레드 ${t.name})\n" + e.stackTraceToString()
                File(dir, "crash-" + SimpleDateFormat("MMdd-HHmmss", Locale.KOREA).format(Date()) + ".txt").writeText(text)
                synchronized(this) { writer?.apply { write("== [꺼짐] " + e.toString() + "\n"); flush() } }
            }
            prev?.uncaughtException(t, e)
        }
        event("시작", "앱 ${BuildConfig.VERSION_NAME} · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
    }

    private fun traffic(line: String) = write(line)
    fun event(tag: String, msg: String = "") { write("== [$tag] $msg") }

    private fun write(line: String) {
        if (!enabled || !::dir.isInitialized) return
        val l = ts.format(Date()) + "  " + line.replace('\n', ' ').replace('\r', ' ') + "\n"
        io.execute {
            runCatching {
                synchronized(this) {
                    if (writer == null) { val f = File(dir, "log-current.txt"); size = f.length(); writer = FileWriter(f, true) }
                    if (size > MAX) {
                        writer?.close(); val cur = File(dir, "log-current.txt"); val old = File(dir, "log-prev.txt")
                        old.delete(); cur.renameTo(old); writer = FileWriter(File(dir, "log-current.txt"), false); size = 0
                    }
                    writer!!.write(l); size += l.length
                    if (l.contains("== [") || l.contains("시간 초과")) writer!!.flush()
                }
            }
        }
    }

    fun flush() { io.submit { runCatching { synchronized(this) { writer?.flush() } } }.get() }
    fun sizeBytes(): Long = if (!::dir.isInitialized) 0 else (dir.listFiles()?.sumOf { it.length() } ?: 0)
    /** 보내기 뒤에 새로 생긴 꺼짐 기록이 있는지(파일 시각으로 판단 — 꺼지는 순간엔 설정 저장이 안 될 수 있어서) */
    fun unseenCrash(): Boolean = crashes().any { it.lastModified() > (AppGraph.settings.lastCrash.toLongOrNull() ?: 0L) }
    fun crashes(): List<File> = if (!::dir.isInitialized) emptyList() else dir.listFiles { f -> f.name.startsWith("crash-") }?.sortedBy { it.name }.orEmpty()

    fun clear() {
        io.submit { synchronized(this) { writer?.close(); writer = null; size = 0; dir.listFiles()?.forEach { it.delete() } } }.get()
        event("기록 지움")
    }

    private fun allLines(): List<String> {
        flush()
        return Outgoing.cleanLog(listOf("log-prev.txt", "log-current.txt").map { File(dir, it) }.filter { it.exists() }.flatMap { it.readLines() })
    }

    /** Claude 채팅에 붙이기 좋은 요약 한 장 */
    fun summary(info: String, lines: List<String> = allLines()): String =
        LogSummary.summarize(lines, Outgoing.clean(info), crashes().takeLast(3).map { it.name to Outgoing.clean(it.readText()) }, ts.format(Date()))

    /** 원본 전체(zip): 통신 기록 + 꺼짐 기록 + 요약 */
    fun zipTo(out: File, info: String) {
        val lines = allLines(); val s = summary(info, lines)
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            z.putNextEntry(ZipEntry("요약.txt")); z.write(s.toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("log.txt")); lines.forEach { z.write((it + "\n").toByteArray()) }; z.closeEntry()
            crashes().forEach { f -> z.putNextEntry(ZipEntry(f.name)); z.write(Outgoing.clean(f.readText()).toByteArray()); z.closeEntry() }
        }
    }
}

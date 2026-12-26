package dev.semanti.scan.nvh

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.nvh.MicInfo
import dev.semanti.scan.core.nvh.NvhAnalyzer

/** 기기 마이크 찾기 + 녹음. 두 채널(스테레오)이 되면 방향까지 봐요. */
class AudioCapture(private val ctx: Context) {
    data class Input(val id: Int, val label: String, val channels: Int, val type: Int = 0) {
        val bluetooth get() = type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || type == 26 /* BLE_HEADSET */
    }
    /** 사용자가 고른 입력(없으면 내장 마이크) */
    @Volatile var selected: Int? = null
    /** 소음 제거를 거치지 않은 소리를 주는 기기인지. 아닌 기기에 그걸 달라고 하면 통화처럼 소음을 지워서, 고르게 나는 엔진 소리가 사라져요 */
    private val raw by lazy { ctx.getSystemService(AudioManager::class.java).getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true" }
    /** 방금 녹음에서 두 채널이 각각 기기 어느 쪽 마이크였는지. 모르면 비어 있고, 그러면 방향을 말하지 않아요 */
    @Volatile private var sides: List<MicInfo> = emptyList()

    fun inputs(): List<Input> {
        val am = ctx.getSystemService(AudioManager::class.java)
        // 실제로 소리를 듣는 입력만(내장·유선·USB·블루투스). 통화 회선·내부 녹음 같은 가상 입력은 빼요
        val useful = setOf(AudioDeviceInfo.TYPE_BUILTIN_MIC, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 26 /* BLE_HEADSET */)
        return am.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { it.type in useful }.map { d ->
            val kind = when (d.type) {
                AudioDeviceInfo.TYPE_BUILTIN_MIC -> "내장 마이크"; AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB 마이크"
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 26 -> "블루투스 이어폰"; AudioDeviceInfo.TYPE_WIRED_HEADSET -> "유선 이어폰 마이크"; else -> "입력"
            }
            Input(d.id, "$kind · ${d.productName}", d.channelCounts.maxOrNull() ?: 1, d.type)
        }.distinctBy { it.label }
    }

    /** 기기 안 마이크 위치(Android 9+, 제조사가 알려 주는 경우만) */
    fun micInfo(): List<MicInfo> {
        if (Build.VERSION.SDK_INT < 28) return emptyList()
        val am = ctx.getSystemService(AudioManager::class.java)
        return runCatching {
            am.microphones.filter { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }.map { m ->
                val loc = when (m.location) { android.media.MicrophoneInfo.LOCATION_MAINBODY -> "본체"; android.media.MicrophoneInfo.LOCATION_MAINBODY_MOVABLE -> "본체(움직임)"; android.media.MicrophoneInfo.LOCATION_PERIPHERAL -> "주변기기"; else -> "알 수 없음" }
                val p = m.position
                val pos = if (p == android.media.MicrophoneInfo.POSITION_UNKNOWN) null else p
                MicInfo(m.id, m.description.ifEmpty { "마이크 ${m.id}" }, loc + (pos?.let { " (x %.2f, y %.2f)".format(it.x, it.y) } ?: ""), pos?.x?.toDouble(), pos?.y?.toDouble(), pos?.z?.toDouble())
            }
        }.getOrElse { emptyList() }
    }

    /** 두 채널의 마이크 자리(Android 9+, 채널마다 마이크 하나를 그대로 줄 때만) */
    private fun sidesOf(rec: AudioRecord, ch: Int): List<MicInfo> {
        if (Build.VERSION.SDK_INT < 28 || ch < 2) return emptyList()
        return runCatching {
            val on = rec.activeMicrophones
            val two = (0..1).map { c -> on.single { m -> m.channelMapping.any { it.first == c && it.second == android.media.MicrophoneInfo.CHANNEL_MAPPING_DIRECT } } }
            val p = two.map { it.position }; if (two[0].id == two[1].id || p.any { it == android.media.MicrophoneInfo.POSITION_UNKNOWN }) return emptyList()
            val dx = p[0].x - p[1].x; val dy = p[0].y - p[1].y
            two.mapIndexed { i, m -> val s = if (i == 0) 1 else -1; MicInfo(m.id, m.description, if (Math.abs(dy) >= Math.abs(dx)) (if (dy * s > 0) "기기 위쪽" else "기기 아래쪽") else if (dx * s > 0) "기기 오른쪽" else "기기 왼쪽", p[i].x.toDouble(), p[i].y.toDouble(), p[i].z.toDouble()) }
        }.getOrElse { emptyList() }
    }

    /** 고른 입력이 블루투스면 통화 연결(SCO)을 열고 16 kHz 모노로 받아요. 닫는 함수와 실제 표본률을 돌려줘요 */
    private fun routeFor(): Triple<AudioDeviceInfo?, Int, () -> Unit> {
        val am = ctx.getSystemService(AudioManager::class.java)
        val dev = selected?.let { id -> am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.id == id } } ?: return Triple(null, 48_000, {})
        val bt = dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || dev.type == 26
        if (!bt) return Triple(dev, 48_000, {})
        // 블루투스 마이크: 통화용 연결이 열려야 소리가 들어와요
        if (Build.VERSION.SDK_INT >= 31) {
            val out = am.availableCommunicationDevices.firstOrNull { it.type == dev.type && it.productName == dev.productName }
                ?: am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == 26 }
            if (out == null || !am.setCommunicationDevice(out)) throw IllegalStateException("블루투스 이어폰 마이크를 열지 못했어요. 이어폰이 연결돼 있는지 확인해 주세요")
            Thread.sleep(800)
            return Triple(dev, 16_000) { runCatching { am.clearCommunicationDevice() } }
        } else {
            @Suppress("DEPRECATION") run { am.mode = AudioManager.MODE_IN_COMMUNICATION; am.startBluetoothSco(); am.isBluetoothScoOn = true }
            Thread.sleep(1500)
            @Suppress("DEPRECATION") return Triple(dev, 16_000) { runCatching { am.stopBluetoothSco(); am.isBluetoothScoOn = false; am.mode = AudioManager.MODE_NORMAL } }
        }
    }

    /** 지금 고른 입력으로 녹음(블루투스면 16 kHz) — (채널들, 표본률, 입력 이름) */
    @SuppressLint("MissingPermission")
    fun recordSelected(seconds: Double): Triple<List<FloatArray>, Int, String> {
        val (dev, sr, close) = routeFor()
        try {
            val name = inputs().firstOrNull { it.id == dev?.id }?.label ?: "내장 마이크"
            return Triple(recordInner(seconds, dev == null, sr, dev) { _, _ -> }, sr, name)
        } finally { close() }
    }

    private fun recordInner(seconds: Double, stereo: Boolean, sampleRate: Int, device: AudioDeviceInfo? = null, onRead: (AudioRecord, Int) -> Unit): List<FloatArray> {
        var all = FloatArray(0); var got = 0
        val ch = stream(stereo, sampleRate, device) { rec, buf, n, ch ->
            if (all.isEmpty()) all = FloatArray((seconds * sampleRate).toInt() * ch)
            val take = minOf(n, all.size - got); buf.copyInto(all, got, 0, take); got += take; onRead(rec, got / ch); got < all.size }
        val frames = got / ch
        return List(ch) { c -> FloatArray(frames) { all[it * ch + c] } }
    }

    /** 안내 녹음 한 번: 마지막 몇 초의 소리와 그 첫 소리의 시각(System.nanoTime 기준) */
    class Take(val chans: List<FloatArray>, val sampleRate: Int, val startNs: Long, val input: String)

    /**
     * 얼마나 걸릴지 모르는 녹음: 조각마다 그 시각과 크기를 알려 주고, false 를 돌려받으면 끝내요. 사람이 시동을 걸 때까지 몇 분을 기다려도
     * 메모리는 마지막 [keepS]초만큼만 써요.
     */
    fun follow(maxS: Int, keepS: Int = 25, onLevel: (Long, Double) -> Boolean): Take {
        val (dev, sr, close) = routeFor(); val name = inputs().firstOrNull { it.id == dev?.id }?.label ?: "내장 마이크"
        try {
            var ring = FloatArray(0); var at = 0L; var startNs = 0L
            val ch = stream(dev == null, sr, dev) { rec, buf, n, ch ->
                if (ring.isEmpty()) ring = FloatArray(keepS * sr * ch)
                var sum = 0.0; for (i in 0 until n) { val v = buf[i]; ring[((at + i) % ring.size).toInt()] = v; sum += v * v }; at += n
                if (startNs == 0L) startNs = firstNs(rec, at / ch, sr)
                val ns = startNs + at / ch * 1_000_000_000L / sr
                onLevel(ns, Math.sqrt(sum / n)) && at / ch < maxS.toLong() * sr
            }
            val kept = minOf(at, ring.size.toLong()); val first = at - kept; val frames = (kept / ch).toInt()
            return Take(List(ch) { c -> FloatArray(frames) { ring[((first + it.toLong() * ch + c) % ring.size).toInt()] } }, sr, startNs + first / ch * 1_000_000_000L / sr, name)
        } finally { close() }
    }
    /** 첫 소리가 마이크에 닿은 시각 */
    private fun firstNs(rec: AudioRecord, frames: Long, sr: Int): Long { val ts = android.media.AudioTimestamp()
        return if (rec.getTimestamp(ts, android.media.AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) ts.nanoTime - ts.framePosition * 1_000_000_000L / sr else System.nanoTime() - frames * 1_000_000_000L / sr }

    /** 마이크를 열고, 조각을 받을 때마다 불러요(녹음기, 섞인 소리, 개수, 채널 수). false 를 돌려주면 끝내요. 채널 수를 돌려줘요 */
    @SuppressLint("MissingPermission")
    private fun stream(stereo: Boolean, sampleRate: Int, device: AudioDeviceInfo?, onChunk: (AudioRecord, FloatArray, Int, Int) -> Boolean): Int {
        val chMask = if (stereo) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val ch = if (stereo) 2 else 1
        val min = AudioRecord.getMinBufferSize(sampleRate, chMask, AudioFormat.ENCODING_PCM_FLOAT)
        if (min <= 0) { if (stereo) return stream(false, sampleRate, device, onChunk); throw IllegalStateException("녹음을 시작할 수 없어요") }
        val bt = device != null && (device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || device.type == 26)
        // UNPROCESSED: 소음 제거·자동 음량을 끈 원래 소리. 지원 안 하는 기기는 둘 다 약한 VOICE_RECOGNITION
        val rec = (if (bt || !raw) null else runCatching { AudioRecord(MediaRecorder.AudioSource.UNPROCESSED, sampleRate, chMask, AudioFormat.ENCODING_PCM_FLOAT, min * 4) }
            .getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED })
            ?: AudioRecord(if (bt) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION, sampleRate, chMask, AudioFormat.ENCODING_PCM_FLOAT, min * 4)
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); if (stereo) return stream(false, sampleRate, device, onChunk); throw IllegalStateException("마이크를 열 수 없어요(권한 확인)") }
        device?.let { rec.preferredDevice = it }
        val buf = FloatArray(4096); sides = emptyList(); var first = true
        rec.startRecording()
        try { while (true) { val n = rec.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING); if (first && n > 0) { first = false; sides = sidesOf(rec, ch) }; if (n <= 0 || !onChunk(rec, buf, n, ch)) break } } finally { rec.stop(); rec.release() }
        return ch
    }

    /** 녹음 + 첫 프레임의 시각(System.nanoTime 기준). 소리와 차량 데이터 시간을 맞추는 데 써요. */
    @SuppressLint("MissingPermission")
    fun recordTimed(seconds: Double, sampleRate: Int = 48_000): Pair<List<FloatArray>, Long> {
        var startNs = 0L
        val chans = recordInner(seconds, true, sampleRate) { rec, framesRead ->
            if (startNs == 0L) startNs = firstNs(rec, framesRead.toLong(), sampleRate)
        }
        return chans to startNs
    }

    /** 바로 녹음해서 분석해요. 엔진이 여러 번 도는 동안 들어야 박자가 보여서 4초는 녹음해요 */
    fun captureAndAnalyze(seconds: Double, withRpm: Boolean, situation: String = "idle"): Map<String, Any?> {
        val poll = dev.semanti.scan.RpmPoll(if (withRpm) AppGraph.elm else null)
        var sr = 48_000; var inputName = "내장 마이크"
        val (chans, startNs) = try {
            if (selected == null) recordTimed(seconds.coerceIn(4.0, 12.0) + SKIP)
            else { val t0 = System.nanoTime(); val (c, rate, nm) = recordSelected(seconds.coerceIn(4.0, 12.0) + SKIP); sr = rate; inputName = nm; c to t0 }
        } finally { poll.stop() }
        // 마이크가 켜지는 순간의 툭 소리와 커지는 구간은 빼요
        val cut = (SKIP * sr).toInt().coerceAtMost(chans[0].size / 4)
        return analyze(chans.map { it.copyOfRange(cut, it.size) }, sr, inputName, startNs + cut * 1_000_000_000L / sr, poll, situation).also { last.value = it }
    }

    /** 안내 녹음에서 하라는 일을 한 구간만 잘라 분석해요 */
    internal fun analyzeCut(t: Take, fromNs: Long, toNs: Long, poll: dev.semanti.scan.RpmPoll, situation: String): Map<String, Any?> {
        val n = t.chans[0].size; val a = ((fromNs - t.startNs) * t.sampleRate / 1_000_000_000L).toInt().coerceIn(0, maxOf(0, n - t.sampleRate)); val b = ((toNs - t.startNs) * t.sampleRate / 1_000_000_000L).toInt().coerceIn(minOf(n, a + t.sampleRate), n)
        if (b - a < t.sampleRate / 2) throw IllegalStateException("녹음이 너무 짧아요")
        return analyze(t.chans.map { it.copyOfRange(a, b) }, t.sampleRate, t.input, t.startNs + a * 1_000_000_000L / t.sampleRate, poll, situation, fromNs - 500_000_000L..toNs + 500_000_000L)
    }

    private fun analyze(chans: List<FloatArray>, sr: Int, inputName: String, startNs: Long, poll: dev.semanti.scan.RpmPoll, situation: String, span: LongRange? = null): Map<String, Any?> {
        fun line(l: List<Pair<Long, Double>>) = l.toList().filter { span == null || it.first in span }.map { dev.semanti.scan.core.nvh.OrderTracking.Sample((it.first - startNs) / 1e6, it.second) }.sortedBy { it.tMs }
        val tr = line(poll.track); val speeds = line(poll.speeds); val speed = poll.speed
        val cyl = AppGraph.settings.cylinders.toIntOrNull() ?: 4
        val tire = AppGraph.settings.tireCircM.toDoubleOrNull() ?: 2.0
        val usable = if (chans.size == 2 && chans[0].contentEquals(chans[1])) listOf(chans[0]) else chans   // 가짜 스테레오(같은 소리 둘) 걸러내기
        lastRpmTrack = tr
        lastRecording = usable.first() to sr; lastInput = inputName; lastSituation = situation; lastRpm = tr.takeIf { it.isNotEmpty() }?.map { it.v }?.average(); lastSpeed = speed
        val res = NvhAnalyzer.analyze(usable, sr, if (selected == null) sides else emptyList(), tr.takeIf { it.isNotEmpty() }?.map { it.v }?.average(), speed, cyl, tire, nfft = 16384,
            rpmTrack = tr, rttMs = poll.rtts.toList(), manualOffsetMs = AppGraph.settings.nvhOffsetMs.toDoubleOrNull() ?: 0.0, situation = situation, speedTrack = speeds,
            engine = dev.semanti.scan.core.obd.EngineKind.current != dev.semanti.scan.core.obd.EngineKind.EV, diesel = dev.semanti.scan.core.obd.EngineKind.current == dev.semanti.scan.core.obd.EngineKind.DIESEL)
        dev.semanti.scan.FieldLog.event("소리 판정", "$situation ${"%.1f".format(usable[0].size.toDouble() / sr)}초 $sr Hz ${if (raw) "원음" else "보통"} $inputName ${cyl}기통 · " + dev.semanti.scan.core.nvh.SoundVerdict.brief(res))
        return res +
            mapOf("inputs" to inputs().map { it.label }, "input" to inputName, "sampleRate" to sr) +
            (if (sr < 48_000) mapOf("bluetoothNote" to "블루투스 통화 마이크라 ${sr / 2 / 1000}kHz 까지만 들어요. 지연은 회전수 변화로 맞춰요") else emptyMap())
    }

    /** 방금 녹음의 결과. 다른 화면에 다녀와도 다시 보여 줘요. 차를 바꾸면 비워요 */
    val last = kotlinx.coroutines.flow.MutableStateFlow<Map<String, Any?>?>(null)
    fun forget() { last.value = null; lastRecording = null; lastRpm = null; lastRpmTrack = emptyList(); lastSpeed = null }

    // 방금 녹음(기준 저장·비교용)
    @Volatile var lastRecording: Pair<FloatArray, Int>? = null
    @Volatile var lastInput: String = ""
    @Volatile var lastRpm: Double? = null
    /** 방금 녹음 동안 읽은 회전수(녹음 시작 기준 ms) — 시동 분석용 */
    @Volatile var lastRpmTrack: List<dev.semanti.scan.core.nvh.OrderTracking.Sample> = emptyList()
    @Volatile var lastSpeed: Double? = null
    @Volatile private var lastSituation = "idle"

    fun lastProfile(label: String): dev.semanti.scan.core.nvh.SoundProfile? = lastRecording?.let { (x, sr) ->
        val t = lastRpmTrack.takeIf { it.size >= 2 }
        dev.semanti.scan.core.nvh.SoundCompare.profile(x, sr, label, lastInput, lastRpm, lastSpeed, cylinders = AppGraph.settings.cylinders.toIntOrNull() ?: 4, car = AppGraph.settings.currentVehicle,
            rpmAt = t?.let { l -> { ms: Double -> dev.semanti.scan.core.nvh.OrderTracking.interp(l, ms) } }) }

    private companion object { const val SKIP = 0.3 }
}

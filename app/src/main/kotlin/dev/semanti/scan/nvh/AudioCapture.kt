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

    @SuppressLint("MissingPermission")
    fun record(seconds: Double, stereo: Boolean = true, sampleRate: Int = 48_000): List<FloatArray> = recordInner(seconds, stereo, sampleRate) { _, _ -> }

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

    @SuppressLint("MissingPermission")
    private fun recordInner(seconds: Double, stereo: Boolean, sampleRate: Int, device: AudioDeviceInfo? = null, onRead: (AudioRecord, Int) -> Unit): List<FloatArray> {
        val chMask = if (stereo) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val ch = if (stereo) 2 else 1
        val min = AudioRecord.getMinBufferSize(sampleRate, chMask, AudioFormat.ENCODING_PCM_FLOAT)
        if (min <= 0) { if (stereo) return recordInner(seconds, false, sampleRate, device, onRead); throw IllegalStateException("녹음을 시작할 수 없어요") }
        val bt = device != null && (device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || device.type == 26)
        // UNPROCESSED: 소음 제거·자동 음량을 끈 원래 소리(지원 안 하면 VOICE_RECOGNITION)
        val rec = (if (bt) null else runCatching { AudioRecord(MediaRecorder.AudioSource.UNPROCESSED, sampleRate, chMask, AudioFormat.ENCODING_PCM_FLOAT, min * 4) }
            .getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED })
            ?: AudioRecord(if (bt) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION, sampleRate, chMask, AudioFormat.ENCODING_PCM_FLOAT, min * 4)
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); if (stereo) return recordInner(seconds, false, sampleRate, device, onRead); throw IllegalStateException("마이크를 열 수 없어요(권한 확인)") }
        device?.let { rec.preferredDevice = it }
        val total = (seconds * sampleRate).toInt() * ch
        val all = FloatArray(total); var got = 0
        rec.startRecording()
        try {
            while (got < total) {
                val n = rec.read(all, got, minOf(4096, total - got), AudioRecord.READ_BLOCKING)
                if (n <= 0) break
                got += n; onRead(rec, got / ch)
            }
        } finally { rec.stop(); rec.release() }
        val frames = got / ch
        return List(ch) { c -> FloatArray(frames) { all[it * ch + c] } }
    }

    /** 녹음 + 첫 프레임의 시각(System.nanoTime 기준). 소리와 차량 데이터 시간을 맞추는 데 써요. */
    @SuppressLint("MissingPermission")
    fun recordTimed(seconds: Double, sampleRate: Int = 48_000): Pair<List<FloatArray>, Long> {
        var startNs = 0L
        val chans = recordInner(seconds, true, sampleRate) { rec, framesRead ->
            if (startNs == 0L) {
                val ts = android.media.AudioTimestamp()
                startNs = if (rec.getTimestamp(ts, android.media.AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS)
                    ts.nanoTime - (ts.framePosition * 1_000_000_000L / sampleRate)
                else System.nanoTime() - framesRead * 1_000_000_000L / sampleRate
            }
        }
        return chans to startNs
    }

    fun captureAndAnalyze(seconds: Double, withRpm: Boolean): Map<String, Any?> {
        val e = if (withRpm) AppGraph.elm else null
        val track = java.util.Collections.synchronizedList(mutableListOf<Pair<Long, Double>>())
        val rtts = java.util.Collections.synchronizedList(mutableListOf<Double>())
        var speed: Double? = null
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        // 녹음하는 동안 회전수를 계속 읽어요. 측정 시각 = 보낸 때와 받은 때의 가운데(블루투스 지연의 절반 보정).
        val poller = e?.let { elm -> kotlin.concurrent.thread(name = "nvh-rpm") {
            val o = dev.semanti.scan.core.obd.ObdService(elm)
            val defs = listOfNotNull(dev.semanti.scan.core.obd.Pids.find("rpm"), dev.semanti.scan.core.obd.Pids.find("speed"))
            while (running.get()) {
                val t0 = System.nanoTime(); val v = runCatching { o.readPids(defs) }.getOrNull(); val t1 = System.nanoTime()
                v?.firstOrNull { it.def.key == "rpm" }?.let { track += ((t0 + t1) / 2) to it.value; rtts += (t1 - t0) / 1e6 }
                v?.firstOrNull { it.def.key == "speed" }?.let { speed = it.value }
                if (v.isNullOrEmpty()) Thread.sleep(100)
            }
        } }
        var sr = 48_000; var inputName = "내장 마이크"
        val (chans, startNs) = try {
            if (selected == null) recordTimed(seconds.coerceIn(1.0, 10.0))
            else { val t0 = System.nanoTime(); val (c, rate, nm) = recordSelected(seconds.coerceIn(1.0, 10.0)); sr = rate; inputName = nm; c to t0 }
        } finally { running.set(false); poller?.join(3000) }
        val tr = track.toList().map { dev.semanti.scan.core.nvh.OrderTracking.Sample((it.first - startNs) / 1e6, it.second) }.sortedBy { it.tMs }
        val cyl = AppGraph.settings.cylinders.toIntOrNull() ?: 4
        val tire = AppGraph.settings.tireCircM.toDoubleOrNull() ?: 2.0
        val usable = if (chans.size == 2 && chans[0].contentEquals(chans[1])) listOf(chans[0]) else chans   // 가짜 스테레오(같은 소리 둘) 걸러내기
        lastRpmTrack = tr
        lastRecording = usable.first() to sr; lastInput = inputName; lastRpm = tr.takeIf { it.isNotEmpty() }?.map { it.v }?.average(); lastSpeed = speed
        return NvhAnalyzer.analyze(usable, sr, if (selected == null) micInfo() else emptyList(), tr.takeIf { it.isNotEmpty() }?.map { it.v }?.average(), speed, cyl, tire, nfft = 16384,
            rpmTrack = tr, rttMs = rtts.toList(), manualOffsetMs = AppGraph.settings.nvhOffsetMs.toDoubleOrNull() ?: 0.0) +
            mapOf("inputs" to inputs().map { it.label }, "input" to inputName, "sampleRate" to sr) +
            (if (sr < 48_000) mapOf("bluetoothNote" to "블루투스 통화 마이크라 ${sr / 2 / 1000}kHz 까지만 들어요. 지연은 회전수 변화로 맞춰요") else emptyMap())
    }

    // 방금 녹음(기준 저장·비교용)
    @Volatile var lastRecording: Pair<FloatArray, Int>? = null
    @Volatile var lastInput: String = ""
    @Volatile var lastRpm: Double? = null
    /** 방금 녹음 동안 읽은 회전수(녹음 시작 기준 ms) — 시동 분석용 */
    @Volatile var lastRpmTrack: List<dev.semanti.scan.core.nvh.OrderTracking.Sample> = emptyList()
    @Volatile var lastSpeed: Double? = null

    fun lastProfile(label: String): dev.semanti.scan.core.nvh.SoundProfile? = lastRecording?.let { (x, sr) ->
        dev.semanti.scan.core.nvh.SoundCompare.profile(x, sr, label, lastInput, lastRpm, lastSpeed) }
}

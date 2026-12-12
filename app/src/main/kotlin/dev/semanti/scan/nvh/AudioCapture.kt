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
    data class Input(val id: Int, val label: String, val channels: Int)

    fun inputs(): List<Input> {
        val am = ctx.getSystemService(AudioManager::class.java)
        return am.getDevices(AudioManager.GET_DEVICES_INPUTS).map { d ->
            val kind = when (d.type) {
                AudioDeviceInfo.TYPE_BUILTIN_MIC -> "내장 마이크"; AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB 마이크"
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "블루투스 마이크"; AudioDeviceInfo.TYPE_WIRED_HEADSET -> "유선 이어폰 마이크"; else -> "입력 ${d.type}"
            }
            Input(d.id, "$kind · ${d.productName}", d.channelCounts.maxOrNull() ?: 1)
        }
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
    fun record(seconds: Double, stereo: Boolean = true, sampleRate: Int = 48_000): List<FloatArray> {
        val chMask = if (stereo) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val ch = if (stereo) 2 else 1
        val min = AudioRecord.getMinBufferSize(sampleRate, chMask, AudioFormat.ENCODING_PCM_FLOAT)
        if (min <= 0) { if (stereo) return record(seconds, false, sampleRate); throw IllegalStateException("녹음을 시작할 수 없어요") }
        // UNPROCESSED: 소음 제거·자동 음량을 끈 원래 소리(지원 안 하면 VOICE_RECOGNITION)
        val rec = runCatching { AudioRecord(MediaRecorder.AudioSource.UNPROCESSED, sampleRate, chMask, AudioFormat.ENCODING_PCM_FLOAT, min * 4) }
            .getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }
            ?: AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, sampleRate, chMask, AudioFormat.ENCODING_PCM_FLOAT, min * 4)
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); if (stereo) return record(seconds, false, sampleRate); throw IllegalStateException("마이크를 열 수 없어요(권한 확인)") }
        val total = (seconds * sampleRate).toInt() * ch
        val all = FloatArray(total); var got = 0
        rec.startRecording()
        try {
            while (got < total) {
                val n = rec.read(all, got, minOf(4096, total - got), AudioRecord.READ_BLOCKING)
                if (n <= 0) break
                got += n
            }
        } finally { rec.stop(); rec.release() }
        val frames = got / ch
        return List(ch) { c -> FloatArray(frames) { all[it * ch + c] } }
    }

    fun captureAndAnalyze(seconds: Double, withRpm: Boolean): Map<String, Any?> {
        val (rpm, speed) = if (withRpm) AppGraph.rpmAndSpeed() else (null to null)
        val chans = record(seconds.coerceIn(1.0, 10.0))
        val cyl = AppGraph.settings.cylinders.toIntOrNull() ?: 4
        val tire = AppGraph.settings.tireCircM.toDoubleOrNull() ?: 2.0
        val usable = if (chans.size == 2 && chans[0].contentEquals(chans[1])) listOf(chans[0]) else chans   // 가짜 스테레오(같은 소리 둘) 걸러내기
        return NvhAnalyzer.analyze(usable, 48_000, micInfo(), rpm, speed, cyl, tire, nfft = 16384) + mapOf("inputs" to inputs().map { it.label })
    }
}

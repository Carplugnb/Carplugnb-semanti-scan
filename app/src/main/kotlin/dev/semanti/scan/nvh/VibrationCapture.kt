package dev.semanti.scan.nvh

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.nvh.Vibration
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 진동 재기: 가속도 센서만 써요(자이로 없어도 돼요). 센서가 없거나 너무 느리면 알려 줘요.
 */
class VibrationCapture(private val ctx: Context) {
    private val sm get() = ctx.getSystemService(SensorManager::class.java)
    private val accel: Sensor? get() = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    /** 쓸 수 있는지와 최대 속도 */
    fun info(): Map<String, Any?> {
        val a = accel ?: return mapOf("available" to false, "note" to "이 기기에는 가속도 센서가 없어요. 소리 분석을 쓰세요.")
        val maxHz = if (a.minDelay > 0) 1_000_000 / a.minDelay else 0
        return mapOf("available" to (maxHz >= 50), "name" to a.name, "maxRateHz" to maxHz,
            "gyroscope" to (sm?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null),
            "note" to when {
                maxHz in 1 until 50 -> "센서가 초당 ${maxHz}번이라 너무 느려요. 진동 분석은 어려워요."
                maxHz in 50 until 150 -> "센서가 초당 ${maxHz}번이에요. 엔진·바퀴 떨림(${maxHz / 2}Hz 까지)만 볼 수 있어요."
                else -> "센서가 초당 약 ${maxHz}번이라 ${maxHz / 2}Hz 까지 봐요."
            })
    }

    /**
     * 켜 두고 있다가 끝나면 그중 한 구간만 분석해요. 안내 녹음은 사람이 시동을 걸 때까지 얼마나 걸릴지 모르고,
     * 기다리는 동안의 떨림(발소리, 문 닫기, 기기 진동)이 섞이면 안 돼요. 센서가 없거나 느리면 null
     */
    fun tape(): Tape? = accel?.takeIf { info()["available"] == true }?.let { Tape(it) }
    inner class Tape(a: Sensor) : SensorEventListener {
        private val q = ArrayDeque<Vibration.Sample>(); private var shift = Long.MAX_VALUE
        init { sm!!.registerListener(this, a, SensorManager.SENSOR_DELAY_FASTEST) }
        // 센서의 시계는 기기마다 달라서, 가장 빨리 도착한 값으로 System.nanoTime 과의 차이를 맞춰요
        @Synchronized override fun onSensorChanged(e: SensorEvent) { shift = minOf(shift, System.nanoTime() - e.timestamp); q.addLast(Vibration.Sample(e.timestamp, e.values[0], e.values[1], e.values[2])); while (q.last().tNs - q.first().tNs > 30_000_000_000L) q.removeFirst() }
        override fun onAccuracyChanged(s: Sensor?, acc: Int) {}
        fun drop() { sm?.unregisterListener(this) }
        @Synchronized fun stop(fromNs: Long, toNs: Long, rpm: Double?, speed: Double?): Map<String, Any?> { drop()
            val cut = q.filter { it.tNs + shift in fromNs..toNs }
            return Vibration.analyze(cut, rpm, speed, AppGraph.settings.cylinders.toIntOrNull() ?: 4, AppGraph.settings.tireCircM.toDoubleOrNull() ?: 2.0) + mapOf("sensor" to info()) }
    }

    fun capture(seconds: Double): Map<String, Any?> {
        val a = accel ?: throw IllegalStateException("이 기기에는 가속도 센서가 없어요")
        val samples = Collections.synchronizedList(mutableListOf<Vibration.Sample>())
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) { samples += Vibration.Sample(e.timestamp, e.values[0], e.values[1], e.values[2]) }
            override fun onAccuracyChanged(s: Sensor?, acc: Int) {}
        }
        val rpm = Collections.synchronizedList(mutableListOf<Double>()); var speed: Double? = null
        val running = AtomicBoolean(true)
        val poller = AppGraph.elm?.let { elm -> kotlin.concurrent.thread(name = "vib-rpm") {
            val o = dev.semanti.scan.core.obd.ObdService(elm)
            val defs = listOfNotNull(dev.semanti.scan.core.obd.Pids.find("rpm"), dev.semanti.scan.core.obd.Pids.find("speed"))
            while (running.get()) {
                val v = runCatching { o.readPids(defs) }.getOrNull()
                v?.firstOrNull { it.def.key == "rpm" }?.let { rpm += it.value }; v?.firstOrNull { it.def.key == "speed" }?.let { speed = it.value }
                if (v.isNullOrEmpty()) Thread.sleep(150)
            }
        } }
        sm!!.registerListener(l, a, SensorManager.SENSOR_DELAY_FASTEST)
        try { Thread.sleep((seconds.coerceIn(2.0, 20.0) * 1000).toLong()) } finally { sm!!.unregisterListener(l); running.set(false); poller?.join(3000) }
        val cyl = AppGraph.settings.cylinders.toIntOrNull() ?: 4
        val tire = AppGraph.settings.tireCircM.toDoubleOrNull() ?: 2.0
        return Vibration.analyze(samples.toList(), rpm.takeIf { it.isNotEmpty() }?.average(), speed, cyl, tire) + mapOf("sensor" to info())
    }
}

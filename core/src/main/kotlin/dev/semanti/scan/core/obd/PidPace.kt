package dev.semanti.scan.core.obd

import dev.semanti.scan.core.j1939.J1939

/**
 * 볼 항목이 많을 때 한 바퀴에 무엇을 물을지. 회전수·공기량·산소센서처럼 빨리 변하는 값은 매번, 온도·연료량처럼 천천히 변하는 값은 돌아가며 물어요.
 * 어댑터는 한 번에 여섯 항목까지 물을 수 있어서, 남는 자리를 천천히 변하는 값으로 채워요.
 */
class PidPace {
    private val last = HashMap<Int, Long>(); private var tick = 0L
    fun next(defs: List<PidDef>): List<PidDef> {
        tick++
        val heard = defs.filter { it.pid >= J1939.PID_BASE }; val ask = defs.filter { it.pid < J1939.PID_BASE }
        val (batch, single) = ask.partition { it.batch }
        val pids = batch.map { it.pid }.distinct(); val longs = single.map { it.pid }.distinct()
        if (pids.size <= 6 && longs.size <= 1) return defs
        val quick = pids.filter { p -> batch.any { it.pid == p && it.key in QUICK } }; val slow = pids - quick.toSet()
        val room = if (slow.isEmpty()) 0 else (quick.size + 1 + 5) / 6 * 6 - quick.size
        // 길게 답하는 항목(디젤의 레일·과급 목표와 실제)은 하나씩만 물을 수 있어서 한 바퀴에 둘씩
        val pick = (quick + slow.sortedBy { last[it] ?: 0 }.take(room) + longs.sortedBy { p -> (last[p] ?: 0) - (if (single.any { it.pid == p && it.key in QUICK }) 2 else 0) }.take(2)).toSet()
        pick.forEach { last[it] = tick }
        // 물음의 순서가 늘 같아야 어댑터에게 줄 수를 미리 알려 줄 수 있어요
        return ask.filter { it.pid in pick }.sortedBy { if (it.pid in quick) 0 else 1 } + heard
    }
    companion object {
        val QUICK = setOf("rpm", "speed", "load", "abs_load", "map", "maf", "throttle", "rel_throttle", "throttle_cmd", "pedal_d", "pedal_e", "stft1", "stft2", "o2_b1s1", "o2_b1s2", "o2_b2s1", "o2_b2s2", "lambda_b1s1", "lambda_c_b1s1", "lambda_b2s1", "lambda_c_b2s1", "lambda_cmd", "timing",
            "frp", "frp_rel", "frp_abs", "rail_cmd", "rail_act", "boost_cmd", "boost_act", "vgt_cmd", "vgt_act", "wg_cmd", "wg_act", "turbo_rpm", "egr_a_cmd", "egr_a_act", "torque_demand", "torque_actual", "maf_a", "gear")
    }
}

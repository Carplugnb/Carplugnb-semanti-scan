package dev.semanti.scan.core.actuator

import dev.semanti.scan.core.vehicle.Brand
import dev.semanti.scan.core.vehicle.Fit
import dev.semanti.scan.core.vehicle.VehicleRecord

/**
 * 앱에 들어 있는 강제구동 정의. 공개 라이선스로 풀린 것 중 되돌리기 쉽고 위험이 낮은 등화·열선만 넣었어요.
 * 출처: Open Vehicle Monitoring System 3 (MIT) — 쏘울 EV·니로 EV 모듈.
 * 같은 원본에 있는 문 잠금·트렁크·시동 릴레이·충전기·브레이크 명령은 일부러 넣지 않았어요.
 * 아이오닉 5 는 원본에 "이 주소에 없음"으로 적혀 있어요 → 확인된 차종에만 보여 줘요(다른 차로 넓히지 마세요).
 */
object PublicActuators {
    const val SOURCE = "OVMS3 (MIT) · github.com/openvehicles"

    private fun set(ecu: String, tag: String) = listOf(
        ActuatorTest("ovms_${tag}_turn_l", "왼쪽 방향지시등", "등화", ecu, control = "2FBC1503", release = "2FBC1500", maxSeconds = 10, engine = "any",
            note = "왼쪽 방향지시등이 켜지는지 밖에서 확인해요.", source = SOURCE),
        ActuatorTest("ovms_${tag}_turn_r", "오른쪽 방향지시등", "등화", ecu, control = "2FBC1603", release = "2FBC1600", maxSeconds = 10, engine = "any",
            note = "오른쪽 방향지시등이 켜지는지 밖에서 확인해요.", source = SOURCE),
        ActuatorTest("ovms_${tag}_defog", "뒷유리 열선", "열선", ecu, control = "2FBC0C03", release = "2FBC0C00", maxSeconds = 30, engine = "any",
            note = "배터리 전압이 살짝 떨어지면 열선에 전류가 흐르는 거예요.", source = SOURCE),
    )

    fun forVehicle(r: VehicleRecord?): List<ActuatorTest> {
        if (r == null || Fit.power(r) != Fit.Power.EV) return emptyList()
        val y = r.year
        return when {
            r.brand == Brand.KIA && r.model == "쏘울" && r.generation == "PS" -> set("771", "soul")
            r.brand == Brand.KIA && r.model == "쏘울" && r.generation == "SK3" -> set("770", "igmp")
            r.brand == Brand.KIA && r.model == "니로" && r.generation == "DE" -> set("770", "igmp")
            r.brand == Brand.HYUNDAI && r.model == "코나" && r.generation == "OS" -> set("770", "igmp")
            // 원본이 확인한 건 부분변경 뒤(38 kWh, 2019~) 아이오닉이에요
            r.brand == Brand.HYUNDAI && r.model == "아이오닉" && y != null && y >= 2019 -> set("770", "igmp")
            else -> emptyList()
        }
    }
}

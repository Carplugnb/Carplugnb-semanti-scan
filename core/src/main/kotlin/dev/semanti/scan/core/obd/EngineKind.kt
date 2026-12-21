package dev.semanti.scan.core.obd

/**
 * 엔진(동력) 종류. 센서 진단 규칙·실시간 기준값·기본 항목 묶음이 이걸 따라요.
 * 가솔린 기준 하나로 보면 디젤은 공회전 흡기 압력(진공 없음)·연료 보정(없음)에서, 하이브리드는 엔진이 꺼진 구간에서 틀린 판정이 나와요.
 */
enum class EngineKind(val label: String) {
    GASOLINE("가솔린"), DIESEL("디젤"), LPG("LPG"), HYBRID("하이브리드"), EV("전기·수소"), UNKNOWN("모름");

    /** 불꽃 점화 엔진 규칙(연료 보정·산소센서·점화 시기·공회전 진공)을 쓰는지 */
    val spark: Boolean get() = this == GASOLINE || this == LPG || this == HYBRID || this == UNKNOWN

    companion object {
        /** 차량 기록의 연료(차종 선택·VIN 으로 채운 값)를 앱이 알려 주는 통로. 없으면 OBD 로만 판단해요 */
        @Volatile var recordFuel: () -> String? = { null }
        /** 마지막으로 알아낸 종류 — 화면의 기준값(RefRanges.current)이 따라가요 */
        @Volatile var current: EngineKind = UNKNOWN

        /** 차량 기록에 쓰는 연료 이름 → 종류 */
        fun ofFuel(fuel: String?): EngineKind? = when (fuel?.trim()) {
            "가솔린" -> GASOLINE; "디젤" -> DIESEL; "LPG" -> LPG; "하이브리드" -> HYBRID; "전기", "수소" -> EV; else -> null
        }

        /** 표준 PID 51(연료 종류, SAE J1979) → 종류. 모르는 값이면 null */
        fun ofObdFuelType(code: Int?): EngineKind? = when (code) {
            1, 2, 3 -> GASOLINE          // 가솔린·메탄올·에탄올
            4, 23 -> DIESEL              // 디젤, 디젤 겸용
            5, 6, 7 -> LPG               // LPG·CNG·프로판(가스 연료 — 불꽃 점화 규칙은 같아요)
            8 -> EV
            12, 13, 14 -> LPG            // 가솔린과 가스 겸용
            9, 10, 11, 15, 16 -> GASOLINE
            in 17..22 -> HYBRID
            else -> null
        }
    }
}

/** 알아낸 엔진 종류와 그렇게 본 근거(진단 결과 맨 위에 보여 줘요) */
data class EngineGuess(val kind: EngineKind, val basis: String) {
    companion object {
        val UNKNOWN = EngineGuess(EngineKind.UNKNOWN, "연료를 몰라 가솔린 기준으로 봤어요 — 차종 선택에서 연료를 고르면 더 정확해요")

        /**
         * @param fuel 차량 기록의 연료
         * @param obdFuelType PID 51 값(지원 안 하면 null)
         * @param compressionIgnition PID 01 의 엔진 형식 비트(1 = 압축착화 = 디젤). 응답이 없었으면 null
         */
        fun of(fuel: String?, obdFuelType: Int? = null, compressionIgnition: Boolean? = null): EngineGuess {
            val rec = EngineKind.ofFuel(fuel)
            val obd = EngineKind.ofObdFuelType(obdFuelType)
            return when {
                // 엔진 ECU 가 직접 알려 주는 형식이 차량 기록보다 확실해요(기록은 다른 차 것이 남아 있을 수 있어요)
                compressionIgnition == true && rec != EngineKind.HYBRID && rec != EngineKind.DIESEL ->
                    EngineGuess(EngineKind.DIESEL, if (rec != null) "차량 기록은 ${rec.label}인데 엔진 ECU 가 디젤(압축착화)이라고 알려 줘서 디젤 기준으로 봤어요" else "엔진 ECU 가 디젤(압축착화)이라고 알려 줬어요")
                compressionIgnition == false && rec == EngineKind.DIESEL ->
                    EngineGuess(EngineKind.GASOLINE, "차량 기록은 디젤인데 엔진 ECU 가 불꽃 점화 엔진이라고 알려 줘서 가솔린·LPG 기준으로 봤어요")
                rec != null -> EngineGuess(rec, "차량 기록: ${rec.label}")
                obd != null -> EngineGuess(obd, "엔진 ECU 가 알려 준 연료: ${obd.label}")
                compressionIgnition == false -> EngineGuess(EngineKind.GASOLINE, "엔진 ECU 가 불꽃 점화 엔진이라고 알려 줬어요(가솔린·LPG 공통 기준)")
                else -> UNKNOWN
            }
        }
    }
}

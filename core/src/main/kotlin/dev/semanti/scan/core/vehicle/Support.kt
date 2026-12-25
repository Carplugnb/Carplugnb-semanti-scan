package dev.semanti.scan.core.vehicle

import dev.semanti.scan.core.uds.EcuHints

/**
 * 고른 차에서 미리 알아 둘 것 한 줄. 되는 줄 알고 꽂았다가 안 되는 일이 없게, 이 진단기(ELM327 계열)로 안 되는 까닭이 분명한 차만 적어요.
 */
object Support {
    private val VAG = setOf(Brand.VOLKSWAGEN, Brand.AUDI, Brand.SKODA, Brand.SEAT)
    private val EUROPE_OLD = setOf(Brand.BMW, Brand.MINI)
    /** 포드 플랫폼(P3)을 쓰기 전의 볼보: 자체 통신이라 엔진 말고는 말을 걸 수 없어요 */
    private fun oldVolvo(r: VehicleRecord, y: Int) = y <= 2006 || r.model in setOf("S40", "V50", "C30", "C70") && y <= 2013 || r.model == "XC90" && y <= 2014 || r.model == "S60" && y <= 2009

    /** 고를 때 보여 줄 말: 안 되는 것이 있으면 그것, 없으면 첫 검색이 오래 걸리는 제조사인지 */
    fun note(r: VehicleRecord?): String? = limit(r) ?: r?.takeIf { it.brand != Brand.OTHER && !Catalog.isTruck(it) && EcuHints.needsSweep(it.brand) && it.units.isEmpty() }
        ?.let { "이 제조사는 공개된 제어기 주소가 적어서, 첫 고장코드 검색 때 주소를 전부 훑어요(1분쯤). 다음부터는 찾은 것만 물어 빨라요." }

    /** 이 차에서 안 되는 것과 그 까닭. 차가 답하지 않을 때도 덧붙여요 */
    fun limit(r: VehicleRecord?): String? {
        if (r == null || r.brand == Brand.OTHER || Catalog.isTruck(r)) return null
        val y = r.year ?: Catalog.find(r.brand, r.model, r.generation)?.to
        return when {
            r.brand == Brand.TESLA -> "테슬라는 표준 OBD-II 에 답하지 않아요. 첫 화면의 '테슬라 연결'에서 블루투스나 어댑터 케이블로 연결해 주세요."
            y != null && y < 1996 -> "1996년 이전 차는 표준 OBD-II 가 없는 경우가 많아 연결되지 않을 수 있어요."
            y != null && y <= 2006 && r.brand in EUROPE_OLD -> "2007년쯤 이전 ${r.brand.label}는 엔진 표준 진단만 돼요. 나머지 제어기는 옛 K라인 방식이라 이 진단기로는 못 읽어요."
            y != null && r.brand == Brand.VOLVO && oldVolvo(r, y) -> "이 볼보는 엔진 표준 진단만 돼요. 나머지 제어기는 볼보만의 옛 통신 방식이라 이 진단기로는 못 읽어요."
            y != null && y <= 2003 && r.brand in VAG -> "2003년쯤 이전 ${dev.semanti.scan.core.diag.Advisor.josa(r.brand.label, "은", "는")} 엔진 표준 진단만 돼요. 나머지 제어기는 옛 K라인 방식이라 이 진단기로는 못 읽어요."
            y != null && y <= 2004 -> "이 연식은 엔진 표준 진단까지만 되는 차가 많고, 팔린 나라에 따라 표준 진단이 아예 없기도 해요."
            else -> null
        }
    }
}

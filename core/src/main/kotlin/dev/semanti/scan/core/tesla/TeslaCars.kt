package dev.semanti.scan.core.tesla

import dev.semanti.scan.core.vehicle.Brand
import dev.semanti.scan.core.vehicle.VehicleRecord
import dev.semanti.scan.core.vehicle.Vin

/** 테슬라마다 되는 연결 길. 케이블 단자의 자리와 모양은 연식에 따라 달라요 */
object TeslaCars {
    /**
     * @param key 블루투스 열쇠로 읽을 수 있는지(모르면 null)
     * @param plug 어댑터 케이블의 모양 · @param where 꽂는 자리. 케이블이 없는 차면 둘 다 null
     */
    data class Ways(val key: Boolean?, val keyNote: String, val plug: String?, val where: String?, val alerts: Boolean = true)

    fun isTesla(r: VehicleRecord?) = r?.brand == Brand.TESLA

    fun ways(r: VehicleRecord?): Ways {
        val m = r?.model.orEmpty(); val y = r?.year; val gen = r?.generation.orEmpty() + r?.gen.orEmpty()
        return when {
            "사이버" in m -> Ways(true, "", null, null)
            "로드스터" in m -> Ways(false, "이 차는 블루투스 열쇠가 없어요", null, null)
            "모델 3" in m || "모델 Y" in m -> { val y3 = "모델 3" in m; val newer = "Highland" in gen || "Juniper" in gen || (y ?: 0) >= (if (y3) 2024 else 2026)
                val both = gen.isBlank() && y == (if (y3) 2023 else 2025)
                if (both) Ways(true, "", "26핀 또는 새 모델 전용 20핀", "이 연식은 중간에 바뀌었어요. $CONSOLE. 여기에 단자가 없으면 새 모델이라 앞 조수석 발밑 오른쪽 안쪽이에요")
                else if (newer) Ways(true, "", "새 모델 전용 20핀(${if (y3) "하이랜드" else "주니퍼"}용)", "앞 조수석 발밑 오른쪽 안쪽이에요. 케이블 파는 곳의 사진을 보고 연식을 꼭 맞추세요")
                else if (y3 && y != null && y <= 2018) Ways(true, "", "옛 20핀(2019년 초 이전 모델 3용)", CONSOLE)
                else Ways(true, "", "26핀(2019년~${if (y3) "2023년 모델 3" else "2025년 초 모델 Y"}용)", CONSOLE + if (y3 && y == 2019) ". 2019년 초까지는 20핀이라 단자를 보고 고르세요" else "") }
            "모델 S" in m || "모델 X" in m -> if ("Palladium" in gen || (y ?: 0) >= 2022) Ways(true, "", "2021년 이후 S·X용", "휴대폰 무선 충전 자리 뒤쪽이에요. 덮개를 앞으로 당겨 빼요")
                else Ways(if (y == 2021) null else false, "2020년까지의 모델 S·X 는 이 방식을 지원하지 않아요. 어댑터 케이블로 연결해 주세요", if (y != null && y <= 2015) "12핀(2015년 9월 이전 S용)" else "20핀(2015년 9월~2021년 S·X용)", "화면 아래 수납함 안쪽이에요. 수납함을 앞으로 당겨 빼면 보여요", alerts = false)
            else -> Ways(null, "", "차종과 연식에 맞는 OBD2 어댑터 케이블", "차종을 고르면 자리를 알려 줘요")
        }
    }
    private const val CONSOLE = "가운데 콘솔 뒤쪽, 뒷좌석을 보는 덮개 안이에요. 덮개를 아래에서 위로 당겨 빼요"

    /** 차대번호 네 번째 글자가 차종이에요 */
    fun modelOf(vin: String): String? = if (vin.length != 17 || Vin.decode(vin).brand != Brand.TESLA) null else when (vin[3]) { 'S' -> "모델 S"; '3' -> "모델 3"; 'X' -> "모델 X"; 'Y' -> "모델 Y"; 'C' -> "사이버트럭"; 'R' -> "로드스터"; else -> null }

    /** 케이블로 연결할 때 지킬 것 */
    val CARE = listOf("감시 모드를 끄고, 문을 모두 닫고 10분쯤 둔 뒤 커넥터를 빼면 가장 안전해요", "운전석 발밑의 OBD 단자는 표준 진단용이 아니에요. 거기 꽂으면 안 돼요", "주황색 배선은 고전압이에요. 만지지 마세요")
}

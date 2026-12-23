package dev.semanti.scan.core.vehicle

/**
 * 차종 → OBDb(github.com/OBDb, CC BY-SA 4.0) 신호 정의 저장소 이름. 차종을 고르면 그 차의 확장 센서 정의
 * (변속기 오일 온도, 실린더별 실화·노크 지각, 배터리 센서, EV 배터리 등)를 자동으로 받아요.
 * 2026-12 에 실제로 있는 저장소만 넣었어요. 여기에 없는 차종은 세계 목록([WorldCatalog])에 적힌 저장소를, 그것도 없으면 제조사 공통 정의를 참고로 써요.
 */
object ObdbMap {
    private val H = mapOf(
        "쏘나타" to "Hyundai-Sonata", "아반떼" to "Hyundai-Elantra", "투싼" to "Hyundai-Tucson", "싼타페" to "Hyundai-Santa-Fe", "팰리세이드" to "Hyundai-Palisade",
        "코나" to "Hyundai-Kona", "베뉴" to "Hyundai-Venue", "아이오닉 5" to "Hyundai-IONIQ-5", "아이오닉 6" to "Hyundai-IONIQ-6", "아이오닉 9" to "Hyundai-IONIQ-9",
        "아이오닉" to "Hyundai-IONIQ", "그랜저" to "Hyundai-Azera", "벨로스터" to "Hyundai-Veloster", "스타리아" to "Hyundai-Staria", "엑센트" to "Hyundai-Accent",
        "i30" to "Hyundai-i30", "i40" to "Hyundai-i40", "베라크루즈" to "Hyundai-Veracruz", "제네시스 (현대)" to "Hyundai-Genesis", "맥스크루즈" to "Hyundai-Santa-Fe",
    )
    private val K = mapOf(
        "K5" to "Kia-K5", "K3" to "Kia-Forte", "포르테" to "Kia-Forte", "K7" to "Kia-Cadenza", "스포티지" to "Kia-Sportage", "쏘렌토" to "Kia-Sorento", "카니발" to "Kia-Carnival",
        "셀토스" to "Kia-Seltos", "니로" to "Kia-Niro", "스팅어" to "Kia-Stinger", "쏘울" to "Kia-Soul", "EV6" to "Kia-EV6", "EV9" to "Kia-EV9", "EV3" to "Kia-EV3",
        "모닝" to "Kia-Picanto", "프라이드" to "Kia-Rio", "스토닉" to "Kia-Stonic", "카렌스" to "Kia-Carens", "타스만" to "Kia-Tasman", "K4" to "Kia-K4",
    )
    private val G = mapOf("G70" to "Genesis-G70", "G70 슈팅브레이크" to "Genesis-G70", "G80" to "Genesis-G80", "GV60" to "Genesis-GV60", "GV80" to "Genesis-GV80", "GV80 쿠페" to "Genesis-GV80")
    private val C = mapOf("스파크" to "Chevrolet-Spark", "트랙스" to "Chevrolet-Trax", "트랙스 크로스오버" to "Chevrolet-Trax", "트레일블레이저" to "Chevrolet-Trailblazer", "말리부" to "Chevrolet-Malibu",
        "볼트 EV · EUV" to "Chevrolet-Bolt-EV", "이쿼녹스" to "Chevrolet-Equinox", "트래버스" to "Chevrolet-Traverse", "콜로라도" to "Chevrolet-Colorado", "타호" to "Chevrolet-Tahoe",
        "크루즈" to "Chevrolet-Cruze", "임팔라" to "Chevrolet-Impala", "올란도" to "Chevrolet-Orlando", "아베오" to "Chevrolet-Aveo")
    private val IMPORT: Map<Brand, Map<String, String>> = mapOf(
        Brand.BMW to mapOf("1시리즈" to "BMW-1-Series", "2시리즈 그란쿠페" to "BMW-2-Series", "2시리즈 액티브 투어러" to "BMW-2-Series", "3시리즈" to "BMW-3-Series", "4시리즈" to "BMW-4-Series",
            "5시리즈" to "BMW-5-Series", "6시리즈 GT" to "BMW-6-Series", "7시리즈" to "BMW-7-Series", "X1" to "BMW-X1", "X2" to "BMW-X2", "X3" to "BMW-X3", "X4" to "BMW-X4", "X5" to "BMW-X5",
            "X6" to "BMW-X6", "X7" to "BMW-X7", "iX" to "BMW-iX", "Z4" to "BMW-Z4", "M3 · M4" to "BMW-M3"),
        Brand.MERCEDES to mapOf("C클래스" to "Mercedes-Benz-C-Class", "E클래스" to "Mercedes-Benz-E-Class", "S클래스" to "Mercedes-Benz-S-Class", "G클래스" to "Mercedes-Benz-G-Class", "EQA · EQB" to "Mercedes-Benz-EQA"),
        Brand.AUDI to mapOf("A3" to "Audi-A3", "A4" to "Audi-A4", "A5" to "Audi-A5", "A6" to "Audi-A6", "A7" to "Audi-A7", "Q2" to "Audi-Q2", "Q3" to "Audi-Q3", "Q5" to "Audi-Q5", "Q7" to "Audi-Q7",
            "Q8" to "Audi-Q8", "Q4 e-tron" to "Audi-Q4-e-tron", "e-tron · Q8 e-tron" to "Audi-e-tron", "e-tron GT" to "Audi-e-tron-GT"),
        Brand.VOLKSWAGEN to mapOf("골프" to "Volkswagen-Golf", "제타" to "Volkswagen-Jetta", "파사트" to "Volkswagen-Passat", "아테온" to "Volkswagen-Arteon", "티구안" to "Volkswagen-Tiguan",
            "투아렉" to "Volkswagen-Touareg", "ID.4" to "Volkswagen-ID.4"),
        Brand.TOYOTA to mapOf("캠리" to "Toyota-Camry", "라브4" to "Toyota-RAV4", "프리우스" to "Toyota-Prius", "크라운" to "Toyota-Crown", "시에나" to "Toyota-Sienna", "하이랜더" to "Toyota-Highlander",
            "GR86" to "Toyota-GR86", "bZ4X" to "Toyota-bZ4X"),
        Brand.LEXUS to mapOf("ES" to "Lexus-ES", "NX" to "Lexus-NX", "RX" to "Lexus-RX", "UX" to "Lexus-UX", "LS" to "Lexus-LS", "IS" to "Lexus-IS"),
        Brand.HONDA to mapOf("어코드" to "Honda-Accord", "CR-V" to "Honda-CR-V", "오딧세이" to "Honda-Odyssey", "파일럿" to "Honda-Pilot"),
        Brand.VOLVO to mapOf("XC40" to "Volvo-XC40", "XC60" to "Volvo-XC60", "XC90" to "Volvo-XC90", "S60" to "Volvo-S60", "S90" to "Volvo-S90", "V60 크로스컨트리" to "Volvo-V60"),
        Brand.PORSCHE to mapOf("카이엔" to "Porsche-Cayenne", "마칸" to "Porsche-Macan", "911" to "Porsche-911", "파나메라" to "Porsche-Panamera", "타이칸" to "Porsche-Taycan"),
        Brand.FORD to mapOf("익스플로러" to "Ford-Explorer", "머스탱" to "Ford-Mustang", "브롱코" to "Ford-Bronco", "레인저" to "Ford-Ranger"),
        Brand.MINI to mapOf("쿠퍼 (3도어 · 5도어)" to "MINI-Cooper", "컨트리맨" to "MINI-Countryman", "클럽맨" to "MINI-Clubman"),
        Brand.LAND_ROVER to mapOf("디펜더" to "Land-Rover-Defender", "레인지로버" to "Land-Rover-Range-Rover", "레인지로버 이보크" to "Land-Rover-Range-Rover-Evoque",
            "레인지로버 벨라" to "Land-Rover-Range-Rover-Velar", "디스커버리" to "Land-Rover-Discovery"),
        Brand.JEEP to mapOf("랭글러" to "Jeep-Wrangler", "그랜드 체로키" to "Jeep-Grand-Cherokee", "컴패스" to "Jeep-Compass", "레니게이드" to "Jeep-Renegade", "글래디에이터" to "Jeep-Gladiator"),
        Brand.LINCOLN to mapOf("노틸러스" to "Lincoln-Nautilus", "MKZ" to "Lincoln-MKZ", "네비게이터" to "Lincoln-Navigator"),
        Brand.CADILLAC to mapOf("에스컬레이드" to "Cadillac-Escalade", "XT5" to "Cadillac-XT5", "CT4 · CT5" to "Cadillac-CT5", "CT6" to "Cadillac-CT6", "리릭" to "Cadillac-LYRIQ"),
        Brand.PEUGEOT to mapOf("3008" to "Peugeot-3008", "5008" to "Peugeot-5008", "2008" to "Peugeot-2008", "308" to "Peugeot-308", "508" to "Peugeot-508"),
        Brand.NISSAN to mapOf("알티마" to "Nissan-Altima", "로그" to "Nissan-Rogue", "패스파인더" to "Nissan-Pathfinder", "리프" to "Nissan-LEAF"),
        Brand.POLESTAR to mapOf("폴스타 2" to "Polestar-2"),
        Brand.BYD to mapOf("아토 3" to "BYD-ATTO-3"),
    )

    /** 정의 후보 하나. exact=false 면 형제 차종(같은 엔진·플랫폼) 것을 빌려 쓰는 참고용이에요 */
    data class Ref(val repo: String, val exact: Boolean, val why: String = "")

    /** 같은 엔진·플랫폼을 쓰는 형제 차종(자기 정의가 없을 때 참고로 받아요). 이 차에서 응답하는 항목만 골라 쓰세요. */
    private val SIBLING: Map<Brand, Map<String, List<Pair<String, String>>>> = mapOf(
        Brand.HYUNDAI to mapOf(
            "캐스퍼" to listOf("Kia-Picanto" to "같은 카파 1.0 엔진·경차 플랫폼(모닝)"),
            "아슬란" to listOf("Hyundai-Azera" to "그랜저 HG 와 같은 플랫폼"),
            "에쿠스" to listOf("Hyundai-Genesis" to "제네시스(BH·DH)와 같은 계열 엔진·제어기"),
            "제네시스 쿠페" to listOf("Hyundai-Genesis" to "제네시스(BH)와 같은 계열 엔진"),
        ),
        Brand.KIA to mapOf(
            "레이" to listOf("Kia-Picanto" to "모닝과 같은 카파 1.0 엔진·제어기"),
            "K8" to listOf("Kia-Cadenza" to "K7 후속(같은 계열 엔진)", "Hyundai-Azera" to "그랜저와 같은 플랫폼"),
            "K9" to listOf("Genesis-G80" to "같은 후륜 플랫폼·람다 엔진", "Hyundai-Genesis" to "제네시스 DH 와 같은 계열"),
            "모하비" to listOf("Hyundai-Veracruz" to "같은 S 3.0 디젤 엔진"),
            "로체" to listOf("Kia-Optima" to "로체의 수출 이름(연식 다름)"),
            "EV4" to listOf("Kia-EV3" to "같은 E-GMP 400V 계열"),
        ),
        Brand.GENESIS to mapOf(
            "G90" to listOf("Genesis-G80" to "같은 후륜 플랫폼·엔진 계열"),
            "EQ900" to listOf("Genesis-G80" to "같은 후륜 플랫폼·엔진 계열", "Hyundai-Genesis" to "제네시스 DH 계열"),
            "GV70" to listOf("Genesis-G70" to "같은 엔진 계열", "Genesis-GV80" to "같은 SUV 계열"),
        ),
        Brand.RENAULT_KOREA to mapOf(
            "XM3 · 아르카나" to listOf("Renault-Captur" to "같은 CMF-B 플랫폼(캡처)"),
            "QM3" to listOf("Renault-Captur" to "캡처의 국내 이름(세대 다를 수 있음)"),
            "SM6" to listOf("Renault-Megane" to "같은 르노 계열 제어기(연식 다를 수 있음)"),
            "QM6" to listOf("Renault-Megane" to "같은 르노 계열 제어기(연식 다를 수 있음)"),
            "SM5" to listOf("Renault-Laguna" to "라구나 기반"),
            "SM3" to listOf("Renault-Megane" to "메간 기반"),
        ),
    )

    /** 제조사마다 여러 차종의 정의를 모아 둔 저장소. 항목이 있는 것만 */
    private val MAKER: Map<Brand, String> = mapOf(
        Brand.HYUNDAI to "Hyundai", Brand.KIA to "Kia", Brand.GENESIS to "Genesis", Brand.RENAULT_KOREA to "Renault", Brand.CHEVROLET to "Chevrolet", Brand.BMW to "BMW", Brand.MINI to "MINI", Brand.ROLLS_ROYCE to "Rolls-Royce",
        Brand.MERCEDES to "Mercedes-Benz", Brand.SMART to "Smart", Brand.AUDI to "Audi", Brand.VOLKSWAGEN to "Volkswagen", Brand.PORSCHE to "Porsche", Brand.SKODA to "Skoda", Brand.SEAT to "SEAT", Brand.CUPRA to "CUPRA", Brand.BENTLEY to "Bentley",
        Brand.LAMBORGHINI to "Lamborghini", Brand.TOYOTA to "Toyota", Brand.LEXUS to "Lexus", Brand.DAIHATSU to "Daihatsu", Brand.SUZUKI to "Suzuki", Brand.HONDA to "Honda", Brand.ACURA to "Acura", Brand.NISSAN to "Nissan", Brand.INFINITI to "INFINITI",
        Brand.MAZDA to "Mazda", Brand.SUBARU to "Subaru", Brand.MITSUBISHI to "Mitsubishi", Brand.FORD to "Ford", Brand.LINCOLN to "Lincoln", Brand.JEEP to "Jeep", Brand.CHRYSLER to "Chrysler", Brand.DODGE to "Dodge", Brand.RAM to "RAM",
        Brand.CADILLAC to "Cadillac", Brand.GMC to "GMC", Brand.BUICK to "Buick", Brand.HOLDEN to "Holden", Brand.VOLVO to "Volvo", Brand.POLESTAR to "Polestar", Brand.LOTUS to "Lotus", Brand.LAND_ROVER to "Land-Rover", Brand.JAGUAR to "Jaguar",
        Brand.PEUGEOT to "Peugeot", Brand.CITROEN to "Citroen", Brand.DS to "DS", Brand.FIAT to "FIAT", Brand.MASERATI to "Maserati", Brand.ALFA_ROMEO to "Alfa-Romeo", Brand.RENAULT to "Renault", Brand.DACIA to "Dacia",
        Brand.BYD to "BYD", Brand.MG to "MG", Brand.GREAT_WALL to "Haval", Brand.GAC to "GAC", Brand.CHANGAN to "Changan", Brand.TATA to "Tata")

    /** 이 차에 쓸 정의 후보(앞에서부터 시도). 정확한 것 → 형제 차종 → 제조사 공통 순서 */
    fun candidates(r: VehicleRecord?): List<Ref> {
        if (r == null || r.model.isBlank() || Catalog.isTruck(r)) return emptyList()
        val p = Fit.power(r)
        val out = mutableListOf<Ref>()
        exactFor(r)?.let { out += Ref(it, true) }
        if (out.isEmpty()) WorldCatalog.find(r.brand, r.model)?.repos?.let { m ->
            val key = when (p) { Fit.Power.HEV -> "HEV"; Fit.Power.PHEV -> "PHEV"; Fit.Power.EV -> "EV"; else -> "" }
            (m[key] ?: m[""])?.let { out += Ref(it, true) }
            // 이 갈래 정의가 없으면 같은 차의 다른 갈래 것이라도 참고로
            if (out.isEmpty()) m.values.firstOrNull()?.let { out += Ref(it, false, "같은 차종의 다른 동력 방식 정의") }
        }
        if (r.brand == Brand.KIA && r.model == "스포티지" && (p == Fit.Power.HEV || p == Fit.Power.PHEV))
            out.add(0, Ref(if (p == Fit.Power.PHEV) "Kia-Sportage-PHEV" else "Kia-Sportage-HEV", true))
        if (r.brand == Brand.HYUNDAI && r.model == "아이오닉" && p == Fit.Power.PHEV) out.add(0, Ref("Hyundai-IONIQ-PlugIn-Hybrid", true))
        if (p != Fit.Power.EV || r.model == "EV4") SIBLING[r.brand]?.get(r.model)?.forEach { (repo, why) -> out += Ref(repo, false, why) }
        MAKER[r.brand]?.let { out += Ref(it, false, "${r.brand.short} 여러 차종의 정의를 모은 것") }
        return out.distinctBy { it.repo }
    }

    fun repoFor(r: VehicleRecord?): String? = candidates(r).firstOrNull { it.exact }?.repo

    private fun exactFor(r: VehicleRecord?): String? {
        if (r == null || r.model.isBlank()) return null
        val p = Fit.power(r)
        val ev = p == Fit.Power.EV; val hy = p == Fit.Power.HEV || p == Fit.Power.PHEV
        return when (r.brand) {
            Brand.HYUNDAI -> when {
                r.model == "코나" && ev -> "Hyundai-Kona-Electric"
                r.model == "아이오닉" && ev -> "Hyundai-IONIQ-Electric"
                r.model == "아이오닉" && hy -> "Hyundai-IONIQ-Hybrid"
                r.model == "투싼" && hy -> "Hyundai-Tucson-Hybrid"
                r.model == "싼타페" && hy -> "Hyundai-Santa-Fe-Hybrid"
                else -> H[r.model]
            }
            Brand.KIA -> when {
                r.model == "니로" && ev -> "Kia-Niro-EV"
                r.model == "쏘울" && ev -> "Kia-Soul-EV"
                r.model == "K5" && (r.generation == "JF" || r.generation == "TF") -> "Kia-Optima"
                else -> K[r.model]
            }
            Brand.GENESIS -> G[r.model]
            Brand.CHEVROLET -> C[r.model]
            Brand.TOYOTA -> when {
                r.model == "캠리" && hy -> "Toyota-Camry-Hybrid"
                r.model == "라브4" && p == Fit.Power.PHEV -> "Toyota-RAV4-Prime"
                r.model == "라브4" && hy -> "Toyota-RAV4-Hybrid"
                r.model == "프리우스" && p == Fit.Power.PHEV -> "Toyota-Prius-Prime"
                else -> IMPORT[Brand.TOYOTA]?.get(r.model)
            }
            else -> IMPORT[r.brand]?.get(r.model)
        }
    }

    /** 자주 보는 확장 항목 묶음(영문 이름·경로에서 찾는 낱말) */
    val GROUPS: List<Pair<String, List<String>>> = listOf(
        "변속기" to listOf("transmission", "gear", "clutch", "turbine", "torque converter", "atf"),
        "실화·노크" to listOf("misfire", "knock"),
        "연료·과급" to listOf("fuel", "rail", "boost", "turbo", "injector", "waste"),
        "배터리·충전" to listOf("battery", "charge", "charger", "cell", "soc", "soh"),
        "휠·제동" to listOf("wheel", "brake", "steering", "yaw"),
        "타이어" to listOf("tire", "tyre"),
        "도어·바디" to listOf("door", "light", "window", "seat", "trunk", "hood"),
        "온도" to listOf("temp"),
    )
}

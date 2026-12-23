package dev.semanti.scan.core.vehicle

/**
 * 차대번호 앞자리(WMI) → 제조사. 긴 것부터 맞춰요("KNM" 이 "KN" 보다 먼저).
 * SAE/ISO 3780 으로 배정된 공개 코드 가운데 승용차·소형 상용차 공장의 것만 넣었어요. 여러 브랜드가 같이 쓰는 공장 코드는 가장 많이 만드는 브랜드로 적었어요
 * (1C4 = 지프·닷지·크라이슬러 등) — 그런 차는 사용자가 고른 제조사를 그대로 믿어요([Vin.contradicts]).
 * 대조한 자료: Wal33D/nhtsa-vin-decoder 의 위키백과·깃허브 WMI 목록(MIT), opendbc(MIT).
 */
internal object Wmi {
    private val TABLE: Map<Brand, String> = mapOf(
        Brand.GENESIS to "KMT KMU",
        Brand.HYUNDAI to "KM TMA 5NP 5NM 2HM 3KM MAL NLH Z94 LBE 9BH MF3 RLU AC5 ADD X7M 7YA",
        Brand.KIA to "KN U5Y U6Y 5XY 5XX 3KP MZB LJD XWE PNA",
        Brand.RENAULT_KOREA to "KNM", Brand.KGM to "KP",
        Brand.CHEVROLET to "KL 1G1 1GC 1GN 1GA 1GB 2G1 2GC 2GN 2GA 2GB 2CN 2C1 3G1 3GC 3GN 3GA 3GB 1Y1 4G1 5GN 8AG 8Z1 9BG 9GA 8GG 3G8 3GE MMM MA6 XUF XUU",
        Brand.BMW to "WBA WBS WBX WBY WBW WB4 WB5 4US 5UX 5UM 5YM 3MW 3MF LBV X4X 98M",
        Brand.MINI to "WMW WMZ",
        Brand.MERCEDES to "WD W1K W1N W1V W1W W1X W1Y W1T W1H 4JG 1MB 55S 9BM LE4 LB1 NMB VSA 8AC WMX RLM MBR WEB",
        Brand.SMART to "WME HES TCC", Brand.PORSCHE to "WP0 WP1",
        Brand.AUDI to "WAU WA1 WUA WUZ TRU 93U 93V",
        Brand.VOLKSWAGEN to "WV 1VW 1V2 1V1 2V4 2V8 3VW 3VV 9BW 8AW AAV LSV LFV XW8 MEX VWV",
        Brand.OPEL to "W0L W0V W0S VSX VXK VXE",
        Brand.LEXUS to "JTH JTJ JT8 JT6 2T2 58A",
        Brand.TOYOTA to "JT SB1 2T1 2T3 4T1 4T3 4T4 4TA 5TD 5TE 5TF 5TB 3TM 3TY 3MY VNK NMT YAR 1NX 7MU 7SV 9BR 8AJ AHT MR0 MR1 MR2 MHF MBJ PN1 RL4 LVG LFM LTV 6T1 XW7 RKL TW1 93R",
        Brand.ACURA to "JH4 19U 19V 2HN 2HH 5J8",
        Brand.HONDA to "JHM JHL JHG JHF SHH SHS 1HG 1HF 2HG 2HK 2HJ 3HG 3CZ 3H1 5FN 5J6 5KB 5FP 5FR 7FA 19X 93H LHG LVH MAK MHR MRH NLA PMH RLH MLH LUC 8C3 478 4S6",
        Brand.INFINITI to "JNK JNR JNX 5N3 SJK 3PC",
        Brand.NISSAN to "JN 1N4 1N6 3N1 3N6 3N8 5N1 5BZ 4N2 SJN VSK VNV VWA LGB MDH MNT MHB Z8N 94D ADN",
        Brand.MAZDA to "JM0 JM1 JM2 JM3 JM4 JM6 JM7 JM8 JMZ 1YV 4F2 4F4 3MZ 3MD 3MV 7MM LVR MM6 MM7 MM8",
        Brand.SUBARU to "JF 4S3 4S4",
        Brand.MITSUBISHI to "JA3 JA4 JA7 JMB JMY JMA 4A3 4A4 6MM ML3 MMA MMB MMC MMD MMT XMC Z8T MK2 LL6 MA7 93X",
        Brand.SUZUKI to "JS2 JS3 JS4 JSA TSM MA3 MBH MHY VSE MMS 2S2 2S3 LS5",
        Brand.DAIHATSU to "JD MHK", Brand.ISUZU to "JAA JAB JAC JAL JAM JAN 4S1 4S2 4NU LES LET MP1 MPA",
        Brand.FORD to "1FA 1FB 1FC 1FD 1FM 1FT 1F6 2FA 2FB 2FC 2FD 2FM 2FT 3FA 3FE 3FM 3FT 3FN 1ZV WF0 WF1 SFA NM0 VS6 6FP MAJ MNA MNB MNC MPB 8AF 9BF AFA LVS LJX X9F Z6F UN1 PE1 RL0 1ME 2ME 2MR 3ME 4M2",
        Brand.LINCOLN to "1LN 2LM 3LN 5LM 5LT 5L1",
        Brand.JEEP to "1J4 1J6 1J7 1J8 2J4 1C4 3C4 ZAC 988 MCA LWV",
        Brand.CHRYSLER to "1C3 1C8 1A4 1A8 2A4 2A8 2C3 2C4 2C8 3A4 3A8 3C8 4C3",
        Brand.DODGE to "1B3 1B4 1B5 1B6 1B7 1B8 2B3 2B4 2B5 2B6 2B7 2B8 1D3 1D4 1D5 1D6 1D7 1D8 2D3 2D4 2D5 2D6 2D7 2D8 3B3 3B4 3B5 3B6 3B7 3D3 3D4 3D5 3D6 3D7 4B3 JB3 JB4 JB7",
        Brand.RAM to "1C6 3C6 3C7",
        Brand.CADILLAC to "1G6 1GY 2GY 3GY 1GE", Brand.GMC to "1GK 1GT 1GD 1GJ 2GT 2GK 2GD 2CT 3GT 3GK 3GD",
        Brand.BUICK to "1G4 2G4 3G4 3G5 5GA KL4 W04 LRB LSG", Brand.PONTIAC to "1G2 1GM 2G2 2GM 2CK 3G2 3G7 5Y2 6G2 3GM KL2", Brand.SATURN to "1G8 5GZ W08 3GS",
        Brand.HUMMER to "5GR 5GT 137", Brand.TESLA to "5YJ 7SA 7G2 LRW XP7 SFZ", Brand.RIVIAN to "7FC 7PD",
        Brand.VOLVO to "YV1 YV4 LVY LYV 7JR 7JD XLB", Brand.POLESTAR to "LPS YSM",
        Brand.LAND_ROVER to "SAL 99J L2C", Brand.JAGUAR to "SAJ SAD",
        Brand.PEUGEOT to "VF3 VR3 8AD 936 LDC", Brand.CITROEN to "VF7 VR7 8BC 935 VS7", Brand.DS to "VR1",
        Brand.RENAULT to "VF1 VF2 VF6 X7L 93Y 8A1 MEE NM1 9FB", Brand.DACIA to "UU1", Brand.ALPINE to "VFA",
        Brand.FIAT to "ZFA ZFC 9BD 8AP NM4 SUF 3C3", Brand.ALFA_ROMEO to "ZAR ZAS", Brand.LANCIA to "ZLA", Brand.MASERATI to "ZAM ZN6",
        Brand.SKODA to "TMB", Brand.SEAT to "VSS",
        Brand.FERRARI to "ZFF ZSG", Brand.LAMBORGHINI to "ZHW ZPB", Brand.ROLLS_ROYCE to "SCA SLA", Brand.BENTLEY to "SCB SJA", Brand.ASTON_MARTIN to "SCF SD7", Brand.MCLAREN to "SBM", Brand.LOTUS to "SCC",
        Brand.SAAB to "YS3 YTN 5S3", Brand.LADA to "XTA X9L",
        Brand.BYD to "LGX LC0", Brand.GEELY to "LB3 L6T Y4K", Brand.CHERY to "LVV LVT LNN", Brand.GREAT_WALL to "LGW", Brand.CHANGAN to "LS4 LS6", Brand.GAC to "LMG LNA",
        Brand.DONGFENG to "LGJ LGG LVZ LDP", Brand.MG to "LSJ SDP MZ7", Brand.MAXUS to "LSK LSF SEY", Brand.WULING to "LZW LK6 MK3", Brand.JAC to "LJ1", Brand.BAIC to "LNB LPB", Brand.FAW to "LFB LFP",
        Brand.XPENG to "L1N LMV", Brand.LI_AUTO to "HLX LW4", Brand.LEAPMOTOR to "LFZ", Brand.SERES to "LM8",
        Brand.TATA to "MAT", Brand.MAHINDRA to "MA1", Brand.PROTON to "PL1", Brand.PERODUA to "PM2", Brand.VINFAST to "RLL RPX", Brand.HOLDEN to "6G1 6H8 KL3",
    )
    private val BY: Map<String, Brand> by lazy { HashMap<String, Brand>().also { m -> TABLE.forEach { (b, s) -> s.split(' ').forEach { m[it] = b } } } }
    fun brand(vin: String): Brand = BY[vin.take(3)] ?: BY[vin.take(2)] ?: Brand.OTHER
    /** 검사용: 같은 코드가 두 제조사에 적혀 있으면 그 코드들 */
    fun clashes(): List<String> = TABLE.values.flatMap { it.split(' ') }.groupBy { it }.filter { it.value.size > 1 }.keys.toList()
    fun size() = BY.size
}

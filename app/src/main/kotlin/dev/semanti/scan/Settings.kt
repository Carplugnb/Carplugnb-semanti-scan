package dev.semanti.scan

import android.content.Context
import dev.semanti.scan.core.elm.AdapterProfile
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.obj

enum class AdapterType(val label: String) { BT_CLASSIC("블루투스"), BLE("블루투스 LE"), WIFI("와이파이"), USB("USB 유선"), DEMO("데모 차량") }

/** 간단한 설정 저장소(SharedPreferences). 개인용 앱이라 API 키도 기기 안에만 둬요. */
class Settings(ctx: Context) {
    private val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private fun s(k: String, d: String = "") = p.getString(k, d) ?: d
    private fun put(k: String, v: String) = p.edit().putString(k, v).apply()

    var adapterType: AdapterType
        get() = runCatching { AdapterType.valueOf(s("adapterType", AdapterType.DEMO.name)) }.getOrDefault(AdapterType.DEMO)
        set(v) = put("adapterType", v.name)
    var btAddress by str("btAddress"); var btName by str("btName")
    var bleAddress by str("bleAddress"); var bleName by str("bleName")
    var wifiHost by str("wifiHost", "192.168.0.10"); var wifiPort by str("wifiPort", "35000")
    var usbBaud by str("usbBaud", "auto")
    var bridgeUrl by str("bridgeUrl"); var phoneToken by str("phoneToken"); var mcpSecret by str("mcpSecret")
    var manualVin by str("manualVin")                  // 자동으로 못 읽을 때 직접 넣은 차대번호
    var brandOverride by str("brandOverride")          // Brand.name 또는 빈 값(VIN 자동)
    var obdbFor by str("obdbFor")                      // 직접 받은 확장 센서 정의를 쓰는 차(차량 기록 id)
    var obdbRepo by str("obdbRepo")                    // 예: Kia-K5
    var aiBackend by str("aiBackend", "anthropic")     // anthropic | openai | local
    var aiMode by str("aiMode", "")                    // "" (아직 안 고름) | claude_app | in_app
    var aiCpu by str("aiCpu", "")                      // GPU 로는 답을 못 만들어서 CPU 로 돌리는 모델("모델:앱 번호"). 앱이 바뀌면 GPU 를 다시 써 봐요
    var localModel by str("localModel", "")            // 기기 안 모델 id(LocalModels)
    var apiKey by str("apiKey"); var aiBaseUrl by str("aiBaseUrl", "http://192.168.0.2:11434"); var aiModel by str("aiModel", "claude-sonnet-5-6")
    var cylinders by str("cylinders", "4"); var tireCircM by str("tireCircM", "2.0")
    var displacementL by str("displacementL", "")    // 센서 진단(MAF 판정)용 배기량
    var vehicleModel by str("vehicleModel", "")
    var fuel by str("fuel", "")
    var liveGroups by str("liveGroups", "")
    var fieldLog by str("fieldLog", "1")                 // 현장 기록 켜짐("1")/꺼짐("0")
    var lastCrash by str("lastCrash", "")                // 꺼짐 기록을 마지막으로 보낸 때(ms) — 이후 생긴 꺼짐만 홈에 알려요            // 센서데이터 사용자 그룹(JSON)                        // 가솔린·디젤·LPG·하이브리드·전기·수소
    var autoUpdate by str("autoUpdate", "1")            // 하루 한 번 새 버전 확인
    var updateChecked by str("updateChecked", "")       // 마지막 확인 시각(ms)
    var scanSystems by str("scanSystems", "")          // '선택' 스캔에서 고른 시스템(요청 주소 16진, 쉼표)
    var currentVehicle by str("currentVehicle", "")    // 차량 기록 id
    var truckSeen by str("truckSeen", "")              // 24V 안내를 마지막으로 본 차량 기록 id
    var truckQuiet by str("truckQuiet", "")            // "1" 이면 24V 안내를 다시 띄우지 않아요
    var nvhOffsetMs by str("nvhOffsetMs", "0")        // 소리 분석: 소리와 데이터 시간차 직접 보정(ms)      // 수리 기록에 쓰는 차종 이름(직접 입력)
    var noticeSeen by str("noticeSeen")                  // 처음 안내를 읽었는지(안내의 판)
    var manualAi by str("manualAi")                      // "1" 이면 정비지침서 사이트를 AI 에게 보여 줘도 돼요
    var voiceOut by str("voiceOut")                      // "1" 이면 말소리를 기기 밖의 음성 서비스로 보내도 돼요
    var tripVoice by str("tripVoice", "1")             // 시운전에서 잡은 이상과 다음에 할 일을 말로 알리기
    var guideVoice by str("guideVoice", "1")           // 재는 동안 할 일("지금 시동을 거세요")을 말로 알리기
    var mode by str("mode")                            // easy(일반인용) | pro(전문가용). 비어 있으면 아직 안 고름
    val easy get() = mode == "easy"
    var darkMode by str("darkMode", "system")
    var termStyle by str("termStyle", "standard")
    var manualSites by str("manualSites", "")         // 정비지침서 사이트 목록(JSON) — 비어 있으면 기본값     // standard | shop (정비소 현장용어)         // system | light | dark

    fun profileFor(adapterId: String): AdapterProfile? =
        s("profile:$adapterId").takeIf { it.isNotEmpty() }?.let { runCatching { AdapterProfile.fromMap(Json.parse(it).obj()) }.getOrNull() }
    fun saveProfile(adapterId: String, prof: AdapterProfile) = put("profile:$adapterId", Json.stringify(prof.toMap()))

    private fun str(key: String, def: String = "") = object : kotlin.properties.ReadWriteProperty<Any?, String> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = s(key, def)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: String) = put(key, value)
    }
}

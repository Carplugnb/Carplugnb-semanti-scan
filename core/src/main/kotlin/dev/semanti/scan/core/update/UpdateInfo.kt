package dev.semanti.scan.core.update

import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str

/**
 * 앱 자체 업데이트 정보. CI 가 main 빌드마다 GitHub 릴리스 'latest' 에 APK 와 함께 latest.json 을 올려요.
 * { "build": 57, "sha": "3c4be21…", "built": "2026-12-20T00:51:10Z", "size": 76681831, "sha256": "…", "apk": "semanti-scan.apk", "notes": ["…"] }
 */
data class UpdateInfo(val build: Int, val sha: String, val built: String, val size: Long, val sha256: String, val apk: String, val notes: List<String>) {
    val short get() = sha.take(7)

    /** 지금 깔린 빌드보다 새것인가. 빌드 번호(CI 실행 번호)로 비교하고, 로컬 빌드(번호 0)는 커밋이 다르면 새것으로 봐요 */
    fun newerThan(curBuild: Int, curSha: String): Boolean = when {
        build <= 0 || sha.isBlank() -> false
        curBuild <= 0 -> !sha.startsWith(curSha.take(7)) || curSha.isBlank()
        else -> build > curBuild
    }

    companion object {
        const val LATEST_URL = "https://github.com/Carplugnb/Carplugnb-semanti-scan/releases/download/latest/latest.json"
        const val APK_BASE = "https://github.com/Carplugnb/Carplugnb-semanti-scan/releases/download/latest/"

        fun parse(json: String): UpdateInfo? = runCatching {
            val m = Json.parse(json).obj()
            UpdateInfo(
                (m["build"] as? Number)?.toInt() ?: 0, m.str("sha") ?: "", m.str("built") ?: "", (m["size"] as? Number)?.toLong() ?: 0L,
                (m.str("sha256") ?: "").lowercase(), m.str("apk") ?: "semanti-scan.apk",
                (m["notes"] as? List<*>)?.mapNotNull { it as? String }?.filter { it.isNotBlank() }?.take(12) ?: emptyList(),
            )
        }.getOrNull()?.takeIf { it.build > 0 && it.sha.isNotBlank() && it.apk.matches(Regex("[A-Za-z0-9._-]+\\.apk")) }
    }
}

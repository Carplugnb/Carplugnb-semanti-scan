package dev.semanti.scan

import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.put
import dev.semanti.scan.core.json.str
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/**
 * 이 기기에 쌓는 고장코드 한 줄 설명(주로 제조사 코드). 정비지침서에서 AI 가 찾아 save_dtc_note 로 남기거나, 화면에서 직접 적어요.
 * 정비지침서 원문은 저장하지 않고 한 줄 요약만 남겨요.
 */
object DtcNotes {
    data class Note(val text: String, val source: String, val at: Long)
    val notes = MutableStateFlow<Map<String, Note>>(emptyMap())
    private lateinit var file: File

    fun init(dir: File) {
        file = File(dir, "dtc_notes.json")
        notes.value = runCatching {
            Json.parse(file.readText()).obj().mapValues { (_, v) -> v.obj().let { Note(it.str("text") ?: "", it.str("source") ?: "", (it["at"] as? Number)?.toLong() ?: 0) } }
                .filterValues { it.text.isNotBlank() }
        }.getOrElse { emptyMap() }
        dev.semanti.scan.core.obd.DtcText.notes = { c -> notes.value[c]?.text }
    }

    @Synchronized
    fun save(code: String, text: String, source: String): Boolean {
        val c = dev.semanti.scan.core.obd.DtcText.key(code)
        val m = if (text.isBlank()) notes.value - c else notes.value + (c to Note(text.trim().take(80), source.take(60), System.currentTimeMillis()))
        return runCatching {
            file.put(Json.stringify(m.mapValues { (_, n) -> mapOf("text" to n.text, "source" to n.source, "at" to n.at) }))
            notes.value = m
            FieldLog.event("코드 설명", "$c ${if (text.isBlank()) "지움" else "저장 ($source)"}")
        }.isSuccess
    }
}

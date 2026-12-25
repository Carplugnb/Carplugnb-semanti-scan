package dev.semanti.scan.core.json

import java.io.File
import java.io.FileOutputStream

/** 기록 저장. 쓰다가 앱이나 기기가 꺼져도 옛 파일이 그대로 남게, 옆에 다 쓴 다음 이름을 바꿔 넣어요 */
fun File.put(text: String) {
    parentFile?.mkdirs()
    val t = File(parentFile, "$name.${System.nanoTime()}.tmp")
    try { FileOutputStream(t).use { it.write(text.toByteArray()); it.flush(); runCatching { it.fd.sync() } }; if (!t.renameTo(this)) writeText(text) } finally { t.delete() }
}

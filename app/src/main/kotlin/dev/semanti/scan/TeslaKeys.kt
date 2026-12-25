package dev.semanti.scan

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.put
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.tesla.TeslaKey
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 테슬라 열쇠 보관함. 차마다 새로 만들고(차 하나가 새어도 다른 차는 괜찮게), 안드로이드 보안 저장소의 열쇠로 잠가서 이 기기에만 둬요.
 * 백업에도, 기록 보내기에도, AI 로 가는 글에도 들어가지 않아요.
 */
object TeslaKeys {
    /** @param mac 이 차의 블루투스 주소(한 번 찾은 뒤로는 바로 붙어요) · @param paired 차에 등록까지 끝났는지 */
    data class Entry(val vin: String, val secret: String, val mac: String = "", val paired: Boolean = false)

    private fun file() = File(AppGraph.app.filesDir, "tesla").apply { mkdirs() }.resolve("keys.json")
    private var all: Map<String, Entry>? = null
    @Synchronized private fun load(): Map<String, Entry> = all ?: (runCatching { Json.parse(file().readText()).obj().mapValues { (vin, v) -> v.obj().let { Entry(vin, it.str("k") ?: "", it.str("mac") ?: "", it.str("on") == "1") } } }.getOrElse { emptyMap() }).also { all = it }
    @Synchronized private fun save(m: Map<String, Entry>) { all = m; file().put(Json.stringify(m.mapValues { (_, e) -> mapOf("k" to e.secret, "mac" to e.mac, "on" to if (e.paired) "1" else "0") })) }

    fun get(vin: String): Entry? = load()[vin]
    /** 이 차의 열쇠. 없거나 풀 수 없으면(기기를 옮긴 경우) 새로 만들어요 */
    @Synchronized fun key(vin: String): TeslaKey {
        get(vin)?.let { e -> runCatching { TeslaKey.unpack(open(e.secret)) }.getOrNull()?.let { return it } }
        val k = TeslaKey.create(); save(load() + (vin to Entry(vin, seal(k.pack()), get(vin)?.mac.orEmpty()))); return k
    }
    fun remember(vin: String, mac: String? = null, paired: Boolean? = null) { val e = get(vin) ?: return; save(load() + (vin to e.copy(mac = mac ?: e.mac, paired = paired ?: e.paired))) }
    /** 이 기기에서 지우기. 차에 남은 열쇠는 차 화면에서 지워야 해요 */
    fun forget(vin: String) = save(load() - vin)

    private const val NAME = "tesla_box"
    private fun box(): SecretKey { val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }; (ks.getKey(NAME, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build()) }.generateKey() }
    private fun seal(b: ByteArray): String { val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, box()); val x = c.doFinal(b); return Base64.encodeToString(byteArrayOf(c.iv.size.toByte()) + c.iv + x, Base64.NO_WRAP) }
    private fun open(s: String): ByteArray { val b = Base64.decode(s, Base64.NO_WRAP); val n = b[0].toInt(); val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, box(), GCMParameterSpec(128, b, 1, n)); return c.doFinal(b, 1 + n, b.size - 1 - n) }
}

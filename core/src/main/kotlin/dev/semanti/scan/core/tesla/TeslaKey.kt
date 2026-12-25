package dev.semanti.scan.core.tesla

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 차에 등록할 열쇠 한 벌(NIST P-256). 암호는 모두 자바·안드로이드에 들어 있는 것을 써요.
 * 이 앱의 열쇠는 '읽기 전용(Vehicle Monitor)'으로만 등록해서, 새어 나가도 문을 열거나 차를 움직일 수 없어요.
 */
class TeslaKey(private val secret: PrivateKey, /** 65바이트(04 + x + y) */ val public: ByteArray) {
    /** 저장할 글자들: 개인 열쇠(PKCS8)와 공개 열쇠. 앱이 기기 보안 저장소의 열쇠로 한 번 더 잠가서 둬요 */
    fun pack(): ByteArray = public + secret.encoded
    /** 차의 공개 열쇠와 맞춰 만드는 공통 열쇠(16바이트) */
    internal fun shared(theirs: ByteArray): ByteArray {
        val ka = KeyAgreement.getInstance("ECDH"); ka.init(secret); ka.doPhase(point(theirs), true)
        return MessageDigest.getInstance("SHA-1").digest(ka.generateSecret()).copyOf(16)
    }

    companion object {
        private val CURVE: ECParameterSpec by lazy { AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }.getParameterSpec(ECParameterSpec::class.java) }
        fun create(rnd: SecureRandom = SecureRandom()): TeslaKey {
            val g = KeyPairGenerator.getInstance("EC"); g.initialize(ECGenParameterSpec("secp256r1"), rnd); val p = g.generateKeyPair()
            return TeslaKey(p.private, raw((p.public as ECPublicKey).w))
        }
        fun unpack(b: ByteArray): TeslaKey = TeslaKey(KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(b.copyOfRange(65, b.size))), b.copyOf(65))
        /** 공개된 시험용 열쇠로 규격을 확인할 때 */
        fun of(d: BigInteger, public: ByteArray): TeslaKey = TeslaKey(KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(d, CURVE)), public)

        private fun fix(v: BigInteger): ByteArray { val b = v.toByteArray(); return if (b.size == 32) b else if (b.size > 32) b.copyOfRange(b.size - 32, b.size) else ByteArray(32 - b.size) + b }
        internal fun raw(p: ECPoint): ByteArray = byteArrayOf(4) + fix(p.affineX) + fix(p.affineY)
        /** 받은 공개 열쇠가 정말 이 곡선 위의 점인지 확인하고 써요 */
        internal fun point(raw: ByteArray): java.security.PublicKey {
            require(raw.size == 65 && raw[0].toInt() == 4) { "차의 공개 열쇠 형식이 이상해요" }
            val x = BigInteger(1, raw.copyOfRange(1, 33)); val y = BigInteger(1, raw.copyOfRange(33, 65)); val c = CURVE.curve; val p = (c.field as ECFieldFp).p
            require(x < p && y < p && y.multiply(y).mod(p) == x.pow(3).add(c.a.multiply(x)).add(c.b).mod(p)) { "차의 공개 열쇠가 올바르지 않아요" }
            return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), CURVE))
        }

        fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
        internal fun hmac(key: ByteArray, b: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(b)
        /** 돌려주는 값: 암호문 뒤에 확인표 16바이트 */
        internal fun seal(key: ByteArray, nonce: ByteArray, aad: ByteArray, plain: ByteArray): ByteArray = gcm(Cipher.ENCRYPT_MODE, key, nonce, aad, plain)
        internal fun open(key: ByteArray, nonce: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray = gcm(Cipher.DECRYPT_MODE, key, nonce, aad, sealed)
        private fun gcm(mode: Int, key: ByteArray, nonce: ByteArray, aad: ByteArray, b: ByteArray) =
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce)); updateAAD(aad) }.doFinal(b)

        /** 차가 내보내는 블루투스 이름: S + 차대번호 SHA-1 앞 8바이트 + C */
        fun beacon(vin: String): String = "S" + MessageDigest.getInstance("SHA-1").digest(vin.toByteArray(Charsets.US_ASCII)).take(8).joinToString("") { "%02x".format(it) } + "C"
        val BEACON = Regex("^S[0-9a-f]{16}[A-Z]$")
    }
}

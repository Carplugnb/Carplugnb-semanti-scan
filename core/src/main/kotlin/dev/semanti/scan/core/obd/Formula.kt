package dev.semanti.scan.core.obd

/**
 * 사용자 PID 계산식. 응답 바이트 A, B, C, D… (첫 데이터 바이트가 A)로 값을 만들어요.
 * 쓸 수 있는 것: 숫자, A~Z, + - * /, 괄호, {A:7} (A의 7번 비트), 단항 -.
 * 예: (A*256+B)/4   ·   A-40   ·   {B:0}
 */
class Formula(private val src: String) {
    private var i = 0
    private lateinit var bytes: List<Int>

    fun eval(data: List<Int>): Double {
        bytes = data; i = 0
        val v = expr(); skip()
        require(i == src.length) { "계산식 ${i + 1}번째 글자를 알 수 없어요: '${src.substring(i)}'" }
        return v
    }

    private fun skip() { while (i < src.length && src[i].isWhitespace()) i++ }
    private fun expr(): Double { var v = term(); while (true) { skip(); when (src.getOrNull(i)) { '+' -> { i++; v += term() }; '-' -> { i++; v -= term() }; else -> return v } } }
    private fun term(): Double { var v = factor(); while (true) { skip(); when (src.getOrNull(i)) { '*' -> { i++; v *= factor() }; '/' -> { i++; val d = factor(); v = if (d == 0.0) Double.NaN else v / d }; else -> return v } } }
    private fun byteOf(c: Char): Int { val k = c.uppercaseChar() - 'A'; return bytes.getOrNull(k) ?: error("응답에 ${c.uppercaseChar()} 바이트가 없어요(받은 바이트 ${bytes.size}개)") }
    private fun factor(): Double {
        skip()
        val c = src.getOrNull(i) ?: error("계산식이 끝에서 끊겼어요")
        return when {
            c == '(' -> { i++; val v = expr(); skip(); require(src.getOrNull(i) == ')') { "괄호가 닫히지 않았어요" }; i++; v }
            c == '-' -> { i++; -factor() }
            c == '{' -> { i++; skip(); val b = byteOf(src[i]); i++; skip(); require(src[i] == ':') { "{A:비트} 형식이에요" }; i++
                val s = i; while (i < src.length && src[i].isDigit()) i++; val bit = src.substring(s, i).toInt(); skip(); require(src[i] == '}'); i++
                ((b shr bit) and 1).toDouble() }
            c.isDigit() || c == '.' -> { val s = i; while (i < src.length && (src[i].isDigit() || src[i] == '.')) i++; src.substring(s, i).toDouble() }
            c.isLetter() -> { i++; byteOf(c).toDouble() }
            else -> error("알 수 없는 글자 '$c'")
        }
    }
}

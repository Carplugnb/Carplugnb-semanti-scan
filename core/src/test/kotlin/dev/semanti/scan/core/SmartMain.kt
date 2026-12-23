package dev.semanti.scan.core

/** SmartTest 만 따로 돌리는 개발용 실행기 */
object SmartMain { @JvmStatic fun main(a: Array<String>) { var bad = 0; SmartTest.run { n, ok, i -> println((if (ok) "  ok   " else "  FAIL ") + n + (if (ok) "" else "  $i")); if (!ok) bad++ }; println("실패 $bad") } }

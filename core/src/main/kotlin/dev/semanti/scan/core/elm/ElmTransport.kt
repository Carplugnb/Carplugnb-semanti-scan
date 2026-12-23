package dev.semanti.scan.core.elm

import java.io.Closeable

/**
 * 어댑터와 바이트를 주고받는 통로. 블루투스 SPP, BLE, 와이파이, 시뮬레이터가 이걸 구현해요.
 * read 는 timeoutMs 안에 받은 만큼 돌려주고, 아무것도 없으면 0, 연결이 끊기면 -1.
 */
interface ElmTransport : Closeable {
    val name: String
    fun write(data: ByteArray)
    fun read(buffer: ByteArray, timeoutMs: Long): Int
}

open class ElmException(message: String) : Exception(message)
/** 정한 시간 안에 '>' 가 오지 않음 */
class ElmTimeout(message: String) : ElmException(message)

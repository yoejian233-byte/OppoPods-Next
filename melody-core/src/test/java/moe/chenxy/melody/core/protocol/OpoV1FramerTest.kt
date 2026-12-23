package moe.chenxy.melody.core.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpoV1FramerTest {

    @Test
    fun `encode and decode single packet under 127 bytes`() {
        val packet = OpoPacket(cmd = OpoCmd.QUERY_PRODUCT_ID, seq = 0x1A, payload = byteArrayOf(0x01, 0x02))
        val frames = OpoV1Framer.encode(packet, mtu = 512)
        assertEquals(1, frames.size)

        val frame = frames[0]
        assertEquals(OpoV1Framer.FRAME_HEADER, frame[0])
        // bodyLen = 2(control+00) + 5(header) + 2(payload) = 9 <= 127, 占 1B LEB128
        assertEquals(9, frame[1].toInt() and 0xFF)
        assertEquals(0x00, frame[2].toInt() and 0xFF)
        assertEquals(0x00, frame[3].toInt() and 0xFF)

        val decoder = OpoV1FrameDecoder()
        val decoded = decoder.feed(frame)
        assertEquals(listOf(packet), decoded)
    }

    @Test
    fun `encode single frame with LEB128 two-byte length when body exceeds 127 bytes`() {
        val payload = ByteArray(180) { (it and 0xFF).toByte() }
        val packet = OpoPacket(cmd = OpoCmd.SET_EQ_DETAIL, seq = 0x07, payload = payload)
        val frames = OpoV1Framer.encode(packet, mtu = 512)
        assertEquals(1, frames.size)

        val frame = frames[0]
        // bodyLen = 2 + 5 + 180 = 187 -> LEB128: [0xBB, 0x01]
        assertEquals(0xAA, frame[0].toInt() and 0xFF)
        assertEquals(0x80 or (187 and 0x7F), frame[1].toInt() and 0xFF)
        assertEquals(187 ushr 7, frame[2].toInt() and 0xFF)

        val decoded = OpoV1FrameDecoder().feed(frame)
        assertEquals(1, decoded.size)
        assertEquals(packet, decoded[0])
    }

    @Test
    fun `fragment across small MTU and reassemble via FSN`() {
        val payload = ByteArray(260) { ((it * 7) and 0xFF).toByte() }
        val packet = OpoPacket(cmd = OpoCmd.OTA_DATA, seq = 0x55, payload = payload)

        val mtu = 48
        val frames = OpoV1Framer.encode(packet, mtu = mtu)
        assertTrue(frames.size > 3)
        frames.forEach { assertTrue("帧长超出 MTU: ${it.size} > $mtu", it.size <= mtu) }

        // 检查首片/中间片/末片控制位与 FSN
        assertEquals(OpoV1Framer.CONTROL_FIRST, frames.first()[2].toInt() and 0x03)
        assertEquals(0, frames.first()[4].toInt() and 0xFF)
        assertEquals(OpoV1Framer.CONTROL_MIDDLE, frames[1][2].toInt() and 0x03)
        assertEquals(1, frames[1][4].toInt() and 0xFF)
        assertEquals(OpoV1Framer.CONTROL_LAST, frames.last()[2].toInt() and 0x03)
        assertEquals(frames.size - 1, frames.last()[4].toInt() and 0xFF)

        // 按不规则半包碎片逐次喂入解码器
        val stream = frames.fold(ByteArray(0)) { acc, bytes -> acc + bytes }
        val decoder = OpoV1FrameDecoder()
        val result = mutableListOf<OpoPacket>()
        var cursor = 0
        val stepPattern = intArrayOf(1, 3, 7, 13, 29, 2)
        var stepIdx = 0
        while (cursor < stream.size) {
            val step = minOf(stepPattern[stepIdx % stepPattern.size], stream.size - cursor)
            result += decoder.feed(stream, cursor, step)
            cursor += step
            stepIdx++
        }
        assertEquals(1, result.size)
        assertEquals(packet.cmd, result[0].cmd)
        assertEquals(packet.seq, result[0].seq)
        assertArrayEquals(payload, result[0].payload)
    }

    @Test
    fun `resynchronize after garbage bytes and handle sticky packets`() {
        val p1 = OpoPacket(cmd = OpoCmd.QUERY_BATTERY, seq = 1, payload = byteArrayOf(0x01, 0x50))
        val p2 = OpoPacket(cmd = OpoCmd.QUERY_COLOR_ID, seq = 2, payload = byteArrayOf(0x03))
        val f1 = OpoV1Framer.encode(p1, mtu = 512).single()
        val f2 = OpoV1Framer.encode(p2, mtu = 512).single()

        // 构造脏前缀 + 假 0xAA(无效长度 0x00) + f1 + 脏中间字节 + f2（粘包一次喂入）
        val garbagePrefix = byteArrayOf(0x11, 0x22, 0xAA.toByte(), 0x00, 0xFF.toByte())
        val garbageMiddle = byteArrayOf(0x7E, 0xAA.toByte(), 0x01, 0x00)
        val combined = garbagePrefix + f1 + garbageMiddle + f2

        val decoded = OpoV1FrameDecoder().feed(combined)
        assertEquals(listOf(p1, p2), decoded)
    }
}

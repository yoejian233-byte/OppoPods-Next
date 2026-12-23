package moe.chenxy.melody.core.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpoPacketFactoryTest {

    @Test
    fun `sequence counters are isolated per MAC and wrap at 256`() {
        val factory = OpoPacketFactory()
        val macA = "40:72:18:d1:66:7d"
        val macAUpper = "40-72-18-D1-66-7D"
        val macB = "A8:E6:E8:D2:82:14"

        assertEquals(0, factory.create(macA, OpoCmd.QUERY_PRODUCT_ID).seq)
        assertEquals(1, factory.create(macAUpper, OpoCmd.QUERY_COLOR_ID).seq)
        assertEquals(0, factory.create(macB, OpoCmd.QUERY_PRODUCT_ID).seq)
        assertEquals(2, factory.create(macA, OpoCmd.QUERY_BATTERY).seq)

        // 前面 macA 已使用 0, 1, 2，再消耗 3..254 共 252 次，下一次应为 255，再下一次回绕到 0
        repeat(252) {
            factory.nextSeq(macA)
        }
        assertEquals(255, factory.nextSeq(macA))
        assertEquals(0, factory.nextSeq(macA))
        assertEquals(1, factory.nextSeq(macB))
    }

    @Test
    fun `packet flags and requestKey match request and response`() {
        val req = OpoPacket(cmd = OpoCmd.QUERY_PRODUCT_ID, seq = 0xAB, payload = byteArrayOf())
        val rsp = OpoPacket(cmd = OpoCmd.QUERY_PRODUCT_ID or 0x8000, seq = 0xAB, payload = byteArrayOf(0x00, 0x10, 0xE0.toByte(), 0x06))

        assertFalse(req.isResponse)
        assertTrue(rsp.isResponse)
        assertEquals(OpoCmd.QUERY_PRODUCT_ID, rsp.baseCmd)
        assertEquals(req.requestKey, rsp.requestKey)

        val roundTrip = OpoPacket.fromBytes(rsp.toBytes())
        assertEquals(rsp, roundTrip)
    }

    @Test
    fun `fromBytes accepts trailing padding bytes and rejects truncated frames`() {
        val original = OpoPacket(
            cmd = OpoCmd.QUERY_PRODUCT_ID or OpoPacket.RESPONSE_MASK,
            seq = 0x2A,
            payload = byteArrayOf(0x00, 0x10, 0xE0.toByte(), 0x06),
        )
        val raw = original.toBytes()

        // 末尾附带冗余填充字节（0xAA, 0xBB, 0xCC），应按 payloadLen 精确切片还原
        val padded = raw + byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte())
        val parsedPadded = OpoPacket.fromBytes(padded)
        assertNotNull(parsedPadded)
        assertEquals(original, parsedPadded)
        assertArrayEquals(original.payload, parsedPadded!!.payload)

        // 指定非零 offset 且带尾部冗余字节
        val prefixedAndPadded = byteArrayOf(0xFF.toByte(), 0xEE.toByte()) + padded
        val parsedSlice = OpoPacket.fromBytes(
            bytes = prefixedAndPadded,
            offset = 2,
            length = prefixedAndPadded.size - 2,
        )
        assertEquals(original, parsedSlice)

        // 截断（不足 HEADER_SIZE + payloadLen）必须返回 null
        val truncated = raw.copyOf(raw.size - 1)
        assertNull(OpoPacket.fromBytes(truncated))
    }
}

package moe.chenxy.melody.core.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolBitmapTest {

    @Test
    fun `base always supported commands work before bitmap update`() {
        val registry = ProtocolRegistry()
        val mac = "A8:E6:E8:D2:82:14"

        assertEquals(11, ProtocolBitmap.BASE_ALWAYS_SUPPORTED.size)
        for (cmd in ProtocolBitmap.BASE_ALWAYS_SUPPORTED) {
            assertTrue("基础命令 0x%04X 应默认支持".format(cmd), registry.isCommandSupported(mac, cmd))
        }
        assertFalse(registry.isCommandSupported(mac, OpoCmd.SET_MULTI_CONNECT_ACTION))
    }

    @Test
    fun `bitmap LSB-first decoding and per-MAC isolation`() {
        val registry = ProtocolRegistry()
        val macClip2 = "A8:E6:E8:D2:82:14"
        val macX3 = "40:72:18:D1:66:7D"

        // 构造 9 字节位图（覆盖 69 位，bit 0..68）：
        // bit 0 -> 0x0105 (byte 0, bit 0)
        // bit 7 -> 0x0403 (byte 0, bit 7)
        // bit 37 -> 0x0123 / 0x041A (byte 4, bit 5)
        // bit 59 -> 0x0429 / 0x0132 (byte 7, bit 3)
        val bitmapClip2 = ByteArray(10)
        bitmapClip2[0] = 0x00 // status = 0
        bitmapClip2[1 + 0] = ((1 shl 0) or (1 shl 7)).toByte()
        bitmapClip2[1 + 4] = (1 shl 5).toByte()
        bitmapClip2[1 + 7] = (1 shl 3).toByte()

        val updated = registry.updateFromBitmap(macClip2, bitmapClip2)
        assertNotNull(updated)
        assertTrue(registry.isCommandSupported(macClip2, OpoCmd.QUERY_FIRMWARE))
        assertTrue(registry.isCommandSupported(macClip2, OpoCmd.SET_FEATURE_SWITCH))
        assertTrue(registry.isCommandSupported(macClip2, OpoCmd.QUERY_CODEC_LIST))
        assertTrue(registry.isCommandSupported(macClip2, OpoCmd.SET_HIGH_AUDIO))
        assertTrue(registry.isCommandSupported(macClip2, OpoCmd.SET_MULTI_CONNECT_ACTION))
        assertTrue(registry.isCommandSupported(macClip2, OpoCmd.QUERY_PRIORITY_DEVICE))
        // 支持查询响应位自动剥离
        assertTrue(registry.isCommandSupported(macClip2, OpoCmd.QUERY_PRIORITY_DEVICE or 0x8000))
        // 未置位 bit 49 (0x012B)
        assertFalse(registry.isCommandSupported(macClip2, OpoCmd.QUERY_GAME_SOUND))

        // macX3 仅置 bit 49 (byte 6, bit 1)，不置 bit 59
        val bitmapX3 = ByteArray(10)
        bitmapX3[0] = 0x00
        bitmapX3[1 + 6] = (1 shl 1).toByte()
        registry.updateFromBitmap(macX3, bitmapX3)

        assertTrue(registry.isCommandSupported(macX3, OpoCmd.QUERY_GAME_SOUND))
        assertFalse(registry.isCommandSupported(macX3, OpoCmd.SET_MULTI_CONNECT_ACTION))
        // 清理 Clip2 不影响 X3
        registry.clear(macClip2)
        assertFalse(registry.isCommandSupported(macClip2, OpoCmd.SET_MULTI_CONNECT_ACTION))
        assertTrue(registry.isCommandSupported(macX3, OpoCmd.QUERY_GAME_SOUND))
    }

    @Test
    fun x3Firmware143SmartVolumeRequiresBit45() {
        // 0x8100 payload captured on X3 143.143.039 with Hi-Res both on and off.
        // First byte is the status. Feature 0x1C is distinct from command 0x011C.
        val payload = byteArrayOf(
            0, 0xFF.toByte(), 0x77, 0x7A, 0xEE.toByte(), 0xE6.toByte(), 0x8F.toByte(), 0x8E.toByte(), 0x04
        )
        val actual = requireNotNull(ProtocolBitmap.decodeResponsePayload(payload))
        assertEquals(80, actual.size)
        assertTrue(0x011C in actual)
        assertTrue(OpoCmd.SET_FEATURE_SWITCH in actual)
        assertEquals(0x1C, OpoFeatureId.CONTROL_AUTO_VOLUME)
        assertFalse(OpoFeatureId.CONTROL_AUTO_VOLUME in actual)

        // Positive control, purely in memory. Changing just bit 45 should add only 0x1C.
        val synthetic = payload.copyOf()
        synthetic[6] = (synthetic[6].toInt() or 0x20).toByte()
        val supported = requireNotNull(ProtocolBitmap.decodeResponsePayload(synthetic))
        assertEquals(actual + OpoFeatureId.CONTROL_AUTO_VOLUME, supported)
    }
}

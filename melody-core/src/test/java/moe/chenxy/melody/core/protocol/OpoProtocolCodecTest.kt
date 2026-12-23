package moe.chenxy.melody.core.protocol

import moe.chenxy.melody.core.session.MacAddressKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpoProtocolCodecTest {

    @Test
    fun `mtu request and response`() {
        val req = OpoProtocolCodec.buildMtuRequest(seq = 1)
        assertEquals(OpoCmd.NEGOTIATE_MTU, req.cmd)
        assertArrayEquals(byteArrayOf(0x00, 0x02), req.payload)

        val rsp = OpoPacket(
            cmd = OpoCmd.NEGOTIATE_MTU or OpoPacket.RESPONSE_MASK,
            seq = 1,
            payload = byteArrayOf(0x00, 0x00, 0x02),
        )
        assertEquals(512, OpoProtocolCodec.parseMtuResponse(rsp))
    }

    @Test
    fun `product id parsing and legacy PID remapping`() {
        // 1048834 = 0x100102 (little-endian: 02 01 10) -> 0x060414, color=3
        val legacyRsp = OpoPacket(
            cmd = OpoCmd.QUERY_PRODUCT_ID or OpoPacket.RESPONSE_MASK,
            seq = 2,
            payload = byteArrayOf(0x00, 0x02, 0x01, 0x10),
        )
        val parsedLegacy = OpoProtocolCodec.parseProductIdResponse(legacyRsp)
        assertNotNull(parsedLegacy)
        assertEquals("060414", parsedLegacy!!.productIdHex)
        assertEquals(1_048_834, parsedLegacy.rawProductIdInt)
        assertEquals(3, parsedLegacy.derivedColorId)

        // Enco Clip2: 0x06E010 (little-endian: 10 E0 06)
        val clip2Rsp = OpoPacket(
            cmd = OpoCmd.QUERY_PRODUCT_ID or OpoPacket.RESPONSE_MASK,
            seq = 3,
            payload = byteArrayOf(0x00, 0x10, 0xE0.toByte(), 0x06),
        )
        val parsedClip2 = OpoProtocolCodec.parseProductIdResponse(clip2Rsp)
        assertNotNull(parsedClip2)
        assertEquals("06E010", parsedClip2!!.productIdHex)
        assertNull(parsedClip2.derivedColorId)
    }

    @Test
    fun `feature batch query and set codec`() {
        val query = OpoProtocolCodec.buildFeatureQuery(listOf(OpoFeatureId.LOW_LATENCY, OpoFeatureId.HI_RES), seq = 4)
        assertEquals(OpoCmd.QUERY_FEATURE_SWITCH, query.cmd)
        assertArrayEquals(byteArrayOf(0x02, 0x06, 0x18), query.payload)

        val rsp = OpoPacket(
            cmd = OpoCmd.QUERY_FEATURE_SWITCH or OpoPacket.RESPONSE_MASK,
            seq = 4,
            payload = byteArrayOf(0x00, 0x02, 0x06, 0x01, 0x18, 0x00),
        )
        val map = OpoProtocolCodec.parseFeatureQueryResponse(rsp)
        assertEquals(mapOf(0x06 to true, 0x18 to false), map)

        val set = OpoProtocolCodec.buildFeatureSet(OpoFeatureId.HI_RES, enabled = true, seq = 5)
        assertArrayEquals(byteArrayOf(0x18, 0x01), set.payload)
    }

    @Test
    fun `high audio 0x041A and codec queries 0x8123 0x8114`() {
        val setPkt = OpoProtocolCodec.buildHighAudioSet(
            codecType = OpoCodecType.LHDC_V5,
            hiRes = true,
            allCap = false,
            seq = 6,
        )
        assertEquals(OpoCmd.SET_HIGH_AUDIO, setPkt.cmd)
        assertArrayEquals(byteArrayOf(0x08, 0x01, 0x00), setPkt.payload)

        // 0x8123 bitmask: bit 0 (SBC=1), bit 1 (AAC=2), bit 7 (LHDC_V5=8) -> 0x83
        val maskRsp = OpoPacket(
            cmd = OpoCmd.QUERY_CODEC_LIST or OpoPacket.RESPONSE_MASK,
            seq = 7,
            payload = byteArrayOf(0x00, 0x83.toByte(), 0x00),
        )
        val codecMask = OpoProtocolCodec.parseCodecMaskResponse(maskRsp)
        assertNotNull(codecMask)
        assertEquals(listOf(OpoCodecType.SBC, OpoCodecType.AAC, OpoCodecType.LHDC_V5), codecMask!!.supportedCodecs)

        val currentRsp = OpoPacket(
            cmd = OpoCmd.QUERY_CURRENT_CODEC or OpoPacket.RESPONSE_MASK,
            seq = 8,
            payload = byteArrayOf(0x00, 0x08),
        )
        assertEquals(OpoCodecType.LHDC_V5, OpoProtocolCodec.parseCurrentCodecResponse(currentRsp))
    }

    @Test
    fun `multi connect entries 0x0112 priority device 0x0132 and action 0x0429`() {
        // 构造两条多设备条目，MAC 采用小端反序
        val name1 = "Xiaomi 15".toByteArray(Charsets.UTF_8)
        val mac1Le = MacAddressKey.toLittleEndianBytes("11:22:33:44:55:66")
        val entry1 = mac1Le + byteArrayOf(
            (3 + name1.size).toByte(),
            0x01, // connected
            0x07, // currentHost(1) | mainAudio(2) | playing(4)
            name1.size.toByte(),
        ) + name1

        val name2 = "iPad".toByteArray(Charsets.UTF_8)
        val mac2Le = MacAddressKey.toLittleEndianBytes("AA:BB:CC:DD:EE:FF")
        val entry2 = mac2Le + byteArrayOf(
            (3 + name2.size).toByte(),
            0x00, // disconnected
            0x08, // deviceType = 1
            name2.size.toByte(),
        ) + name2

        val listRsp = OpoPacket(
            cmd = OpoCmd.QUERY_MULTI_CONNECT_DEVICES or OpoPacket.RESPONSE_MASK,
            seq = 9,
            payload = byteArrayOf(0x00, 0x02) + entry1 + entry2,
        )
        val entries = OpoProtocolCodec.parseMultiConnectEntries(listRsp)
        assertNotNull(entries)
        assertEquals(2, entries!!.size)
        assertEquals("11:22:33:44:55:66", entries[0].address)
        assertEquals("Xiaomi 15", entries[0].name)
        assertTrue(entries[0].connected)
        assertTrue(entries[0].isCurrentHost)
        assertTrue(entries[0].isMainAudio)
        assertTrue(entries[0].isPlaying)
        assertEquals("AA:BB:CC:DD:EE:FF", entries[1].address)
        assertFalse(entries[1].connected)
        assertEquals(1, entries[1].deviceType)

        // 0x0132 / 0x8132 优先设备
        val qPri = OpoProtocolCodec.buildPriorityDeviceQuery(highLevel = true, seq = 10)
        assertArrayEquals(byteArrayOf(0x02), qPri.payload)

        val autoRsp = OpoPacket(
            cmd = OpoCmd.QUERY_PRIORITY_DEVICE or OpoPacket.RESPONSE_MASK,
            seq = 10,
            payload = byteArrayOf(0x00, 0x02, 0x00),
        )
        val autoParsed = OpoProtocolCodec.parsePriorityDeviceResponse(autoRsp)
        assertEquals(PriorityDeviceResult(highLevel = true, isAutoMode = true, address = null), autoParsed)

        val pinnedRsp = OpoPacket(
            cmd = OpoCmd.QUERY_PRIORITY_DEVICE or OpoPacket.RESPONSE_MASK,
            seq = 11,
            payload = byteArrayOf(0x00, 0x02, 0x01) + mac1Le,
        )
        val pinnedParsed = OpoProtocolCodec.parsePriorityDeviceResponse(pinnedRsp)
        assertEquals(PriorityDeviceResult(highLevel = true, isAutoMode = false, address = "11:22:33:44:55:66"), pinnedParsed)

        // 0x0429 控制命令
        val mac1Be = MacAddressKey.toBigEndianBytes("11:22:33:44:55:66")
        val actConnect = OpoProtocolCodec.buildMultiConnectAction(MultiConnectOp.CONNECT, mac1Be, seq = 12)
        assertArrayEquals(byteArrayOf(0x01) + mac1Be, actConnect.payload)

        val actAuto = OpoProtocolCodec.buildMultiConnectAction(MultiConnectOp.SET_PRIORITY, null, autoPriority = true, seq = 13)
        assertArrayEquals(byteArrayOf(0x04, 0x00), actAuto.payload)

        val actPin = OpoProtocolCodec.buildMultiConnectAction(MultiConnectOp.SET_PRIORITY, mac1Be, autoPriority = false, seq = 14)
        assertArrayEquals(byteArrayOf(0x04, 0x01) + mac1Be, actPin.payload)

        val actPinStr = OpoProtocolCodec.buildMultiConnectActionForAddress(
            MultiConnectOp.SET_PRIORITY,
            "11:22:33:44:55:66",
            autoPriority = false,
            seq = 15,
        )
        assertArrayEquals(actPin.payload, actPinStr.payload)
    }

    @Test
    fun `async notification events parsing`() {
        // Event 1: Battery
        val battPkt = OpoPacket(
            cmd = OpoCmd.NOTIFY_EVENT,
            seq = 1,
            payload = byteArrayOf(0x01, 0x02, 0x01, 0xE4.toByte(), 0x03, 0x32),
        )
        val battEv = OpoProtocolCodec.parseAsyncNotification(battPkt) as AsyncNotificationEvent.BatteryChanged
        assertEquals(2, battEv.entries.size)
        assertEquals(100, battEv.entries[0].level)
        assertTrue(battEv.entries[0].charging)
        assertEquals(50, battEv.entries[1].level)
        assertFalse(battEv.entries[1].charging)

        // Event 15: Public event bit2 (优先设备更新)
        val macLe = MacAddressKey.toLittleEndianBytes("11:22:33:44:55:66")
        val pubPkt = OpoPacket(
            cmd = OpoCmd.NOTIFY_EVENT,
            seq = 2,
            payload = byteArrayOf(0x0F, 0x04, 0x00, 0x01) + macLe,
        )
        val pubEv = OpoProtocolCodec.parseAsyncNotification(pubPkt) as AsyncNotificationEvent.PublicEvent
        assertEquals(0x04, pubEv.mask)
        assertEquals("11:22:33:44:55:66", pubEv.priorityDevice?.address)
        assertFalse(pubEv.priorityDevice?.isAutoMode ?: true)
    }
}

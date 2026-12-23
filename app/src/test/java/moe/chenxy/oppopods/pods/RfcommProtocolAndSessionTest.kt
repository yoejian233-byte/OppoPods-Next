package moe.chenxy.oppopods.pods

import moe.chenxy.melody.core.catalog.WhitelistCatalog
import moe.chenxy.melody.core.protocol.OpoCmd
import moe.chenxy.melody.core.protocol.OpoFeatureId
import moe.chenxy.melody.core.protocol.OpoPacket
import moe.chenxy.melody.core.protocol.OpoPacketFactory
import moe.chenxy.melody.core.protocol.OpoProtocolCodec
import moe.chenxy.melody.core.protocol.OpoV1FrameDecoder
import moe.chenxy.melody.core.protocol.OpoV1Framer
import moe.chenxy.melody.core.protocol.ProtocolRegistry
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 验证多 MAC 会话路由隔离、:melody-core OPOv1 协议兼容层及 WhitelistCatalog 集成。
 */
class RfcommProtocolAndSessionTest {

    @Test
    fun perMacRoutingIsolatesTargetsAndNeverFallsBackOnExplicitUnknownMac() {
        val macA = "40:72:18:D1:66:7D"
        val macB = "A8:E6:E8:D2:82:14"
        val sessions = linkedMapOf(
            macA to "sessionA",
            macB to "sessionB",
        )

        // 显式指定地址（含小写与连字符格式）精确命中对应会话
        assertEquals("sessionA", RfcommSessionRouter.resolveTarget(sessions, "40-72-18-d1-66-7d", macB))
        assertEquals("sessionB", RfcommSessionRouter.resolveTarget(sessions, "a8:e6:e8:d2:82:14", macA))

        // 显式传入未连接设备的 MAC 时必须返回 null，严禁串台回退到 activeAddress
        assertNull(RfcommSessionRouter.resolveTarget(sessions, "11:22:33:44:55:66", macA))

        // 仅当 address 缺失或为空白时回退至 activeAddress
        assertEquals("sessionB", RfcommSessionRouter.resolveTarget(sessions, null, macB))
        assertEquals("sessionA", RfcommSessionRouter.resolveTarget(sessions, "   ", macA))

        // 某副耳机断连后：另一副仍在线时 activeAddress 保持或切换至存活会话，无剩余会话才置 null
        assertEquals(macB, RfcommSessionRouter.selectNextActiveAddress(mapOf(macB to true), macA))
        assertEquals(macB, RfcommSessionRouter.selectNextActiveAddress(mapOf(macB to true), macB))
        assertNull(RfcommSessionRouter.selectNextActiveAddress(emptyMap(), macB))
    }

    @Test
    fun opoV1FramerAndDecoderRoundTripWithLegacyParsersAndLargePayloads() {
        val factory = OpoPacketFactory()
        val macA = "40:72:18:D1:66:7D"
        val macB = "A8:E6:E8:D2:82:14"

        // 多设备 seq 各自从 0 独立递增
        assertEquals(0, factory.nextSeq(macA))
        assertEquals(1, factory.nextSeq(macA))
        assertEquals(0, factory.nextSeq(macB))
        factory.reset(macA)
        assertEquals(0, factory.nextSeq(macA))
        assertEquals(1, factory.nextSeq(macB))

        // 构造超过 128 字节（触发 2 字节 LEB128 长度与小 MTU 分片）的 0x8122 自定义 EQ 响应
        val eqEntryName = "Studio Reference Tuning".toByteArray(Charsets.UTF_8)
        val freqs = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
        val buildEntry = { id: Int, selected: Boolean ->
            val buf = ArrayList<Byte>()
            buf += if (selected) 1.toByte() else 0.toByte()
            buf += (-6).toByte()
            buf += 6.toByte()
            buf += id.toByte()
            buf += eqEntryName.size.toByte()
            eqEntryName.forEach { buf += it }
            buf += freqs.size.toByte()
            freqs.forEachIndexed { idx, f ->
                buf += (f and 0xFF).toByte()
                buf += ((f ushr 8) and 0xFF).toByte()
                buf += (idx - 4).toByte()
            }
            buf.toByteArray()
        }
        val eqPayload = byteArrayOf(0x00, 0x03) +
            buildEntry(1, false) + buildEntry(2, true) + buildEntry(3, false)
        assertTrue("Payload 应超过 128B 以覆盖 2 字节 LEB128 路径", eqPayload.size > 128)

        val packet = OpoPacket(cmd = Cmd.QUERY_EQ_ALL or 0x8000, seq = 9, payload = eqPayload)
        val frames = OpoV1Framer.encode(packet, mtu = 64)
        assertTrue("64B MTU 下大包应被拆分为多片", frames.size > 1)

        val decoder = OpoV1FrameDecoder()
        var decoded: List<OpoPacket> = emptyList()
        frames.forEach { frame -> decoded = decoder.feed(frame) }
        assertEquals(1, decoded.size)
        assertEquals(packet, decoded.single())

        // 验证 2 字节 LEB128 单帧可直接被升级后的 EqDetailsParser 解析（无需 legacyPacket 截断拷贝）
        val compatBytes = decoded.single().toCompatFrameBytes()
        val parsedEqs = EqDetailsParser.parseAll(compatBytes)
        assertNotNull(parsedEqs)
        assertEquals(3, parsedEqs!!.size)
        assertTrue(parsedEqs[1].selected)
        assertEquals(2, parsedEqs[1].id)
        assertEquals(freqs, parsedEqs[1].frequencies)
    }

    @Test
    fun hiResAndTier1SpecialSeqArePreservedWhileStandardPacketsGetPerMacSeq() {
        val hiResPkt = decodeLegacyFrameToOpoPacket(Enums.hiResPacket(true))!!
        assertEquals(Enums.HI_RES_SEQ, hiResPkt.seq)
        assertTrue(RfcommSessionRouter.shouldPreserveExplicitSeq(hiResPkt))

        val tier1SetPkt = decodeLegacyFrameToOpoPacket(
            Tier1Protocol.buildFeatureSet(Tier1FeatureId.WEAR_DETECTION, true),
        )!!
        assertTrue(RfcommSessionRouter.shouldPreserveExplicitSeq(tier1SetPkt))

        val timeReplyPkt = decodeLegacyFrameToOpoPacket(Tier1Protocol.buildReplyTime(0x42, 1_700_000_000L))!!
        assertTrue(RfcommSessionRouter.shouldPreserveExplicitSeq(timeReplyPkt))

        val standardQuery = decodeLegacyFrameToOpoPacket(OppoPackets.buildQueryProductId())!!
        assertFalse(RfcommSessionRouter.shouldPreserveExplicitSeq(standardQuery))

        val vocalEnhancement = decodeLegacyFrameToOpoPacket(Enums.TRANSPARENCY_VOCAL_ENHANCEMENT_ON)!!
        assertTrue(RfcommSessionRouter.shouldPreserveExplicitSeq(vocalEnhancement))
    }

    @Test
    fun clip2FeatureQueryIdsAndProtocolBitmapIsolationAreAligned() {
        // Clip2 必查特征全部包含在 0x010D 初始化批量查询中
        val expectedClip2Features = listOf(0x06, 0x1B, 0x16, 0x18, 0x11, 0x1C, 0x37)
        for (fid in expectedClip2Features) {
            assertTrue(
                "INIT_FEATURE_QUERY_IDS 缺少特征 0x%02X".format(fid),
                fid in RfcommSessionRouter.INIT_FEATURE_QUERY_IDS,
            )
        }
        val queryPkt = OpoProtocolCodec.buildFeatureQuery(RfcommSessionRouter.INIT_FEATURE_QUERY_IDS, seq = 3)
        assertEquals(OpoCmd.QUERY_FEATURE_SWITCH, queryPkt.cmd)
        assertEquals(RfcommSessionRouter.INIT_FEATURE_QUERY_IDS.size, queryPkt.payload[0].toInt() and 0xFF)

        // 验证旧款 PID 重映射 + 双 MAC 能力位图严格隔离
        val legacyPid = OpoProtocolCodec.parseProductIdResponse(
            OpoPacket(
                cmd = OpoCmd.QUERY_PRODUCT_ID or OpoPacket.RESPONSE_MASK,
                seq = 1,
                payload = byteArrayOf(0x00, 0x02, 0x01, 0x10), // 0x100102 -> 060414 + color 3
            ),
        )
        assertEquals("060414", legacyPid?.productIdHex)
        assertEquals(3, legacyPid?.derivedColorId)

        val registry = ProtocolRegistry()
        val macClip2 = "A8:E6:E8:D2:82:14"
        val macX3 = "40:72:18:D1:66:7D"
        val clip2Bitmap = ByteArray(10).apply {
            this[0] = 0x00
            this[1 + 7] = (1 shl 3).toByte() // bit 59: 0x0429 / 0x0132
        }
        registry.updateFromBitmap(macClip2, clip2Bitmap)
        assertTrue(registry.isCommandSupported(macClip2, OpoCmd.QUERY_PRIORITY_DEVICE))
        assertFalse(registry.isCommandSupported(macX3, OpoCmd.QUERY_PRIORITY_DEVICE))

        // 验证敏感多设备包日志脱敏识别
        assertTrue(
            RfcommSessionRouter.isSensitiveDevicePacket(
                OpoPacket(OpoCmd.QUERY_MULTI_CONNECT_DEVICES or OpoPacket.RESPONSE_MASK, 1),
            ),
        )
        assertTrue(
            RfcommSessionRouter.isSensitiveDevicePacket(
                OpoPacket(OpoCmd.NOTIFY_EVENT, 1, byteArrayOf(0x06, 0x00)),
            ),
        )
        assertFalse(
            RfcommSessionRouter.isSensitiveDevicePacket(
                OpoPacket(OpoCmd.NOTIFY_EVENT, 1, byteArrayOf(0x01, 0x00)),
            ),
        )
    }

    @Test
    fun whitelistCatalogIntegratesWithDeviceModelRegistryForClip2() {
        val whitelistCandidates = listOf(
            File("../melody-core/src/main/assets/heymelody_app_whitelist.json"),
            File("melody-core/src/main/assets/heymelody_app_whitelist.json"),
        )
        val whitelistFile = whitelistCandidates.firstOrNull { it.isFile }
            ?: error("找不到 melody-core 白名单资产文件: ${File(".").absolutePath}")
        val catalog = whitelistFile.inputStream().use { WhitelistCatalog.fromStream(it) }
        val clip2Official = requireNotNull(catalog.findByProductId("06E010"))
        val officialCaps = DeviceModelRegistry.parseWhitelistConfig(clip2Official)

        assertEquals("06E010", officialCaps.modelId)
        assertEquals("OPPO Enco Clip2", officialCaps.modelName)
        assertFalse("Clip2 不可错误启用 ANC", officialCaps.ancSupported)
        assertTrue(officialCaps.hiResSupported)
        assertTrue(officialCaps.spatialSoundSwitchSupported)
        assertTrue(officialCaps.spatialHiResMutex)
        assertTrue(officialCaps.gameModeSupported)
        assertTrue(officialCaps.tier1.multiDeviceControlSupported)

        // 验证与本地 device_models.json 合并后同时保留本地扩展字段（如 EQ 预设、拍照快门等）
        val localModelsCandidates = listOf(
            File("src/main/assets/device_models.json"),
            File("app/src/main/assets/device_models.json"),
        )
        val localFile = localModelsCandidates.firstOrNull { it.isFile }
            ?: error("找不到 device_models.json: ${File(".").absolutePath}")
        val localArray = JSONObject(localFile.readText()).getJSONArray("whiteList")
        val clip2LocalEntry = (0 until localArray.length())
            .map { localArray.getJSONObject(it) }
            .first { it.optString("id").equals("06E010", ignoreCase = true) }
        val localCaps = DeviceModelRegistry.parse(clip2LocalEntry)
        val merged = requireNotNull(DeviceModelRegistry.mergeCapabilities(localCaps, officialCaps))

        assertFalse(merged.ancSupported)
        assertEquals(4, localCaps.eqPresets.size)
        // 官方 heymelody_app_whitelist.json 额外补充了 equalizerModeByVersion (protocolIndex=1, modeType=41)
        assertEquals(5, merged.eqPresets.size)
        assertEquals(
            mapOf(0 to 26, 1 to 41, 2 to 28, 3 to 34, 4 to 30),
            merged.eqPresets.associate { it.id to it.modeType },
        )
        assertTrue(merged.tier1.cameraShutterSupported)
        assertTrue(merged.tier1.autoSwitchLinkSupported)
        assertTrue(merged.tier1.multiDeviceControlSupported)
        assertEquals(3, merged.defaultColor)

        // 验证旧协议 BatteryParser 与 OpoPacket 互转无回归
        val battPacket = OpoPacket(
            cmd = OpoCmd.QUERY_BATTERY or OpoPacket.RESPONSE_MASK,
            seq = 5,
            payload = byteArrayOf(0x01, 0xD2.toByte(), 0x02, 0x50, 0x03, 0x32),
        )
        val battResult = BatteryParser.parse(battPacket.toCompatFrameBytes())
        assertNotNull(battResult)
        assertEquals(82, battResult!!.left?.level)
        assertTrue(battResult.left?.isCharging == true)
        assertEquals(80, battResult.right?.level)
        assertFalse(battResult.right?.isCharging == true)
        assertEquals(50, battResult.case?.level)
        assertArrayEquals(battPacket.payload, decodeLegacyFrameToOpoPacket(battPacket.toCompatFrameBytes())!!.payload)
    }
}

package moe.chenxy.oppopods.pods

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DeviceCapabilitiesTest {
    private val assets = File("src/main/assets")

    private val entries by lazy {
        val models = JSONObject(assets.resolve("device_models.json").readText()).getJSONArray("whiteList")
        List(models.length()) { models.getJSONObject(it) }
    }

    private fun capabilities(name: String): ModelCapabilities =
        DeviceModelRegistry.parse(requireNotNull(DeviceModelRegistry.findByName(entries, name)))

    @Test
    fun `known models retain their capabilities`() {
        assertTrue(capabilities("OPPO Enco Free4").adaptiveSupported)
        assertFalse(capabilities("OPPO Enco Free").adaptiveSupported)
        assertTrue(capabilities("OPPO Enco Free4（丹拿版）").adaptiveSupported)
        assertTrue(capabilities("OPPO Enco X3").spatialAudioSupported)
        assertTrue(capabilities("OPPO Enco Air5").spatialSoundSwitchSupported)
    }

    @Test
    fun `blank names and model prefixes do not resolve`() {
        for (name in listOf(null, "", "   ", "---", "OPPO Enco Fre", "OPPO Enco Boh")) {
            assertNull(DeviceModelRegistry.findByName(entries, name))
        }
    }

    @Test
    fun `primary model name takes precedence over an alias`() {
        val aliasOwner = JSONObject(
            """{"name":"Other","children":[{"name":"Shared"}],"function":{}}"""
        )
        val primary = JSONObject("""{"name":"Shared","function":{}}""")
        assertEquals(primary, DeviceModelRegistry.findByName(listOf(aliasOwner, primary), "Shared"))
    }

    @Test
    fun `upstream models resolve to their product IDs`() {
        mapOf(
            "OPPO Enco X4" to "06EC10",
            "oppo enco bohr" to "06EC10",
            "OPPO Enco Buds3s" to "06F450",
            "OnePlus Buds Pro 4" to "067814",
            "OnePlus Buds Clip" to "06E410",
        ).forEach { (name, productId) ->
            assertEquals(productId, capabilities(name).modelId)
        }
    }

    @Test
    fun `Enco X4 exposes calibration audio and equalizer capabilities`() {
        val x4 = capabilities("OPPO Enco X4")
        assertTrue(x4.adaptiveSupported)
        assertFalse(x4.legacyAnc)
        assertTrue(x4.spatialAudioSupported)
        assertTrue(x4.dualDeviceSupported)
        assertTrue(x4.calibration.fitDetection)
        assertTrue(x4.calibration.hearingEnhancement)
        assertTrue(x4.calibration.earScan)
        assertTrue(x4.customEqSupported)
        assertEquals(listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000), x4.customEqFrequencies)
        assertEquals(mapOf(0 to 42, 1 to 46, 2 to 28, 3 to 29, 7 to 43), x4.eqPresets.associate { it.id to it.modeType })
        assertEquals(mapOf(0 to 11, 1 to 2, 2 to 3, 3 to 4, 7 to 12), x4.eqPresets.associate { it.id to it.summaryId })
        assertTrue(x4.eqPresets.all { it.tag == 3 })

        for (name in listOf("eq_mode_names.json", "eq_mode_names.en.json")) {
            val mapping = JSONObject(assets.resolve(name).readText()).getJSONObject("mapping")
            assertTrue(x4.eqPresets.all { mapping.optString(it.modeType.toString()).isNotBlank() })
        }
    }

    @Test
    fun encoX4TuningKeepsPresetIdsAndAllTenSignedGains() {
        val x4 = capabilities("OPPO Enco X4")
        val classic = x4.eqPresets.single { it.summaryId == 12 }
        assertArrayEquals(
            OppoPackets.buildPacket(Cmd.SET_EQ, payload = byteArrayOf(7)),
            Enums.eqPresetPacket(classic.id),
        )

        val preset = EqDevicePreset(
            id = 8,
            name = "自定义 EQ",
            frequencies = x4.customEqFrequencies,
            gains = listOf(-6, -4, -2, 0, 1, 2, 3, 4, 5, 6),
        )
        val nameBytes = preset.name.toByteArray(Charsets.UTF_8)
        val packets = listOf(
            OppoPackets.buildSaveEqualizer(0, preset.name, preset.frequencies, preset.gains),
            OppoPackets.buildSaveEqualizer(preset.id, preset.name, preset.frequencies, preset.gains),
            OppoPackets.buildDeleteEqualizer(preset),
        )
        packets.forEachIndexed { index, packet ->
            assertEquals(Cmd.SET_EQ_DETAIL, (packet[4].toInt() and 0xFF) or (packet[5].toInt() shl 8))
            assertEquals(index + 1, packet[9].toInt())
            assertEquals(if (index == 0) 0 else preset.id, packet[12].toInt())
            assertEquals(nameBytes.size, packet[13].toInt())
            assertArrayEquals(nameBytes, packet.copyOfRange(14, 14 + nameBytes.size))
            val countOffset = 14 + nameBytes.size
            assertEquals(10, packet[countOffset].toInt())
            for (band in preset.frequencies.indices) {
                val offset = countOffset + 1 + 3 * band
                val frequency = (packet[offset].toInt() and 0xFF) or (packet[offset + 1].toInt() shl 8)
                assertEquals(preset.frequencies[band], frequency)
                assertEquals(preset.gains[band], packet[offset + 2].toInt())
            }
        }
    }

    @Test
    fun `Enco X4 product ID and adaptive ANC use the expected protocol values`() {
        val productIdPacket = OppoPackets.buildPacket(
            Cmd.PRODUCT_ID_RESPONSE,
            payload = byteArrayOf(0x00, 0x10, 0xEC.toByte(), 0x06),
        )
        assertEquals("06EC10", ProductIdParser.parse(productIdPacket))

        val x4Entry = requireNotNull(DeviceModelRegistry.findByName(entries, "OPPO Enco X4"))
        val modes = x4Entry.getJSONObject("function").getJSONArray("noiseReductionMode")
        val adaptive = (0 until modes.length()).map { modes.getJSONObject(it) }
            .single { it.getInt("modeType") == 10 }
        val mask = 1 shl adaptive.getInt("protocolIndex")
        assertArrayEquals(
            byteArrayOf(0x01, 0x01, mask.toByte(), (mask shr 8).toByte()),
            Enums.ANC_ADAPTIVE.copyOfRange(9, Enums.ANC_ADAPTIVE.size),
        )
    }

    @Test
    fun `Enco X4 exposes Tier 1 control, bass engine, prompt volume, and auto volume`() {
        val x4 = capabilities("OPPO Enco X4")
        assertTrue(x4.tier1.findDeviceSupported)
        assertTrue(x4.tier1.bassEngineSupported)
        assertTrue(x4.tier1.wearDetectionSupported)
        assertTrue(x4.tier1.promptVolumeSupported)
        assertEquals(1, x4.tier1.promptVolumeMin)
        assertEquals(10, x4.tier1.promptVolumeMax)
        assertTrue(x4.tier1.controlAutoVolumeSupported)
        assertTrue(x4.tier1.strongNoiseReductionRealTimeSupported)

        assertTrue(x4.control.supportPinch)
        assertEquals(8833, x4.control.longPressTypeMask)
        assertTrue(x4.control.actions.any { !it.isCallControl && it.action == 20 })
        assertTrue(x4.control.actions.any { it.isCallControl && it.action == 32 })
        assertEquals(listOf(5, 10, 1, 2), x4.control.ancCycleModes.map { it.modeType })
    }

    @Test
    fun `Tier 1 capabilities gate accurately across OPPO and OnePlus models`() {
        val air5Pro = capabilities("OPPO Enco Air5 Pro")
        assertTrue(air5Pro.tier1.findDeviceSupported)
        assertTrue(air5Pro.tier1.wearDetectionSupported)
        assertTrue(air5Pro.tier1.autoSwitchLinkSupported)
        assertTrue(air5Pro.tier1.promptVolumeSupported)
        assertEquals(2, air5Pro.tier1.promptVolumeMin)
        assertEquals(10, air5Pro.tier1.promptVolumeMax)
        assertTrue(air5Pro.tier1.strongNoiseReductionRealTimeSupported)
        assertEquals(8833, air5Pro.control.longPressTypeMask)
        assertTrue(air5Pro.control.actions.any { it.action == 11 })

        val x2 = capabilities("OPPO Enco X2")
        assertTrue(x2.tier1.findDeviceSupported)
        assertTrue(x2.tier1.personalNoiseSupported)
        assertTrue(x2.tier1.wearDetectionSupported)
        assertTrue(x2.tier1.autoSwitchLinkSupported)
        assertTrue(x2.tier1.smartCallExplicitDisabled)
        assertFalse(x2.tier1.smartCallSupported)
        assertTrue(x2.control.supportPinch)
        assertEquals(0, x2.control.longPressTypeMask)

        val clip = capabilities("OPPO Enco Clip")
        assertTrue(clip.tier1.findDeviceSupported)
        assertTrue(clip.tier1.wearDetectionSupported)
        assertTrue(clip.tier1.autoSwitchLinkSupported)
        assertTrue(clip.tier1.controlAutoVolumeSupported)
        assertTrue(clip.tier1.aiClearCallSupported)
        assertTrue(clip.control.longPressVolumeSupported)
        assertTrue(clip.control.tapLevelSettingSupported)

        val air4Pro = capabilities("OPPO Enco Air4 Pro")
        assertTrue(air4Pro.tier1.personalNoiseSupported)
        assertEquals(150, air4Pro.tier1.personalNoiseMinFirmVersion)

        val play = capabilities("OPPO Enco Play")
        assertTrue(play.tier1.vocalEnhanceSupported)

        val nordBuds = capabilities("OnePlus Nord Buds")
        assertEquals(4, nordBuds.control.actions.size)
    }

    @Test
    fun `Enco X3 exposes the second-tier management profile`() {
        val x3 = capabilities("OPPO Enco X3")
        assertTrue(x3.tier1.multiDeviceListSupported)
        assertTrue(x3.tier1.autoSwitchLinkSupported)
        assertTrue(x3.tier1.cameraShutterSupported)
        assertTrue(x3.tier1.firmwareInfoSupported)
        assertEquals(listOf(3, 0), x3.tier1.gameSoundTypes)
        assertEquals(9, x3.tier1.gameSoundGroups.first { it.type == 3 }.packages.size)
        assertTrue(x3.tier1.findDeviceSupported)
        // The X3 profile does not advertise remote device management or head gestures.
        assertFalse(x3.tier1.multiDeviceControlSupported)
        assertFalse(x3.tier1.headMotionSupported)
        assertFalse(x3.tier1.deviceLostRemindSupported)
        assertFalse(x3.tier1.longPowerSupported)
        assertFalse(x3.tier1.sleepDetectionSupported)
        assertTrue(x3.tier1.zenModeSupported)
        assertTrue(x3.tier1.spineHealthSupported)
        assertTrue(x3.tier1.tutorialGuideSupported)
    }

    @Test
    fun `Enco Clip2 06E010 resolves full capabilities without ANC`() {
        val clip2Entry = requireNotNull(entries.firstOrNull { it.optString("id").equals("06E010", ignoreCase = true) })
        val clip2 = DeviceModelRegistry.parse(clip2Entry)

        assertEquals("06E010", clip2.modelId)
        assertEquals(3, clip2.defaultColor)
        assertEquals(4, clip2.eqPresets.size)
        assertEquals(mapOf(0 to 26, 2 to 28, 3 to 34, 4 to 30), clip2.eqPresets.associate { it.id to it.modeType })
        assertFalse(clip2.customEqSupported)
        assertFalse(clip2.spatialAudioSupported)
        assertTrue(clip2.spatialSoundSwitchSupported)
        assertFalse(clip2.ancSupported)
        assertTrue(clip2.gameModeSupported)
        assertTrue(clip2.hiResSupported)
        assertTrue(clip2.spatialHiResMutex)
        assertTrue(clip2.tier1.multiDeviceControlSupported)

        // 未收录机型保持默认 ancSupported = true，向后兼容老款 ANC 耳机
        val unknown = detectDeviceCapabilities(deviceName = "Unknown Legacy Headset", productId = "FFFFFF")
        assertTrue(unknown.ancSupported)
    }

    @Test
    fun `gameModeSupported does not falsely enable for legacy or non-SPP models`() {
        // 真实白名单中无 gameMode 字段且控制位不含 BIT_GAME_MODE 的机型应返回 false
        for (name in listOf("OPPO Enco W11", "OPPO O-Free", "OPPO Enco M32", "OPPO Enco W51", "OPPO Enco X", "OPPO Enco X2")) {
            assertFalse("$name should not report gameModeSupported", capabilities(name).gameModeSupported)
        }

        // 显式 gameMode = 0 优先拦截
        val explicitOff = DeviceModelRegistry.parse(
            JSONObject("""{"id":"AAAAAA","name":"TestOff","supportSpp":true,"function":{"gameMode":0,"control":[{"action":2,"support":8192}]}}""")
        )
        assertFalse(explicitOff.gameModeSupported)

        // gameModeList 非空启用，空数组关闭
        val listOn = DeviceModelRegistry.parse(
            JSONObject("""{"id":"AAAAAB","name":"TestListOn","supportSpp":false,"function":{"gameModeList":[{"gameMode":1}]}}""")
        )
        assertTrue(listOn.gameModeSupported)
        val listEmpty = DeviceModelRegistry.parse(
            JSONObject("""{"id":"AAAAAC","name":"TestListEmpty","supportSpp":true,"function":{"gameModeList":[]}}""")
        )
        assertFalse(listEmpty.gameModeSupported)

        // 非 SPP 即使控制位带 BIT_GAME_MODE (8192) 也不启用；仅 SPP + 8192 才启用
        val nonSppWithBit = DeviceModelRegistry.parse(
            JSONObject("""{"id":"AAAAAD","name":"NonSppBit","supportSpp":false,"function":{"control":[{"action":2,"support":8192}]}}""")
        )
        assertFalse(nonSppWithBit.gameModeSupported)

        val sppWithBit = DeviceModelRegistry.parse(
            JSONObject("""{"id":"AAAAAE","name":"SppBit","supportSpp":true,"function":{"control":[{"action":2,"support":8192}]}}""")
        )
        assertTrue(sppWithBit.gameModeSupported)
    }
}

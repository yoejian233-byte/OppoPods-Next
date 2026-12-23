package moe.chenxy.oppopods.pods

import java.io.File
import moe.chenxy.melody.core.catalog.WhitelistCatalog
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.hook.milink.MiLinkCardOptions
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ModelFeatureMatrixTest {
    private val models by lazy {
        val a = JSONObject(File("src/main/assets/device_models.json").readText()).getJSONArray("whiteList")
        List(a.length()) { a.getJSONObject(it) }.associateBy { it.getString("id") }
    }
    private val official by lazy {
        WhitelistCatalog.fromJson(File("../melody-core/src/main/assets/heymelody_app_whitelist.json").readText())
    }
    private val all = setOf(ConfigManager.MILINK_CARD_GAME_MODE, ConfigManager.MILINK_CARD_SPATIAL_AUDIO)
    private fun device(id: String): DeviceCapabilities {
        val local = DeviceModelRegistry.parse(models.getValue(id))
        val other = official.findByProductId(id)?.let { DeviceModelRegistry.parseWhitelistConfig(it) }
        return capabilitiesOf(DeviceModelRegistry.mergeCapabilities(local, other))
    }

    @Test fun everyModelHasConsistentAppCardAndCommandSupport() {
        assertTrue(models.size >= 141)
        assertTrue(official.devices.size >= 85)
        val report = mutableListOf("id,name,heymelody,spp,anc,depths,passthrough_voice,adaptive,spatial,game,find,hires,eq_presets,custom_eq,wear,prompt,bass,camera,dual,list,manage,priority,unpair,lost,smart_volume_candidate,personal_noise,min_personal_firmware,management_firmware,eq_firmware")
        for ((id, entry) in models) {
            val caps = device(id)
            val opts = MiLinkCardOptions.from(caps, all)
            val f = entry.getJSONObject("function")
            val modes = f.optJSONArray("noiseReductionMode")
            // The raw catalog delegates these products. Keep the independent Link expectations explicit.
            val linkSpatial = id == "051412" || id == "052052"
            val expectedAnc = (modes?.length() ?: 0) > 0 || id == "065852" || linkSpatial
            assertEquals(id, expectedAnc, opts.anc)
            val spatial = f.optJSONArray("spatialTypes")
            assertEquals(id, (spatial?.length() ?: 0) > 0 || linkSpatial, opts.spatial)
            assertEquals(id, (spatial?.length() ?: 0) == 3, opts.tracking)
            assertEquals(id, opts.tracking, caps.allowsSpatial(2))
            assertEquals(id, opts.spatial, caps.allowsSpatial(1))
            assertFalse(id, caps.allowsSpatial(3))
            assertFalse(id, caps.spatialSoundSwitchSupported && caps.spatialAudioSupported)
            val disabled = MiLinkCardOptions.from(caps, emptySet())
            assertFalse(id, disabled.game || disabled.spatial || disabled.tracking)
            assertEquals(id, opts.find, disabled.find)
            val hey = official.findByProductId(id)?.function
            // HeyMelody also grants heyFindDevice to OnePlus Buds and Buds Z.
            val find = if (hey != null) hey.findDevice > 0 || hey.heyFindDevice > 0
                else f.optInt("findDevice") > 0 || f.optInt("heyFindDevice") > 0
            assertEquals(id, find, opts.find)
            val noise = caps.control.noise
            if (!expectedAnc) {
                assertTrue(id, opts.depths.isEmpty())
                assertFalse(id, caps.control.supportsCycle || opts.voicePassthrough || caps.adaptiveSupported)
                for (mode in 1..8) assertNull(id, noise.payload(mode))
            } else {
                for (mode in 1..3) assertNotNull(id, noise.payload(mode))
                assertEquals(id, caps.adaptiveSupported, noise.allows(4))
                for (depth in 5..8) assertEquals(id, depth in opts.depths, noise.payload(depth) != null)
            }
            val t = caps.tier1
            val thresholds = t.multiDeviceMinVersions.filterValues { it > 0 }.values.distinct().joinToString("|")
            val fields = listOf(id, entry.getString("name"), official.findByProductId(id) != null,
                entry.optBoolean("supportSpp"), opts.anc, opts.depths.joinToString("|"), opts.voicePassthrough,
                caps.adaptiveSupported, if (opts.tracking) 3 else if (opts.spatial) 2 else 0,
                opts.game, opts.find, caps.hiResSupported, caps.eqPresets.size, caps.customEqSupported,
                t.wearDetectionSupported, t.promptVolumeSupported, t.bassEngineSupported, t.cameraShutterSupported,
                caps.dualDeviceSupported, t.multiDeviceListSupported, t.multiDeviceControlSupported, t.priorityDeviceSupported,
                t.unpairDeviceSupported, t.deviceLostRemindSupported, t.controlAutoVolumeSupported,
                t.personalNoiseSupported, t.personalNoiseMinFirmVersion, thresholds,
                caps.eqPresets.filter { it.minFirmware > 0 }.joinToString("|") { "${it.id}>=${it.minFirmware}" })
            report += fields.joinToString(",")
        }
        File("build/reports/model-features.csv").apply {
            parentFile.mkdirs()
            writeText(report.joinToString("\n"))
        }
    }

    @Test fun clipFamiliesStayBinaryAcrossRebinds() {
        for (id in listOf("06E010", "06B810", "06E410")) {
            val opts = MiLinkCardOptions.from(device(id), all)
            assertTrue(id, opts.spatial && opts.find)
            assertFalse(id, opts.anc || opts.tracking || opts.voicePassthrough)
        }
        val clip = device("06E010")
        assertTrue(clip.hiResSupported && clip.tier1.wearDetectionSupported && clip.gameModeSupported)
        assertTrue(clip.tier1.priorityDeviceSupported && clip.tier1.cameraShutterSupported)
        assertFalse(clip.control.supportsCycle || clip.tier1.personalNoiseSupported)
        val basic = MiLinkCardOptions.from(device("065C12"), all)
        assertFalse(basic.game || basic.spatial || basic.anc)
        assertTrue(basic.find)
    }

    @Test fun x3KeepsAllDepthsWhileAir5sSkipsMedium() {
        val x3 = device("067410")
        val options = MiLinkCardOptions.from(x3, all)
        assertTrue(options.anc && options.tracking && options.voicePassthrough && options.find && options.game)
        assertEquals(listOf(5, 6, 7, 8), options.depths)
        val noise = x3.control.noise
        assertArrayEquals(byteArrayOf(1,1,0x80.toByte()), noise.payload(5))
        assertArrayEquals(byteArrayOf(1,1,0x40), noise.payload(6))
        assertArrayEquals(byteArrayOf(1,1,0x20), noise.payload(7))
        assertArrayEquals(byteArrayOf(1,1,0x10), noise.payload(8))
        assertNull(noise.payload(4))
        val air = device(models.values.first { it.getString("name").startsWith("OPPO Enco Air5s") &&
            it.getJSONObject("function").has("noiseReductionMode") }.getString("id"))
        assertFalse(air.control.noise.voicePassthrough)
        assertNull(air.control.noise.payload(7))
        assertEquals(listOf(5, 6, 8), air.control.noise.depths)
        val x4 = device("06EC10")
        assertArrayEquals(byteArrayOf(1, 1, 0, 8), x4.control.noise.payload(4))
    }

    @Test fun flatAncUsesItsOwnPositionsForWriteAndReadback() {
        val x = device("061410")
        val noise = x.control.noise
        assertArrayEquals(byteArrayOf(1,1,2), noise.payload(3))
        assertArrayEquals(byteArrayOf(1,1,8), noise.payload(8))
        val response = OppoPackets.buildPacket(Cmd.ANC_MODE_RESPONSE, payload = byteArrayOf(0,1,1,8))
        assertEquals(NoiseControlMode.NOISE_CANCELLATION_DEEP, AncModeParser.parse(response, x.ancImplementation, noise))
    }

    @Test fun minimumFirmwareIgnoresCaseAndRejectsMixedOldEarbuds() {
        val clip = device("06B810")
        fun firmware(left: String, right: String) = Tier1FeatureState(firmwareEntries = listOf(
            FirmwareVersionEntry(1, 2, left), FirmwareVersionEntry(2, 2, right), FirmwareVersionEntry(3, 2, "005")))
        val clip2 = device("06E010")
        assertFalse(clip2.forFirmware(firmware("129", "130")).eqPresets.any { it.modeType == 41 })
        assertTrue(clip2.forFirmware(firmware("134", "134")).eqPresets.any { it.modeType == 41 })
        assertFalse(clip.forFirmware(Tier1FeatureState()).tier1.multiDeviceControlSupported)
        assertFalse(clip.forFirmware(firmware("021", "019")).tier1.multiDeviceListSupported)
        assertTrue(clip.forFirmware(firmware("020", "021")).tier1.multiDeviceControlSupported)
        assertFalse(clip.forFirmware(firmware("020", "021")).tier1.priorityDeviceSupported)
        val personal = Tier1Capabilities(personalNoiseSupported = true, personalNoiseMinFirmVersion = 150)
        assertFalse(personal.forFirmware(firmware("149", "149")).personalNoiseSupported)
        assertTrue(personal.forFirmware(firmware("150", "150")).personalNoiseSupported)
    }

    @Test fun nameLookupDoesNotClaimOtherBluetoothProducts() {
        val names = DeviceModelRegistry.indexedNames(models.values)
        assertTrue("oneplusbudsclip" in names && "realmebudsclip" in names)
        assertFalse("oneplus" in names || "realme" in names || "onepluswatch" in names || "oneplusbudsclip2" in names)
    }
}

package moe.chenxy.oppopods.hook.milink

import android.content.SharedPreferences
import java.io.File
import moe.chenxy.oppopods.artwork.EarphonePref
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.pods.AncImplementation
import moe.chenxy.oppopods.pods.DeviceCapabilities
import moe.chenxy.oppopods.utils.miuiStrongToast.data.BatteryParams
import moe.chenxy.oppopods.utils.miuiStrongToast.data.PodParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiLinkDeviceStoreTest {
    @Test fun repeatedSnapshotsLeavePreferencesAlone() {
        val prefs = InMemoryHookPrefs()
        val store = MiLinkDeviceStore(prefs)
        store.markConnected(x3.address, x3.name, "067410")
        val reads = prefs.reads
        repeat(100) {
            store.attachPrefs(prefs)
            store.markConnected(x3.address.lowercase(), x3.name, "067410")
            store.update(x3.address) { it.copy(gameMode = false) }
            store.setActiveAddress(x3.address)
        }
        assertEquals(reads, prefs.reads)
        assertEquals(1, prefs.applies)
        store.update(x3.address) { it.copy(gameMode = true) }
        assertEquals(2, prefs.applies)
        assertTrue(MiLinkDeviceStore(prefs).stateFor(x3.address)!!.gameMode)
    }

    @Test fun liveFlagsStayInMemoryAndUnchangedDevicesCanBecomeActive() {
        val prefs = InMemoryHookPrefs()
        val store = MiLinkDeviceStore(prefs)
        store.markConnected(x3.address, x3.name)
        store.markConnected(clip.address, clip.name)
        store.markConnected(x3.address, x3.name)
        val count = prefs.applies
        store.update(x3.address) { it.copy(findRinging = true, windReduction = true) }
        assertTrue(store.stateFor(x3.address)!!.findRinging)
        assertEquals(count, prefs.applies)
        val restored = MiLinkDeviceStore(prefs)
        assertEquals(x3.address, restored.getActiveAddress())
        assertFalse(restored.stateFor(x3.address)!!.findRinging)
        assertNull(restored.stateFor(x3.address)!!.windReduction)
        store.markDisconnected(x3.address)
        assertFalse(store.stateFor(x3.address)!!.findRinging)
        assertEquals(clip.address, MiLinkDeviceStore(prefs).getActiveAddress())
    }

    @Test fun firstDefaultStateAndPendingWritesSurviveLateAttachment() {
        val prefs = InMemoryHookPrefs()
        val store = MiLinkDeviceStore()
        store.update(clip.address) { it }
        store.markConnected(x3.address, x3.name)
        store.attachPrefs(prefs)
        val restored = MiLinkDeviceStore(prefs)
        assertEquals(x3.address, restored.getActiveAddress())
        assertEquals(x3.name, restored.stateFor(x3.address)?.deviceName)
        assertEquals(clip.address, restored.stateFor(clip.address)?.address)
    }

    @Test
    fun `same name auxiliary BLE bond cannot mask or replace the headset`() {
        val store = MiLinkDeviceStore()
        val headset = "AA:BB:CC:DD:EE:FF"
        val accessory = "12:34:56:78:9A:BC"
        val title = "OPPO Enco X3"
        fun resolve(vararg bonds: String) = store.resolveAddressForDeviceName(
            title, bondedMatches = bonds.toList(), auxiliaryBle = setOf(accessory.lowercase()),
        )
        assertNull(resolve(accessory))
        assertEquals(headset, resolve(accessory, headset))
        assertNull(resolve(accessory, headset, "22:33:44:55:66:77"))
    }

    private val x3 = EarphonePref("AA:BB:CC:DD:EE:11", "OPPO Enco X3", boxImagePath = "x3.png")
    private val clip = EarphonePref("AA:BB:CC:DD:EE:22", "OPPO Enco Clip2", boxImagePath = "clip.png")

    @Test fun detailArtworkFollowsOnlyTheCurrentDevice() {
        val images = listOf(clip, x3)
        repeat(20) {
            assertEquals(x3, MiLinkDeviceStore.detailArtwork(" OPPO Enco X3 ", null, images))
            assertEquals(clip, MiLinkDeviceStore.detailArtwork(clip.name, "aa-bb-cc-dd-ee-22", images))
            assertNull(MiLinkDeviceStore.detailArtwork("Other headset", null, images))
            assertNull(MiLinkDeviceStore.detailArtwork(null, x3.address, images))
        }
    }

    @Test fun unknownMacAndDuplicateNamesNeverBorrowArtwork() {
        val images = listOf(clip.copy(name = x3.name), x3)
        assertNull(MiLinkDeviceStore.detailArtwork(x3.name, "AA:BB:CC:DD:EE:33", images))
        assertNull(MiLinkDeviceStore.detailArtwork(x3.name, null, images))
        assertEquals(x3, MiLinkDeviceStore.detailArtwork(x3.name, x3.address, images))
        assertEquals(clip, MiLinkDeviceStore.detailArtwork(clip.name, "02:00:00:00:00:00", listOf(clip)))
    }

    @Test fun mismatchedDetailTitleCannotShowAnotherDevicesImage() {
        assertNull(MiLinkDeviceStore.detailArtwork(clip.name, x3.address, listOf(x3, clip)))
    }

    @Test fun pinnedHeaderSharesTheNativeHeightWithControls() {
        assertEquals(1071, MiLinkDeviceStore.controlsHeight(1828, 2646, 757))
        assertEquals(843, MiLinkDeviceStore.controlsHeight(1828, 1600, 757))
        assertEquals(1011, MiLinkDeviceStore.controlsHeight(1828, 2646, 817))
    }

    @Test fun tinyOrUnmeasuredLayoutsKeepTheNativeScroll() {
        assertNull(MiLinkDeviceStore.controlsHeight(1828, 0, 757))
        assertNull(MiLinkDeviceStore.controlsHeight(1828, 2646, 0))
        assertNull(MiLinkDeviceStore.controlsHeight(1828, 850, 757))
    }

    @Test
    fun `persists and restores isolated per-MAC states using canonical prefixes`() {
        val prefs = InMemoryHookPrefs()
        val store = MiLinkDeviceStore(prefs)

        val x3Mac = "aa:bb:cc:dd:ee:ff"
        val clip2Mac = "11:22:33:44:55:66"

        store.markConnected(x3Mac, "OPPO Enco X3", "06C010")
        store.update(x3Mac) {
            it.copy(
                anc = 8,
                ancDepthHint = 8,
                gameMode = true,
                transparencyVocal = true,
                spatialAudioMode = ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING,
                findRinging = true,
            ).withBattery(
                BatteryParams(
                    left = PodParams(90, false, true, 0),
                    right = PodParams(85, true, true, 0),
                    case = PodParams(70, false, true, 0),
                )
            )
        }

        store.markConnected(clip2Mac, "OPPO Enco Clip2", "06E010")
        store.update(clip2Mac) {
            it.copy(
                anc = 1,
                ancDepthHint = 0,
                gameMode = false,
                transparencyVocal = false,
                spatialAudioMode = ConfigManager.SPATIAL_AUDIO_FIXED,
                findRinging = false,
            ).withBattery(
                BatteryParams(
                    left = PodParams(60, false, true, 0),
                    right = PodParams(65, false, true, 0),
                    case = PodParams(50, true, true, 0),
                )
            )
        }

        assertEquals("11:22:33:44:55:66", prefs.getString(MiLinkDeviceStore.KEY_ACTIVE_ADDRESS, null))
        assertEquals("06C010", prefs.getString("mac_AA:BB:CC:DD:EE:FF_product_id", null))
        assertEquals("06E010", prefs.getString("mac_11:22:33:44:55:66_product_id", null))
        assertEquals(8, prefs.getInt("mac_AA:BB:CC:DD:EE:FF_anc", -1))
        assertEquals(1, prefs.getInt("mac_11:22:33:44:55:66_anc", -1))

        assertTrue(store.stateFor(x3Mac)?.findRinging == true)
        assertFalse(store.stateFor(clip2Mac)?.findRinging == true)
        // Stale persisted ringing from an older build cannot mark a new process as ringing.
        prefs.edit().putBoolean("mac_AA:BB:CC:DD:EE:FF_find_ringing", true).apply()
        val restored = MiLinkDeviceStore(prefs)
        assertEquals("11:22:33:44:55:66", restored.getActiveAddress())

        val restoredX3 = restored.stateFor("AA:BB:CC:DD:EE:FF")!!
        assertEquals("06C010", restoredX3.productId)
        assertEquals("OPPO Enco X3", restoredX3.deviceName)
        assertEquals(8, restoredX3.anc)
        assertEquals(8, restoredX3.ancDepthHint)
        assertTrue(restoredX3.gameMode)
        assertTrue(restoredX3.transparencyVocal)
        assertEquals(ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING, restoredX3.spatialAudioMode)
        assertEquals(90, restoredX3.leftBattery)
        assertFalse(restoredX3.findRinging)

        val restoredClip2 = restored.stateFor(clip2Mac)!!
        assertEquals("06E010", restoredClip2.productId)
        assertEquals("OPPO Enco Clip2", restoredClip2.deviceName)
        assertEquals(1, restoredClip2.anc)
        assertFalse(restoredClip2.gameMode)
        assertEquals(ConfigManager.SPATIAL_AUDIO_FIXED, restoredClip2.spatialAudioMode)
        assertEquals(60, restoredClip2.leftBattery)
    }

    @Test
    fun `markDisconnected and clearDevice only affect target MAC`() {
        val prefs = InMemoryHookPrefs()
        val store = MiLinkDeviceStore(prefs)
        store.markConnected("AA:BB:CC:DD:EE:FF", "OPPO Enco X3", "06C010")
        store.markConnected("11:22:33:44:55:66", "OPPO Enco Clip2", "06E010")

        store.markDisconnected("11:22:33:44:55:66")
        assertFalse(store.stateFor("11:22:33:44:55:66")!!.connected)
        assertEquals("AA:BB:CC:DD:EE:FF", store.getActiveAddress())

        store.clearDevice("AA:BB:CC:DD:EE:FF")
        assertNull(store.stateFor("AA:BB:CC:DD:EE:FF"))
        assertFalse(prefs.contains("mac_AA:BB:CC:DD:EE:FF_product_id"))
        // 另一副耳机的持久化数据完好无损
        assertEquals("06E010", store.stateFor("11:22:33:44:55:66")?.productId)
    }

    @Test
    fun `resolveAddressForDeviceName never falls back to another headset`() {
        val store = MiLinkDeviceStore(InMemoryHookPrefs())
        store.markConnected("AA:BB:CC:DD:EE:FF", "OPPO Enco X3", "06C010")
        store.markConnected("11:22:33:44:55:66", "OPPO Enco Clip2", "06E010")

        val imagePrefs = listOf(
            EarphonePref(address = "77:88:99:AA:BB:CC", name = "OPPO Enco Air4"),
        )

        assertEquals(
            "AA:BB:CC:DD:EE:FF",
            store.resolveAddressForDeviceName("OPPO Enco X3", imagePrefs),
        )
        assertEquals(
            "77:88:99:AA:BB:CC",
            store.resolveAddressForDeviceName("OPPO Enco Air4", imagePrefs),
        )
        assertNull(store.resolveAddressForDeviceName("Unknown Bud", imagePrefs))
        // Repeating one identity across discovery sources still identifies a single device.
        assertEquals("AA:BB:CC:DD:EE:FF", store.resolveAddressForDeviceName(
            "OPPO Enco X3", imagePrefs, listOf("aa:bb:cc:dd:ee:ff"),
        ))
        // The global active address and connection status cannot disambiguate a reused alias.
        assertNull(store.resolveAddressForDeviceName("OPPO Enco X3", imagePrefs, listOf("77:88:AA:BB:CC:DD")))
        store.markConnected("11:22:33:44:55:66", "OPPO Enco X3", "06E010")
        assertNull(store.resolveAddressForDeviceName("OPPO Enco X3", imagePrefs))
        store.markDisconnected("11:22:33:44:55:66")
        assertNull(store.resolveAddressForDeviceName("OPPO Enco X3", imagePrefs))
    }

    @Test
    fun `matchesTargetAddress filters mismatched broadcasts accurately`() {
        assertTrue(MiLinkDeviceStore.matchesTargetAddress("AA:BB:CC:DD:EE:FF", "aa:bb:cc:dd:ee:ff"))
        assertFalse(MiLinkDeviceStore.matchesTargetAddress("AA:BB:CC:DD:EE:FF", "11:22:33:44:55:66"))
        assertTrue(MiLinkDeviceStore.matchesTargetAddress(null, "11:22:33:44:55:66"))
        assertTrue(MiLinkDeviceStore.matchesTargetAddress("AA:BB:CC:DD:EE:FF", null))
    }

    @Test
    fun `Clip2 spatial switch and non-ANC capability gates work as specified`() {
        val clip2Caps = DeviceCapabilities(
            adaptiveSupported = false,
            spatialAudioSupported = false,
            spatialSoundSwitchSupported = true,
            ancImplementation = AncImplementation.STANDARD,
            ancSupported = false,
        )
        val x3Caps = DeviceCapabilities(
            adaptiveSupported = true,
            spatialAudioSupported = true,
            spatialSoundSwitchSupported = false,
            ancImplementation = AncImplementation.STANDARD,
            ancSupported = true,
        )

        val features = setOf(ConfigManager.MILINK_CARD_SPATIAL_AUDIO)
        assertTrue(MiLinkDeviceStore.spatialPanelEnabled(clip2Caps, features))
        assertTrue(MiLinkDeviceStore.spatialPanelEnabled(x3Caps, features))
        assertFalse(MiLinkDeviceStore.spatialPanelEnabled(clip2Caps, emptySet()))

        // Clip2 不支持头部追踪 2，任何尝试打开头部追踪的操作都会收敛为 1（开/固定）
        assertEquals(
            ConfigManager.SPATIAL_AUDIO_FIXED,
            MiLinkDeviceStore.clampSpatialMode(ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING, clip2Caps),
        )
        assertEquals(
            ConfigManager.SPATIAL_AUDIO_OFF,
            MiLinkDeviceStore.clampSpatialMode(ConfigManager.SPATIAL_AUDIO_OFF, clip2Caps),
        )
        assertEquals(0, MiLinkDeviceStore.miLinkDeviceSpatialType(clip2Caps, true))

        // X3 保留头部追踪 2
        assertEquals(
            ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING,
            MiLinkDeviceStore.clampSpatialMode(ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING, x3Caps),
        )
        assertEquals(1, MiLinkDeviceStore.miLinkDeviceSpatialType(x3Caps, true))

        // Support string 与 Settings updateAtUiInfo 载荷门控
        assertEquals(
            "01010607,000000000000000000000000",
            MiLinkDeviceStore.buildSupportString("01010607", ancSupported = false),
        )
        assertEquals(
            "01010607,000000000000000010000000",
            MiLinkDeviceStore.buildSupportString("01010607", ancSupported = true),
        )
        assertEquals(
            "0||80,85,90|00",
            MiLinkDeviceStore.settingsAtUiInfoPayload(ancSupported = false, ancModeCode = "1", batteryString = "80,85,90"),
        )
        assertEquals(
            "1|0100;0101;0102;0103;0200;0201|80,85,90|00",
            MiLinkDeviceStore.settingsAtUiInfoPayload(ancSupported = true, ancModeCode = "1", batteryString = "80,85,90"),
        )
    }

    @Test
    fun `card artwork stamp invalidates when file length or mtime changes`() {
        val tempFile = File.createTempFile("clip2_box", ".img")
        try {
            tempFile.writeBytes(byteArrayOf(1, 2, 3))
            val firstStamp = MiLinkDeviceStore.buildCardArtworkStamp("11:22:33:44:55:66", tempFile.absolutePath)

            tempFile.writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6))
            tempFile.setLastModified(tempFile.lastModified() + 5_000L)
            val secondStamp = MiLinkDeviceStore.buildCardArtworkStamp("11:22:33:44:55:66", tempFile.absolutePath)

            assertNotEquals(firstStamp, secondStamp)
        } finally {
            tempFile.delete()
        }
    }
}

private class InMemoryHookPrefs : SharedPreferences {
    var applies = 0
    var reads = 0
    private val data = linkedMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> {
        reads++
        return data.toMutableMap()
    }
    override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? {
        @Suppress("UNCHECKED_CAST")
        return (data[key] as? Set<String>)?.toMutableSet() ?: defValues
    }
    override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
    override fun contains(key: String?): Boolean = data.containsKey(key)

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = linkedMapOf<String, Any?>()
        private var clearAll = false

        override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
        override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
            if (key != null) pending[key] = values?.toSet()
        }
        override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
        override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
        override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
        override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
        override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
        override fun clear() = apply { clearAll = true; pending.clear() }
        override fun commit(): Boolean {
            apply()
            return true
        }
        override fun apply() {
            applies++
            if (clearAll) data.clear()
            pending.forEach { (k, v) ->
                if (v == null) data.remove(k) else data[k] = v
            }
        }
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

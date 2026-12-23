package moe.chenxy.oppopods.ui

import android.content.SharedPreferences
import moe.chenxy.oppopods.bluetooth.EarphoneAddresses
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.pods.Tier1Capabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceUiIsolationTest {
    @Test fun successfulRetryClearsOnlyMatchingFailureIncludingLeAliases() {
        val addresses = EarphoneAddresses.decode(listOf("11:22:33:44:55:66=AA:BB:CC:DD:EE:FF"))
        val mac = "AA:BB:CC:DD:EE:FF"
        val other = "12:34:56:78:90:AB"
        val manual = ConnectionFeedback(requested = mac)
        assertEquals(manual, manual.progress(addresses, mac))
        val failed = manual.error(addresses, mac)
        assertEquals(mac, failed.failed)
        assertNull(failed.requested)
        assertEquals(failed, failed.settled(addresses, other))
        assertEquals(ConnectionFeedback(), failed.settled(addresses, "11:22:33:44:55:66"))
        assertEquals(manual, manual.error(addresses, other))
    }

    @Test fun backgroundRecoveryDoesNotRaiseDialogOrCancelOtherRequests() {
        val roles = EarphoneAddresses()
        val auto = ConnectionFeedback().progress(roles, "x3")
        assertEquals("x3", auto.recovering)
        assertEquals(ConnectionFeedback(), auto.error(roles, "X3"))
        assertEquals(ConnectionFeedback(), auto.settled(roles, "X3"))
        assertEquals(ConnectionFeedback(), ConnectionFeedback().error(roles, "x3"))
        val manual = ConnectionFeedback(requested = "clip")
        assertEquals(manual, manual.progress(roles, "x3").settled(roles, "X3"))
    }

    @Test
    fun spatialAudioModeUsesCanonicalMacKeysAndMigratesFromLegacyGlobalKey() {
        val addresses = EarphoneAddresses.decode(listOf("11:22:33:44:55:66=AA:BB:CC:DD:EE:FF"))
        val prefs = InMemorySharedPreferences().apply {
            edit().putInt("spatial_audio_mode", ConfigManager.SPATIAL_AUDIO_FIXED).apply()
        }

        // 未迁移设备回退读取旧全局配置
        assertEquals(
            ConfigManager.SPATIAL_AUDIO_FIXED,
            readSpatialAudioMode(prefs, addresses, "aa:bb:cc:dd:ee:ff"),
        )
        assertEquals(
            "spatial_audio_mode_AA:BB:CC:DD:EE:FF",
            spatialAudioModePrefKey(addresses, "11:22:33:44:55:66"),
        )
        assertNull(spatialAudioModePrefKey(addresses, "  "))

        // 写入设备 A 与设备 B 的独立配置，互不覆盖
        writeSpatialAudioMode(prefs, addresses, "11:22:33:44:55:66", ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING)
        writeSpatialAudioMode(prefs, addresses, "66:55:44:33:22:11", ConfigManager.SPATIAL_AUDIO_OFF)

        assertEquals(
            ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING,
            readSpatialAudioMode(prefs, addresses, "AA:BB:CC:DD:EE:FF"),
        )
        assertEquals(
            ConfigManager.SPATIAL_AUDIO_OFF,
            readSpatialAudioMode(prefs, addresses, "66:55:44:33:22:11"),
        )
        // 写入独立键后不会污染旧全局值
        assertEquals(ConfigManager.SPATIAL_AUDIO_FIXED, prefs.getInt("spatial_audio_mode", -1))
    }

    @Test
    fun broadcastFilterMatchesCanonicalAddressesAndRejectsOtherDevices() {
        val addresses = EarphoneAddresses.decode(listOf("11:22:33:44:55:66=AA:BB:CC:DD:EE:FF"))

        assertTrue(matchesTargetEarphone(addresses, "AA:BB:CC:DD:EE:FF", "11:22:33:44:55:66"))
        assertTrue(matchesTargetEarphone(addresses, "AA:BB:CC:DD:EE:FF", "aa:bb:cc:dd:ee:ff"))
        assertFalse(matchesTargetEarphone(addresses, "AA:BB:CC:DD:EE:FF", "99:88:77:66:55:44"))

        // 任一侧地址为空时不阻断
        assertTrue(matchesTargetEarphone(addresses, "", "99:88:77:66:55:44"))
        assertTrue(matchesTargetEarphone(addresses, "AA:BB:CC:DD:EE:FF", null))
        assertTrue(matchesTargetEarphone(addresses, "AA:BB:CC:DD:EE:FF", "  "))
    }

    @Test
    fun dualDeviceControlCombinesStaticModelCapabilityAndRuntimeProbe() {
        val staticUnsupported = Tier1Capabilities(multiDeviceControlSupported = false)
        val staticSupported = Tier1Capabilities(multiDeviceControlSupported = true)

        assertFalse(isDualDeviceControlEnabled(connected = true, staticUnsupported, runtimeControlSupported = true))
        assertFalse(isDualDeviceControlEnabled(connected = true, staticUnsupported, runtimeControlSupported = null))
        assertFalse(isDualDeviceControlEnabled(connected = false, staticSupported, runtimeControlSupported = true))
        assertFalse(isDualDeviceControlEnabled(connected = true, staticSupported, runtimeControlSupported = false))
        assertTrue(isDualDeviceControlEnabled(connected = true, staticSupported, runtimeControlSupported = null))
        assertTrue(isDualDeviceControlEnabled(connected = true, staticSupported, runtimeControlSupported = true))
    }

    @Test
    fun simultaneousHeadsetsKeepSeparateConnectionAndHiResState() {
        val x3 = "AA:BB:CC:DD:EE:FF"
        val clip = "11:22:33:44:55:66"
        val leX3 = "77:88:99:AA:BB:CC"
        val roles = EarphoneAddresses.decode(listOf("$leX3=$x3"))
        val both = ConnectedEarphones()
            .connected(roles, x3.lowercase())
            .connected(roles, clip)
            .updateHiRes(roles, leX3, true)

        assertEquals(setOf(x3, clip), both.addresses(roles))
        assertEquals(setOf(x3), both.hiResAddresses(roles))
        assertEquals(both, both.connected(roles, leX3))
        val remaining = both.disconnected(roles, x3)
        assertEquals(setOf(clip), remaining.addresses(roles))
        assertTrue(remaining.hiResAddresses(roles).isEmpty())
        assertEquals(remaining, remaining.updateHiRes(roles, leX3, true))
    }

    @Test
    fun backgroundSnapshotDoesNotReplaceSelectedHeadset() {
        val roles = EarphoneAddresses()
        val x3 = "AA:BB:CC:DD:EE:FF"
        val clip = "11:22:33:44:55:66"
        assertFalse(acceptsEarphoneDetails(roles, clip, x3, x3))
        assertFalse(acceptsEarphoneDetails(roles, clip, x3, ""))
        assertTrue(acceptsEarphoneDetails(roles, x3.lowercase(), x3, clip))
        assertTrue(acceptsEarphoneDetails(roles, clip, clip, x3))
        assertFalse(acceptsEarphoneDetails(roles, clip, null, x3))
        assertTrue(acceptsEarphoneDetails(roles, clip, null, ""))
    }
}

private class InMemorySharedPreferences : SharedPreferences {
    private val data = linkedMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = data.toMutableMap()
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
            if (clearAll) data.clear()
            pending.forEach { (k, v) ->
                if (v == null) data.remove(k) else data[k] = v
            }
        }
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

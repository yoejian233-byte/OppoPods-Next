package moe.chenxy.oppopods.config

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 验证 [ConfigManager] 写入远程偏好库时避免 Kotlin EmptySet 引发 BadParcelableException，
 * 以及缺失 `config_json` 时的自修复同步行为。
 */
class ConfigManagerTest {
    @Test fun liveSettingsWinOverOldPreferencesAndRetainIndependentLeSelection() {
        val prefs = RecordingSharedPreferences()
        ConfigManager.init(prefs)
        try {
            assertTrue(ConfigManager.acceptLeAudio("""{"enabled":true,"revision":12}"""))
            assertTrue(ConfigManager.acceptRuntimeSettings("""{"autoGameMode":true,"popupMode":2}""", false, 55))
            assertFalse(ConfigManager.acceptRuntimeSettings("""{"autoGameMode":false}""", true, 54))
            assertFalse(ConfigManager.acceptRuntimeSettings("broken", true, 56))
            val snapshot = ConfigManager.refreshFromPrefs(prefs)
            assertTrue(snapshot.autoGameMode)
            assertTrue(snapshot.leAudio.enabled)
            assertFalse(ConnectionPopupPreferences.isEnabled(prefs))
            assertFalse(ConnectionPopupPreferences.skipsLandscape(prefs))
            assertTrue(ConfigManager.acceptRuntimeSettings("""{"autoGameMode":false}""", true, 57))
            assertFalse(ConfigManager.current().autoGameMode)
            assertTrue(ConnectionPopupPreferences.skipsLandscape(prefs))
        } finally {
            ConfigManager.init(RecordingSharedPreferences())
        }
    }

    @Test fun staleRemoteAfterUpgradeDoesNotRollBackLiveLeOrBlockOtherPreferences() {
        val prefs = RecordingSharedPreferences()
        ConfigManager.init(prefs)
        try {
            assertTrue(ConfigManager.acceptLeAudio("""{"enabled":true,"revision":41}"""))
            prefs.edit().putBoolean(ConfigManager.PREF_KEY_AUTO_GAME_MODE, true).apply()
            val updated = ConfigManager.refreshFromPrefs(prefs)
            assertTrue(updated.leAudio.enabled)
            assertTrue(updated.autoGameMode)
            assertFalse(ConfigManager.acceptLeAudio("""{"enabled":false,"revision":40}"""))
            assertFalse(ConfigManager.acceptLeAudio("""{"enabled":false,"revision":41}"""))
            assertTrue(ConfigManager.acceptLeAudio("""{"enabled":false,"revision":42}"""))
            assertFalse(ConfigManager.current().leAudio.enabled)
            assertTrue(ConfigManager.current().autoGameMode)
        } finally {
            ConfigManager.init(RecordingSharedPreferences())
        }
    }

    @Test fun invalidSnapshotsCannotReplaceSavedConfiguration() {
        ConfigManager.init(RecordingSharedPreferences())
        val before = ConfigManager.current()
        assertFalse(ConfigManager.acceptLeAudio("bad"))
        assertFalse(ConfigManager.acceptLeAudio("""{"enabled":true}"""))
        assertFalse(ConfigManager.acceptLeAudio("""{"enabled":true,"revision":-1}"""))
        assertEquals(before, ConfigManager.current())
    }

    @Test fun refreshReadsOnlyNamedPreferencesAndStillObservesEdits() {
        val prefs = RecordingSharedPreferences()
        ConfigManager.save(prefs, AppConfig())
        repeat(10) { ConfigManager.refreshFromPrefs(prefs) }
        prefs.edit().putBoolean(ConfigManager.PREF_KEY_AUTO_GAME_MODE, true).apply()
        assertTrue(ConfigManager.refreshFromPrefs(prefs).autoGameMode)
        assertEquals(0, prefs.fullReads)
    }

    @Test fun diagnosticsOnlyListChangedKeys() {
        val config = AppConfig()
        assertTrue(ConfigManager.changedFields(config, config.copy()).isEmpty())
        assertEquals(setOf("fakeDeviceId", "focusNotificationQuickActions", "autoSwitchAudioOutput"),
            ConfigManager.changedFields(config, config.copy(fakeDeviceId = "private",
                focusNotificationQuickActions = false, autoSwitchAudioOutput = true)).toSet())
    }


    @Test
    fun `save wraps empty and non-empty string sets as java util HashSet`() {
        val localPrefs = RecordingSharedPreferences()
        val remotePrefs = RecordingSharedPreferences()

        val config = AppConfig(
            fakeDeviceId = "067410",
            islandShowTimings = emptySet(),
            milinkCardFeatures = emptySet(),
        )
        ConfigManager.saveWithRemoteProvider(
            prefs = localPrefs,
            remotePrefsProvider = { name -> if (name == ConfigManager.PREFS_NAME) remotePrefs else null },
            config = config,
        )

        assertTrue(localPrefs.contains(ConfigManager.PREF_KEY_CONFIG_JSON))
        assertTrue(remotePrefs.contains(ConfigManager.PREF_KEY_CONFIG_JSON))

        listOf(localPrefs, remotePrefs).forEach { prefs ->
            val timingsArg = prefs.recordedSetArgs[ConfigManager.PREF_KEY_ISLAND_SHOW_TIMINGS]
            val featuresArg = prefs.recordedSetArgs[ConfigManager.PREF_KEY_MILINK_CARD_FEATURES]
            assertNotNull("island_show_timings 应被写入", timingsArg)
            assertNotNull("milink_card_features 应被写入", featuresArg)
            assertEquals(java.util.HashSet::class.java, timingsArg!!.javaClass)
            assertEquals(java.util.HashSet::class.java, featuresArg!!.javaClass)
            assertTrue(timingsArg.isEmpty())
            assertTrue(featuresArg.isEmpty())
        }
    }

    @Test
    fun `load repairs missing remote config_json when local prefs already has config`() {
        val localPrefs = RecordingSharedPreferences()
        val remotePrefs = RecordingSharedPreferences()

        // 先仅在本地写入完整配置（模拟先前远程写入因 EmptySet Parcel 失败导致远端缺失 config_json）
        ConfigManager.save(
            localPrefs,
            AppConfig(
                fakeDeviceId = "067410",
                islandShowTimings = emptySet(),
                milinkCardFeatures = setOf(ConfigManager.MILINK_CARD_GAME_MODE),
            ),
        )
        assertFalse(remotePrefs.contains(ConfigManager.PREF_KEY_CONFIG_JSON))

        val loaded = ConfigManager.loadWithRemoteProvider(localPrefs) { name ->
            if (name == ConfigManager.PREFS_NAME) remotePrefs else null
        }
        assertEquals("067410", loaded.fakeDeviceId)
        assertTrue(
            "load 应检测到远端缺少 config_json 并自动补写",
            remotePrefs.contains(ConfigManager.PREF_KEY_CONFIG_JSON),
        )
        assertEquals(
            java.util.HashSet::class.java,
            remotePrefs.recordedSetArgs[ConfigManager.PREF_KEY_ISLAND_SHOW_TIMINGS]!!.javaClass,
        )
        assertEquals(
            java.util.HashSet::class.java,
            remotePrefs.recordedSetArgs[ConfigManager.PREF_KEY_MILINK_CARD_FEATURES]!!.javaClass,
        )
    }

    @Test
    fun `load does not overwrite remote prefs when config_json already exists`() {
        val localPrefs = RecordingSharedPreferences()
        val remotePrefs = RecordingSharedPreferences()

        ConfigManager.save(localPrefs, AppConfig(fakeDeviceId = "067410"))
        remotePrefs.edit().putString(ConfigManager.PREF_KEY_CONFIG_JSON, "{\"fakeDeviceId\":\"06E010\"}").commit()
        val commitsBefore = remotePrefs.commitCount

        ConfigManager.loadWithRemoteProvider(localPrefs) { name ->
            if (name == ConfigManager.PREFS_NAME) remotePrefs else null
        }
        assertEquals(commitsBefore, remotePrefs.commitCount)
    }

    @Test
    fun `legacy config_json with focus notification fields deserializes cleanly`() {
        val localPrefs = RecordingSharedPreferences()
        val legacyJson = """{"fakeDeviceId":"06E010","islandMode":1,"notificationClickAction":1,"moreClickAction":0,"focusNotification":true,"focusNotificationQuickActions":true}"""
        localPrefs.edit().putString(ConfigManager.PREF_KEY_CONFIG_JSON, legacyJson).commit()

        val loaded = ConfigManager.refreshFromPrefs(localPrefs)
        assertEquals("06E010", loaded.fakeDeviceId)
        assertEquals(1, loaded.notificationClickAction)
        assertEquals(0, loaded.moreClickAction)
        assertTrue(loaded.focusNotification)
        assertTrue(loaded.focusNotificationQuickActions)
        assertFalse(AppConfig().focusNotification)
    }
}

private class RecordingSharedPreferences : SharedPreferences {
    private val data = linkedMapOf<String, Any?>()
    val recordedSetArgs = linkedMapOf<String, Set<String>?>()
    var commitCount: Int = 0
        private set

    var fullReads = 0
    override fun getAll(): MutableMap<String, *> {
        fullReads++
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
        private val pendingSetArgs = linkedMapOf<String, Set<String>?>()
        private var clearAll = false

        override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
        override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
            if (key != null) {
                pendingSetArgs[key] = values
                pending[key] = values
            }
        }
        override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
        override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
        override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
        override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
        override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
        override fun clear() = apply { clearAll = true; pending.clear() }

        override fun commit(): Boolean {
            apply()
            commitCount++
            return true
        }

        override fun apply() {
            if (clearAll) data.clear()
            pendingSetArgs.forEach { (k, v) -> recordedSetArgs[k] = v }
            pending.forEach { (k, v) ->
                if (v == null) data.remove(k) else data[k] = v
            }
        }
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
}

package moe.chenxy.oppopods.config

import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.util.Log
import io.github.libxposed.service.XposedService
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class AppConfig(
    val fakeDeviceId: String = ConfigManager.DEFAULT_FAKE_DEVICE_ID,
    val logLevel: Int = ConfigManager.LOG_LEVEL_BASIC,
    val islandMode: Int = ConfigManager.ISLAND_MODE_OFFICIAL,
    val islandShowTimings: Set<Int> = emptySet(),
    val notificationClickAction: Int = ConfigManager.NOTIFICATION_CLICK_MODULE_POPUP,
    val moreClickAction: Int = ConfigManager.MORE_CLICK_MODULE,
    val milinkCardFeatures: Set<Int> = ConfigManager.DEFAULT_MILINK_CARD_FEATURES,
    val autoGameMode: Boolean = false,
    val focusNotification: Boolean = false,
    val forceHeadsetIcon: Boolean = true,
    val leAudio: LeAudioConfig = LeAudioConfig(),
    val focusNotificationQuickActions: Boolean = true,
    val autoSwitchAudioOutput: Boolean = false,
    val popupMode: Int = ConfigManager.POPUP_MODE_NATIVE,
    val nativePopupHomeOnly: Boolean = false,
)

object ConfigManager {
    private const val TAG = "OppoPods-Config"
    const val PREFS_NAME = "oppopods_settings"
    internal const val ACTION_SYNC_LE_AUDIO = "chen.action.oppopods.sync_le_audio"
    internal const val EXTRA_LE_CONFIG = "le_config"
    const val PREF_KEY_CONFIG_JSON = "config_json"
    const val PREF_KEY_FAKE_DEVICE_ID = "fake_device_id"
    const val PREF_KEY_LOG_LEVEL = "log_level"
    const val PREF_KEY_ISLAND_MODE = "island_mode"
    const val PREF_KEY_ISLAND_SHOW_TIMINGS = "island_show_timings"
    const val PREF_KEY_NOTIFICATION_CLICK_ACTION = "notification_click_action"
    const val PREF_KEY_MORE_CLICK_ACTION = "more_click_action"
    const val PREF_KEY_MILINK_CARD_FEATURES = "milink_card_features"
    const val PREF_KEY_AUTO_GAME_MODE = "auto_game_mode"
    const val PREF_KEY_FOCUS_NOTIFICATION = "focus_notification"
    const val PREF_KEY_FORCE_HEADSET_ICON = "force_headset_icon"
    const val PREF_KEY_FOCUS_NOTIFICATION_QUICK_ACTIONS = "focus_notification_quick_actions"
    const val PREF_KEY_POPUP_MODE = "popup_mode"
    const val PREF_KEY_NATIVE_POPUP_HOME_ONLY = "native_popup_home_only"
    const val DEFAULT_FAKE_DEVICE_ID = "01010607"
    const val LOG_LEVEL_OFF = 0
    const val LOG_LEVEL_BASIC = 1
    const val LOG_LEVEL_DEBUG = 2
    const val ISLAND_MODE_NONE = 0
    const val ISLAND_MODE_OFFICIAL = 1
    const val ISLAND_MODE_MODULE = 2
    const val POPUP_MODE_NATIVE = 0
    const val POPUP_MODE_MODULE = 1
    const val POPUP_MODE_OFF = 2
    const val ISLAND_SHOW_TIMING_CONNECTED = 0
    const val ISLAND_SHOW_TIMING_WEARING = 1
    const val ISLAND_SHOW_TIMING_REMOVED = 2
    const val ISLAND_SHOW_TIMING_IN_CASE = 3
    const val NOTIFICATION_CLICK_MODULE_POPUP = 0
    const val NOTIFICATION_CLICK_SYSTEM_SETTINGS = 1
    const val NOTIFICATION_CLICK_HEYTAP = 2
    const val MORE_CLICK_HEYTAP = 0
    const val MORE_CLICK_SYSTEM_SETTINGS = 1
    const val MORE_CLICK_MODULE = 2
    const val SPATIAL_AUDIO_OFF = 0
    const val SPATIAL_AUDIO_FIXED = 1
    const val SPATIAL_AUDIO_HEAD_TRACKING = 2
    const val MILINK_CARD_GAME_MODE = 0
    const val MILINK_CARD_SPATIAL_AUDIO = 1
    val DEFAULT_MILINK_CARD_FEATURES = setOf(MILINK_CARD_GAME_MODE, MILINK_CARD_SPATIAL_AUDIO)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Volatile
    private var cachedConfig: AppConfig = AppConfig()

    private var liveSerial = 0L
    @Volatile internal var liveSkipLandscape: Boolean? = null
        private set

    // Only set in a host process. Its remote preference handle may still refer to a previous APK.
    @Synchronized
    internal fun acceptRuntimeSettings(raw: String, skipLandscape: Boolean, serial: Long): Boolean {
        if (serial <= liveSerial) return false
        val config = runCatching { json.decodeFromString<AppConfig>(raw).normalized() }.getOrNull()
            ?: return false
        // Keep the independently acknowledged LE state machine in charge of device membership.
        cachedConfig = config.copy(leAudio = cachedConfig.leAudio)
        liveSkipLandscape = skipLandscape
        liveSerial = serial
        return true
    }

    fun init(prefs: SharedPreferences) {
        liveSerial = 0L
        liveSkipLandscape = null
        val oldConfig = cachedConfig
        cachedConfig = readConfig(prefs)
        logConfigChange("init", oldConfig, cachedConfig)
    }

    /** 加载本地配置；若远端 LSPosed 偏好库缺少 `config_json` 而本地已有，则自动补写修复。 */
    fun load(prefs: SharedPreferences, service: XposedService? = null): AppConfig =
        loadWithRemoteProvider(prefs) { service?.getRemotePreferences(it) }

    internal fun loadWithRemoteProvider(
        prefs: SharedPreferences,
        remotePrefsProvider: (String) -> SharedPreferences?,
    ): AppConfig {
        val loaded = refreshFromPrefs(prefs)
        val remotePrefs = remotePrefsProvider(PREFS_NAME)
        if (remotePrefs != null && prefs.contains(PREF_KEY_CONFIG_JSON) && !remotePrefs.contains(PREF_KEY_CONFIG_JSON)) {
            writePrefs(remotePrefs, loaded)
            safeLog { Log.i(TAG, "repaired missing remote $PREF_KEY_CONFIG_JSON") }
        }
        return loaded
    }

    fun refreshFromPrefs(prefs: SharedPreferences): AppConfig {
        val incoming = readConfig(prefs)
        return synchronized(this) {
            val previous = cachedConfig
            val le = previous.leAudio.acceptSnapshot(incoming.leAudio)
            val source = if (liveSerial > 0) previous else incoming
            cachedConfig = if (le === source.leAudio) source else source.copy(leAudio = le)
            logConfigChange("refreshFromPrefs", previous, cachedConfig)
            cachedConfig
        }
    }

    // Called only by the Bluetooth receiver after checking the app package and UID.
    // Keep other config fields on their normal preference path.
    internal fun acceptLeAudio(raw: String): Boolean {
        val next = runCatching { json.decodeFromString<LeAudioConfig>(raw).normalized() }.getOrNull()
            ?: return false
        return synchronized(this) {
            val old = cachedConfig.leAudio
            if (next.revision <= 0 || old.acceptSnapshot(next) === old) return false
            cachedConfig = cachedConfig.copy(leAudio = next)
            true
        }
    }

    internal fun syncLeAudio(context: Context) {
        val le = current().leAudio
        if (le.revision <= 0) return
        context.sendBroadcast(Intent(ACTION_SYNC_LE_AUDIO).apply {
            setPackage("com.android.bluetooth")
            putExtra(EXTRA_LE_CONFIG, json.encodeToString(LeAudioConfig.serializer(), le))
        }, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
    }

    fun current(): AppConfig = cachedConfig

    fun fakeDeviceId(): String = current().fakeDeviceId.normalizedFakeDeviceId()

    fun logLevel(): Int = current().logLevel.coerceIn(LOG_LEVEL_OFF, LOG_LEVEL_DEBUG)

    fun islandMode(): Int = current().islandMode.coerceIn(ISLAND_MODE_NONE, ISLAND_MODE_MODULE)

    fun islandShowTimings(): Set<Int> = current().islandShowTimings.normalizedIslandShowTimings()

    fun notificationClickAction(): Int = current().notificationClickAction.coerceIn(NOTIFICATION_CLICK_MODULE_POPUP, NOTIFICATION_CLICK_HEYTAP)

    fun moreClickAction(): Int = current().moreClickAction.coerceIn(MORE_CLICK_HEYTAP, MORE_CLICK_MODULE)

    fun milinkCardFeatures(): Set<Int> = current().milinkCardFeatures.normalizedMilinkCardFeatures()

    fun autoGameMode(): Boolean = current().autoGameMode

    fun focusNotification(): Boolean = current().focusNotification

    fun forceHeadsetIcon(): Boolean = current().forceHeadsetIcon

    fun popupMode(): Int = current().popupMode.coerceIn(POPUP_MODE_NATIVE, POPUP_MODE_OFF)

    fun nativePopupHomeOnly(): Boolean = current().nativePopupHomeOnly

    fun fakeSupport(): String = "${fakeDeviceId()},000000000000000010000000"

    fun updateFakeDeviceId(prefs: SharedPreferences, fakeDeviceId: String) {
        val config = current().copy(fakeDeviceId = fakeDeviceId.normalizedFakeDeviceId())
        save(prefs, config)
    }

    fun updateFakeDeviceId(prefs: SharedPreferences, service: XposedService?, fakeDeviceId: String) {
        val config = current().copy(fakeDeviceId = fakeDeviceId.normalizedFakeDeviceId())
        save(prefs, service, config)
    }

    fun updateLogLevel(prefs: SharedPreferences, service: XposedService?, logLevel: Int) {
        val config = current().copy(logLevel = logLevel.coerceIn(LOG_LEVEL_OFF, LOG_LEVEL_DEBUG))
        save(prefs, service, config)
    }

    fun updateIslandMode(prefs: SharedPreferences, service: XposedService?, islandMode: Int) {
        val config = current().copy(islandMode = islandMode.coerceIn(ISLAND_MODE_NONE, ISLAND_MODE_MODULE))
        save(prefs, service, config)
    }

    fun updateIslandShowTimings(prefs: SharedPreferences, service: XposedService?, timings: Set<Int>) {
        val config = current().copy(islandShowTimings = timings.normalizedIslandShowTimings())
        save(prefs, service, config)
    }

    fun updateNotificationClickAction(prefs: SharedPreferences, service: XposedService?, action: Int) {
        val config = current().copy(notificationClickAction = action.coerceIn(NOTIFICATION_CLICK_MODULE_POPUP, NOTIFICATION_CLICK_HEYTAP))
        save(prefs, service, config)
    }

    fun updateMoreClickAction(prefs: SharedPreferences, service: XposedService?, action: Int) {
        val config = current().copy(moreClickAction = action.coerceIn(MORE_CLICK_HEYTAP, MORE_CLICK_MODULE))
        save(prefs, service, config)
    }

    fun updateMilinkCardFeatures(prefs: SharedPreferences, service: XposedService?, features: Set<Int>) {
        save(prefs, service, current().copy(milinkCardFeatures = features.normalizedMilinkCardFeatures()))
    }

    fun updateAutoGameMode(prefs: SharedPreferences, service: XposedService?, enabled: Boolean) {
        save(prefs, service, current().copy(autoGameMode = enabled))
    }

    fun updateAutoSwitchAudioOutput(prefs: SharedPreferences, service: XposedService?, enabled: Boolean) {
        save(prefs, service, current().copy(autoSwitchAudioOutput = enabled))
    }

    fun updateFocusNotification(prefs: SharedPreferences, service: XposedService?, enabled: Boolean) {
        save(prefs, service, current().copy(focusNotification = enabled))
    }

    fun updateFocusNotificationQuickActions(prefs: SharedPreferences, service: XposedService?, enabled: Boolean) {
        save(prefs, service, current().copy(focusNotificationQuickActions = enabled))
    }

    fun updateForceHeadsetIcon(prefs: SharedPreferences, service: XposedService?, enabled: Boolean) {
        save(prefs, service, current().copy(forceHeadsetIcon = enabled))
    }

    fun updatePopupMode(prefs: SharedPreferences, service: XposedService?, mode: Int) {
        val normalized = mode.coerceIn(POPUP_MODE_NATIVE, POPUP_MODE_OFF)
        save(prefs, service, current().copy(popupMode = normalized))
    }

    fun updateNativePopupHomeOnly(prefs: SharedPreferences, service: XposedService?, enabled: Boolean) {
        save(prefs, service, current().copy(nativePopupHomeOnly = enabled))
    }

    fun updateLeAudio(context: Context, prefs: SharedPreferences, service: XposedService?, config: LeAudioConfig): LeAudioConfig {
        val previous = current()
        val next = config.normalized().nextRevision(previous.leAudio, System.currentTimeMillis())
        save(prefs, service, previous.copy(leAudio = next))
        syncLeAudio(context)
        return next
    }

    fun save(prefs: SharedPreferences, config: AppConfig) {
        val oldConfig = cachedConfig
        val normalized = config.copy(fakeDeviceId = config.fakeDeviceId.normalizedFakeDeviceId(), leAudio = config.leAudio.normalized())
        cachedConfig = normalized
        writePrefs(prefs, normalized)
        logConfigChange("save", oldConfig, normalized)
    }

    fun save(prefs: SharedPreferences, service: XposedService?, config: AppConfig) {
        saveWithRemoteProvider(
            prefs = prefs,
            remotePrefsProvider = { service?.getRemotePreferences(it) },
            config = config,
            missingServiceReason = "LSPosed service is null",
        )
    }

    internal fun saveWithRemoteProvider(
        prefs: SharedPreferences,
        remotePrefsProvider: (String) -> SharedPreferences?,
        config: AppConfig,
        missingServiceReason: String = "remote prefs unavailable",
    ) {
        val oldConfig = cachedConfig
        val normalized = config.copy(fakeDeviceId = config.fakeDeviceId.normalizedFakeDeviceId(), leAudio = config.leAudio.normalized())
        cachedConfig = normalized
        writePrefs(prefs, normalized)
        remotePrefsProvider(PREFS_NAME)?.let { remotePrefs ->
            writePrefs(remotePrefs, normalized)
        } ?: safeLog { Log.w(TAG, "save remote prefs skipped: $missingServiceReason") }
        logConfigChange("save", oldConfig, normalized)
    }

    private fun writePrefs(prefs: SharedPreferences, config: AppConfig) {
        prefs.edit()
            .putString(PREF_KEY_CONFIG_JSON, json.encodeToString(AppConfig.serializer(), config))
            .putString(PREF_KEY_FAKE_DEVICE_ID, config.fakeDeviceId)
            .putInt(PREF_KEY_LOG_LEVEL, config.logLevel)
            .putInt(PREF_KEY_ISLAND_MODE, config.islandMode)
            // 必须显式包装为 java.util.HashSet，避免 Kotlin EmptySet 单例跨 Binder Parcel 时触发 BadParcelableException
            .putStringSet(PREF_KEY_ISLAND_SHOW_TIMINGS, config.islandShowTimings.mapTo(java.util.HashSet()) { it.toString() })
            .putInt(PREF_KEY_NOTIFICATION_CLICK_ACTION, config.notificationClickAction)
            .putInt(PREF_KEY_MORE_CLICK_ACTION, config.moreClickAction)
            .putStringSet(PREF_KEY_MILINK_CARD_FEATURES, config.milinkCardFeatures.mapTo(java.util.HashSet(), Int::toString))
            .putBoolean(PREF_KEY_AUTO_GAME_MODE, config.autoGameMode)
            .putBoolean(PREF_KEY_FOCUS_NOTIFICATION, config.focusNotification)
            .putBoolean(PREF_KEY_FOCUS_NOTIFICATION_QUICK_ACTIONS, config.focusNotificationQuickActions)
            .putBoolean(PREF_KEY_FORCE_HEADSET_ICON, config.forceHeadsetIcon)
            .putInt(PREF_KEY_POPUP_MODE, config.popupMode)
            .putBoolean(PREF_KEY_NATIVE_POPUP_HOME_ONLY, config.nativePopupHomeOnly)
            .commit()
    }

    private fun readConfig(prefs: SharedPreferences): AppConfig {
        val directFakeDeviceId = prefs.getString(PREF_KEY_FAKE_DEVICE_ID, null)
        val directLogLevel = prefs.getInt(PREF_KEY_LOG_LEVEL, Int.MIN_VALUE)
        val directIslandMode = prefs.getInt(PREF_KEY_ISLAND_MODE, Int.MIN_VALUE)
        val directIslandShowTimings = prefs.getStringSet(PREF_KEY_ISLAND_SHOW_TIMINGS, null)?.mapNotNull { it.toIntOrNull() }?.toSet()
        val directNotificationClickAction = prefs.getInt(PREF_KEY_NOTIFICATION_CLICK_ACTION, Int.MIN_VALUE)
        val directMoreClickAction = prefs.getInt(PREF_KEY_MORE_CLICK_ACTION, Int.MIN_VALUE)
        val directMilinkCardFeatures = prefs.getStringSet(PREF_KEY_MILINK_CARD_FEATURES, null)
            ?.mapNotNull(String::toIntOrNull)
            ?.toSet()
        val directAutoGameMode = prefs.takeIf { it.contains(PREF_KEY_AUTO_GAME_MODE) }
            ?.getBoolean(PREF_KEY_AUTO_GAME_MODE, false)
        val directFocusNotification = prefs.takeIf { it.contains(PREF_KEY_FOCUS_NOTIFICATION) }
            ?.getBoolean(PREF_KEY_FOCUS_NOTIFICATION, false)
        val directQuickActions = prefs.takeIf { it.contains(PREF_KEY_FOCUS_NOTIFICATION_QUICK_ACTIONS) }
            ?.getBoolean(PREF_KEY_FOCUS_NOTIFICATION_QUICK_ACTIONS, true)
        val directForceHeadsetIcon = prefs.takeIf { it.contains(PREF_KEY_FORCE_HEADSET_ICON) }
            ?.getBoolean(PREF_KEY_FORCE_HEADSET_ICON, true)
        val directPopupMode = prefs.getInt(PREF_KEY_POPUP_MODE, Int.MIN_VALUE)
        val directNativePopupHomeOnly = prefs.takeIf { it.contains(PREF_KEY_NATIVE_POPUP_HOME_ONLY) }
            ?.getBoolean(PREF_KEY_NATIVE_POPUP_HOME_ONLY, false)
        val raw = prefs.getString(PREF_KEY_CONFIG_JSON, null)
        val config = raw?.let {
            runCatching { json.decodeFromString(AppConfig.serializer(), it) }.getOrNull()
        } ?: AppConfig()
        val migratedMoreClickAction = if (prefs.getBoolean("open_heytap", false)) MORE_CLICK_HEYTAP else config.moreClickAction
        val migratedPopupMode = if (directPopupMode == Int.MIN_VALUE && raw == null &&
            prefs.contains("show_connection_popup") && !prefs.getBoolean("show_connection_popup", true)
        ) {
            POPUP_MODE_OFF
        } else {
            directPopupMode.takeIf { it != Int.MIN_VALUE } ?: config.popupMode
        }
        val base = if (!directFakeDeviceId.isNullOrBlank()) {
            config.copy(fakeDeviceId = directFakeDeviceId.normalizedFakeDeviceId())
        } else {
            config.copy(fakeDeviceId = config.fakeDeviceId.normalizedFakeDeviceId())
        }
        return base.copy(
            logLevel = directLogLevel.takeIf { it != Int.MIN_VALUE } ?: config.logLevel,
            islandMode = directIslandMode.takeIf { it != Int.MIN_VALUE } ?: config.islandMode,
            islandShowTimings = directIslandShowTimings ?: config.islandShowTimings,
            notificationClickAction = directNotificationClickAction.takeIf { it != Int.MIN_VALUE } ?: config.notificationClickAction,
            moreClickAction = directMoreClickAction.takeIf { it != Int.MIN_VALUE } ?: migratedMoreClickAction,
            milinkCardFeatures = directMilinkCardFeatures ?: config.milinkCardFeatures,
            autoGameMode = directAutoGameMode ?: config.autoGameMode,
            focusNotification = directFocusNotification ?: config.focusNotification,
            focusNotificationQuickActions = directQuickActions ?: config.focusNotificationQuickActions,
            forceHeadsetIcon = directForceHeadsetIcon ?: config.forceHeadsetIcon,
            popupMode = migratedPopupMode,
            nativePopupHomeOnly = directNativePopupHomeOnly ?: config.nativePopupHomeOnly,
        ).normalized()
    }

    private fun AppConfig.normalized(): AppConfig = copy(
        leAudio = leAudio.normalized(),
        fakeDeviceId = fakeDeviceId.normalizedFakeDeviceId(),
        logLevel = logLevel.coerceIn(LOG_LEVEL_OFF, LOG_LEVEL_DEBUG),
        islandMode = islandMode.coerceIn(ISLAND_MODE_NONE, ISLAND_MODE_MODULE),
        islandShowTimings = islandShowTimings.normalizedIslandShowTimings(),
        notificationClickAction = notificationClickAction.coerceIn(NOTIFICATION_CLICK_MODULE_POPUP, NOTIFICATION_CLICK_HEYTAP),
        moreClickAction = moreClickAction.coerceIn(MORE_CLICK_HEYTAP, MORE_CLICK_MODULE),
        milinkCardFeatures = milinkCardFeatures.normalizedMilinkCardFeatures(),
        popupMode = popupMode.coerceIn(POPUP_MODE_NATIVE, POPUP_MODE_OFF),
    )

    private fun String.normalizedFakeDeviceId(): String = trim().takeIf { it.isNotEmpty() } ?: DEFAULT_FAKE_DEVICE_ID

    private fun Set<Int>.normalizedIslandShowTimings(): Set<Int> = filterTo(mutableSetOf()) {
        it in ISLAND_SHOW_TIMING_CONNECTED..ISLAND_SHOW_TIMING_IN_CASE
    }

    private fun Set<Int>.normalizedMilinkCardFeatures(): Set<Int> = filterTo(mutableSetOf()) {
        it == MILINK_CARD_GAME_MODE || it == MILINK_CARD_SPATIAL_AUDIO
    }

    private inline fun safeLog(block: () -> Unit) {
        runCatching(block)
    }

    private fun logConfigChange(source: String, oldConfig: AppConfig, newConfig: AppConfig) {
        if (oldConfig == newConfig || newConfig.logLevel < LOG_LEVEL_DEBUG) return
        safeLog { Log.d(TAG, "$source config changed: ${changedFields(oldConfig, newConfig).joinToString()}") }
    }

    internal fun changedFields(old: AppConfig, new: AppConfig): List<String> = buildList {
        if (old.fakeDeviceId != new.fakeDeviceId) add("fakeDeviceId")
        if (old.logLevel != new.logLevel) add("logLevel")
        if (old.islandMode != new.islandMode) add("islandMode")
        if (old.islandShowTimings != new.islandShowTimings) add("islandShowTimings")
        if (old.notificationClickAction != new.notificationClickAction) add("notificationClickAction")
        if (old.moreClickAction != new.moreClickAction) add("moreClickAction")
        if (old.milinkCardFeatures != new.milinkCardFeatures) add("milinkCardFeatures")
        if (old.autoGameMode != new.autoGameMode) add("autoGameMode")
        if (old.focusNotification != new.focusNotification) add("focusNotification")
        if (old.forceHeadsetIcon != new.forceHeadsetIcon) add("forceHeadsetIcon")
        if (old.leAudio != new.leAudio) add("leAudio")
        if (old.focusNotificationQuickActions != new.focusNotificationQuickActions) add("focusNotificationQuickActions")
        if (old.autoSwitchAudioOutput != new.autoSwitchAudioOutput) add("autoSwitchAudioOutput")
        if (old.popupMode != new.popupMode) add("popupMode")
        if (old.nativePopupHomeOnly != new.nativePopupHomeOnly) add("nativePopupHomeOnly")
    }
}

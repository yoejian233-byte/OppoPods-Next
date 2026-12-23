package moe.chenxy.oppopods.pods

import moe.chenxy.oppopods.runtime.FeedbackFaults

import moe.chenxy.oppopods.hook.popup.PopupFallback
import android.annotation.SuppressLint
import android.app.BroadcastOptions
import android.app.StatusBarManager
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.media.AudioManager
import android.media.MediaRoute2Info
import android.media.MediaRouter2
import android.media.RouteDiscoveryPreference
import android.os.SystemClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import moe.chenxy.melody.core.protocol.OpoCmd
import moe.chenxy.melody.core.protocol.OpoCodecType
import moe.chenxy.melody.core.protocol.OpoFeatureId
import moe.chenxy.melody.core.protocol.OpoPacket
import moe.chenxy.melody.core.protocol.OpoPacketFactory
import moe.chenxy.melody.core.protocol.OpoNotifyEventType
import moe.chenxy.melody.core.protocol.OpoProtocolCodec
import moe.chenxy.melody.core.protocol.OpoV1FrameDecoder
import moe.chenxy.melody.core.protocol.OpoV1Framer
import moe.chenxy.melody.core.protocol.ProtocolBitmap
import moe.chenxy.melody.core.protocol.ProtocolRegistry
import moe.chenxy.oppopods.BuildConfig
import moe.chenxy.oppopods.artwork.PodArtworkDownload
import moe.chenxy.oppopods.bluetooth.QuickLeAudio
import moe.chenxy.oppopods.bluetooth.ACTION_CLEAR_HIRES_CODEC
import moe.chenxy.oppopods.bluetooth.ACTION_ENSURE_AUDIO_PROFILES
import moe.chenxy.oppopods.bluetooth.ACTION_ENSURE_HIRES_CODEC
import moe.chenxy.oppopods.bluetooth.ACTION_HIRES_CODEC_RESULT
import moe.chenxy.oppopods.bluetooth.EXTRA_A2DP_ADDRESS
import moe.chenxy.oppopods.bluetooth.EXTRA_ADDRESS
import moe.chenxy.oppopods.bluetooth.EXTRA_DEVICE_NAME
import moe.chenxy.oppopods.bluetooth.EXTRA_HIRES_CODEC_RESULT
import moe.chenxy.oppopods.bluetooth.EXTRA_HIRES_REQUEST
import moe.chenxy.oppopods.bluetooth.EXTRA_PRODUCT_ID
import moe.chenxy.oppopods.bluetooth.HiresCodecResult
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.config.ConnectionPopupPreferences
import moe.chenxy.oppopods.hook.ForceStatusBarHeadsetIconGuard
import moe.chenxy.oppopods.hook.HeadsetStateDispatcher
import moe.chenxy.oppopods.hook.Log
import moe.chenxy.oppopods.utils.MediaControl
import moe.chenxy.oppopods.utils.SystemApisUtils
import moe.chenxy.oppopods.utils.SystemApisUtils.setIconVisibility
import moe.chenxy.oppopods.utils.miuiStrongToast.MiuiStrongToastUtil
import moe.chenxy.oppopods.utils.miuiStrongToast.MiuiStrongToastUtil.cancelPodsNotificationByMiuiBt
import moe.chenxy.oppopods.utils.miuiStrongToast.data.BatteryParams
import moe.chenxy.oppopods.utils.miuiStrongToast.data.OppoPodsAction
import moe.chenxy.oppopods.utils.miuiStrongToast.data.PodParams
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

@SuppressLint("MissingPermission", "StaticFieldLeak")
object RfcommController {
    private const val TAG = "OppoPods-RfcommController"
    private const val APP_UI_ACTIVE_TIMEOUT_MS = 75_000L
    /** Hi-Res 写入后等待无 featureId 的 0x8403 ACK 归因窗口（毫秒）。 */
    private const val HI_RES_WRITE_WINDOW_MS = 2_000L
    /** 单特征 0x010D Hi-Res 查询最小间隔（毫秒）。 */
    private const val HI_RES_QUERY_MIN_INTERVAL_MS = 300L
    /** 等待 HyperOS 将 A2DP 链路切换至 LHDC 的超时时间（毫秒）。 */
    private const val HI_RES_CODEC_TIMEOUT_MS = 8_000L
    /** 等待耳机对 0x0403 / 0x041A Hi-Res 写入响应 ACK 的超时时间（毫秒）。 */
    private const val HI_RES_ACK_TIMEOUT_MS = 1_200L
    /** 自动恢复用户记忆 Hi-Res 偏好的最小防抖间隔（毫秒）。 */
    private const val HI_RES_RECONCILE_INTERVAL_MS = 6_000L
    /** 单次连接生命周期内自动恢复 Hi-Res 的最大尝试次数。 */
    private const val MAX_HIRES_RESTORE_ATTEMPTS = 2

    /** 蓝牙进程沙箱内的局部开关配置（按设备 MAC 隔离存储）。 */
    private const val ADVANCED_PREFS_NAME = "oppopods_advanced"
    private const val PREF_CAMERA_SHUTTER_ARMED = "camera_shutter_armed"
    private const val PREF_AUTO_SWITCH_LINK = "auto_switch_link"

    /**
     * 单台耳机按规范化 MAC 严格隔离的 RFCOMM 会话上下文与运行时状态。
     * 多副 OPPO 耳机同时连接时各自持有独立 socket、帧解码器、MTU、协议位图、标定引擎与状态快照。
     */
    internal class PodSession(
        val address: String,
        @Volatile var device: BluetoothDevice,
    ) {
        @Volatile var socket: BluetoothSocket? = null
        @Volatile var lastFailedService: UUID? = null
        var connectingSocket: BluetoothSocket? = null // guarded by the session monitor
        @Volatile var socketWithBattery: BluetoothSocket? = null
        @Volatile var calibrationEngine: CalibrationEngine? = null
        val writeLock = Any()
        @Volatile var negotiatedMtu: Int = OpoV1Framer.DEFAULT_MTU
        @Volatile var protocolBitmapReceived: Boolean = false
        @Volatile var supportedCommands: Set<Int> = ProtocolBitmap.BASE_ALWAYS_SUPPORTED

        // 协程任务与重连控制
        val audioStartup = AudioProfileStartup()
        @Volatile var smartVolumeProbeLink = -1
        @Volatile var audioLink = 0
        @Volatile var hiResReadOff = false
        @Volatile var connectionJob: Job? = null
        @Volatile var reconnectJob: Job? = null
        var readerJob: Job? = null
        var coverProbe: Job? = null
        var coverQuerySeq: Int? = null
        @Volatile var lidCheck: Pair<Int, CompletableDeferred<Boolean>>? = null
        var autoGameModeJob: Job? = null
        @Volatile var reconnectPending: Boolean = false
        @Volatile var isConnected: Boolean = false
        @Volatile var lastProfileRecovery: Long? = null
        @Volatile var yieldedForHeytap: Boolean = false

        // 身份与产品信息
        @Volatile var cachedDeviceName: String = device.name ?: ""
        @Volatile var currentProductId: String? = null
        @Volatile var artworkColor: Int? = null
        @Volatile var artworkConnectedAt: Long = System.currentTimeMillis()

        // 电量、佩戴、盒盖与音频路由恢复
        @Volatile var mShowedConnectedToast: Boolean = false
        @Volatile var lastTempBatt: Int = SystemApisUtils.BATTERY_LEVEL_UNKNOWN
        @Volatile var lastVerifiedBattery: Int? = null
        @Volatile var currentBatteryParams: BatteryParams? = null
        @Volatile var lastKnownCaseBattery: Int = 0
        @Volatile var lastKnownCaseCharging: Boolean = false
        @Volatile var currentWearStatus: WearStatus = WearStatus()
        val wearRestore = WearRoutePolicy.Restore()
        @Volatile var isCaseCoverClosed: Boolean = false
        @Volatile var pendingCaseReopenMs: Long = 0L
        @Volatile var popupRequest: PopupFallback? = null
        val link = PodLinkState()
        val wearRoute = WearRoutePolicy.Tracker()

        // 音频与模式状态
        @Volatile var currentAnc: Int = 1
        /** -1 = 未知/非智能模式；否则为智能切换当前自动应用的 [NoiseControlMode].ordinal。 */
        @Volatile var currentSmartAncLevel: Int = -1
        @Volatile var currentGameMode: Boolean = false
        @Volatile var currentTransparencyVocalEnhancement: Boolean = false
        @Volatile var spatialKnown = false
        @Volatile var spatialNotifyRevision = 0L
        @Volatile var currentSpatialAudioMode: Int = SpatialAudioMode.OFF
        @Volatile var currentEqPreset: Int = -1
        @Volatile var currentDeviceEqPresets: List<EqDevicePreset> = emptyList()
        @Volatile var currentDualDeviceConnection: Boolean? = null
        @Volatile var gameModeFeatureId: Int = GameModeFeature.MAIN
        @Volatile var autoGameModeEnabled: Boolean = false
        @Volatile var lastGameModeStatusUpdateMs: Long = 0L

        // Hi-Res 状态与 LHDC 协商
        @Volatile var currentHiRes: Boolean = false
        @Volatile var hiResStateKnown: Boolean = false
        @Volatile var lastHiResQueryMs: Long = 0L
        @Volatile var lastHiResWriteMs: Long = 0L
        @Volatile var hiResCodecRetried: Boolean = false
        @Volatile var hiResCodecRetryInFlight: Boolean = false
        @Volatile var hiResCodecRetryNeedsWrite: Boolean = false
        @Volatile var hiResCodecRequestGeneration: Long = 0L
        @Volatile var hiResCodecSessionActive: Boolean = false
        @Volatile var lastHiResReconcileMs: Long = 0L
        @Volatile var hiResRestoreAttempts: Int = 0
        @Volatile var supportedOpoCodecs: Set<Int> = emptySet()
        @Volatile var currentOpoCodec: Int? = null
        @Volatile var hiResSwitchJob: Job? = null
        @Volatile var hiResCodecDeferred: CompletableDeferred<HiresCodecResult?>? = null
        @Volatile var hiResAckDeferred: CompletableDeferred<Int?>? = null
        @Volatile var hiResHighAudioAckDeferred: CompletableDeferred<Int?>? = null

        // 第一/二梯队扩展状态
        val tier1StateLock = Any()
        @Volatile var tier1State: Tier1FeatureState = Tier1FeatureState()
        @Volatile var lastPersonalNoiseRequestedAction: Int = 0
        val controls = ControlTransactions(completionLock = this)
        @Volatile var lastCameraShutterTriggerMs: Long = 0L

        fun deviceName(): String = runCatching { device.name }.getOrNull() ?: cachedDeviceName
    }

    data class StatusSnapshot(
        val battery: BatteryParams?,
        val anc: Int,
        val transparencyVocalEnhancement: Boolean,
        val address: String?,
        val deviceName: String?,
        val productId: String?,
        val connected: Boolean,
        val connecting: Boolean,
        val reconnectPending: Boolean,
    )

    // 进程级共享基础设施与多会话表
    private val sessions = ConcurrentHashMap<String, PodSession>()
    private val modeSwitches = AudioModeSwitches()
    private val nextAudioLink = AtomicInteger()

    fun clearAudioSwitch(device: BluetoothDevice, observedAt: Long? = null) {
        val mac = RfcommSessionRouter.normalizeMac(device.address)
        if (observedAt == null) modeSwitches.clear(mac) else modeSwitches.clearForCover(mac, observedAt)
    }
    @Volatile
    private var activeAddress: String? = null
    private val packetFactory = OpoPacketFactory()
    private val protocolRegistry = ProtocolRegistry()

    @Volatile
    private var mContext: Context? = null
    private lateinit var mPrefs: SharedPreferences
    private val receiverLock = Any()
    private var receiverRegistered = false
    private var routeScanStarted = false
    private var scanToken: MediaRouter2.ScanToken? = null
    var routes: List<MediaRoute2Info> = listOf()
    @Volatile
    private var mediaRouter: MediaRouter2? = null

    @Volatile
    private var appUiActive = false
    @Volatile
    private var appUiActiveUntilMs = 0L
    @Volatile
    private var connectionPopupUpdatesUntilMs = 0L

    private val broadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val safeIntent = intent ?: return
            if (!OppoPodsAction.acceptsControl(safeIntent.action, sentFromPackage, BuildConfig.APPLICATION_ID)) {
                Log.w(TAG, "Rejected control without trusted sender identity")
                return
            }
            handleUIEvent(safeIntent, sentFromPackage, sentFromUid)
        }
    }

    private fun sessionFor(address: String?): PodSession? {
        val key = RfcommSessionRouter.normalizeMacOrNull(address) ?: return null
        return sessions[key]
    }

    private fun activeSession(): PodSession? {
        val key = activeAddress ?: return sessions.values.firstOrNull()
        return sessions[key] ?: sessions.values.firstOrNull()
    }

    private fun resolveTargetSession(intent: Intent): PodSession? =
        RfcommSessionRouter.resolveTarget(
            sessions = sessions,
            requestedAddress = intent.getStringExtra(EXTRA_ADDRESS),
            activeAddress = activeAddress,
        )

    private fun isCommandSupported(session: PodSession, cmd: Int): Boolean =
        protocolRegistry.isCommandSupported(session.address, cmd)

    // ---------------------------------------------------------------------
    // 统一状态广播（100% 携带规范化 address，并在已知时携带 product_id 与 device_name）
    // ---------------------------------------------------------------------

    private fun Intent.putSessionIdentityExtras(session: PodSession) {
        putExtra(EXTRA_ADDRESS, session.address)
        val name = session.deviceName()
        if (name.isNotBlank()) {
            putExtra(EXTRA_DEVICE_NAME, name)
        }
        session.currentProductId?.takeIf { it.isNotBlank() }?.let { pid ->
            putExtra(EXTRA_PRODUCT_ID, pid)
        }
    }

    private fun changeUIAncStatus(session: PodSession, status: Int) {
        if (status < 1 || status > 8) return
        sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_ANC_CHANGED) {
            putExtra("status", status)
        }
        sendExternalPodsStatusBroadcast(session, OppoPodsAction.ACTION_PODS_ANC_CHANGED) {
            putExtra("status", status)
        }
    }

    private fun changeUIBatteryStatus(session: PodSession, status: BatteryParams) {
        sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_BATTERY_CHANGED, forConnectionPopup = true) {
            putExtra("status", status)
            putBatteryExtras(status)
        }
        sendExternalPodsStatusBroadcast(session, OppoPodsAction.ACTION_PODS_BATTERY_CHANGED) {
            putExtra("status", status)
            putBatteryExtras(status)
        }
    }

    private fun changeUIWearStatus(session: PodSession, status: WearStatus) {
        sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_WEAR_STATUS_CHANGED) {
            putWearStatusExtras(status)
        }
        sendExternalPodsStatusBroadcast(session, OppoPodsAction.ACTION_PODS_WEAR_STATUS_CHANGED) {
            putWearStatusExtras(status)
        }
    }

    private fun changeUIGameModeStatus(session: PodSession, enabled: Boolean) {
        sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_GAME_MODE_CHANGED) {
            putExtra("enabled", enabled)
        }
        sendExternalPodsStatusBroadcast(session, OppoPodsAction.ACTION_PODS_GAME_MODE_CHANGED) {
            putExtra("enabled", enabled)
        }
    }

    private fun changeUITransparencyVocalEnhancementStatus(session: PodSession, enabled: Boolean) {
        sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_TRANSPARENCY_VOCAL_ENHANCEMENT_CHANGED) {
            putExtra("enabled", enabled)
        }
        sendExternalPodsStatusBroadcast(session, OppoPodsAction.ACTION_PODS_TRANSPARENCY_VOCAL_ENHANCEMENT_CHANGED) {
            putExtra("enabled", enabled)
        }
    }

    private fun changeUISpatialAudioStatus(session: PodSession, mode: Int) {
        session.spatialKnown = true
        sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_SPATIAL_AUDIO_CHANGED) {
            putExtra("mode", mode)
        }
    }

    private fun changeUIEqPreset(session: PodSession, presetId: Int) {
        val eqPresets = capabilitiesFor(session).eqPresets
        sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_EQ_PRESET_CHANGED) {
            putExtra("preset", presetId)
            putExtra("preset_ids", eqPresets.map { it.id }.toIntArray())
            putExtra("preset_names", eqPresets.map { it.name }.toTypedArray())
            putExtra(
                OppoPodsAction.EXTRA_EQ_ENTRIES_JSON,
                Json.encodeToString(ListSerializer(EqDevicePreset.serializer()), session.currentDeviceEqPresets),
            )
        }
    }

    private fun changeUISmartAncLevel(session: PodSession, ordinal: Int) {
        sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_SMART_ANC_LEVEL_CHANGED) {
            putExtra("ordinal", ordinal)
        }
    }

    private fun changeUIDualDeviceConnectionStatus(session: PodSession, enabled: Boolean) {
        sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_DUAL_DEVICE_CONNECTION_CHANGED) {
            putExtra("enabled", enabled)
        }
    }

    private fun changeUIHiResStatus(session: PodSession, enabled: Boolean) {
        sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_HI_RES_CHANGED) {
            putExtra("enabled", enabled)
        }
    }

    private fun changeUITier1State(session: PodSession, state: Tier1FeatureState = session.tier1State) {
        val stateJson = Json.encodeToString(Tier1FeatureState.serializer(), state)
        sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_TIER1_STATE_CHANGED) {
            putExtra(OppoPodsAction.EXTRA_TIER1_STATE_JSON, stateJson)
        }
        // 外部进程（如 MiLink 卡片）只需响铃等安全状态；源设备列表含其他终端 MAC/名称，必须脱敏。
        val redacted = state.copy(
            linkAudio = LinkAudioState(switches = state.linkAudio.switches.filterKeys { it == LinkAudio.WIND }),
            sourceDevices = emptyList(),
            preferredDevice = PreferredDeviceState(),
        )
        val redactedJson = Json.encodeToString(Tier1FeatureState.serializer(), redacted)
        sendExternalPodsStatusBroadcast(session, OppoPodsAction.ACTION_PODS_TIER1_STATE_CHANGED) {
            putExtra(OppoPodsAction.EXTRA_TIER1_STATE_JSON, redactedJson)
        }
    }

    private fun changeUISppYieldStatus(session: PodSession, yielded: Boolean) {
        sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_SPP_YIELD_CHANGED) {
            putExtra(OppoPodsAction.EXTRA_YIELDED, yielded)
        }
    }

    private fun replaySessionToUi(session: PodSession) {
        if (session.yieldedForHeytap && !session.link.parked) {
            sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_CONNECTED) {
                putExtra("artwork_color", session.artworkColor ?: -1)
            }
            changeUISppYieldStatus(session, true)
            return
        }
        val state = currentConnectionState(session)
        changeUIConnectionState(session, state)
        if (state != "connected") return
        // Bind the MAC before the associated values. Snapshot requests do not poll the buds.
        sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_CONNECTED) {
            putExtra("artwork_color", session.artworkColor ?: -1)
        }
        sendExternalPodsStatusBroadcast(session, OppoPodsAction.ACTION_PODS_CONNECTED)
        session.currentBatteryParams?.let { changeUIBatteryStatus(session, it) }
        changeUIWearStatus(session, session.currentWearStatus)
        changeUIAncStatus(session, session.currentAnc)
        changeUISmartAncLevel(session, session.currentSmartAncLevel)
        changeUIGameModeStatus(session, session.currentGameMode)
        changeUITransparencyVocalEnhancementStatus(session, session.currentTransparencyVocalEnhancement)
        if (session.spatialKnown) changeUISpatialAudioStatus(session, session.currentSpatialAudioMode)
        changeUIEqPreset(session, session.currentEqPreset)
        session.currentDualDeviceConnection?.let { changeUIDualDeviceConnectionStatus(session, it) }
        if (session.hiResStateKnown) changeUIHiResStatus(session, session.currentHiRes)
        changeUITier1State(session)
        changeUISppYieldStatus(session, session.yieldedForHeytap)
        session.calibrationEngine?.let { broadcastCalibrationState(session, it.state.value) }
    }

    private fun readySession(): PodSession? {
        return activeSession()?.takeIf { currentConnectionState(it) == "connected" }
            ?: sessions.values.firstOrNull { currentConnectionState(it) == "connected" }
    }

    // ---------------------------------------------------------------------
    // 控制广播入口（按 intent "address" 路由至对应 PodSession）
    // ---------------------------------------------------------------------

    fun handleUIEvent(intent: Intent, senderPackage: String? = null, senderUid: Int = -1) {
        when (intent.action) {
            OppoPodsAction.ACTION_PODS_UI_INIT -> {
                // MiLink needs the external snapshot but does not own the App UI lease.
                if (!intent.getBooleanExtra(OppoPodsAction.EXTRA_MILINK_SNAPSHOT, false)) markAppUiActive()
                Log.i(TAG, "UI Init")
                val requestedAddress = intent.getStringExtra(EXTRA_ADDRESS)
                // A device may have connected while the App was paused. Refresh list
                // membership even when one card explicitly owns the detailed snapshot.
                val primary = if (!requestedAddress.isNullOrBlank()) sessionFor(requestedAddress)
                    else readySession() ?: activeSession()
                primary?.let(::replaySessionToUi)
                for (other in sessions.values) {
                    if (other === primary) continue
                    if (other.yieldedForHeytap && !other.link.parked) {
                        replaySessionToUi(other)
                        continue
                    }
                    if (currentConnectionState(other) != "connected") continue
                    sendAppStatusBroadcast(other, OppoPodsAction.ACTION_PODS_CONNECTED) {
                        putExtra("artwork_color", other.artworkColor ?: -1)
                    }
                    if (other.hiResStateKnown) changeUIHiResStatus(other, other.currentHiRes)
                }
            }
            OppoPodsAction.ACTION_PODS_UI_CLOSED -> {
                appUiActive = false
                appUiActiveUntilMs = 0L
                Log.i(TAG, "UI Closed")
            }
            OppoPodsAction.ACTION_CALIBRATION_COMMAND -> handleCalibrationCommand(intent)
            OppoPodsAction.ACTION_ANC_SELECT -> {
                val session = resolveTargetSession(intent) ?: return
                val status = intent.getIntExtra("status", 0)
                setANCMode(session, status)
            }
            OppoPodsAction.ACTION_REFRESH_STATUS -> {
                val requestedAddress = intent.getStringExtra(EXTRA_ADDRESS)
                val targets = if (requestedAddress.isNullOrBlank()) sessions.values
                    else listOfNotNull(sessionFor(requestedAddress))
                for (session in targets) {
                    if (session.yieldedForHeytap) {
                        changeUISppYieldStatus(session, true)
                    } else if (session.socket != null && session.link.allowRefresh(SystemClock.elapsedRealtime())) {
                        queryStatusForSession(session, immediateReconnect = false)
                    }
                }
            }
            OppoPodsAction.ACTION_HEYTAP_SPP_YIELD_SET -> {
                val session = resolveTargetSession(intent) ?: return
                val yielded = intent.getBooleanExtra(OppoPodsAction.EXTRA_YIELDED, false)
                val reason = intent.getStringExtra("reason") ?: "ui"
                setSppYieldForHeytap(session, yielded, reason)
            }
            OppoPodsAction.ACTION_GAME_MODE_SET -> {
                val session = resolveTargetSession(intent) ?: return
                val enabled = intent.getBooleanExtra("enabled", false)
                setGameMode(session, enabled)
            }
            OppoPodsAction.ACTION_AUTO_GAME_MODE_CHANGED -> {
                val requestedAddress = intent.getStringExtra(EXTRA_ADDRESS)
                val targets = if (!requestedAddress.isNullOrBlank()) {
                    listOfNotNull(sessionFor(requestedAddress))
                } else {
                    sessions.values.toList()
                }
                for (session in targets) {
                    val enabled = intent.getBooleanExtra("enabled", session.autoGameModeEnabled)
                    session.autoGameModeEnabled = enabled
                    Log.d(TAG, "Auto game mode synced (${session.address}): $enabled")
                    if (enabled) {
                        scheduleAutoGameModeOnConnect(session, waitForProductId = session.currentProductId == null)
                    } else {
                        session.autoGameModeJob?.cancel()
                    }
                }
            }
            OppoPodsAction.ACTION_TRANSPARENCY_VOCAL_ENHANCEMENT_SET -> {
                val session = resolveTargetSession(intent) ?: return
                val enabled = intent.getBooleanExtra("enabled", false)
                setTransparencyVocalEnhancement(session, enabled)
            }
            OppoPodsAction.ACTION_SPATIAL_AUDIO_SET -> {
                val session = resolveTargetSession(intent) ?: return
                val mode = intent.getIntExtra("mode", SpatialAudioMode.OFF)
                val confirmed = senderPackage == BuildConfig.APPLICATION_ID &&
                    intent.getBooleanExtra(OppoPodsAction.EXTRA_CONFIRM_HI_RES_SWITCH, false)
                setSpatialAudioMode(session, mode, confirmed, senderPackage)
            }
            OppoPodsAction.ACTION_EQ_PRESET_SET -> {
                val session = resolveTargetSession(intent) ?: return
                val preset = intent.getIntExtra("preset", -1)
                if (preset >= 0) setEqPreset(session, preset)
            }
            OppoPodsAction.ACTION_EQ_PRESET_SAVE -> {
                val session = resolveTargetSession(intent) ?: return
                saveEqPreset(
                    session = session,
                    original = intent.getStringExtra(OppoPodsAction.EXTRA_EQ_ENTRIES_JSON)?.let {
                        runCatching { Json.decodeFromString(EqDevicePreset.serializer(), it) }.getOrNull()
                    },
                    id = intent.getIntExtra("id", 0),
                    name = intent.getStringExtra("name").orEmpty(),
                    frequencies = intent.getIntegerArrayListExtra("frequencies")?.toList().orEmpty(),
                    gains = intent.getIntegerArrayListExtra("gains")?.toList().orEmpty(),
                    minValue = intent.getIntExtra("min_value", -6),
                    maxValue = intent.getIntExtra("max_value", 6),
                )
            }
            OppoPodsAction.ACTION_EQ_PRESET_DELETE -> {
                val session = resolveTargetSession(intent) ?: return
                val entries = runCatching {
                    Json.decodeFromString(
                        ListSerializer(EqDevicePreset.serializer()),
                        intent.getStringExtra(OppoPodsAction.EXTRA_EQ_ENTRIES_JSON).orEmpty(),
                    )
                }.getOrDefault(emptyList())
                entries.firstOrNull()?.let { deleteEqPreset(session, it) }
            }
            OppoPodsAction.ACTION_DUAL_DEVICE_CONNECTION_SET -> {
                val session = resolveTargetSession(intent) ?: return
                val enabled = intent.getBooleanExtra("enabled", false)
                setDualDeviceConnection(session, enabled)
            }
            OppoPodsAction.ACTION_HI_RES_SET -> {
                val session = resolveTargetSession(intent) ?: return
                val enabled = intent.getBooleanExtra("enabled", false)
                setHiRes(session, enabled)
            }
            ACTION_HIRES_CODEC_RESULT -> {
                val bluetoothUid = runCatching {
                    mContext?.packageManager?.getPackageUid("com.android.bluetooth", 0)
                }.getOrNull()
                if (senderPackage == "com.android.bluetooth" || senderUid == bluetoothUid) {
                    handleHiResCodecResult(intent)
                }
            }
            OppoPodsAction.ACTION_CYCLE_ANC -> {
                val session = resolveTargetSession(intent) ?: return
                cycleAnc(session)
            }
            OppoPodsAction.ACTION_CONFIG_CHANGED -> {
                if (::mPrefs.isInitialized) {
                    ConfigManager.refreshFromPrefs(mPrefs)
                }
                Log.d(TAG, "Config synced")
                for (session in sessions.values) {
                    if (!ConfigManager.current().autoSwitchAudioOutput) {
                        session.wearRestore.clear()
                        session.wearRoute.reset()
                    }
                    val caps = capabilitiesFor(session)
                    if (caps.ancSupported && !caps.adaptiveSupported && session.currentAnc == 4) {
                        setANCMode(session, 2)
                    }
                }
            }
            OppoPodsAction.ACTION_RFCOMM_LOG_CONNECT -> {
                if (!RfcommLog.isEnabled()) {
                    RfcommLog.setEnabled(true, mContext)
                }
            }
            OppoPodsAction.ACTION_RFCOMM_LOG_DISCONNECT -> {
                RfcommLog.setEnabled(false)
            }
            OppoPodsAction.ACTION_RFCOMM_LOG_CLEAR -> {
                RfcommLog.clear()
            }
            OppoPodsAction.ACTION_RFCOMM_DEBUG_SEND -> {
                val session = resolveTargetSession(intent) ?: return
                val hex = intent.getStringExtra("hex").orEmpty()
                sendDebugHex(session, hex)
            }
            OppoPodsAction.ACTION_TIER1_KEY_FUNCTIONS_SET -> {
                val session = resolveTargetSession(intent) ?: return
                handleTier1KeyFunctionsSet(session, intent)
            }
            OppoPodsAction.ACTION_TIER1_ANC_CYCLE_SET -> {
                val session = resolveTargetSession(intent) ?: return
                val type = intent.getIntExtra(OppoPodsAction.EXTRA_ANC_CYCLE_TYPE, 1)
                val mask = intent.getIntExtra(OppoPodsAction.EXTRA_ANC_CYCLE_MASK, 0)
                setTier1AncCycle(session, type, mask)
            }
            OppoPodsAction.ACTION_TIER1_FIND_DEVICE_SET -> {
                val session = resolveTargetSession(intent) ?: return
                val ringing = intent.getBooleanExtra(OppoPodsAction.EXTRA_FIND_DEVICE_RINGING, false)
                setTier1FindDevice(session, ringing)
            }
            OppoPodsAction.ACTION_TIER1_PERSONAL_NOISE_ACTION -> {
                val session = resolveTargetSession(intent) ?: return
                val action = intent.getIntExtra(OppoPodsAction.EXTRA_PERSONAL_NOISE_ACTION, 0)
                performTier1PersonalNoiseAction(session, action)
            }
            OppoPodsAction.ACTION_TIER1_FEATURE_SWITCH_SET -> {
                val session = resolveTargetSession(intent) ?: return
                val fid = intent.getIntExtra(OppoPodsAction.EXTRA_FEATURE_ID, -1)
                val enabled = intent.getBooleanExtra(OppoPodsAction.EXTRA_FEATURE_ENABLED, false)
                if (fid >= 0) setTier1FeatureSwitch(session, fid, enabled)
            }
            OppoPodsAction.ACTION_TIER1_SMART_CALL_SET -> {
                val session = resolveTargetSession(intent) ?: return
                val enabled = intent.getBooleanExtra(OppoPodsAction.EXTRA_FEATURE_ENABLED, false)
                setTier1SmartCall(session, enabled)
            }
            OppoPodsAction.ACTION_LINK_WIND_SET -> {
                val session = sessionFor(intent.getStringExtra(EXTRA_ADDRESS)) ?: return
                if (!intent.hasExtra(OppoPodsAction.EXTRA_FEATURE_ENABLED)) return
                setTier1FeatureSwitch(session, LinkAudio.WIND,
                    intent.getBooleanExtra(OppoPodsAction.EXTRA_FEATURE_ENABLED, false))
            }
            OppoPodsAction.ACTION_LINK_SOUND_SET -> {
                val target = intent.getStringExtra(EXTRA_ADDRESS)?.takeIf { it.isNotBlank() } ?: return
                val session = sessionFor(target) ?: return
                setLinkSound(session, intent.getIntExtra(OppoPodsAction.EXTRA_LINK_BAND, -1),
                    intent.getIntExtra(OppoPodsAction.EXTRA_BASS_VALUE, Int.MIN_VALUE))
            }
            OppoPodsAction.ACTION_TIER1_BASS_ENGINE_SET -> {
                val session = resolveTargetSession(intent) ?: return
                val min = intent.getIntExtra(OppoPodsAction.EXTRA_BASS_MIN, session.tier1State.bassEngine.minValue)
                val max = intent.getIntExtra(OppoPodsAction.EXTRA_BASS_MAX, session.tier1State.bassEngine.maxValue)
                val value = intent.getIntExtra(OppoPodsAction.EXTRA_BASS_VALUE, 0)
                setTier1BassEngine(session, min, max, value)
            }
            OppoPodsAction.ACTION_TIER1_PROMPT_VOLUME_SET -> {
                val session = resolveTargetSession(intent) ?: return
                val vol = intent.getIntExtra(OppoPodsAction.EXTRA_PROMPT_VOLUME, -1)
                if (vol >= 0) setTier1PromptVolume(session, vol)
            }
            OppoPodsAction.ACTION_TIER1_TAP_LEVEL_SET -> {
                val session = resolveTargetSession(intent) ?: return
                val level = intent.getIntExtra(OppoPodsAction.EXTRA_TAP_LEVEL, -1)
                if (level >= 1) setTier1TapLevel(session, level)
            }
            OppoPodsAction.ACTION_TIER1_GAME_SOUND_SET -> {
                val session = resolveTargetSession(intent) ?: return
                val type = intent.getIntExtra(OppoPodsAction.EXTRA_GAME_SOUND_TYPE, -1)
                if (type >= 0) setTier1GameSound(session, type)
            }
            OppoPodsAction.ACTION_TIER1_CAMERA_SHUTTER_SET -> {
                val session = resolveTargetSession(intent) ?: return
                val enabled = intent.getBooleanExtra(OppoPodsAction.EXTRA_FEATURE_ENABLED, false)
                setCameraShutterArmed(session, enabled)
            }
            OppoPodsAction.ACTION_TIER1_SOURCE_DEVICES_QUERY -> {
                val session = resolveTargetSession(intent) ?: return
                CoroutineScope(Dispatchers.IO).launch {
                    val caps = capabilitiesFor(session).tier1
                    if (caps.multiDeviceListSupported) {
                        sendOpoCommand(session, OpoCmd.QUERY_MULTI_CONNECT_DEVICES, requestReason = "source devices query")
                    }
                    if (DeviceControlPolicy.canPrioritize(caps, session.tier1State)) {
                        sendOpoCommand(session, OpoCmd.QUERY_PRIORITY_DEVICE, byteArrayOf(0x02), "preferred device query")
                    }
                }
            }
            OppoPodsAction.ACTION_TIER1_MULTI_CONNECT -> {
                val session = resolveTargetSession(intent) ?: return
                val operation = intent.getIntExtra(OppoPodsAction.EXTRA_MULTI_CONNECT_OPERATION, 0)
                val targetDeviceMac = intent.getStringExtra(OppoPodsAction.EXTRA_DEVICE_ADDRESS).orEmpty()
                if (operation in 1..3 && targetDeviceMac.isNotBlank()) {
                    operateMultiConnect(session, operation, targetDeviceMac)
                }
            }
            OppoPodsAction.ACTION_TIER1_PREFERRED_DEVICE_SET -> {
                val session = resolveTargetSession(intent) ?: return
                val targetDeviceMac = intent.getStringExtra(OppoPodsAction.EXTRA_DEVICE_ADDRESS)
                setPreferredDevice(session, targetDeviceMac?.takeIf { it.isNotBlank() })
            }
            OppoPodsAction.ACTION_TIER1_AUTO_SWITCH_SET -> {
                val session = resolveTargetSession(intent) ?: return
                val enabled = intent.getBooleanExtra(OppoPodsAction.EXTRA_FEATURE_ENABLED, false)
                setAutoSwitchLink(session, enabled)
            }
            OppoPodsAction.ACTION_TIER1_HEAD_MOTION_SET -> {
                val session = resolveTargetSession(intent) ?: return
                val type = intent.getIntExtra(OppoPodsAction.EXTRA_HEAD_MOTION_TYPE, -1)
                if (type in 0..1) setHeadMotionType(session, type)
            }
            OppoPodsAction.ACTION_TIER1_FIRMWARE_QUERY -> {
                val session = resolveTargetSession(intent) ?: return
                CoroutineScope(Dispatchers.IO).launch {
                    sendOpoCommand(session, OpoCmd.QUERY_FIRMWARE, requestReason = "firmware query")
                }
            }
            OppoPodsAction.ACTION_PODS_ALIAS_SET -> {
                val session = resolveTargetSession(intent) ?: return
                val alias = intent.getStringExtra(OppoPodsAction.EXTRA_ALIAS).orEmpty()
                setDeviceAlias(session, alias)
            }
        }
    }

    // ---------------------------------------------------------------------
    // 状态快照查询（支持全局 activeAddress 与指定 MAC 查询）
    // ---------------------------------------------------------------------

    fun currentStatusSnapshot(): StatusSnapshot {
        val session = activeSession()
        return if (session != null) {
            snapshotFor(session)
        } else {
            StatusSnapshot(
                battery = null,
                anc = 1,
                transparencyVocalEnhancement = false,
                address = null,
                deviceName = null,
                productId = null,
                connected = false,
                connecting = false,
                reconnectPending = false,
            )
        }
    }

    fun statusSnapshotFor(address: String?): StatusSnapshot? {
        val session = sessionFor(address) ?: return null
        return snapshotFor(session)
    }

    private fun snapshotFor(session: PodSession): StatusSnapshot {
        return StatusSnapshot(
            battery = session.currentBatteryParams,
            anc = session.currentAnc,
            transparencyVocalEnhancement = session.currentTransparencyVocalEnhancement,
            address = session.address,
            deviceName = session.deviceName().takeIf { it.isNotEmpty() },
            productId = session.currentProductId,
            connected = currentConnectionState(session) == "connected",
            connecting = session.connectionJob?.isActive == true,
            reconnectPending = session.reconnectPending,
        )
    }

    private fun currentConnectionState(session: PodSession): String {
        val socket = session.socket
        return session.link.connectionState(
            tracked = session.isConnected && sessions[session.address] === session,
            hasBatteryOnSocket = socket != null && socket === session.socketWithBattery,
            pending = session.connectionJob?.isActive == true || session.reconnectPending || socket != null,
        )
    }

    private fun changeUIConnectionState(session: PodSession, state: String) {
        sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_CONNECTION_STATE_CHANGED) {
            putExtra("state", state)
        }
    }

    private fun sendAppStatusBroadcast(
        session: PodSession,
        action: String,
        forConnectionPopup: Boolean = false,
        fill: Intent.() -> Unit = {},
    ) {
        val ctx = mContext ?: return
        val popupNeedsUpdates = forConnectionPopup && SystemClock.elapsedRealtime() < connectionPopupUpdatesUntilMs
        if (!isAppUiActive() && !popupNeedsUpdates) return
        Intent(action).apply {
            putSessionIdentityExtras(session)
            fill()
            this.`package` = BuildConfig.APPLICATION_ID
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            ctx.sendBroadcast(this)
        }
    }

    private fun isAppUiActive(): Boolean {
        if (!appUiActive) return false
        if (SystemClock.elapsedRealtime() <= appUiActiveUntilMs) return true
        appUiActive = false
        appUiActiveUntilMs = 0L
        Log.d(TAG, "app UI active timeout, stop app status broadcasts")
        return false
    }

    private fun markAppUiActive() {
        appUiActive = true
        appUiActiveUntilMs = SystemClock.elapsedRealtime() + APP_UI_ACTIVE_TIMEOUT_MS
    }

    fun miuiRefreshPayload(battery: BatteryParams?, anc: Int, transparencyVocalEnhancement: Boolean = false): String {
        val values = MutableList(16) { "" }
        values[0] = miuiBatteryValue(battery?.left)
        values[1] = miuiBatteryValue(battery?.right)
        values[2] = miuiBatteryValue(battery?.case)
        values[7] = miuiAncLevel(anc, transparencyVocalEnhancement)
        values[8] = "true"
        values[11] = "00"
        values[13] = "00"
        values[14] = "00"
        return values.joinToString(",")
    }

    private fun miuiBatteryValue(params: PodParams?): String {
        if (params?.isConnected != true) return "255"
        val value = params.battery.coerceIn(0, 100)
        return (if (params.isCharging) value or 128 else value).toString()
    }

    private fun miuiAncLevel(anc: Int, transparencyVocalEnhancement: Boolean): String {
        // MIUI binder 降噪档位码：0103=智能, 0101=轻度, 0100=中度, 0102=深度, 0201=通透人声增强
        return when (anc) {
            5 -> "0103"
            6 -> "0101"
            7 -> "0100"
            8 -> "0102"
            3 -> if (transparencyVocalEnhancement) "0201" else "0200"
            else -> "0000"
        }
    }

    // ---------------------------------------------------------------------
    // 电量、佩戴、盒盖与音频输出联动（全量按 PodSession 隔离）
    // ---------------------------------------------------------------------

    @OptIn(ExperimentalStdlibApi::class)
    private fun handleBatteryChanged(
        session: PodSession,
        activeSocket: BluetoothSocket,
        result: BatteryParser.BatteryResult,
    ): Unit = synchronized(session) {
        if (session.link.parked || session.socket !== activeSocket ||
            !session.isConnected || sessions[session.address] !== session
        ) return
        val left = PodParams(
            result.left?.level ?: 0,
            result.left?.isCharging == true,
            result.left != null,
            0,
        )
        val right = PodParams(
            result.right?.level ?: 0,
            result.right?.isCharging == true,
            result.right != null,
            0,
        )
        val case = if (result.case != null) {
            session.lastKnownCaseBattery = result.case.level
            session.lastKnownCaseCharging = result.case.isCharging
            PodParams(
                result.case.level,
                result.case.isCharging,
                true,
                0,
            )
        } else {
            PodParams(
                session.lastKnownCaseBattery,
                session.lastKnownCaseCharging,
                false,
                0,
            )
        }

        Log.v(TAG, "[${session.address}] batt left=${left.battery} right=${right.battery} case=${case.battery}")

        val shouldShowToast = !session.mShowedConnectedToast && !session.isCaseCoverClosed
        if (shouldShowToast) {
            val hasValidData = (left.isConnected && left.battery > 0) ||
                (right.isConnected && right.battery > 0)
            if (!hasValidData) return
        }

        val batteryParams = BatteryParams(left, right, case)
        session.currentBatteryParams = batteryParams

        if (session.socketWithBattery !== activeSocket) {
            session.socketWithBattery = activeSocket
            session.link.ready(SystemClock.elapsedRealtime())
            changeUIConnectionState(session, "connected")
            sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_CONNECTED) {
                putExtra("artwork_color", session.artworkColor ?: -1)
            }
        }
        val context = mContext
        if (shouldShowToast && context != null) {
            sendExternalPodsStatusBroadcast(session, OppoPodsAction.ACTION_PODS_CONNECTED)
            if (modeSwitches.consumeReconnect(session.address, SystemClock.elapsedRealtime(), session.audioLink)) {
                Log.i(TAG, "Audio mode reconnect: suppress connection popup")
            } else {
                showConnectionPopup(session, batteryParams)
                if (shouldShowIsland(ConfigManager.ISLAND_SHOW_TIMING_CONNECTED)) {
                    MiuiStrongToastUtil.showPodsBatteryToastByMiuiBt(context, batteryParams, session.device)
                }
            }
            session.pendingCaseReopenMs = 0L
            session.mShowedConnectedToast = true
        }
        if (!session.isCaseCoverClosed && context != null) {
            MiuiStrongToastUtil.showPodsNotificationByMiuiBt(context, batteryParams, session.device)
        }
        changeUIBatteryStatus(session, batteryParams)

        session.lastTempBatt = if (left.isConnected && right.isConnected) {
            minOf(left.battery, right.battery)
        } else if (left.isConnected) {
            left.battery
        } else if (right.isConnected) {
            right.battery
        } else {
            SystemApisUtils.BATTERY_LEVEL_UNKNOWN
        }

        setRegularBatteryLevel(session, session.lastTempBatt)
    }

    private val routeCallback = object : MediaRouter2.RouteCallback() {
        override fun onRoutesUpdated(routes: List<MediaRoute2Info>) {
            Log.v(TAG, "routes updated: $routes")
            this@RfcommController.routes = routes
        }
    }

    private val controllerCallback = object : MediaRouter2.ControllerCallback() {
        override fun onControllerUpdated(controller: MediaRouter2.RoutingController) {
            if (controller != mediaRouter?.systemController) return
            val selected = controller.selectedRoutes.singleOrNull()
            for (session in sessions.values) {
                if (session.wearRestore.observe(selected?.id)) {
                    Log.i(TAG, "Wear route restore cancelled after output change type=${selected?.type}")
                }
            }
        }
    }

    private fun startRoutesScan() {
        val router = mediaRouter ?: return
        if (routeScanStarted) return
        val executor = Executor { task ->
            CoroutineScope(Dispatchers.IO).launch { task?.run() }
        }
        val preferredFeature = listOf(MediaRoute2Info.FEATURE_LIVE_AUDIO, MediaRoute2Info.FEATURE_LIVE_VIDEO)
        router.registerRouteCallback(executor, routeCallback, RouteDiscoveryPreference.Builder(preferredFeature, true).build())
        router.registerControllerCallback(requireNotNull(mContext).mainExecutor, controllerCallback)
        scanToken = router.requestScan(MediaRouter2.ScanRequest.Builder().build())
        routeScanStarted = true
    }

    private fun stopRoutesScan() {
        val router = mediaRouter ?: return
        scanToken?.let { router.cancelScanRequest(it) }
        scanToken = null
        if (routeScanStarted) {
            runCatching { router.unregisterControllerCallback(controllerCallback) }
            runCatching { router.unregisterRouteCallback(routeCallback) }
            routeScanStarted = false
        }
    }

    private fun wearEvidence(session: PodSession, status: WearStatus): WearStatus {
        if (session.socket == null || session.socketWithBattery !== session.socket) return status
        val battery = session.currentBatteryParams ?: return status
        return WearRoutePolicy.withCharging(status, battery.left?.isCharging == true, battery.right?.isCharging == true)
    }

    private fun updateWearAudioOutput(session: PodSession, current: WearStatus) {
        if ((session.tier1State.findDeviceRinging || session.tier1State.findDeviceStarting) &&
            (current.left == WearState.WEARING || current.right == WearState.WEARING)
        ) {
            setTier1FindDevice(session, false)
        }
        if (!ConfigManager.current().autoSwitchAudioOutput) return
        val evidence = wearEvidence(session, current)
        val transition = session.wearRoute.update(evidence)
        Log.i(TAG, "Wear route L=${evidence.left} R=${evidence.right} closed=${current.boxCoverClosed} target=$transition")
        if (transition == null) return
        val wearing = transition == WearRoutePolicy.Target.HEADSET

        val context = mContext ?: return
        val router = mediaRouter ?: return
        val activeSocket = session.socket ?: return
        val revision = session.wearRoute.revision
        // Let brief fit-sensor bounces settle before transferring private media to the speaker.
        val action = Runnable execute@{
            if (session.wearRoute.revision != revision || session.socket !== activeSocket || sessions[session.address] !== session ||
                !ConfigManager.current().autoSwitchAudioOutput || session.wearRoute.current(wearEvidence(session, session.currentWearStatus)) != transition ||
                isPhoneCallActive()
            ) return@execute
            runCatching {
                val controller = router.systemController
                val selected = controller.selectedRoutes.singleOrNull() ?: return@execute
                val systemRoutes = (controller.transferableRoutes + router.routes)
                    .filter { it.isSystemRoute }
                    .distinctBy { it.id }
                Log.i(TAG, "Wear route selected=${selected.type} candidates=${systemRoutes.map { it.type }}")
                if (wearing) {
                    val original = session.wearRestore.consume(selected.id) ?: return@execute
                    if (selected.type == MediaRoute2Info.TYPE_BUILTIN_SPEAKER && selected.id != original) {
                        val headset = systemRoutes.firstOrNull { it.id == original }
                            ?: findWearHeadsetRoute(session, systemRoutes)
                            ?: return@execute
                        Log.i(TAG, "Wear route returning to headset")
                        router.transferTo(headset)
                    }
                } else {
                    val headset = findWearHeadsetRoute(session, systemRoutes + selected) ?: return@execute
                    if (selected.id != headset.id) return@execute
                    val speaker = systemRoutes.firstOrNull { it.type == MediaRoute2Info.TYPE_BUILTIN_SPEAKER }
                        ?: return@execute
                    Log.i(TAG, "Wear route switching to speaker")
                    router.transferTo(speaker)
                    session.wearRestore.remember(headset.id, speaker.id)
                }
            }.onFailure { Log.w(TAG, "Unable to switch media output for wear status (${session.address}): ${it.message}") }
        }
        if (wearing) context.mainExecutor.execute(action)
        else android.os.Handler(context.mainLooper).postDelayed(action, 700L)
    }

    private fun findWearHeadsetRoute(session: PodSession, routes: List<MediaRoute2Info>): MediaRoute2Info? {
        val headsetRoutes = routes.filter {
            it.isSystemRoute && it.type in setOf(
                MediaRoute2Info.TYPE_BLUETOOTH_A2DP,
                MediaRoute2Info.TYPE_BLE_HEADSET,
                MediaRoute2Info.TYPE_HEARING_AID,
            )
        }.distinctBy { it.id }
        val byAddress = headsetRoutes.firstOrNull { route ->
            val address = runCatching { callMethod(route, "getAddress") as? String }.getOrNull()
            address.equals(session.address, ignoreCase = true) ||
                (address != null && route.type == MediaRoute2Info.TYPE_BLE_HEADSET &&
                    HeadsetStateDispatcher.isLeRoute(address, session.address)) ||
                (address.isNullOrBlank() && route.id.substringAfterLast("SystemMediaRoute2Provider:", "")
                    .equals(session.address, ignoreCase = true))
        }
        if (byAddress != null) return byAddress
        val names = listOfNotNull(runCatching { session.device.alias }.getOrNull(), session.deviceName())
            .filter { it.isNotBlank() }
        // A visible address always overrides a name match, including a same-model pair.
        return headsetRoutes.singleOrNull { route ->
            route.name.toString() in names
        }?.takeIf { route ->
            (runCatching { callMethod(route, "getAddress") as? String }.getOrNull()).isNullOrBlank()
        }
    }

    // ---------------------------------------------------------------------
    // 会话生命周期（多 MAC 并发连接 / 独立重连 / 精准断连）
    // ---------------------------------------------------------------------

    // Include reconnecting sessions so a temporary codec restart does not clear the UI.
    internal fun trackedAddresses(): List<String> = sessions.values
        .filter { it.isConnected && !it.link.parked }
        .map { it.address }

    fun isTrackingPod(device: BluetoothDevice? = null): Boolean {
        if (device == null) {
            return sessions.values.any { it.isConnected }
        }
        return sessionFor(device.address)?.isConnected == true
    }

    internal fun dualBlocksLe(address: String): Boolean {
        val session = sessionFor(address) ?: return false
        return synchronized(session) {
            val dual = session.currentDualDeviceConnection
            QuickLeAudio.blocksLe(
                dual, dual == null && capabilitiesFor(session).dualDeviceSupported,
                session.controls.pending(GameModeFeature.DUAL_DEVICE_CONNECTION) ||
                    session.controls.pending(DeviceControlPolicy.MANAGEMENT),
            )
        }
    }

    fun isStartingAudio(device: BluetoothDevice): Boolean {
        val session = sessionFor(device.address) ?: return false
        return session.isConnected && !session.link.parked && !session.yieldedForHeytap &&
            session.audioStartup.inStartupWindow(SystemClock.elapsedRealtime())
    }

    // Discovery only calls this for a profile that Android reports as connected.
    // Coalesce the three profile callbacks and leave a closed case or HeyMelody alone.
    fun recoverActiveProfile(device: BluetoothDevice) {
        val session = sessionFor(device.address) ?: return
        synchronized(session) {
            if (!session.isConnected || session.socket != null || session.connectionJob?.isActive == true ||
                session.link.parked || session.yieldedForHeytap ||
                (session.reconnectJob?.isActive == true && !session.link.backingOff)
            ) return
            val now = SystemClock.elapsedRealtime()
            if (session.lastProfileRecovery?.let { now - it < 30_000L } == true) return
            session.lastProfileRecovery = now
            reconnectNowForRequest(session, "connected audio profile")
        }
    }

    fun notifyBleCaseClosed(device: BluetoothDevice, observedAt: Long, reply: android.os.ResultReceiver?) {
        val session = sessionFor(device.address) ?: run {
            clearAudioSwitch(device, observedAt)
            reply?.send(0, null)
            return
        }
        val live = session.socket
        if (reply == null || live == null || live !== session.socketWithBattery || session.link.parked ||
            session.link.earbudOutside(session.currentWearStatus)
        ) {
            handleWearStatusUpdate(session, WearStatus(boxCoverClosed = true), bleObservedAt = observedAt)
            reply?.send(0, null)
            return
        }

        // A delayed 0x60 advertisement may follow a real reopen. Ask the live
        // control channel before dismissing a visible window or parking this link.
        val query = packetFactory.create(session.address, CalibrationProtocol.CMD_WEAR_STATUS, byteArrayOf())
        val check = query.seq to CompletableDeferred<Boolean>()
        synchronized(session) {
            session.lidCheck?.second?.cancel()
            session.lidCheck = check
        }
        CoroutineScope(Dispatchers.IO).launch {
            val open = try {
                withTimeoutOrNull(260L) {
                    delay(60L)
                    if (session.lidCheck !== check || session.socket !== live || session.link.parked) return@withTimeoutOrNull false
                    writeOpoPacket(session, live, query)
                    check.second.await()
                } == true
            } catch (_: IOException) {
                false
            } catch (_: kotlinx.coroutines.CancellationException) {
                false
            }
            synchronized(session) {
                if (session.lidCheck !== check) return@synchronized
                session.lidCheck = null
                if (session.socket !== live || !session.isConnected || session.link.parked) return@synchronized
                if (open) {
                    Log.i(TAG, "RFCOMM cover open, ignoring stale BLE close")
                    session.link.recordCoverReport(SystemClock.elapsedRealtime())
                    reply.send(1, null)
                } else {
                    handleWearStatusUpdate(session, WearStatus(boxCoverClosed = true), bleObservedAt = observedAt)
                    reply.send(0, null)
                }
            }
        }
    }

    fun notifyTransportReady(device: BluetoothDevice, source: String, observedAt: Long? = null) {
        val session = sessionFor(device.address) ?: return
        if (!session.isConnected || session.yieldedForHeytap) return
        if (source == "ble_hint" && observedAt != null) {
            handleWearStatusUpdate(session, WearStatus(boxCoverClosed = false), bleObservedAt = observedAt)
            if (session.link.backingOff && session.socket == null) {
                reconnectNowForRequest(session, "case opened during backoff")
            }
            return
        }
        session.audioStartup.transportReady()
        if (source == "acl_connected" && session.link.canRecoverOnNewAcl(SystemClock.elapsedRealtime())) {
            handleWearStatusUpdate(session, WearStatus(boxCoverClosed = false), inferredOpen = true)
        }
        scheduleAudioFallback(session)
        if (session.connectionJob?.isActive != true) reconnectNowForRequest(session, "transport_$source")
    }

    @Synchronized
    fun connectPod(
        context: Context,
        device: BluetoothDevice,
        prefs: SharedPreferences,
        appRequested: Boolean = false,
        explicitRequest: Boolean = false,
        bleOpenedAt: Long? = null,
    ) {
        val mac = RfcommSessionRouter.normalizeMac(device.address)
        mContext = context
        mPrefs = prefs
        MediaControl.mContext = context
        if (mediaRouter == null) {
            mediaRouter = MediaRouter2.getInstance(context)
        }
        startRoutesScan()
        registerBroadcastReceiverIfNeeded(context)

        if (appRequested) markAppUiActive()
        sessions[mac]?.let { existing ->
            // ACL, profile discovery and the App can all report the same connection.
            if (appRequested && currentConnectionState(existing) == "connected") {
                activeAddress = mac
                replaySessionToUi(existing)
            } else if (explicitRequest) {
                if (existing.link.canRecoverOnNewAcl(SystemClock.elapsedRealtime())) {
                    handleWearStatusUpdate(existing, WearStatus(boxCoverClosed = false), inferredOpen = true)
                }
                reconnectNowForRequest(existing, "explicit connection request")
            }
            return
        }
        protocolRegistry.clear(mac)
        packetFactory.reset(mac)

        val session = PodSession(address = mac, device = device).apply {
            cachedDeviceName = device.name ?: ""
            artworkConnectedAt = System.currentTimeMillis()
            tier1State = Tier1FeatureState(
                cameraShutterArmed = advancedPrefs()
                    ?.getBoolean(advancedPrefKey(mac, PREF_CAMERA_SHUTTER_ARMED), false) == true,
                autoSwitchLinkEnabled = savedAutoSwitch(mac) == true,
                autoSwitchAcknowledged = savedAutoSwitch(mac)?.let { false },
            )
            isConnected = true
        }
        sessions[mac] = session
        activeAddress = mac

        ConfigManager.refreshFromPrefs(mPrefs)
        session.autoGameModeEnabled = ConfigManager.autoGameMode()
        session.gameModeFeatureId = capabilitiesFor(session).gameModeFeatureId
        val caps = capabilitiesFor(session)
        Log.d(TAG, "connectPod mac=$mac adaptive=${caps.adaptiveSupported} anc=${caps.ancSupported} autoGame=${session.autoGameModeEnabled}")
        changeUIConnectionState(session, "connecting")
        connectRfcomm(session, bleOpenedAt)
    }

    private fun registerBroadcastReceiverIfNeeded(context: Context) {
        synchronized(receiverLock) {
            if (receiverRegistered) return
            context.registerReceiver(broadcastReceiver, IntentFilter().apply {
                addAction(OppoPodsAction.ACTION_ANC_SELECT)
                addAction(OppoPodsAction.ACTION_CALIBRATION_COMMAND)
                addAction(OppoPodsAction.ACTION_PODS_UI_INIT)
                addAction(OppoPodsAction.ACTION_PODS_UI_CLOSED)
                addAction(OppoPodsAction.ACTION_REFRESH_STATUS)
                addAction(OppoPodsAction.ACTION_GAME_MODE_SET)
                addAction(OppoPodsAction.ACTION_AUTO_GAME_MODE_CHANGED)
                addAction(OppoPodsAction.ACTION_TRANSPARENCY_VOCAL_ENHANCEMENT_SET)
                addAction(OppoPodsAction.ACTION_SPATIAL_AUDIO_SET)
                addAction(OppoPodsAction.ACTION_EQ_PRESET_SET)
                addAction(OppoPodsAction.ACTION_EQ_PRESET_SAVE)
                addAction(OppoPodsAction.ACTION_EQ_PRESET_DELETE)
                addAction(OppoPodsAction.ACTION_DUAL_DEVICE_CONNECTION_SET)
                addAction(OppoPodsAction.ACTION_HI_RES_SET)
                addAction(ACTION_HIRES_CODEC_RESULT)
                addAction(OppoPodsAction.ACTION_CYCLE_ANC)
                addAction(OppoPodsAction.ACTION_CONFIG_CHANGED)
                addAction(OppoPodsAction.ACTION_RFCOMM_LOG_CONNECT)
                addAction(OppoPodsAction.ACTION_RFCOMM_LOG_DISCONNECT)
                addAction(OppoPodsAction.ACTION_RFCOMM_LOG_CLEAR)
                addAction(OppoPodsAction.ACTION_RFCOMM_DEBUG_SEND)
                addAction(OppoPodsAction.ACTION_TIER1_KEY_FUNCTIONS_SET)
                addAction(OppoPodsAction.ACTION_TIER1_ANC_CYCLE_SET)
                addAction(OppoPodsAction.ACTION_TIER1_FIND_DEVICE_SET)
                addAction(OppoPodsAction.ACTION_TIER1_PERSONAL_NOISE_ACTION)
                addAction(OppoPodsAction.ACTION_TIER1_FEATURE_SWITCH_SET)
                addAction(OppoPodsAction.ACTION_TIER1_SMART_CALL_SET)
                addAction(OppoPodsAction.ACTION_LINK_WIND_SET)
                addAction(OppoPodsAction.ACTION_LINK_SOUND_SET)
                addAction(OppoPodsAction.ACTION_TIER1_BASS_ENGINE_SET)
                addAction(OppoPodsAction.ACTION_TIER1_PROMPT_VOLUME_SET)
                addAction(OppoPodsAction.ACTION_TIER1_TAP_LEVEL_SET)
                addAction(OppoPodsAction.ACTION_TIER1_GAME_SOUND_SET)
                addAction(OppoPodsAction.ACTION_TIER1_CAMERA_SHUTTER_SET)
                addAction(OppoPodsAction.ACTION_TIER1_SOURCE_DEVICES_QUERY)
                addAction(OppoPodsAction.ACTION_TIER1_MULTI_CONNECT)
                addAction(OppoPodsAction.ACTION_TIER1_PREFERRED_DEVICE_SET)
                addAction(OppoPodsAction.ACTION_TIER1_AUTO_SWITCH_SET)
                addAction(OppoPodsAction.ACTION_TIER1_HEAD_MOTION_SET)
                addAction(OppoPodsAction.ACTION_TIER1_FIRMWARE_QUERY)
                addAction(OppoPodsAction.ACTION_PODS_ALIAS_SET)
                addAction(OppoPodsAction.ACTION_HEYTAP_SPP_YIELD_SET)
            }, Context.RECEIVER_EXPORTED)
            receiverRegistered = true
        }
    }

    private fun showConnectionPopup(session: PodSession, battery: BatteryParams) {
        val context = mContext ?: return
        if (::mPrefs.isInitialized && !ConnectionPopupPreferences.shouldShow(mPrefs, context.resources.configuration)) {
            Log.i(TAG, "skip connection popup by ConnectionPopupPreferences")
            return
        }
        val eventTime = SystemClock.elapsedRealtime()
        session.popupRequest = null
        val popupMode = ConfigManager.popupMode()
        if (popupMode == ConfigManager.POPUP_MODE_OFF) {
            Log.i(TAG, "skip connection popup: mode=OFF")
            return
        }
        if (popupMode == ConfigManager.POPUP_MODE_NATIVE) {
            sendNativePopupShowBroadcast(session, context, battery, eventTime)
            return
        }
        showModulePopup(session, context, battery, eventTime)
    }

    private fun showModulePopup(session: PodSession, context: Context, battery: BatteryParams, eventTime: Long) {
        connectionPopupUpdatesUntilMs = eventTime + 12_000L
        val request = Intent(OppoPodsAction.ACTION_PODS_CONNECTION_POPUP).apply {
            putExtra(OppoPodsAction.EXTRA_CONNECTION_POPUP_EVENT_TIME, eventTime)
            putSessionIdentityExtras(session)
            putExtra("artwork_color", session.artworkColor ?: -1)
            putExtra("status", battery)
        }
        runCatching {
            context.startActivity(Intent(request).apply {
                setClassName(BuildConfig.APPLICATION_ID, "moe.chenxy.oppopods.ui.popup.ConnectionPopupActivity")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }.onFailure { Log.w(TAG, "Could not launch connection popup from Bluetooth", it) }
        runCatching {
            context.sendBroadcast(Intent(request).apply {
                setClassName(BuildConfig.APPLICATION_ID, "moe.chenxy.oppopods.ui.popup.ConnectionPopupReceiver")
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            })
        }.onFailure { Log.w(TAG, "Could not deliver connection popup request", it) }
    }

    private fun sendNativePopupShowBroadcast(
        session: PodSession,
        context: Context,
        battery: BatteryParams,
        eventTime: Long,
    ) {
        val request = PopupFallback()
        session.popupRequest = request
        val socket = session.socket
        val reply = object : android.os.ResultReceiver(android.os.Handler(context.mainLooper)) {
            override fun onReceiveResult(resultCode: Int, resultData: android.os.Bundle?) {
                if (resultCode != 1) return
                val current = session.popupRequest === request && sessions[session.address] === session &&
                    session.socket === socket
                if (request.accept(SystemClock.elapsedRealtime() - eventTime, current, session.isConnected,
                        session.isCaseCoverClosed, ConfigManager.popupMode() == ConfigManager.POPUP_MODE_NATIVE)) {
                    showModulePopup(session, context, battery, eventTime)
                }
            }
        }
        val intent = Intent(OppoPodsAction.ACTION_NATIVE_POPUP_SHOW).apply {
            putExtra(OppoPodsAction.EXTRA_POPUP_FALLBACK, reply)
            putExtra(OppoPodsAction.EXTRA_CONNECTION_POPUP_EVENT_TIME, eventTime)
            putExtra(OppoPodsAction.EXTRA_CASE_REOPEN_TIME, session.pendingCaseReopenMs)
            putSessionIdentityExtras(session)
            putExtra("android.bluetooth.device.extra.DEVICE", session.device)
            putBatteryExtras(battery)
            setPackage("com.xiaomi.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        }
        runCatching {
            context.sendBroadcast(
                intent,
                null,
                BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle(),
            )
            Log.i(TAG, "sent Xiaomi native popup request address=${session.address}")
        }.onFailure { Log.w(TAG, "Could not trigger Xiaomi native connection popup", it) }
    }

    private fun sendExternalPodsStatusBroadcast(
        session: PodSession,
        action: String,
        includeNativePopup: Boolean = true,
        fill: Intent.() -> Unit = {},
    ) {
        val ctx = mContext ?: return
        val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
        listOf("com.milink.service", "com.xiaomi.bluetooth", "com.android.settings").forEach { targetPackage ->
            if (!includeNativePopup && targetPackage == "com.xiaomi.bluetooth") return@forEach
            Intent(action).apply {
                putSessionIdentityExtras(session)
                fill()
                setPackage(targetPackage)
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                ctx.sendBroadcast(this, null, options)
            }
        }
    }

    private fun Intent.putBatteryExtras(status: BatteryParams) {
        putExtra("left_battery", status.left?.battery ?: 0)
        putExtra("left_charging", status.left?.isCharging == true)
        putExtra("left_connected", status.left?.isConnected == true)
        putExtra("right_battery", status.right?.battery ?: 0)
        putExtra("right_charging", status.right?.isCharging == true)
        putExtra("right_connected", status.right?.isConnected == true)
        putExtra("case_battery", status.case?.battery ?: 0)
        putExtra("case_charging", status.case?.isCharging == true)
        putExtra("case_connected", status.case?.isConnected == true)
    }

    private fun Intent.putWearStatusExtras(status: WearStatus) {
        putExtra("left_wear_status", status.left?.value ?: -1)
        putExtra("right_wear_status", status.right?.value ?: -1)
        putExtra("case_wear_status", status.case?.value ?: -1)
    }

    private fun mergeWearStatus(current: WearStatus, update: WearStatus): WearStatus {
        return WearStatus(
            left = update.left ?: current.left,
            right = update.right ?: current.right,
            case = update.case ?: current.case,
            boxCoverClosed = update.boxCoverClosed ?: current.boxCoverClosed,
        )
    }

    private fun handleWearStatusUpdate(
        session: PodSession,
        wearResult: WearStatus,
        bleObservedAt: Long? = null,
        inferredOpen: Boolean = false,
        reportingSocket: BluetoothSocket? = null,
    ): Unit = synchronized(session) {
        if (!session.isConnected || sessions[session.address] !== session ||
            (reportingSocket != null && session.socket !== reportingSocket)
        ) return
        val now = SystemClock.elapsedRealtime()
        if (inferredOpen && !session.link.canRecoverOnNewAcl(now)) return
        val previousWearStatus = session.currentWearStatus
        if (bleObservedAt != null) {
            if (!session.link.acceptBleCoverReport(bleObservedAt)) return
            if (wearResult.boxCoverClosed == true) {
                modeSwitches.clearForCover(session.address, bleObservedAt)
                val battery = session.currentBatteryParams
                val handshakeReady = session.socket != null && session.socket === session.socketWithBattery
                val bothCharging = battery?.let { it.left?.isCharging == true && it.right?.isCharging == true } == true
                // Record the lid even with a bud outside so its later return can park the session.
                if (!session.link.earbudOutside(previousWearStatus) &&
                    !session.link.canParkOnBleClose(previousWearStatus, handshakeReady, bothCharging)
                ) return
            }
        } else if (wearResult.boxCoverClosed != null) {
            // A fresh control-channel edge supersedes a pending BLE check.
            session.lidCheck?.second?.complete(wearResult.boxCoverClosed == false)
            session.link.recordCoverReport(now)
        }
        Log.d(TAG, "[${session.address}] Wear status received: $wearResult")
        val updatedWearStatus = mergeWearStatus(previousWearStatus, wearResult)
        session.currentWearStatus = updatedWearStatus

        val wasClosed = session.isCaseCoverClosed
        session.isCaseCoverClosed = updatedWearStatus.boxCoverClosed == true
        // Only an explicit closed -> open report from the earbuds can override BLE debounce.
        if (session.isCaseCoverClosed) session.pendingCaseReopenMs = 0L
        when (session.link.update(
            updatedWearStatus,
            reportAtMs = bleObservedAt,
            confirmedCover = bleObservedAt == null && !inferredOpen && wearResult.boxCoverClosed != null,
        )) {
            PodLinkState.Change.PARK -> {
                // Keep the reader only to detect a genuine reopen. A late battery or PID
                // response from the old handshake cannot announce a new connection.
                if (session.link.needsBootstrap || bleObservedAt != null) {
                    session.socket?.let { watchInterruptedCover(session, it) }
                }
                cancelConnectionAttempt(session)
                if (session.socket == null && bleObservedAt != null) {
                    // ACL can race ahead of a close that aborts our first SPP
                    // attempt. No second ACL will arrive if the lid reopens fast.
                    connectRfcomm(session, verifyCoverOnly = true)
                }
                session.socketWithBattery = null
                session.currentBatteryParams = null
                session.controls.reset()
                session.wearRestore.clear()
                if (session.tier1State.findDeviceStarting || session.tier1State.findDeviceRinging) {
                    val socket = session.socket
                    if (socket != null) {
                        val stop = packetFactory.create(session.address, Tier1Cmd.FIND_DEVICE_SET, byteArrayOf(0))
                        CoroutineScope(Dispatchers.IO).launch {
                            runCatching { writeOpoPacket(session, socket, stop) }
                                .onFailure { Log.w(TAG, "Could not stop find on case close", it) }
                        }
                    }
                    updateTier1State(session) { it.copy(findDeviceStarting = false, findDeviceRinging = false) }
                }
                session.autoGameModeJob?.cancel()
                session.hiResSwitchJob?.cancel()
                session.reconnectJob?.cancel()
                session.reconnectPending = false
                session.audioStartup.cancel()
                modeSwitches.clear(session.address)
                Log.i(TAG, "case parked addr=" + session.address)
                dismissPopupOnCoverClosed(
                    session, includeFullDisconnectBroadcast = true, alreadyClosedNatively = bleObservedAt != null,
                )
                readySession()?.let(::replaySessionToUi)
            }
            PodLinkState.Change.RESUME -> {
                stopCoverProbe(session)
                session.pendingCaseReopenMs = if (bleObservedAt == null && !inferredOpen && wasClosed && wearResult.boxCoverClosed == false) {
                    now
                } else 0L
                Log.i(TAG, "case resumed addr=" + session.address)
                val live = session.socket
                if (live != null) {
                    scheduleAudioFallback(session)
                    val job = CoroutineScope(Dispatchers.IO).launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                        Log.i(TAG, "RFCOMM resume handshake bootstrap=${session.link.needsBootstrap}")
                        runHandshake(session, live)
                    }
                    session.connectionJob = job
                    job.start()
                } else {
                    cancelConnectionAttempt(session)
                    connectRfcomm(session, bleObservedAt)
                }
            }
            PodLinkState.Change.NONE -> {
                if (session.isCaseCoverClosed && !wasClosed) {
                    dismissPopupOnCoverClosed(
                        session, includeFullDisconnectBroadcast = false, alreadyClosedNatively = bleObservedAt != null,
                    )
                }
            }
        }

        updateWearAudioOutput(session, updatedWearStatus)
        changeUIWearStatus(session, updatedWearStatus)
        showIslandForWearStatusChange(session, previousWearStatus, updatedWearStatus)
    }

    private fun stopCoverProbe(session: PodSession) {
        session.lidCheck?.second?.cancel()
        session.lidCheck = null
        session.coverProbe?.cancel()
        session.coverProbe = null
        session.coverQuerySeq = null
    }

    // A fast close can interrupt notification registration. Some X3 units then
    // keep Classic connected without advertising the next open. Use only this
    // existing socket, never initiate a connection or announce battery here.
    private fun watchInterruptedCover(session: PodSession, socket: BluetoothSocket) {
        stopCoverProbe(session)
        val job = CoroutineScope(Dispatchers.IO).launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val owner = kotlinx.coroutines.currentCoroutineContext()[Job]
            fun current() = isActive && session.coverProbe === owner && session.socket === socket &&
                session.link.parked && session.isConnected && sessions[session.address] === session
            try {
                if (session.link.needsBootstrap) {
                    val register = synchronized(session) {
                        if (!current()) return@launch
                        OpoProtocolCodec.buildNotifyRegister(
                            listOf(OpoNotifyEventType.WEAR_STATUS), seq = packetFactory.nextSeq(session.address),
                        )
                    }
                    writeOpoPacket(session, socket, register)
                }
                for (wait in listOf(550L, 900L, 1_600L)) {
                    delay(wait)
                    val query = synchronized(session) {
                        if (!current()) return@launch
                        packetFactory.create(session.address, CalibrationProtocol.CMD_WEAR_STATUS, byteArrayOf())
                            .also { session.coverQuerySeq = it.seq }
                    }
                    writeOpoPacket(session, socket, query)
                }
                delay(600L)
            } catch (_: IOException) {
                // A normal shutdown can win the race. Never retry or wake a closed case.
            } finally {
                synchronized(session) {
                    if (session.coverProbe === owner) {
                        session.coverProbe = null
                        session.coverQuerySeq = null
                    }
                }
            }
        }
        session.coverProbe = job
        job.start()
    }

    private fun dismissPopupOnCoverClosed(
        session: PodSession,
        includeFullDisconnectBroadcast: Boolean,
        alreadyClosedNatively: Boolean,
    ) {
        val context = mContext ?: return
        val address = session.address
        session.popupRequest = null
        val reason = if (alreadyClosedNatively) "ble_box_closed" else "rfcomm_cover_closed"
        if (!alreadyClosedNatively) {
            val closeNative = Intent(OppoPodsAction.ACTION_NATIVE_POPUP_CLOSE).apply {
                setPackage("com.xiaomi.bluetooth")
                putSessionIdentityExtras(session)
                putExtra("reason", reason)
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            }
            runCatching {
                context.sendBroadcast(
                    closeNative,
                    null,
                    BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle(),
                )
            }.onFailure { Log.w(TAG, "failed closing native popup on cover close", it) }
        }

        if (!includeFullDisconnectBroadcast) return

        session.mShowedConnectedToast = false
        cancelPodsNotificationByMiuiBt(context, session.device)
        // 仅当不存在其他未合盖的活跃 OPPO 会话时才隐藏状态栏图标
        val hasOtherActiveSession = sessions.values.any {
            it !== session && currentConnectionState(it) == "connected"
        }
        if (!hasOtherActiveSession) {
            ForceStatusBarHeadsetIconGuard.allowModuleHide()
            runCatching {
                (context.getSystemService("statusbar") as? StatusBarManager)
                    ?.setIconVisibility("wireless_headset", false)
            }
        }
        sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_DISCONNECTED, forConnectionPopup = true) {
            putExtra("reason", reason)
        }
        // Do not feed the popup's own BLE observation back as a newer close.
        sendExternalPodsStatusBroadcast(
            session, OppoPodsAction.ACTION_PODS_DISCONNECTED, includeNativePopup = !alreadyClosedNatively,
        ) {
            putExtra("reason", reason)
        }
    }

    private fun showIslandForWearStatusChange(
        session: PodSession,
        previous: WearStatus,
        current: WearStatus,
    ) {
        val battery = session.currentBatteryParams ?: return
        val changedTimings = setOfNotNull(
            islandShowTimingForChange(previous.left, current.left),
            islandShowTimingForChange(previous.right, current.right),
            islandShowTimingForChange(previous.case, current.case),
        )
        if (changedTimings.any { shouldShowIsland(it) }) {
            MiuiStrongToastUtil.showPodsBatteryToastByMiuiBt(mContext ?: return, battery, session.device)
        }
    }

    private fun shouldShowIsland(timing: Int): Boolean {
        return when (ConfigManager.islandMode()) {
            ConfigManager.ISLAND_MODE_OFFICIAL -> timing == ConfigManager.ISLAND_SHOW_TIMING_CONNECTED
            ConfigManager.ISLAND_MODE_MODULE -> timing in ConfigManager.islandShowTimings()
            else -> false
        }
    }

    private fun islandShowTimingForChange(previous: WearState?, current: WearState?): Int? {
        if (previous == current) return null
        return when (current) {
            WearState.WEARING -> ConfigManager.ISLAND_SHOW_TIMING_WEARING
            WearState.REMOVED -> ConfigManager.ISLAND_SHOW_TIMING_REMOVED
            WearState.IN_CASE -> ConfigManager.ISLAND_SHOW_TIMING_IN_CASE
            else -> null
        }
    }

    private fun cancelConnectionAttempt(session: PodSession): Unit = synchronized(session) {
        session.connectionJob?.cancel()
        session.connectionJob = null
        val pending = session.connectingSocket
        session.connectingSocket = null
        // BluetoothSocket.connect() blocks and coroutine cancellation alone cannot interrupt it.
        runCatching { pending?.close() }
    }

    private fun connectRfcomm(
        session: PodSession, bleOpenedAt: Long? = null, verifyCoverOnly: Boolean = false,
    ): Unit = synchronized(session) {
        if (session.socket != null || session.link.parked != verifyCoverOnly || session.yieldedForHeytap ||
            !session.isConnected || sessions[session.address] !== session
        ) return
        cancelConnectionAttempt(session)
        val job = CoroutineScope(Dispatchers.IO).launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            fun isCurrentAttempt() = isActive && session.isConnected &&
                sessions[session.address] === session && session.connectionJob === coroutineContext[Job] &&
                session.link.parked == verifyCoverOnly && !session.yieldedForHeytap
            if (verifyCoverOnly) {
                delay(2100L)
                val live = runCatching {
                    BluetoothDevice::class.java.getMethod("isConnected").invoke(session.device) == true
                }.getOrDefault(false)
                if (!session.link.canProbeCover(SystemClock.elapsedRealtime(), live)) return@launch
                Log.i(TAG, "RFCOMM checking unconfirmed close on surviving link")
            }
            if (!isCurrentAttempt()) return@launch
            val service = capabilitiesFor(session).rfcommService(session.lastFailedService)
            try {
                val newSocket = session.device.createRfcommSocketToServiceRecord(service)
                synchronized(session) {
                    if (!isCurrentAttempt()) {
                        runCatching { newSocket.close() }
                        return@launch
                    }
                    session.connectingSocket = newSocket
                }
                try {
                    newSocket.connect()
                } finally {
                    synchronized(session) {
                        if (session.connectingSocket === newSocket) session.connectingSocket = null
                        if (!isCurrentAttempt() || !newSocket.isConnected) runCatching { newSocket.close() }
                    }
                }
                val address = session.address
                synchronized(session) {
                    if (!isCurrentAttempt() || !newSocket.isConnected) {
                        runCatching { newSocket.close() }
                        return@launch
                    }
                    session.lastFailedService = null
                    session.link.socketOpened()
                    session.audioLink = nextAudioLink.incrementAndGet()
                    session.currentDualDeviceConnection = null
                    session.hiResStateKnown = false
                    session.hiResReadOff = false
                    session.spatialKnown = false
                    session.currentEqPreset = -1
                    session.currentDeviceEqPresets = emptyList()
                    session.protocolBitmapReceived = false
                    session.supportedCommands = ProtocolBitmap.BASE_ALWAYS_SUPPORTED
                    synchronized(session.tier1StateLock) {
                        session.tier1State = session.tier1State.copy(
                            linkAudio = LinkAudioState(), linkFitDeclared = false, ancCycleMasks = emptyMap(),
                            firmwareEntries = emptyList(), controlAutoVolumeDeclared = false, controlAutoVolumeEnabled = null,
                        )
                    }
                    session.socket = newSocket
                    session.negotiatedMtu = OpoV1Framer.DEFAULT_MTU

                    val engine = CalibrationEngine(
                        sender = { packet -> sendCalibrationPacket(session, newSocket, packet) },
                        capabilityProvider = { capabilitiesFor(session).calibration },
                        onStateChanged = { state ->
                            if (session.socket === newSocket) broadcastCalibrationState(session, state)
                        },
                    )
                    session.calibrationEngine = engine
                    broadcastCalibrationState(session, engine.state.value)
                    session.reconnectPending = false
                    Log.d(TAG, "RFCOMM connected! address=$address uuid=$service")
                    RfcommLog.i(mContext, TAG, "connected address=$address uuid=$service")
                    if (verifyCoverOnly) {
                        startPacketReader(session, newSocket, engine)
                        watchInterruptedCover(session, newSocket)
                        return@launch
                    }
                    changeUIConnectionState(session, "connecting")
                    scheduleAudioFallback(session)
                    startPacketReader(session, newSocket, engine)
                }

                runHandshake(session, newSocket)
            } catch (e: IOException) {
                synchronized(session) {
                    if (!isCurrentAttempt() || verifyCoverOnly) return@launch
                    if (session.socket == null) session.lastFailedService = service
                    FeedbackFaults.record("control_error", "rfcomm_connect", e)
                    Log.i(TAG, "RFCOMM connect failed (${session.address}) uuid=$service ${e.message.orEmpty()}")
                    scheduleReconnect(session, "connect failed", connectFailed = true, bleOpenedAt = bleOpenedAt)
                }
            }
        }
        session.connectionJob = job
        job.start()
    }

    private suspend fun runHandshake(session: PodSession, newSocket: BluetoothSocket) {
        val address = session.address
        val connectedAt = session.artworkConnectedAt
        val bootstrap = session.link.needsBootstrap
        if (bootstrap) {
            // 按官方 OPOv1 握手顺序初始化：MTU 协商 -> 能力位图 -> 电量/PID/配色 -> 通知注册 -> 批量状态查询
            delay(20)
            sendOpoPacket(
                session,
                OpoProtocolCodec.buildMtuRequest(seq = packetFactory.nextSeq(address)),
                requestReason = "mtu negotiation",
            )
            delay(20)
            sendOpoCommand(session, OpoCmd.QUERY_PROTOCOL_BITMAP, requestReason = "protocol bitmap query")
            RealmeLinkProfiles.vendorQuery(capabilitiesFor(session).control)?.let { vendor ->
                delay(20)
                sendOpoCommand(session, OpoCmd.QUERY_PROTOCOL_TYPE, vendor, requestReason = "realme vendor query")
            }
            delay(20)
            sendOpoCommand(session, OpoCmd.QUERY_BATTERY, requestReason = "initial battery query")
            delay(20)
            sendOpoCommand(session, OpoCmd.QUERY_PRODUCT_ID, requestReason = "product id query")
            delay(20)
            sendOpoCommand(session, OpoCmd.QUERY_COLOR_ID, requestReason = "color id query")
            delay(20)
            sendOpoCommand(session, OpoCmd.QUERY_NOTIFY_CAPABILITY, requestReason = "notify capability query")
            delay(25)
            sendStatusQueryPackets(session, immediateReconnect = false)

            restoreAutoSwitch(session)
            if (session.tier1State.cameraShutterArmed && capabilitiesFor(session).tier1.cameraShutterSupported) {
                delay(25)
                if (session.tier1State.cameraShutterArmed && !session.controls.pending(Tier1FeatureId.CAMERA_SHUTTER)) {
                    setCameraShutterArmed(session, true)
                }
            }

            scheduleAutoGameModeOnConnect(session, waitForProductId = true)
            val job = kotlinx.coroutines.currentCoroutineContext()[Job]
            synchronized(session) {
                if (session.socket === newSocket && session.socketWithBattery === newSocket && session.connectionJob === job) {
                    session.link.bootstrapSent()
                }
            }
        } else {
            sendStatusQueryPackets(session, immediateReconnect = false)
        }
        delay(350)
        if (session.isConnected && !session.link.parked && session.socketWithBattery !== newSocket && session.socket === newSocket) {
            sendOpoCommand(session, OpoCmd.QUERY_BATTERY, requestReason = "fast battery retry")
        }
        delay(850)
        val context = mContext
        if (bootstrap && session.socket === newSocket && context != null) {
            PodArtworkDownload.onEarbudsConnected(
                context = context,
                address = address,
                name = session.deviceName(),
                reportedProductId = session.currentProductId,
                color = session.artworkColor,
                connectedAt = connectedAt,
            )
        }
        if (session.socket !== newSocket || session.socketWithBattery === newSocket) return
        delay(2_500)
        if (session.socket === newSocket && session.socketWithBattery !== newSocket &&
            !session.link.parked && !session.yieldedForHeytap
        ) scheduleReconnect(session, "battery handshake timed out", failedSocket = newSocket)
    }

    private fun scheduleReconnect(
        session: PodSession,
        reason: String,
        immediate: Boolean = false,
        failedSocket: BluetoothSocket? = null,
        connectFailed: Boolean = false,
        bleOpenedAt: Long? = null,
    ) {
        synchronized(session) {
            if (!session.isConnected || sessions[session.address] !== session || session.yieldedForHeytap) return
            if (session.link.parked) {
                // Keep the parked session until ACL loss or a genuine open event.
                if (failedSocket != null && session.socket === failedSocket) closeSocketOnly(session)
                return
            }
            if (!session.link.allowRetry(
                    session.socket, failedSocket, session.connectionJob?.isActive == true,
                    session.reconnectJob?.isActive == true, connectFailed, immediate,
                )
            ) return
            if (failedSocket != null) closeSocketOnly(session)
            if (immediate) {
                session.reconnectJob?.cancel()
                session.reconnectJob = null
                session.reconnectPending = false
                connectRfcomm(session)
                return
            }
            session.reconnectPending = true
            val delayMs = session.link.retryDelay(SystemClock.elapsedRealtime())
            changeUIConnectionState(session, if (session.link.backingOff) "error" else "connecting")
            Log.i(TAG, "RFCOMM retry: reason=$reason delay=${delayMs}ms")
            session.reconnectJob = CoroutineScope(Dispatchers.IO).launch {
                // Only defer the first retry. Never penalize the normal BLE fast path.
                if (bleOpenedAt != null && !session.link.backingOff) {
                    val incoming = session.audioStartup.awaitIncomingClassic(bleOpenedAt, SystemClock.elapsedRealtime())
                    Log.i(TAG, "RFCOMM BLE retry incoming=$incoming elapsed=" + (SystemClock.elapsedRealtime() - bleOpenedAt))
                    if (!incoming) delay(delayMs)
                } else {
                    delay(delayMs)
                }
                synchronized(session) {
                    if (!isActive || session.reconnectJob !== coroutineContext[Job]) return@launch
                    session.reconnectJob = null
                    session.reconnectPending = false
                    if (!session.yieldedForHeytap && !session.link.parked && session.socket == null &&
                        session.isConnected && sessions[session.address] === session
                    ) connectRfcomm(session)
                }
            }
        }
    }

    private fun reconnectNowForRequest(session: PodSession, reason: String) {
        if (session.yieldedForHeytap || session.link.parked) return
        if (session.socket != null || session.connectionJob?.isActive == true) return
        scheduleReconnect(session, reason, immediate = true)
    }

    private fun setSppYieldForHeytap(session: PodSession, yielded: Boolean, reason: String = "manual") {
        Log.i(TAG, "setSppYieldForHeytap [${session.address}]: $yielded ($reason)")
        if (yielded) {
            modeSwitches.clear(session.address)
            session.yieldedForHeytap = true
            session.audioStartup.cancel()
            cancelConnectionAttempt(session)
            session.reconnectJob?.cancel()
            session.reconnectJob = null
            session.reconnectPending = false
            closeSocketOnly(session)
            changeUISppYieldStatus(session, true)
        } else {
            val wasYielded = session.yieldedForHeytap
            session.yieldedForHeytap = false
            changeUISppYieldStatus(session, false)
            if (wasYielded && session.isConnected) {
                session.link.resetRetries()
                scheduleReconnect(session, "heytap yield ended ($reason)", immediate = true)
            }
        }
    }

    private fun closeSocketOnly(session: PodSession): Unit = synchronized(session) {
        stopCoverProbe(session)
        session.readerJob?.cancel()
        session.readerJob = null
        val previousSocket = session.socket
        if (previousSocket != null) {
            modeSwitches.linkLost(session.address, SystemClock.elapsedRealtime(), session.audioLink)
        }
        session.socket = null
        session.wearRoute.reset()
        session.wearRestore.clear()
        val interrupted = session.controls.reset()
        if (session.isConnected) {
            if (interrupted && !session.yieldedForHeytap) controlFailure(session)
            updateTier1State(session) {
                it.copy(
                    autoSwitchAcknowledged = it.autoSwitchAcknowledged?.let { false },
                    priorityUnavailable = false,
                    findDeviceStarting = false,
                    findDeviceRinging = false,
                    linkAudio = LinkAudioState(), linkFitDeclared = false, ancCycleMasks = emptyMap(),
                    controlAutoVolumeDeclared = false,
                    controlAutoVolumeEnabled = null,
                )
            }
        }
        session.socketWithBattery = null
        session.calibrationEngine?.let { engine ->
            session.calibrationEngine = null
            engine.dispose()
            broadcastCalibrationState(session, null)
        }
        try {
            previousSocket?.close()
        } catch (_: IOException) {
        }
    }

    // ---------------------------------------------------------------------
    // OPOv1 流式读包与分发（使用 :melody-core OpoV1FrameDecoder）
    // ---------------------------------------------------------------------

    @OptIn(ExperimentalStdlibApi::class)
    private fun startPacketReader(
        session: PodSession,
        activeSocket: BluetoothSocket,
        engine: CalibrationEngine,
    ): Unit = synchronized(session) {
        if (session.socket !== activeSocket || !session.isConnected) return
        session.readerJob?.cancel()
        session.readerJob = CoroutineScope(Dispatchers.IO).launch {
            val buffer = ByteArray(2048)
            val decoder = OpoV1FrameDecoder()
            try {
                val inputStream = activeSocket.inputStream
                while (session.isConnected && session.socket === activeSocket) {
                    val bytesRead = inputStream.read(buffer)
                    if (bytesRead > 0) {
                        val packets = decoder.feed(buffer, 0, bytesRead)
                        for (opoPacket in packets) {
                            if (session.socket !== activeSocket) break
                            val compatFrame = opoPacket.toCompatFrameBytes()
                            if (!RfcommSessionRouter.isSensitiveDevicePacket(opoPacket) &&
                                !Tier1Protocol.isSourceDevicePacket(compatFrame)
                            ) {
                                RfcommLog.d(
                                    mContext,
                                    "RFCOMM/RX",
                                    "[${session.address}] ${compatFrame.toHexString(HexFormat.UpperCase)}",
                                )
                            }
                            engine.onPacket(compatFrame)
                            if (CalibrationProtocol.isCalibrationEvent(compatFrame)) continue
                            handleIncomingOpoPacket(session, activeSocket, opoPacket, compatFrame)
                        }
                    } else if (bytesRead == -1) {
                        Log.d(TAG, "RFCOMM stream ended (${session.address})")
                        RfcommLog.w(mContext, TAG, "stream ended [${session.address}]")
                        if (session.socket === activeSocket) scheduleReconnect(session, "stream ended", failedSocket = activeSocket)
                        break
                    }
                }
            } catch (e: IOException) {
                if (session.isConnected && session.socket === activeSocket) {
                    FeedbackFaults.record("control_error", "rfcomm_read", e)
                    Log.e(TAG, "RFCOMM read error (${session.address})", e)
                    RfcommLog.e(mContext, TAG, "read error [${session.address}]: ${e.message.orEmpty()}")
                    scheduleReconnect(session, "read error", failedSocket = activeSocket)
                }
            }
        }
    }

    @OptIn(ExperimentalStdlibApi::class)
    private fun handleIncomingOpoPacket(
        session: PodSession,
        activeSocket: BluetoothSocket,
        opoPacket: OpoPacket,
        compatFrame: ByteArray,
    ) {
        if (session.socket !== activeSocket) return
        if (opoPacket.isResponse && opoPacket.baseCmd == CalibrationProtocol.CMD_WEAR_STATUS) {
            val check = session.lidCheck
            if (check != null && check.first == opoPacket.seq) {
                check.second.complete(session.link.reportsOpen(check.first, opoPacket.seq, opoPacket.payload))
                return
            }
        }
        if (session.link.parked) {
            if (opoPacket.isResponse && opoPacket.baseCmd == CalibrationProtocol.CMD_WEAR_STATUS) {
                synchronized(session) {
                    if (session.socket !== activeSocket || !session.link.parked) return
                    val status = session.link.recoveryStatus(session.coverQuerySeq, opoPacket.seq, opoPacket.payload)
                        ?: return
                    Log.i(TAG, "RFCOMM cover query recovered, closed=${status.boxCoverClosed}")
                    handleWearStatusUpdate(session, status, reportingSocket = activeSocket)
                }
                return
            }
            WearStatusParser.parse(compatFrame)?.let { handleWearStatusUpdate(session, it, reportingSocket = activeSocket) }
            return
        }
        if (session.controls.receive(opoPacket)) return
        if (!RfcommSessionRouter.isSensitiveDevicePacket(opoPacket) &&
            !Tier1Protocol.isSourceDevicePacket(compatFrame)
        ) {
            Log.v(TAG, "[${session.address}] Received: ${compatFrame.toHexString(HexFormat.UpperCase)}")
        }

        when (opoPacket.cmd and 0xFFFF) {
            (OpoCmd.QUERY_PROTOCOL_BITMAP or OpoPacket.RESPONSE_MASK) -> {
                val cmds = protocolRegistry.updateFromBitmap(session.address, opoPacket.payload)
                if (cmds != null) {
                    session.protocolBitmapReceived = true
                    session.supportedCommands = cmds
                    updateTier1State(session) {
                        it.copy(controlAutoVolumeDeclared = Tier1FeatureId.CONTROL_AUTO_VOLUME in cmds,
                            linkFitDeclared = CalibrationProtocol.CMD_FIT in cmds)
                    }
                    Log.d(TAG, "[${session.address}] Protocol bitmap updated: ${cmds.size} cmds")
                    RfcommLog.i(mContext, TAG, "[${session.address}] protocol bitmap cmds=${cmds.size}")
                    if (OpoCmd.QUERY_CODEC_LIST in cmds || OpoCmd.QUERY_CURRENT_CODEC in cmds) {
                        CoroutineScope(Dispatchers.IO).launch {
                            if (OpoCmd.QUERY_CODEC_LIST in cmds) {
                                sendOpoCommand(session, OpoCmd.QUERY_CODEC_LIST)
                            }
                            if (OpoCmd.QUERY_CURRENT_CODEC in cmds) {
                                sendOpoCommand(session, OpoCmd.QUERY_CURRENT_CODEC)
                            }
                        }
                    }
                }
                return
            }
            (OpoCmd.NEGOTIATE_MTU or OpoPacket.RESPONSE_MASK) -> {
                val mtu = OpoProtocolCodec.parseMtuResponse(opoPacket)
                if (mtu != null) {
                    session.negotiatedMtu = mtu.coerceAtLeast(OpoV1Framer.MIN_MTU)
                    Log.d(TAG, "[${session.address}] Negotiated MTU=${session.negotiatedMtu}")
                }
                return
            }
            (OpoCmd.QUERY_PRODUCT_ID or OpoPacket.RESPONSE_MASK) -> {
                val pidResult = OpoProtocolCodec.parseProductIdResponse(opoPacket)
                if (pidResult != null) {
                    val productId = pidResult.productIdHex
                    session.currentProductId = productId
                    if (pidResult.derivedColorId != null && session.artworkColor == null) {
                        session.artworkColor = pidResult.derivedColorId
                    }
                    val model = mContext?.let { DeviceModelRegistry.byProductId(it, productId) }
                    val caps = capabilitiesFor(session)
                    session.gameModeFeatureId = caps.gameModeFeatureId
                    Log.d(
                        TAG,
                        "[${session.address}] Product id=$productId (raw=0x%06X), model=${model?.modelName ?: "unknown"}"
                            .format(pidResult.rawProductIdInt),
                    )
                    scheduleAutoGameModeOnConnect(session, waitForProductId = false)
                    if (caps.hiResSupported && !session.hiResStateKnown) {
                        CoroutineScope(Dispatchers.IO).launch {
                            delay(400)
                            queryHiRes(session, force = false)
                        }
                    }
                    CoroutineScope(Dispatchers.IO).launch {
                        delay(450)
                        queryTier1Status(session, "productId resolved")
                    }
                    if (currentConnectionState(session) == "connected") {
                        sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_CONNECTED, forConnectionPopup = true) {
                            putExtra("artwork_color", session.artworkColor ?: -1)
                        }
                        sendExternalPodsStatusBroadcast(session, OppoPodsAction.ACTION_PODS_CONNECTED)
                    }
                }
                return
            }
            (OpoCmd.QUERY_COLOR_ID or OpoPacket.RESPONSE_MASK) -> {
                val color = OpoProtocolCodec.parseColorIdResponse(opoPacket)?.takeIf { it in 0..15 }
                if (color != null) {
                    val changed = session.artworkColor != color
                    session.artworkColor = color
                    sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_ARTWORK_COLOR, forConnectionPopup = true) {
                        putExtra("artwork_color", color)
                    }
                    val productId = session.currentProductId
                    if (changed && session.isConnected && productId != null) {
                        mContext?.let { context ->
                            PodArtworkDownload.onEarbudsConnected(
                                context,
                                session.address,
                                session.deviceName(),
                                productId,
                                color,
                                session.artworkConnectedAt,
                            )
                        }
                    }
                }
                return
            }
            (OpoCmd.QUERY_NOTIFY_CAPABILITY or OpoPacket.RESPONSE_MASK) -> {
                val eventIds = OpoProtocolCodec.parseNotifyCapabilityResponse(opoPacket)
                if (!eventIds.isNullOrEmpty()) {
                    val wanted = eventIds.filter { it < 0xF0 }
                    Log.d(TAG, "[${session.address}] Notification ids advertised=$eventIds subscribing=$wanted")
                    if (wanted.isNotEmpty()) {
                        CoroutineScope(Dispatchers.IO).launch {
                            sendOpoPacket(
                                session,
                                OpoProtocolCodec.buildNotifyRegister(
                                    eventIds = wanted,
                                    useMultiCmd = true,
                                    seq = packetFactory.nextSeq(session.address),
                                ),
                            )
                        }
                    }
                }
                return
            }
            (OpoCmd.QUERY_CODEC_LIST or OpoPacket.RESPONSE_MASK) -> {
                val codecMask = OpoProtocolCodec.parseCodecMaskResponse(opoPacket)
                if (codecMask != null) {
                    session.supportedOpoCodecs = codecMask.supportedCodecs.toSet()
                    Log.d(TAG, "[${session.address}] Codec mask=0x%X codecs=${codecMask.supportedCodecs}".format(codecMask.rawMask))
                }
                return
            }
            (OpoCmd.QUERY_CURRENT_CODEC or OpoPacket.RESPONSE_MASK) -> {
                val codec = OpoProtocolCodec.parseCurrentCodecResponse(opoPacket)
                if (codec != null) {
                    session.currentOpoCodec = codec
                    Log.d(TAG, "[${session.address}] Current codec=$codec")
                }
                return
            }
            (OpoCmd.SET_HIGH_AUDIO or OpoPacket.RESPONSE_MASK) -> {
                val ackStatus = OpoProtocolCodec.parseHighAudioAck(opoPacket)
                Log.i(TAG, "[${session.address}] High audio ack: status=$ackStatus")
                RfcommLog.i(mContext, TAG, "[${session.address}] High audio 0x841A ack: status=$ackStatus")
                session.hiResHighAudioAckDeferred?.complete(ackStatus)
                if (session.hiResSwitchJob?.isActive != true) {
                    CoroutineScope(Dispatchers.IO).launch {
                        queryHiRes(session, force = true)
                    }
                }
                return
            }
        }

        val smartLevel = SmartAncLevelParser.parse(compatFrame)
        if (smartLevel != null) {
            Log.d(TAG, "[${session.address}] Smart ANC current level: $smartLevel")
            val ord = smartLevel.ordinal
            if (ord != session.currentSmartAncLevel) {
                session.currentSmartAncLevel = ord
                changeUISmartAncLevel(session, ord)
            }
            return
        }

        BatteryParser.parse(compatFrame)?.let {
            handleBatteryChanged(session, activeSocket, it)
            return
        }
        BatteryParser.parseActiveReport(compatFrame)?.let {
            handleBatteryChanged(session, activeSocket, it)
            return
        }
        WearStatusParser.parse(compatFrame)?.let {
            handleWearStatusUpdate(session, it, reportingSocket = activeSocket)
            return
        }

        if (opoPacket.isResponse && opoPacket.baseCmd == OpoCmd.QUERY_SPATIAL_AUDIO) {
            val actual = SpatialAudioParser.parseQuery(opoPacket.payload) ?: return
            if (capabilitiesFor(session).allowsSpatial(actual) && !session.controls.pending(OpoCmd.SET_SPATIAL_AUDIO)) {
                session.currentSpatialAudioMode = actual
                changeUISpatialAudioStatus(session, actual)
                Log.d(TAG, "Spatial readback mode=$actual")
            }
            return
        }
        SpatialAudioParser.parseModeNotify(compatFrame)?.let { spatialAudioResult ->
            if (!capabilitiesFor(session).allowsSpatial(spatialAudioResult)) return
            Log.i(TAG, "[${session.address}] Spatial audio mode notify: mode=$spatialAudioResult")
            session.currentSpatialAudioMode = spatialAudioResult
            session.spatialNotifyRevision++
            changeUISpatialAudioStatus(session, spatialAudioResult)
            return
        }
        SpatialAudioParser.parseSetResponseStatus(compatFrame)?.let { status ->
            Log.i(TAG, "[${session.address}] Spatial audio set response: status=$status")
            return
        }
        // Binary spatial ACKs are handled by the matching transaction only.
        EqPresetParser.parse(compatFrame)?.let { eqPresetResult ->
            Log.d(TAG, "[${session.address}] EQ preset received: $eqPresetResult")
            session.currentEqPreset = eqPresetResult
            changeUIEqPreset(session, eqPresetResult)
            return
        }
        EqDetailsParser.parseAll(compatFrame)?.let { entries ->
            session.currentDeviceEqPresets = entries
            entries.firstOrNull { it.selected }?.let { session.currentEqPreset = it.id }
            changeUIEqPreset(session, session.currentEqPreset)
            return
        }

        // Hold-cycle notifications share 0x0204 with live ANC. Decode before scanning for modes.
        Tier1Protocol.parseAncCycle(compatFrame)?.let { cfg ->
            updateTier1State(session) { it.copy(ancCycleMasks = it.ancCycleMasks + (cfg.type to cfg.mask)) }
            return
        }
        if (applyAncReadback(session, compatFrame)) return

        TransparencyVocalEnhancementParser.parse(compatFrame)?.let { vocal ->
            Log.d(TAG, "[${session.address}] Transparency vocal enhancement received: $vocal")
            session.currentTransparencyVocalEnhancement = vocal
            changeUITransparencyVocalEnhancementStatus(session, vocal)
            return
        }

        SwitchFeatureNotifyParser.parse(compatFrame)?.let { pushed ->
            val rawHex = opoPacket.payload.toHexString(HexFormat.UpperCase)
            Log.i(TAG, "[${session.address}] Feature switch push: payload=$rawHex, parsed=$pushed")
            RfcommLog.i(mContext, TAG, "[${session.address}] feature switch push payload=$rawHex parsed=$pushed")
            pushed[GameModeFeature.HI_RES]?.let { applyHiResState(session, it, "push") }
            pushed[GameModeFeature.DUAL_DEVICE_CONNECTION]?.let { enabled ->
                session.currentDualDeviceConnection = enabled
                changeUIDualDeviceConnectionStatus(session, enabled)
            }
            pushed[session.gameModeFeatureId]?.let { enabled ->
                session.lastGameModeStatusUpdateMs = SystemClock.elapsedRealtime()
                session.currentGameMode = enabled
                changeUIGameModeStatus(session, enabled)
            }
            capabilitiesFor(session).tier1.linkAudio?.let { profile ->
                applyLinkSwitches(session, pushed.filterKeys { it in profile.switches })
            }
            applyTier1FeatureMap(session, pushed)
            return
        }

        val tier1Features = Tier1Protocol.parseFeatureStatusMap(compatFrame)
        if (opoPacket.cmd == Cmd.QUERY_STATUS_RESPONSE) {
            val profile = capabilitiesFor(session).tier1.linkAudio
            if (profile != null) applyLinkSwitches(session, profile.features(opoPacket))
        }
        val switchFeatureStatus = GameModeParser.parseStatus(compatFrame)
        if (switchFeatureStatus != null) {
            val preferredGameMode = if (session.gameModeFeatureId == GameModeFeature.MAIN) {
                switchFeatureStatus.mainEnabled
            } else {
                switchFeatureStatus.lowLatencyEnabled
            }
            val gameModeResult = if (session.currentProductId != null) {
                preferredGameMode
            } else {
                preferredGameMode
                    ?: switchFeatureStatus.mainEnabled
                    ?: switchFeatureStatus.lowLatencyEnabled
            }
            if (gameModeResult != null) {
                if (session.currentProductId == null) {
                    if (switchFeatureStatus.mainEnabled == null && switchFeatureStatus.lowLatencyEnabled != null) {
                        session.gameModeFeatureId = GameModeFeature.LOW_LATENCY
                    } else if (switchFeatureStatus.lowLatencyEnabled == null && switchFeatureStatus.mainEnabled != null) {
                        session.gameModeFeatureId = GameModeFeature.MAIN
                    }
                }
                Log.d(TAG, "[${session.address}] Game mode received: $gameModeResult")
                session.lastGameModeStatusUpdateMs = SystemClock.elapsedRealtime()
                session.currentGameMode = gameModeResult
                changeUIGameModeStatus(session, gameModeResult)
            }
            val dualDeviceConnectionResult = switchFeatureStatus.dualDeviceConnectionEnabled
            if (dualDeviceConnectionResult != null) {
                Log.d(TAG, "[${session.address}] Dual-device connection received: $dualDeviceConnectionResult")
                session.currentDualDeviceConnection = dualDeviceConnectionResult
                changeUIDualDeviceConnectionStatus(session, dualDeviceConnectionResult)
            }
            val hiResResult = switchFeatureStatus.hiResEnabled
            if (hiResResult != null) {
                applyHiResState(session, hiResResult, "query")
            } else {
                RfcommLog.d(mContext, TAG, "[${session.address}] 0x810D carried no 0x18 entry: ${compatFrame.toHexString(HexFormat.UpperCase)}")
            }
            if (tier1Features != null) applyTier1FeatureMap(session, tier1Features)
            return
        }
        if (tier1Features != null && opoPacket.cmd == Cmd.QUERY_STATUS_RESPONSE) {
            applyTier1FeatureMap(session, tier1Features)
            return
        }

        val setFeatureResult = SwitchFeatureSetParser.parse(compatFrame)
        if (setFeatureResult != null) {
            Log.d(TAG, "[${session.address}] Switch feature response: status=${setFeatureResult.status}, value=${setFeatureResult.value}")
            val ackSeq = opoPacket.seq
            val hiResWriteInFlight = SystemClock.elapsedRealtime() - session.lastHiResWriteMs <= HI_RES_WRITE_WINDOW_MS
            val isHiResAck = setFeatureResult.featureId == GameModeFeature.HI_RES ||
                (setFeatureResult.featureId == null && hiResWriteInFlight && ackSeq == Enums.HI_RES_SEQ)
            if (isHiResAck) {
                RfcommLog.i(
                    mContext,
                    TAG,
                    "[${session.address}] Hi-Res write ack: status=${setFeatureResult.status}, value=${setFeatureResult.value}",
                )
                session.hiResAckDeferred?.complete(setFeatureResult.status)
                if (setFeatureResult.status != 0) {
                    Log.w(TAG, "[${session.address}] Hi-Res write rejected by bud: status=${setFeatureResult.status}")
                    RfcommLog.w(mContext, TAG, "[${session.address}] Hi-Res write rejected: status=${setFeatureResult.status}")
                    if (session.hiResSwitchJob?.isActive != true) {
                        CoroutineScope(Dispatchers.IO).launch {
                            delay(150)
                            queryHiRes(session, force = true)
                        }
                    }
                } else if (setFeatureResult.featureId == GameModeFeature.HI_RES && setFeatureResult.value != null) {
                    applyHiResState(session, setFeatureResult.value == 0x01, "ack")
                }
                return
            }
            // Tracked writes have already consumed their own ACKs. An unrelated ACK must
            // never overwrite the confirmed value of a newer command.
            return
        }

        if (handleDeviceRequest(session, opoPacket, compatFrame)) return
        if (handleTier1Packet(session, opoPacket, compatFrame)) return

        if (!RfcommSessionRouter.isSensitiveDevicePacket(opoPacket) &&
            !Tier1Protocol.isSourceDevicePacket(compatFrame)
        ) {
            Log.d(TAG, "[${session.address}] Unknown OPPO packet: ${compatFrame.toHexString(HexFormat.UpperCase)}")
        } else {
            Log.d(TAG, "[${session.address}] Unknown OPPO device-list packet (payload redacted)")
        }
    }

    // ---------------------------------------------------------------------
    // 断连清理（仅清理目标 MAC，绝不影响其他在线设备）
    // ---------------------------------------------------------------------

    fun disconnectedPod(context: Context, device: BluetoothDevice) {
        disconnectedPodInternal(context, device.address, device)
    }

    fun disconnectedPod(address: String) {
        val context = mContext ?: return
        disconnectedPodInternal(context, address, null)
    }

    fun disconnectedPod(context: Context, address: String) {
        disconnectedPodInternal(context, address, null)
    }

    @Synchronized
    private fun disconnectedPodInternal(
        context: Context,
        rawAddress: String,
        explicitDevice: BluetoothDevice?,
    ) {
        val mac = RfcommSessionRouter.normalizeMac(rawAddress)
        val session = sessions.remove(mac) ?: return
        val device = explicitDevice ?: session.device

        session.isConnected = false
        session.audioStartup.cancel()
        session.wearRestore.clear()
        cancelConnectionAttempt(session)
        session.reconnectJob?.cancel()
        session.reconnectJob = null
        session.autoGameModeJob?.cancel()
        session.autoGameModeJob = null
        session.hiResSwitchJob?.cancel()
        session.hiResSwitchJob = null
        session.hiResCodecDeferred?.cancel()
        session.hiResCodecDeferred = null
        session.hiResAckDeferred?.cancel()
        session.hiResAckDeferred = null
        session.hiResHighAudioAckDeferred?.cancel()
        session.hiResHighAudioAckDeferred = null
        session.link.resetRetries()
        session.reconnectPending = false

        // 仅清理该 MAC 在 A2dpSampleRateHook 中的 Hi-Res 锁定状态
        if (session.hiResCodecSessionActive || session.hiResCodecRetryInFlight) {
            clearHiResCodecLock(session, force = true)
        }
        session.hiResCodecRequestGeneration = 0L

        closeSocketOnly(session)
        protocolRegistry.clear(mac)
        packetFactory.reset(mac)

        cancelPodsNotificationByMiuiBt(context, device)
        sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_DISCONNECTED, forConnectionPopup = true)
        sendExternalPodsStatusBroadcast(session, OppoPodsAction.ACTION_PODS_DISCONNECTED)

        val localSwitchState = session.tier1State
        session.tier1State = Tier1FeatureState(
            cameraShutterArmed = localSwitchState.cameraShutterArmed,
            autoSwitchLinkEnabled = localSwitchState.autoSwitchLinkEnabled,
        )
        changeUITier1State(session, session.tier1State)
        changeUIConnectionState(session, "disconnected")

        // 重新计算 activeAddress：仅当无任何剩余在线会话时才置 null
        val remainingFlags = sessions.mapValues { it.value.isConnected }
        activeAddress = RfcommSessionRouter.selectNextActiveAddress(remainingFlags, activeAddress)

        if (!session.link.parked) readySession()?.let(::replaySessionToUi)
        if (sessions.isEmpty()) {
            stopRoutesScan()
            connectionPopupUpdatesUntilMs = 0L
            synchronized(receiverLock) {
                if (receiverRegistered) {
                    runCatching { mContext?.unregisterReceiver(broadcastReceiver) }
                    receiverRegistered = false
                }
            }
            mContext = null
            MediaControl.mContext = null
        }
    }

    // ---------------------------------------------------------------------
    // 标定引擎路由与发送
    // ---------------------------------------------------------------------

    private fun broadcastCalibrationState(session: PodSession, state: CalibrationState?) {
        sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_CALIBRATION_STATE) {
            putExtra(
                OppoPodsAction.EXTRA_CALIBRATION_JSON,
                state?.let { Json.encodeToString(CalibrationState.serializer(), it) },
            )
        }
    }

    private fun handleCalibrationCommand(intent: Intent) {
        val targetAddress = intent.getStringExtra(EXTRA_ADDRESS)
        if (targetAddress.isNullOrBlank()) return
        val session = sessionFor(targetAddress) ?: return
        val engine = session.calibrationEngine ?: return
        val capability = capabilitiesFor(session).calibration
        if (!capability.canCalibrate) return
        with(OppoPodsAction) {
            when (intent.getStringExtra(EXTRA_CALIBRATION_COMMAND)) {
                CalibrationCommand.START_FIT -> if (capability.fitDetection) engine.startFit() else Unit
                CalibrationCommand.CANCEL -> engine.cancel()
                else -> if (capability.hearingEnhancement) dispatchHearingCommand(intent, engine)
            }
        }
    }

    private fun dispatchHearingCommand(intent: Intent, engine: CalibrationEngine) = with(OppoPodsAction) {
        when (intent.getStringExtra(EXTRA_CALIBRATION_COMMAND)) {
            CalibrationCommand.START_HEARING -> engine.startHearing()
            CalibrationCommand.ANSWER -> engine.answer(intent.getBooleanExtra(EXTRA_CALIBRATION_HEARD, false))
            CalibrationCommand.SET_LEVEL -> engine.setLevel(
                intent.getIntExtra(EXTRA_CALIBRATION_LEVEL, CalibrationState.V2_DEFAULT_LEVEL),
                intent.getBooleanExtra(EXTRA_CALIBRATION_RELEASED, true),
            )
            CalibrationCommand.NEXT -> engine.next()
            CalibrationCommand.PREVIOUS -> engine.previous()
            CalibrationCommand.SAVE -> engine.save(intent.getStringExtra(EXTRA_CALIBRATION_NAME).orEmpty())
            CalibrationCommand.SET_ENABLED -> engine.setHearingEnabled(intent.getBooleanExtra(EXTRA_CALIBRATION_ENABLED, false))
            CalibrationCommand.PREVIEW -> engine.setPreview(
                intent.getBooleanExtra(EXTRA_CALIBRATION_PREVIEW, false),
                decodeHearingProfile(intent),
            )
            CalibrationCommand.REFRESH -> engine.refresh()
            CalibrationCommand.APPLY_PROFILE -> decodeHearingProfile(intent)?.let(engine::applyProfile)
            else -> Unit
        }
    }

    private fun decodeHearingProfile(intent: Intent): HearingProfile? =
        intent.getStringExtra(OppoPodsAction.EXTRA_CALIBRATION_PROFILE)?.let { json ->
            runCatching { Json.decodeFromString(HearingProfile.serializer(), json) }.getOrNull()
        }

    private fun sendCalibrationPacket(session: PodSession, activeSocket: BluetoothSocket, packet: ByteArray) {
        val opoPacket = decodeLegacyFrameToOpoPacket(packet)
        try {
            if (opoPacket != null) {
                writeOpoPacket(session, activeSocket, opoPacket)
            } else {
                writeRawBytes(session, activeSocket, packet, sensitive = false)
            }
        } catch (_: IOException) {
            if (session.socket === activeSocket) scheduleReconnect(session, "calibration send failed", failedSocket = activeSocket)
        }
    }

    // ---------------------------------------------------------------------
    // 发包封装（统一借助 OpoV1Framer.encode 与 OpoPacketFactory.nextSeq）
    // ---------------------------------------------------------------------

    @OptIn(ExperimentalStdlibApi::class)
    private fun writeOpoPacket(session: PodSession, activeSocket: BluetoothSocket, packet: OpoPacket) {
        val frames = OpoV1Framer.encode(packet, session.negotiatedMtu)
        val sensitive = RfcommSessionRouter.isSensitiveDevicePacket(packet)
        synchronized(session.writeLock) {
            if (session.socket !== activeSocket) return@synchronized
            for (frame in frames) {
                if (!sensitive) {
                    RfcommLog.d(mContext, "RFCOMM/TX", "[${session.address}] ${frame.toHexString(HexFormat.UpperCase)}")
                }
                activeSocket.outputStream.write(frame)
            }
            activeSocket.outputStream.flush()
        }
    }

    @OptIn(ExperimentalStdlibApi::class)
    private fun writeRawBytes(
        session: PodSession,
        activeSocket: BluetoothSocket,
        bytes: ByteArray,
        sensitive: Boolean,
    ) {
        synchronized(session.writeLock) {
            if (session.socket !== activeSocket) return@synchronized
            if (!sensitive) {
                RfcommLog.d(mContext, "RFCOMM/TX", "[${session.address}] ${bytes.toHexString(HexFormat.UpperCase)}")
            }
            activeSocket.outputStream.write(bytes)
            activeSocket.outputStream.flush()
        }
    }

    private fun sendOpoCommand(
        session: PodSession,
        cmd: Int,
        payload: ByteArray = ByteArray(0),
        requestReason: String? = null,
    ) {
        val packet = packetFactory.create(session.address, cmd, payload)
        sendOpoPacket(session, packet, requestReason)
    }

    @OptIn(ExperimentalStdlibApi::class)
    private fun sendOpoPacket(
        session: PodSession,
        packet: OpoPacket,
        requestReason: String? = null,
    ) {
        if (session.link.parked || !session.isConnected || sessions[session.address] !== session) return
        if (session.yieldedForHeytap) {
            Log.d(TAG, "[${session.address}] sendOpoPacket skipped while SPP yielded for HeyMelody")
            return
        }
        if (requestReason != null) reconnectNowForRequest(session, requestReason)
        val currentSocket = session.socket ?: return
        try {
            session.controls.onOtherRequest(packet)
            writeOpoPacket(session, currentSocket, packet)
        } catch (e: IOException) {
            FeedbackFaults.record("control_error", "control_send", e, packet.baseCmd)
            Log.e(TAG, "[${session.address}] Send packet failed", e)
            RfcommLog.e(mContext, TAG, "[${session.address}] send failed: ${e.message.orEmpty()}")
            scheduleReconnect(session, "send error", failedSocket = currentSocket)
        }
    }

    @OptIn(ExperimentalStdlibApi::class)
    private fun sendPacketSafe(
        session: PodSession,
        packetBytes: ByteArray,
        requestReason: String? = null,
    ) {
        if (session.link.parked || !session.isConnected || sessions[session.address] !== session) return
        val decoded = decodeLegacyFrameToOpoPacket(packetBytes)
        if (decoded != null) {
            val finalPacket = if (RfcommSessionRouter.shouldPreserveExplicitSeq(decoded)) {
                decoded
            } else {
                decoded.copy(seq = packetFactory.nextSeq(session.address))
            }
            sendOpoPacket(session, finalPacket, requestReason)
            return
        }
        if (session.yieldedForHeytap) {
            Log.d(TAG, "[${session.address}] sendPacketSafe skipped while SPP yielded for HeyMelody")
            return
        }
        if (requestReason != null) reconnectNowForRequest(session, requestReason)
        val currentSocket = session.socket ?: return
        try {
            writeRawBytes(session, currentSocket, packetBytes, sensitive = Tier1Protocol.isSourceDevicePacket(packetBytes))
        } catch (e: IOException) {
            FeedbackFaults.record("control_error", "control_send", e)
            Log.e(TAG, "[${session.address}] Send raw packet failed", e)
            RfcommLog.e(mContext, TAG, "[${session.address}] send failed: ${e.message.orEmpty()}")
            scheduleReconnect(session, "send error", failedSocket = currentSocket)
        }
    }

    @OptIn(ExperimentalStdlibApi::class)
    fun sendDebugHex(hex: String) {
        val session = activeSession() ?: return
        sendDebugHex(session, hex)
    }

    @OptIn(ExperimentalStdlibApi::class)
    private fun sendDebugHex(session: PodSession, hex: String) {
        val normalized = hex.filterNot { it.isWhitespace() || it == ':' || it == '-' }
        if (normalized.isEmpty() || normalized.length % 2 != 0 || !normalized.all {
                it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F'
            }
        ) {
            RfcommLog.e(mContext, "RFCOMM/DEBUG", "invalid HEX: $hex")
            return
        }
        val packet = normalized.hexToByteArray()
        RfcommLog.i(mContext, "RFCOMM/DEBUG", "[${session.address}] send ${packet.size} bytes")
        if (session.yieldedForHeytap) return
        reconnectNowForRequest(session, "rfcomm debug send")
        val currentSocket = session.socket ?: return
        try {
            writeRawBytes(session, currentSocket, packet, sensitive = false)
        } catch (e: IOException) {
            RfcommLog.e(mContext, TAG, "[${session.address}] debug send failed: ${e.message.orEmpty()}")
            scheduleReconnect(session, "debug send error", failedSocket = currentSocket)
        }
    }

    // ---------------------------------------------------------------------
    // 控制指令（按 PodSession 隔离，含 Clip2 !ancSupported 保护）
    // ---------------------------------------------------------------------

    private fun setGameMode(session: PodSession, enabled: Boolean) {
        val caps = capabilitiesFor(session)
        if (!caps.gameModeSupported) return
        session.autoGameModeJob?.cancel()
        writeFeature(session, caps.gameModeFeatureId, enabled)
    }

    private suspend fun enableGameModeOnConnect(session: PodSession) {
        repeat(3) { attempt ->
            if (!session.isConnected || sessions[session.address] !== session || mContext == null) return

            val attemptStartedMs = SystemClock.elapsedRealtime()
            Log.d(TAG, "[${session.address}] Auto game mode: attempt=${attempt + 1}, feature=${session.gameModeFeatureId}")
            sendGameModePackets(session, true, "auto game mode")

            delay(300)
            if (!session.isConnected) return
            sendOpoPacket(
                session,
                OpoProtocolCodec.buildFeatureQuery(
                    featureIds = RfcommSessionRouter.INIT_FEATURE_QUERY_IDS,
                    seq = packetFactory.nextSeq(session.address),
                ),
            )

            delay(if (attempt == 0) 700 else 1_500)
            if (session.lastGameModeStatusUpdateMs >= attemptStartedMs && session.currentGameMode) {
                return
            }
            Log.d(TAG, "[${session.address}] Auto game mode: attempt ${attempt + 1} did not verify, retrying")
        }
    }

    private fun sendGameModePackets(session: PodSession, enabled: Boolean, requestReason: String? = null) {
        sendPacketSafe(session, Enums.gameModePacket(enabled, session.gameModeFeatureId), requestReason)
    }

    private fun setTransparencyVocalEnhancement(session: PodSession, enabled: Boolean) {
        if (!capabilitiesFor(session).control.noise.voicePassthrough) {
            Log.d(TAG, "[${session.address}] voice passthrough unsupported")
            return
        }
        Log.d(TAG, "[${session.address}] setTransparencyVocalEnhancement: $enabled")
        session.currentTransparencyVocalEnhancement = enabled
        changeUITransparencyVocalEnhancementStatus(session, enabled)
        val packet = if (enabled) {
            Enums.TRANSPARENCY_VOCAL_ENHANCEMENT_ON
        } else {
            Enums.TRANSPARENCY_VOCAL_ENHANCEMENT_OFF
        }
        CoroutineScope(Dispatchers.IO).launch {
            sendPacketSafe(session, packet, "transparency vocal enhancement control")
            delay(350)
            sendStatusQueryPackets(session, immediateReconnect = false)
        }
    }

    @OptIn(ExperimentalStdlibApi::class)
    private fun setSpatialAudioMode(session: PodSession, mode: Int, confirmed: Boolean, senderPackage: String?) {
        val caps = capabilitiesFor(session)
        if (!caps.allowsSpatial(mode)) return
        val now = SystemClock.elapsedRealtime()
        val mutualExclusion = mode != SpatialAudioMode.OFF && caps.spatialHiResMutex && caps.hiResSupported
        val busy = session.hiResSwitchJob?.isActive == true || session.hiResCodecRetryInFlight ||
            modeSwitches.waiting(session.address, now) || modeSwitches.settling(session.address, now, session.audioLink)
        val action = HiResCoordinationPolicy.spatialChange(
            mutualExclusion, session.currentHiRes.takeIf { session.hiResStateKnown }, busy, confirmed,
        )
        if (action == HiResCoordinationPolicy.SpatialChange.WAIT || action == HiResCoordinationPolicy.SpatialChange.CONFIRM) {
            if (!busy && !session.hiResStateKnown && session.socket != null) {
                CoroutineScope(Dispatchers.IO).launch { queryHiRes(session, force = false) }
            }
            if (session.spatialKnown) {
                val actual = session.currentSpatialAudioMode
                changeUISpatialAudioStatus(session, actual)
                sendExternalPodsStatusBroadcast(session, OppoPodsAction.ACTION_PODS_SPATIAL_AUDIO_CHANGED) {
                    putExtra("mode", actual)
                }
            }
            if (action == HiResCoordinationPolicy.SpatialChange.CONFIRM) changeUIHiResStatus(session, true)
            val reason = if (action == HiResCoordinationPolicy.SpatialChange.CONFIRM)
                OppoPodsAction.EXTRA_SPATIAL_HI_RES_CONFLICT else OppoPodsAction.EXTRA_SPATIAL_HI_RES_CHECKING
            if (senderPackage == "com.milink.service") {
                sendExternalPodsStatusBroadcast(session, OppoPodsAction.ACTION_PODS_CONTROL_FAILURE) { putExtra(reason, true) }
            } else {
                sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_CONTROL_FAILURE, forConnectionPopup = true) {
                    putExtra(reason, true)
                }
            }
            return
        }
        modeSwitches.cancelSpatial(session.address)
        if (action == HiResCoordinationPolicy.SpatialChange.TURN_OFF_HI_RES) {
            // Changing Hi-Res can reboot the buds. Continue on the confirmed surviving link.
            setHiRes(session, false, spatialAfter = mode)
            return
        }
        if (mutualExclusion && loadHiResDesired(session.address) == true) {
            // The current readback is already OFF. Do not issue a redundant Hi-Res write.
            saveHiResDesired(session.address, false)
        }
        sendSpatialMode(session, mode)
    }

    private fun finishSpatialSwitch(session: PodSession) {
        if (!session.isConnected || sessions[session.address] !== session || session.socket == null ||
            session.link.parked || session.yieldedForHeytap || !session.hiResReadOff || session.currentHiRes
        ) return
        val target = modeSwitches.takeSpatial(
            session.address, SystemClock.elapsedRealtime(), session.audioLink, session.currentHiRes
        ) ?: return
        Log.i(TAG, "Hi-Res off confirmed, applying spatial mode=$target")
        sendSpatialMode(session, target)
    }

    private fun sendSpatialMode(session: PodSession, mode: Int) {
        val caps = capabilitiesFor(session)
        if (!caps.allowsSpatial(mode)) return
        if (caps.spatialSoundSwitchSupported) {
            val id = GameModeFeature.FREE4_SPATIAL_SOUND
            val enabled = mode != SpatialAudioMode.OFF
            val address = session.address
            var seq = packetFactory.nextSeq(address)
            if (seq == Enums.HI_RES_SEQ) seq = packetFactory.nextSeq(address)
            submitControl(
                session, id, OpoProtocolCodec.buildFeatureSet(id, enabled, seq),
                query = { OpoProtocolCodec.buildFeatureQuery(listOf(id), packetFactory.nextSeq(address)) },
            ) { reply ->
                val actual = SpatialSwitchResult.value(reply.readback, reply.ack)
                if (actual != null) {
                    session.currentSpatialAudioMode = if (actual) SpatialAudioMode.FIXED else SpatialAudioMode.OFF
                    changeUISpatialAudioStatus(session, session.currentSpatialAudioMode)
                } else if (session.spatialKnown) {
                    changeUISpatialAudioStatus(session, session.currentSpatialAudioMode)
                }
                if (actual != enabled) controlFailure(session, reply.rejected && actual == null)
            }
            return
        }
        if (!caps.spatialAudioSupported) return
        val address = session.address
        val before = session.spatialNotifyRevision
        submitControl(
            session, OpoCmd.SET_SPATIAL_AUDIO,
            packetFactory.create(address, OpoCmd.SET_SPATIAL_AUDIO, byteArrayOf(mode.toByte())),
            query = { packetFactory.create(address, OpoCmd.QUERY_SPATIAL_AUDIO) },
        ) { reply ->
            val actual = SpatialSwitchResult.confirmedMode(
                reply.readback?.let { SpatialAudioParser.parseQuery(it.payload) }?.takeIf { caps.allowsSpatial(it) },
                before, session.spatialNotifyRevision, session.currentSpatialAudioMode,
            )
            Log.i(TAG, "Spatial requested=$mode status=" + reply.status + " read=" + actual)
            if (actual != null) {
                session.currentSpatialAudioMode = actual
                changeUISpatialAudioStatus(session, actual)
            }
            if (reply.rejected || actual != mode) controlFailure(session, reply.rejected)
        }
    }

    @OptIn(ExperimentalStdlibApi::class)
    private fun setEqPreset(session: PodSession, presetId: Int) {
        val caps = capabilitiesFor(session)
        if (presetId !in 0..255 || (caps.eqPresets.none { it.id == presetId } &&
                (!caps.customEqSupported || session.currentDeviceEqPresets.none { it.id == presetId }))
        ) {
            controlFailure(session)
            return
        }
        if (session.controls.pending(Cmd.SET_EQ_DETAIL)) {
            controlFailure(session)
            return
        }
        val address = session.address
        submitControl(
            session, Cmd.SET_EQ_DETAIL,
            packetFactory.create(address, Cmd.SET_EQ, byteArrayOf(presetId.toByte())),
            query = { packetFactory.create(address, Cmd.QUERY_EQ_PRESET) },
        ) { reply ->
            val actual = reply.readback?.let { EqPresetParser.parse(it.toCompatFrameBytes()) }
            if (actual != null) {
                session.currentEqPreset = actual
                changeUIEqPreset(session, actual)
            }
            if (reply.rejected || actual != presetId) controlFailure(session, reply.rejected)
        }
    }

    private fun scheduleAutoGameModeOnConnect(session: PodSession, waitForProductId: Boolean) {
        if (!session.autoGameModeEnabled || !session.isConnected) return
        session.autoGameModeJob?.cancel()
        session.autoGameModeJob = CoroutineScope(Dispatchers.IO).launch {
            if (waitForProductId && session.currentProductId == null) delay(1_200)
            if (!session.isConnected || !session.autoGameModeEnabled || sessions[session.address] !== session) {
                return@launch
            }
            val caps = capabilitiesFor(session)
            if (!caps.gameModeSupported) return@launch
            session.gameModeFeatureId = caps.gameModeFeatureId
            enableGameModeOnConnect(session)
        }
    }

    private fun saveEqPreset(
        session: PodSession,
        original: EqDevicePreset?,
        id: Int,
        name: String,
        frequencies: List<Int>,
        gains: List<Int>,
        minValue: Int,
        maxValue: Int,
    ) {
        val capabilities = capabilitiesFor(session)
        val current = session.currentDeviceEqPresets
        val builtInIds = capabilities.eqPresets.map { it.id }.toSet()
        val custom = current.filter { it.id !in builtInIds }
        val cleanName = name.trim()
        val bands = frequencies.ifEmpty { capabilities.customEqFrequencies.ifEmpty { EqDefaults.FREQUENCIES } }
        val limit = capabilities.customEqMaxPresets
        if (!capabilities.customEqSupported || id !in 0..255 || cleanName.isBlank() ||
            cleanName.toByteArray(Charsets.UTF_8).size > EqDefaults.MAX_NAME_BYTES ||
            (id != 0 && !EqDetailsParser.matchesOriginal(custom.singleOrNull { it.id == id }, original)) ||
            (id == 0 && limit > 0 && custom.size >= limit) ||
            bands.size !in 1..32 || bands.size != gains.size || bands.any { it !in 1..0xFFFF } ||
            minValue !in -128..127 || maxValue !in minValue..127 || gains.any { it !in minValue..maxValue }
        ) {
            controlFailure(session)
            return
        }
        val originalIds = current.map { it.id }.toSet() + builtInIds
        writeEqDetails(session, OppoPackets.buildSaveEqualizer(id, cleanName, bands, gains, minValue, maxValue)) { entries ->
            entries.any {
                (if (id == 0) it.id !in originalIds && it.id > 0 else it.id == id) &&
                    it.name == cleanName && it.frequencies == bands && it.gains == gains
            }
        }
    }

    private fun deleteEqPreset(session: PodSession, entry: EqDevicePreset) {
        val caps = capabilitiesFor(session)
        val current = session.currentDeviceEqPresets.singleOrNull { it.id == entry.id }
        if (!caps.customEqSupported || current == null || current.id !in 1..255 ||
            !EqDetailsParser.matchesOriginal(current, entry) ||
            caps.eqPresets.any { it.id == current.id }
        ) {
            controlFailure(session)
            return
        }
        writeEqDetails(session, OppoPackets.buildDeleteEqualizer(current)) { entries ->
            entries.none { it.id == current.id }
        }
    }

    private fun writeEqDetails(
        session: PodSession,
        encoded: ByteArray,
        confirmed: (List<EqDevicePreset>) -> Boolean,
    ) {
        if (session.controls.pending(Cmd.SET_EQ_DETAIL)) {
            controlFailure(session)
            return
        }
        val payload = decodeLegacyFrameToOpoPacket(encoded)?.payload ?: return
        val address = session.address
        submitControl(
            session, Cmd.SET_EQ_DETAIL,
            packetFactory.create(address, Cmd.SET_EQ_DETAIL, payload),
            query = { packetFactory.create(address, Cmd.QUERY_EQ_ALL, byteArrayOf(1, 5)) },
            settleMs = 450,
        ) { reply ->
            val entries = reply.readback?.let { EqDetailsParser.parseAll(it.toCompatFrameBytes()) }
            if (entries != null) {
                val previous = session.currentDeviceEqPresets
                session.currentDeviceEqPresets = entries
                val selected = entries.firstOrNull { it.selected }
                if (selected != null) {
                    session.currentEqPreset = selected.id
                } else if (previous.any { it.id == session.currentEqPreset } &&
                    entries.none { it.id == session.currentEqPreset }
                ) {
                    session.currentEqPreset = -1
                    sendOpoPacket(session, packetFactory.create(address, Cmd.QUERY_EQ_PRESET))
                }
                changeUIEqPreset(session, session.currentEqPreset)
            }
            if (reply.rejected || entries == null || !confirmed(entries)) controlFailure(session, reply.rejected)
        }
    }

    @OptIn(ExperimentalStdlibApi::class)
    private fun setDualDeviceConnection(session: PodSession, enabled: Boolean): Unit = synchronized(session) {
        if (!capabilitiesFor(session).dualDeviceSupported) return
        if (enabled && HeadsetStateDispatcher.leConnection?.blocksDual(session.device) == true) {
            controlFailure(session, rejected = true)
            return
        }
        writeFeature(session, GameModeFeature.DUAL_DEVICE_CONNECTION, enabled)
    }

    @OptIn(ExperimentalStdlibApi::class)
    private fun setHiRes(session: PodSession, enabled: Boolean, auto: Boolean = false, spatialAfter: Int? = null) {
        if (auto && session.hiResRestoreAttempts >= MAX_HIRES_RESTORE_ATTEMPTS) return
        if (!auto) modeSwitches.cancelSpatial(session.address)
        val capabilities = capabilitiesFor(session)
        if (!capabilities.hiResSupported) {
            Log.w(TAG, "[${session.address}] setHiRes ignored: device does not advertise Hi-Res support")
            RfcommLog.w(mContext, TAG, "[${session.address}] setHiRes ignored: model has no Hi-Res capability")
            changeUIHiResStatus(session, session.currentHiRes)
            return
        }
        if (enabled && capabilities.spatialHiResMutex &&
            session.currentSpatialAudioMode != SpatialAudioMode.OFF
        ) {
            Log.w(TAG, "[${session.address}] setHiRes ignored: spatial audio is on (mutex)")
            RfcommLog.w(mContext, TAG, "[${session.address}] setHiRes ignored: spatial audio on (mutex)")
            changeUIHiResStatus(session, session.currentHiRes)
            return
        }
        Log.i(TAG, "[${session.address}] setHiRes: $enabled (auto=$auto)")
        RfcommLog.i(mContext, TAG, "[${session.address}] setHiRes: $enabled (auto=$auto)")
        if (!auto) {
            session.hiResRestoreAttempts = 0
            saveHiResDesired(session.address, enabled)
        } else {
            session.hiResRestoreAttempts++
        }
        session.hiResCodecRetried = false
        session.hiResSwitchJob?.cancel()
        session.hiResSwitchJob = null
        session.hiResCodecDeferred?.complete(null)
        session.hiResCodecDeferred = null

        if (!enabled) {
            session.hiResReadOff = false
            modeSwitches.begin(session.address, SystemClock.elapsedRealtime(), session.audioLink, spatialAfter)
            clearHiResCodecLock(session, force = true)
            session.hiResSwitchJob = CoroutineScope(Dispatchers.IO).launch {
                val status = writeHiResAndAwaitAck(session, false)
                if (!session.isConnected || sessions[session.address] !== session) return@launch
                if (status != null && status != 0) {
                    modeSwitches.clear(session.address)
                    controlFailure(session, rejected = true)
                }
                queryHiRes(session, force = true)
                if (spatialAfter != null) {
                    delay(AudioModeSwitches.SETTLE_MS)
                    finishSpatialSwitch(session)
                }
            }
            return
        }

        // 开启 Hi-Res 前必须先确认系统 A2DP 已切至 LHDC；禁止在 AAC 下盲写耳机，避免 status=2 拒绝与假状态。
        session.hiResSwitchJob = CoroutineScope(Dispatchers.IO).launch {
            val codecResult = awaitEnsureHiResCodec(session)
            if (!session.isConnected || sessions[session.address] !== session) return@launch
            if (capabilitiesFor(session).spatialHiResMutex &&
                session.currentSpatialAudioMode != SpatialAudioMode.OFF
            ) {
                clearHiResCodecLock(session, force = true)
                changeUIHiResStatus(session, session.currentHiRes)
                return@launch
            }
            if (!HiResCoordinationPolicy.shouldSendBudHiResCommand(enabled = true, codecResult)) {
                Log.w(TAG, "[${session.address}] Hi-Res aborted: A2DP codec failed to switch to LHDC ($codecResult)")
                RfcommLog.w(mContext, TAG, "[${session.address}] Hi-Res aborted before bud write: codecResult=$codecResult")
                clearHiResCodecLock(session, force = true)
                changeUIHiResStatus(session, session.currentHiRes)
                if (!auto) {
                    saveHiResDesired(session.address, session.currentHiRes)
                    controlFailure(session)
                }
                return@launch
            }
            session.hiResCodecSessionActive = true
            if (codecResult == HiresCodecResult.APPLIED) {
                delay(150)
                if (!session.isConnected || sessions[session.address] !== session) return@launch
            }
            modeSwitches.begin(session.address, SystemClock.elapsedRealtime(), session.audioLink)
            val writeStatus = writeHiResAndAwaitAck(session, true)
            if (!session.isConnected || sessions[session.address] !== session) return@launch
            if (writeStatus == 0) {
                session.hiResRestoreAttempts = 0
            } else {
                if (writeStatus != null) {
                    modeSwitches.clear(session.address)
                    if (!auto) controlFailure(session, rejected = true)
                }
                Log.w(TAG, "[${session.address}] Hi-Res write did not succeed cleanly (status=$writeStatus), querying truth")
            }
            queryHiRes(session, force = true)
        }
    }

    private fun writeHiRes(session: PodSession, enabled: Boolean) {
        session.lastHiResWriteMs = SystemClock.elapsedRealtime()
        sendPacketSafe(session, Enums.hiResPacket(enabled), "hi-res audio control")
    }

    /**
     * 下发耳机 Hi-Res 指令并等待 ACK 确认：
     * - 优先发送兼容的 `0x0403` feature `0x18`；
     * - 若设备协议位图声明支持 `OpoCmd.SET_HIGH_AUDIO` (`0x041A`) 且 `0x0403` 不支持或被拒，则通过 `ProtocolRegistry` 走 `0x041A`。
     */
    private suspend fun writeHiResAndAwaitAck(session: PodSession, enabled: Boolean): Int? {
        val supportsSetFeature = !session.protocolBitmapReceived ||
            isCommandSupported(session, OpoCmd.SET_FEATURE_SWITCH)
        val supportsSetHighAudio = session.protocolBitmapReceived &&
            isCommandSupported(session, OpoCmd.SET_HIGH_AUDIO)

        var featureAckStatus: Int? = null
        if (supportsSetFeature || !supportsSetHighAudio) {
            val deferred = CompletableDeferred<Int?>()
            session.hiResAckDeferred?.cancel()
            session.hiResAckDeferred = deferred
            writeHiRes(session, enabled)
            featureAckStatus = withTimeoutOrNull(HI_RES_ACK_TIMEOUT_MS) { deferred.await() }
            if (session.hiResAckDeferred === deferred) session.hiResAckDeferred = null
            if (featureAckStatus == 0) return 0
        }

        val useHighAudio = HiResCoordinationPolicy.shouldUseHighAudioCommand(
            protocolBitmapReceived = session.protocolBitmapReceived,
            supportsSetHighAudio = supportsSetHighAudio,
            supportsSetFeatureSwitch = supportsSetFeature,
            featureWriteRejected = featureAckStatus != null && featureAckStatus != 0,
        )
        if (!useHighAudio) {
            if (session.isConnected && sessions[session.address] === session) {
                val operation = if (featureAckStatus == null) "control_timeout" else "control_rejected"
                FeedbackFaults.record("control_error", operation, command = OpoCmd.SET_FEATURE_SWITCH, status = featureAckStatus)
            }
            return featureAckStatus
        }

        val codecType = HiResCoordinationPolicy.selectOpoHighAudioCodecType(
            supportedOpoCodecs = session.supportedOpoCodecs,
            currentOpoCodec = session.currentOpoCodec,
        )
        val highAudioDeferred = CompletableDeferred<Int?>()
        session.hiResHighAudioAckDeferred?.cancel()
        session.hiResHighAudioAckDeferred = highAudioDeferred
        session.lastHiResWriteMs = SystemClock.elapsedRealtime()
        sendOpoPacket(
            session,
            OpoProtocolCodec.buildHighAudioSet(
                codecType = codecType,
                hiRes = enabled,
                allCap = false,
                seq = packetFactory.nextSeq(session.address),
            ),
            requestReason = "hi-res high audio control",
        )
        val highAudioAck = withTimeoutOrNull(HI_RES_ACK_TIMEOUT_MS) { highAudioDeferred.await() }
        if (session.hiResHighAudioAckDeferred === highAudioDeferred) session.hiResHighAudioAckDeferred = null
        if (highAudioAck != 0 && session.isConnected && sessions[session.address] === session) {
            val operation = if (highAudioAck == null) "control_timeout" else "control_rejected"
            FeedbackFaults.record("control_error", operation, command = OpoCmd.SET_HIGH_AUDIO, status = highAudioAck)
        }
        return highAudioAck ?: featureAckStatus
    }

    private fun hiResDesiredKey(address: String) = "hi_res_desired_${address.uppercase()}"

    private fun hiResMemory(): SharedPreferences? =
        mContext?.getSharedPreferences("oppopods_hires_memory", Context.MODE_PRIVATE)

    private fun advancedPrefs(): SharedPreferences? =
        mContext?.getSharedPreferences(ADVANCED_PREFS_NAME, Context.MODE_PRIVATE)

    private fun advancedPrefKey(address: String, base: String): String =
        "${base}_${address.uppercase()}"

    private fun savedAutoSwitch(address: String): Boolean? {
        val key = advancedPrefKey(address, PREF_AUTO_SWITCH_LINK)
        return advancedPrefs()?.takeIf { it.contains(key) }?.getBoolean(key, false)
    }

    private fun saveHiResDesired(address: String, enabled: Boolean) {
        hiResMemory()?.edit()?.putBoolean(hiResDesiredKey(address), enabled)?.apply()
    }

    private fun loadHiResDesired(address: String): Boolean? {
        val prefs = hiResMemory() ?: return null
        val key = hiResDesiredKey(address)
        return if (prefs.contains(key)) prefs.getBoolean(key, false) else null
    }

    private fun sendInternalBroadcast(intent: Intent) {
        val context = mContext ?: return
        val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true)
        context.sendBroadcast(intent, null, options.toBundle())
    }

    private fun scheduleAudioFallback(session: PodSession) {
        fun live() = sessions[session.address] === session && session.isConnected &&
            !session.link.parked && !session.yieldedForHeytap

        if (!live()) return
        session.audioStartup.schedule(SystemClock.elapsedRealtime()) {
            CoroutineScope(Dispatchers.IO).launch {
                // Let the earbuds initiate A2DP/HFP. SPP, battery and popup run immediately.
                delay(AudioProfileStartup.FALLBACK_MS)
                if (!live()) return@launch
                sendInternalBroadcast(
                    Intent(ACTION_ENSURE_AUDIO_PROFILES).putExtra(EXTRA_A2DP_ADDRESS, session.address)
                )
            }
        }
    }

    private suspend fun queryHiRes(session: PodSession, force: Boolean) {
        if (!capabilitiesFor(session).hiResSupported) return
        val now = SystemClock.elapsedRealtime()
        if (!force && session.hiResStateKnown) return
        if (!force && now - session.lastHiResQueryMs < HI_RES_QUERY_MIN_INTERVAL_MS) return
        session.lastHiResQueryMs = now
        sendPacketSafe(session, Enums.hiResQueryPacket())
    }

    private fun applyHiResState(session: PodSession, enabled: Boolean, source: String) {
        if (!enabled && session.hiResCodecRetryInFlight) {
            Log.i(TAG, "[${session.address}] Ignoring stale Hi-Res=false while switching to LHDC")
            RfcommLog.i(mContext, TAG, "[${session.address}] Ignoring stale Hi-Res=false during codec switch")
            return
        }
        session.hiResStateKnown = true
        if (session.currentHiRes != enabled) {
            Log.i(TAG, "[${session.address}] Hi-Res state: $enabled (from $source)")
            RfcommLog.i(mContext, TAG, "[${session.address}] Hi-Res state=$enabled (from $source)")
        }
        if (enabled) {
            session.hiResRestoreAttempts = 0
        }
        session.currentHiRes = enabled
        changeUIHiResStatus(session, enabled)
        if (source == "query") {
            session.hiResReadOff = !enabled
            if (!enabled) finishSpatialSwitch(session)
        }

        val capabilities = capabilitiesFor(session)
        val spatialBlocked = capabilities.spatialHiResMutex && session.spatialKnown &&
            session.currentSpatialAudioMode != SpatialAudioMode.OFF
        val desired = loadHiResDesired(session.address)
        val now = SystemClock.elapsedRealtime()
        val writeSettled = now - session.lastHiResWriteMs >= HI_RES_WRITE_WINDOW_MS
        val reconcileElapsed = now - session.lastHiResReconcileMs >= HI_RES_RECONCILE_INTERVAL_MS
        val operationInFlight = session.hiResSwitchJob?.isActive == true || session.hiResCodecRetryInFlight ||
            modeSwitches.waiting(session.address, now)

        val action = HiResCoordinationPolicy.decideHiResReconcileAction(
            reportedEnabled = enabled,
            desired = desired,
            spatialBlocked = spatialBlocked,
            writeSettled = writeSettled,
            reconcileIntervalElapsed = reconcileElapsed,
            restoreAttempts = session.hiResRestoreAttempts,
            maxRestoreAttempts = MAX_HIRES_RESTORE_ATTEMPTS,
            operationInFlight = operationInFlight,
        )
        when (action) {
            HiResCoordinationPolicy.HiResReconcileAction.RESTORE_DESIRED -> {
                val targetDesired = desired ?: return
                session.lastHiResReconcileMs = now
                Log.i(TAG, "[${session.address}] Hi-Res restoring remembered preference: $targetDesired")
                RfcommLog.i(mContext, TAG, "[${session.address}] Hi-Res restoring remembered preference: $targetDesired")
                setHiRes(session, targetDesired, auto = true)
            }
            HiResCoordinationPolicy.HiResReconcileAction.ENSURE_CODEC_KEEP_ACTIVE -> {
                if (!session.hiResCodecSessionActive && !session.hiResCodecRetryInFlight) {
                    requestHiResCodec(session)
                }
            }
            HiResCoordinationPolicy.HiResReconcileAction.CLEAR_CODEC_LOCK -> {
                if (spatialBlocked && enabled && !operationInFlight && writeSettled && reconcileElapsed) {
                    session.lastHiResReconcileMs = now
                    saveHiResDesired(session.address, false)
                    setHiRes(session, false, auto = true)
                } else {
                    clearHiResCodecLock(session)
                }
            }
            HiResCoordinationPolicy.HiResReconcileAction.NONE -> Unit
        }
    }

    private val nextCodecRequest = java.util.concurrent.atomic.AtomicLong()

    private suspend fun awaitEnsureHiResCodec(session: PodSession): HiresCodecResult? {
        val context = mContext ?: return null
        val deferred = CompletableDeferred<HiresCodecResult?>()
        session.hiResCodecDeferred?.complete(null)
        session.hiResCodecDeferred = deferred
        session.hiResCodecRetryInFlight = true
        session.hiResCodecRetryNeedsWrite = false
        val generation = nextCodecRequest.incrementAndGet()
        session.hiResCodecRequestGeneration = generation
        val address = session.address
        RfcommLog.i(context, TAG, "[$address] Hi-Res: requesting LHDC link before bud write")
        sendInternalBroadcast(Intent(ACTION_ENSURE_HIRES_CODEC)
            .putExtra(EXTRA_A2DP_ADDRESS, address).putExtra(EXTRA_HIRES_REQUEST, generation))
        val result = withTimeoutOrNull(HI_RES_CODEC_TIMEOUT_MS + 500L) {
            deferred.await()
        }
        if (session.hiResCodecDeferred === deferred) {
            session.hiResCodecDeferred = null
        }
        if (generation == session.hiResCodecRequestGeneration && session.hiResCodecRetryInFlight) {
            session.hiResCodecRetryInFlight = false
            session.hiResCodecRetryNeedsWrite = false
            Log.w(TAG, "[$address] Hi-Res codec switch timed out")
            RfcommLog.w(mContext, TAG, "[$address] Hi-Res codec switch timed out")
            return result ?: HiresCodecResult.TIMEOUT
        }
        return result
    }

    private fun requestHiResCodec(session: PodSession, retryWrite: Boolean = false) {
        val context = mContext ?: return
        if (session.hiResCodecRetryInFlight) {
            if (retryWrite) session.hiResCodecRetryNeedsWrite = true
            return
        }
        session.hiResCodecRetryInFlight = true
        session.hiResCodecRetryNeedsWrite = retryWrite
        val generation = nextCodecRequest.incrementAndGet()
        session.hiResCodecRequestGeneration = generation
        val address = session.address
        RfcommLog.i(context, TAG, "[$address] Hi-Res: requesting LHDC link (retryWrite=$retryWrite)")
        sendInternalBroadcast(Intent(ACTION_ENSURE_HIRES_CODEC)
            .putExtra(EXTRA_A2DP_ADDRESS, address).putExtra(EXTRA_HIRES_REQUEST, generation))
        CoroutineScope(Dispatchers.IO).launch {
            delay(HI_RES_CODEC_TIMEOUT_MS)
            if (generation == session.hiResCodecRequestGeneration && session.hiResCodecRetryInFlight) {
                session.hiResCodecRetryInFlight = false
                session.hiResCodecRetryNeedsWrite = false
                session.hiResCodecDeferred?.complete(HiresCodecResult.TIMEOUT)
                Log.w(TAG, "[$address] Hi-Res codec switch timed out")
                RfcommLog.w(mContext, TAG, "[$address] Hi-Res codec switch timed out")
            }
        }
    }

    private fun handleHiResCodecResult(intent: Intent) {
        val address = intent.getStringExtra(EXTRA_A2DP_ADDRESS) ?: return
        val session = sessionFor(address) ?: return
        val request = intent.getLongExtra(EXTRA_HIRES_REQUEST, 0L)
        if (request == 0L || session.hiResCodecRequestGeneration != request) return
        val rawResult = intent.getStringExtra(EXTRA_HIRES_CODEC_RESULT)
        val parsed = rawResult?.let { name -> runCatching { HiresCodecResult.valueOf(name) }.getOrNull() }
        val wasWaiting = session.hiResCodecRetryInFlight || session.hiResCodecDeferred != null
        if (!wasWaiting) return
        session.hiResCodecRetryInFlight = false
        session.hiResCodecRequestGeneration = 0L
        val needsWrite = session.hiResCodecRetryNeedsWrite
        session.hiResCodecRetryNeedsWrite = false
        RfcommLog.i(mContext, TAG, "[${session.address}] Hi-Res codec switch result: $rawResult (retryWrite=$needsWrite)")
        val applied = parsed == HiresCodecResult.APPLIED || parsed == HiresCodecResult.ALREADY_LHDC
        if (applied) {
            session.hiResCodecSessionActive = true
        }
        val deferred = session.hiResCodecDeferred
        session.hiResCodecDeferred = null
        if (deferred != null) {
            deferred.complete(parsed)
            return
        }
        if (applied && session.currentHiRes && needsWrite) {
            CoroutineScope(Dispatchers.IO).launch {
                delay(150)
                if (session.currentHiRes && sessions[session.address] === session) {
                    writeHiResAndAwaitAck(session, true)
                    queryHiRes(session, force = true)
                }
            }
        } else if (!applied && needsWrite && session.currentHiRes) {
            CoroutineScope(Dispatchers.IO).launch { queryHiRes(session, force = true) }
        }
    }

    private fun clearHiResCodecLock(session: PodSession, force: Boolean = false) {
        if (!force && !session.hiResCodecSessionActive && !session.hiResCodecRetryInFlight) return
        if (mContext == null) return
        session.hiResCodecRetryInFlight = false
        session.hiResCodecRetryNeedsWrite = false
        session.hiResCodecSessionActive = false
        session.hiResCodecRequestGeneration = 0L
        session.hiResCodecDeferred?.complete(null)
        session.hiResCodecDeferred = null
        sendInternalBroadcast(Intent(ACTION_CLEAR_HIRES_CODEC).putExtra(EXTRA_A2DP_ADDRESS, session.address))
    }

    private fun cycleAnc(session: PodSession) {
        val caps = capabilitiesFor(session)
        if (!caps.ancSupported) {
            Log.d(TAG, "[${session.address}] cycleAnc ignored: ANC unsupported")
            return
        }
        val cycle = if (caps.adaptiveSupported) {
            listOf(2, 4, 3, 1)
        } else {
            listOf(2, 3, 1)
        }
        val currentIndex = cycle.indexOf(if (session.currentAnc in 5..8) 2 else session.currentAnc)
        val next = cycle[(currentIndex + 1).floorMod(cycle.size)]
        setANCMode(session, next)
    }

    private fun capabilitiesFor(session: PodSession): DeviceCapabilities {
        return detectDeviceCapabilities(
            context = mContext,
            deviceName = session.deviceName(),
            productId = session.currentProductId,
        ).forFirmware(session.tier1State)
    }

    private fun Int.floorMod(divisor: Int): Int = ((this % divisor) + divisor) % divisor

    private fun applyAncReadback(session: PodSession, compatFrame: ByteArray): Boolean {
        val caps = capabilitiesFor(session)
        val ancResult = AncModeParser.parse(compatFrame, caps.ancImplementation, caps.control.noise)
        if (ancResult != null) {
            Log.d(TAG, "[${session.address}] ANC mode received: $ancResult")
            session.currentAnc = when (ancResult) {
                NoiseControlMode.OFF -> 1
                NoiseControlMode.NOISE_CANCELLATION -> 2
                NoiseControlMode.NOISE_CANCELLATION_SMART -> 5
                NoiseControlMode.NOISE_CANCELLATION_LIGHT -> 6
                NoiseControlMode.NOISE_CANCELLATION_MEDIUM -> 7
                NoiseControlMode.NOISE_CANCELLATION_DEEP -> 8
                NoiseControlMode.TRANSPARENCY -> 3
                NoiseControlMode.ADAPTIVE -> 4
            }
            changeUIAncStatus(session, session.currentAnc)

            TransparencyVocalEnhancementParser.parse(compatFrame)?.let { vocal ->
                Log.d(TAG, "[${session.address}] Transparency vocal enhancement received: $vocal")
                session.currentTransparencyVocalEnhancement = vocal
                changeUITransparencyVocalEnhancementStatus(session, vocal)
            }
            return true
        }
        return false
    }

    private fun setANCMode(session: PodSession, mode: Int) {
        val caps = capabilitiesFor(session)
        if (!caps.ancSupported) {
            Log.d(TAG, "[${session.address}] setANCMode($mode) ignored: ANC unsupported")
            return
        }
        Log.d(TAG, "[${session.address}] setANCMode: $mode")
        val payload = caps.control.noise.payload(mode) ?: return
        val address = session.address
        val previouslyConfirmed = session.currentAnc
        if (session.socket == null || session.link.parked || session.yieldedForHeytap) {
            changeUIAncStatus(session, previouslyConfirmed)
            controlFailure(session)
            reconnectNowForRequest(session, "ANC unavailable")
            return
        }
        submitControl(
            session, 0x040400, packetFactory.create(address, OpoCmd.SET_ANC_CYCLE, payload),
            query = { packetFactory.create(address, OpoCmd.QUERY_ANC_MODE, byteArrayOf(1, 1)) },
            settleMs = 350,
        ) { reply ->
            val read = reply.readback?.let { applyAncReadback(session, it.toCompatFrameBytes()) } == true
            if (!read) changeUIAncStatus(session, session.currentAnc)
            if (reply.rejected || (!read && session.currentAnc == previouslyConfirmed && mode != previouslyConfirmed)) {
                val battery = session.currentBatteryParams
                val bothCharging = battery?.left?.isCharging == true && battery.right?.isCharging == true
                val checkWear = DeviceControlPolicy.suggestWearing(
                    mode, reply.status, session.currentWearStatus, bothCharging,
                )
                Log.i(TAG, "ANC requested=$mode response=${reply.status} read=$read checkWear=$checkWear")
                controlFailure(session, reply.rejected, checkWear)
            }
        }
    }

    fun queryBattery() {
        val session = activeSession() ?: return
        CoroutineScope(Dispatchers.IO).launch {
            sendOpoCommand(session, OpoCmd.QUERY_BATTERY, requestReason = "battery query")
        }
    }

    fun queryStatus(immediateReconnect: Boolean = true) {
        val session = activeSession() ?: return
        queryStatusForSession(session, immediateReconnect)
    }

    fun queryStatusFor(address: String?, immediateReconnect: Boolean = true) {
        val session = sessionFor(address) ?: return
        queryStatusForSession(session, immediateReconnect)
    }

    private fun queryStatusForSession(session: PodSession, immediateReconnect: Boolean) {
        CoroutineScope(Dispatchers.IO).launch {
            sendStatusQueryPackets(session, immediateReconnect)
        }
    }

    private suspend fun sendStatusQueryPackets(session: PodSession, immediateReconnect: Boolean = true) {
        if (session.link.parked || (!immediateReconnect && session.socket == null)) return
        val reason = if (immediateReconnect) "status query" else null
        val caps = capabilitiesFor(session)
        sendOpoPacket(
            session,
            OpoProtocolCodec.buildFeatureQuery(
                featureIds = RfcommSessionRouter.INIT_FEATURE_QUERY_IDS,
                seq = packetFactory.nextSeq(session.address),
            ),
            requestReason = reason,
        )
        delay(50)
        sendOpoCommand(session, OpoCmd.QUERY_BATTERY, requestReason = reason)
        if (caps.ancSupported) {
            delay(50)
            sendOpoCommand(session, OpoCmd.QUERY_ANC_MODE, byteArrayOf(0x01, 0x01), requestReason = reason)
        }
        if (caps.eqPresets.isNotEmpty() || caps.customEqSupported) {
            delay(50)
            sendOpoCommand(session, OpoCmd.QUERY_EQ_PRESET, requestReason = reason)
        }
        if (caps.customEqSupported) {
            delay(50)
            sendPacketSafe(session, OppoPackets.buildQueryAllEqualizers(), reason)
        }
        if (caps.hiResSupported || (session.protocolBitmapReceived && isCommandSupported(session, OpoCmd.QUERY_CODEC_LIST))) {
            delay(40)
            sendOpoCommand(session, OpoCmd.QUERY_CODEC_LIST, requestReason = reason)
            delay(40)
            sendOpoCommand(session, OpoCmd.QUERY_CURRENT_CODEC, requestReason = reason)
        }
        delay(50)
        queryHiRes(session, force = true)
        if (caps.spatialAudioSupported && !caps.spatialSoundSwitchSupported &&
            !session.controls.pending(OpoCmd.SET_SPATIAL_AUDIO)
        ) {
            delay(45)
            sendOpoCommand(session, OpoCmd.QUERY_SPATIAL_AUDIO, requestReason = reason)
        }
        queryTier1Status(session, reason)
    }

    private suspend fun queryTier1Status(session: PodSession, reason: String?) {
        val caps = capabilitiesFor(session)
        val startSocket = session.socket ?: return
        if (session.link.parked) return
        val ctrl = caps.control
        val t1 = caps.tier1
        val packets = mutableListOf<ByteArray>()

        if (ctrl.actions.isNotEmpty() || ctrl.longPressTypeMask != 0) {
            packets += Tier1Protocol.buildQueryKeyFunctions(ctrl)
        }
        if (ctrl.supportsCycle && caps.ancSupported) {
            if (ctrl.longPressTypeMask != 0) {
                packets += Tier1Protocol.buildQueryAncCycle(3)
                packets += Tier1Protocol.buildQueryAncCycle(4)
            } else {
                packets += Tier1Protocol.buildQueryAncCycle(1)
            }
        }
        if (ctrl.tapLevelSettingSupported) {
            packets += Tier1Protocol.buildTapLevelQuery()
        }
        val linkAudio = t1.linkAudio
        if (linkAudio != null) {
            packets += OppoPackets.buildPacket(LinkAudio.VOLUME_QUERY)
            linkAudio.bassQuery?.let { packets += OppoPackets.buildPacket(it) }
        } else if (t1.bassEngineSupported) {
            packets += Tier1Protocol.buildBassEngineQuery()
        }
        if (t1.promptVolumeSupported) {
            packets += Tier1Protocol.buildPromptVolumeQuery()
        }
        if (t1.personalNoiseSupported) {
            packets += Tier1Protocol.buildPersonalNoiseExistQuery()
        }
        if (t1.smartCallSupported) {
            packets += Tier1Protocol.buildSmartCallQuery()
        }
        packets += Tier1Protocol.buildFirmwareQuery()
        if (t1.gameSoundTypes.isNotEmpty()) {
            packets += Tier1Protocol.buildGameSoundQuery()
        }
        val supportsDualDeviceQuery = t1.multiDeviceListSupported ||
            (t1.multiDeviceMinVersions.isEmpty() && session.protocolBitmapReceived &&
                isCommandSupported(session, OpoCmd.QUERY_MULTI_CONNECT_DEVICES))
        if (supportsDualDeviceQuery) {
            packets += Tier1Protocol.buildSourceDevicesQuery()
        }
        if (DeviceControlPolicy.canPrioritize(t1, session.tier1State)) {
            packets += Tier1Protocol.buildPreferredDeviceQuery()
        }
        if (t1.headMotionSupported) {
            packets += Tier1Protocol.buildHeadMotionQuery()
        }
        val switchFeatureIds = buildList {
            if (linkAudio != null) addAll(linkAudio.switches)
            if (caps.spatialSoundSwitchSupported) add(GameModeFeature.FREE4_SPATIAL_SOUND)
            if (t1.wearDetectionSupported) add(Tier1FeatureId.WEAR_DETECTION)
            if (t1.vocalEnhanceSupported) add(Tier1FeatureId.VOCAL_ENHANCE)
            if (t1.personalNoiseSupported) add(Tier1FeatureId.PERSONAL_NOISE)
            if (t1.cameraShutterSupported) add(Tier1FeatureId.CAMERA_SHUTTER)
            if (t1.deviceLostRemindSupported) add(Tier1FeatureId.DEVICE_LOST_REMIND)
            if (t1.longPowerSupported) add(Tier1FeatureId.LONG_POWER)
            if (t1.smartCallSupported) add(Tier1FeatureId.SMART_CALL)
            if (t1.controlAutoVolumeSupported) add(Tier1FeatureId.CONTROL_AUTO_VOLUME)
            if (t1.adaptiveVolumeSupported) add(Tier1FeatureId.ADAPTIVE_VOLUME)
            if (ctrl.longPressVolumeSupported) {
                add(Tier1FeatureId.LONG_PRESS_VOLUME)
                add(OpoFeatureId.LONG_PRESS_VOLUME)
            }
            if (t1.sleepDetectionSupported) add(Tier1FeatureId.SLEEP_DETECTION)
            if (t1.headMotionSupported) add(Tier1FeatureId.HEAD_MOTION)
        }
        if (switchFeatureIds.isNotEmpty()) {
            packets += Tier1Protocol.buildFeatureQuery(switchFeatureIds)
        }
        // Some firmware omits optional IDs from a multi-feature response. Probe 0x1C
        // separately once per socket before treating an absent value as unavailable.
        if (t1.controlAutoVolumeSupported && session.tier1State.controlAutoVolumeEnabled == null &&
            session.smartVolumeProbeLink != session.audioLink
        ) {
            session.smartVolumeProbeLink = session.audioLink
            packets += Tier1Protocol.buildFeatureQuery(listOf(Tier1FeatureId.CONTROL_AUTO_VOLUME))
        }
        for (pkt in packets) {
            delay(45)
            if (session.link.parked || session.socket !== startSocket) return
            sendPacketSafe(session, pkt, reason)
        }
    }

    // ---------------------------------------------------------------------
    // Tier 1 / Tier 2 状态更新与协议处理器（全部绑定到 PodSession）
    // ---------------------------------------------------------------------

    private fun updateTier1State(session: PodSession, transform: (Tier1FeatureState) -> Tier1FeatureState) {
        val changed = synchronized(session.tier1StateLock) {
            val next = transform(session.tier1State)
            if (next == session.tier1State) {
                null
            } else {
                session.tier1State = next
                next
            }
        }
        if (changed != null) changeUITier1State(session, changed)
    }

    private fun applyLinkSwitches(session: PodSession, values: Map<Int, Boolean>) {
        if (values.isEmpty()) return
        updateTier1State(session) { state ->
            state.copy(linkAudio = state.linkAudio.copy(switches = state.linkAudio.switches + values))
        }
    }

    private fun applyTier1FeatureMap(session: PodSession, features: Map<Int, Boolean>) {
        if (features.isEmpty()) return
        features[GameModeFeature.FREE4_SPATIAL_SOUND]?.let { enabled ->
            if (capabilitiesFor(session).spatialSoundSwitchSupported &&
                !session.controls.pending(GameModeFeature.FREE4_SPATIAL_SOUND)
            ) {
                session.currentSpatialAudioMode = if (enabled) SpatialAudioMode.FIXED else SpatialAudioMode.OFF
                changeUISpatialAudioStatus(session, session.currentSpatialAudioMode)
            }
        }
        updateTier1State(session) { cur ->
            var next = cur
            features[Tier1FeatureId.WEAR_DETECTION]?.let { next = next.copy(wearDetectionEnabled = it) }
            features[Tier1FeatureId.VOCAL_ENHANCE]?.let { next = next.copy(vocalEnhanceEnabled = it) }
            features[Tier1FeatureId.PERSONAL_NOISE]?.let {
                next = next.copy(personalNoiseEnabled = it, personalNoiseKnown = true)
            }
            features[Tier1FeatureId.SMART_CALL]?.let { next = next.copy(smartCallEnabled = it) }
            features[Tier1FeatureId.CONTROL_AUTO_VOLUME]?.let {
                next = next.copy(controlAutoVolumeEnabled = it)
            }
            features[Tier1FeatureId.ADAPTIVE_VOLUME]?.let {
                next = next.copy(adaptiveVolumeEnabled = it)
            }
            (features[OpoFeatureId.LONG_PRESS_VOLUME] ?: features[Tier1FeatureId.LONG_PRESS_VOLUME])?.let {
                next = next.copy(longPressVolumeEnabled = it)
            }
            features[Tier1FeatureId.CAMERA_SHUTTER]?.let {
                next = next.copy(cameraShutterEnabled = it)
            }
            features[Tier1FeatureId.DEVICE_LOST_REMIND]?.let {
                next = next.copy(deviceLostRemindEnabled = it)
            }
            features[Tier1FeatureId.LONG_POWER]?.let {
                next = next.copy(longPowerEnabled = it)
            }
            features[Tier1FeatureId.SLEEP_DETECTION]?.let {
                next = next.copy(sleepDetectionEnabled = it)
            }
            features[Tier1FeatureId.HEAD_MOTION]?.let {
                next = next.copy(headMotionEnabled = it)
            }
            next
        }
    }

    private fun handleTier1Packet(
        session: PodSession,
        opoPacket: OpoPacket,
        compatFrame: ByteArray,
    ): Boolean {
        if ((opoPacket.cmd and 0xFFFF) in setOf(
                Tier1Cmd.GAME_SOUND_SET_RESPONSE,
                Tier1Cmd.HEAD_MOTION_SET_RESPONSE,
                Tier1Cmd.HOST_STATE_RESPONSE,
            )
        ) {
            return true
        }
        Tier1Protocol.parseFirmware(compatFrame)?.let { entries ->
            val previous = capabilitiesFor(session).tier1
            updateTier1State(session) { it.copy(firmwareEntries = entries) }
            val current = capabilitiesFor(session).tier1
            if (!previous.multiDeviceListSupported && current.multiDeviceListSupported) {
                sendPacketSafe(session, Tier1Protocol.buildSourceDevicesQuery(), "firmware confirmed")
            }
            if (!previous.personalNoiseSupported && current.personalNoiseSupported) {
                sendPacketSafe(session, Tier1Protocol.buildPersonalNoiseExistQuery(), "firmware confirmed")
            }
            return true
        }
        Tier1Protocol.parseGameSound(compatFrame)?.let { state ->
            updateTier1State(session) { it.copy(gameSound = state) }
            return true
        }
        Tier1Protocol.parseSourceDevices(compatFrame)?.let { devices ->
            updateTier1State(session) {
                it.copy(
                    sourceDevices = devices,
                    sourceDevicesKnown = true,
                )
            }
            return true
        }
        Tier1Protocol.parsePreferredDevice(compatFrame)?.let { preferred ->
            updateTier1State(session) {
                it.copy(
                    preferredDevice = preferred,
                    multiDeviceControlSupported = true,
                )
            }
            return true
        }
        // Late or unsolicited management ACKs cannot authorize the next operation.
        if (opoPacket.cmd == Tier1Cmd.MULTI_CONNECT_RESPONSE) return true
        Tier1Protocol.parseHeadMotionType(compatFrame)?.let { type ->
            updateTier1State(session) { it.copy(headMotionType = type) }
            return true
        }
        Tier1Protocol.parseKeyFunctions(compatFrame)?.let { list ->
            updateTier1State(session) { it.copy(keyFunctions = list) }
            return true
        }
        // Find requests are handled by sequence in ControlTransactions.
        if (Tier1Protocol.parseFindDeviceAck(compatFrame) != null) return true
        Tier1Protocol.parsePersonalNoiseExist(compatFrame)?.let { exist ->
            updateTier1State(session) { it.copy(personalNoiseExist = exist) }
            return true
        }
        Tier1Protocol.parsePersonalNoiseActionAck(compatFrame)?.let { ack ->
            updateTier1State(session) { cur ->
                if (ack == 0) {
                    if (session.lastPersonalNoiseRequestedAction == PersonalNoiseConst.ACTION_APPLY_EXISTING) {
                        cur.copy(
                            personalNoiseEnabled = true,
                            personalNoiseKnown = true,
                            personalNoiseMeasuring = false,
                            personalNoiseErrorCode = null,
                        )
                    } else if (session.lastPersonalNoiseRequestedAction == PersonalNoiseConst.ACTION_CANCEL) {
                        cur.copy(personalNoiseMeasuring = false, personalNoiseErrorCode = null)
                    } else {
                        cur.copy(personalNoiseMeasuring = true, personalNoiseErrorCode = null, personalNoiseResultCode = null)
                    }
                } else {
                    cur.copy(
                        personalNoiseMeasuring = false,
                        personalNoiseErrorCode = ack,
                    )
                }
            }
            return true
        }
        Tier1Protocol.parsePersonalNoiseResultEvent(compatFrame)?.let { code ->
            updateTier1State(session) { cur ->
                cur.copy(
                    personalNoiseMeasuring = false,
                    personalNoiseResultCode = code,
                    personalNoiseErrorCode = null,
                    personalNoiseExist = if (code == PersonalNoiseConst.RESULT_SUCCESS) true else cur.personalNoiseExist,
                    personalNoiseEnabled = if (code == PersonalNoiseConst.RESULT_SUCCESS) true else cur.personalNoiseEnabled,
                    personalNoiseKnown = if (code == PersonalNoiseConst.RESULT_SUCCESS) true else cur.personalNoiseKnown,
                )
            }
            if (code == PersonalNoiseConst.RESULT_SUCCESS) {
                CoroutineScope(Dispatchers.IO).launch {
                    delay(120)
                    sendPacketSafe(
                        session,
                        Tier1Protocol.buildFeatureQuery(listOf(Tier1FeatureId.PERSONAL_NOISE)),
                        "refresh personal noise switch",
                    )
                }
            }
            return true
        }
        if (opoPacket.cmd in setOf(0x8110, 0x8124, 0x812C, 0x841B, 0x8407, 0x0508)) {
            val profile = capabilitiesFor(session).tier1.linkAudio
            if (profile != null) {
                updateTier1State(session) { current ->
                    val sound = profile.decode(opoPacket, current.linkAudio)
                    if (sound == null) current else current.copy(linkAudio = sound)
                }
                return true
            }
        }
        Tier1Protocol.parseBassEngine(compatFrame)?.let { bass ->
            updateTier1State(session) { it.copy(bassEngine = bass) }
            return true
        }
        Tier1Protocol.parseBassEngineAck(compatFrame)?.let { status ->
            if (status != 0) {
                CoroutineScope(Dispatchers.IO).launch {
                    delay(150)
                    sendPacketSafe(session, Tier1Protocol.buildBassEngineQuery(), "refresh bass engine")
                }
            }
            return true
        }
        Tier1Protocol.parsePromptVolume(compatFrame)?.let { vol ->
            updateTier1State(session) { it.copy(promptVolume = vol) }
            return true
        }
        Tier1Protocol.parseTapLevel(compatFrame)?.let { tap ->
            updateTier1State(session) { it.copy(tapLevel = tap) }
            return true
        }
        Tier1Protocol.parseSmartCall(compatFrame)?.let { enabled ->
            updateTier1State(session) { it.copy(smartCallEnabled = enabled) }
            return true
        }
        return false
    }

    private fun handleTier1KeyFunctionsSet(session: PodSession, intent: Intent) {
        val control = capabilitiesFor(session).control
        val rawJson = intent.getStringExtra(OppoPodsAction.EXTRA_KEY_FUNCTIONS_JSON) ?: return
        val entries = runCatching {
            Json.decodeFromString(ListSerializer(KeyFunctionEntry.serializer()), rawJson)
        }.getOrNull() ?: return
        if (!RealmeLinkProfiles.permits(control, entries)) return
        val address = session.address
        val payload = decodeLegacyFrameToOpoPacket(Tier1Protocol.buildSetKeyFunctions(entries))?.payload ?: return
        submitControl(
            session, Tier1Cmd.KEY_FUNCTION_SET,
            packetFactory.create(address, Tier1Cmd.KEY_FUNCTION_SET, payload),
            query = { packetFactory.create(address, Tier1Cmd.KEY_FUNCTION_QUERY, RealmeLinkProfiles.keyQuery(control)) },
            settleMs = 150,
        ) { reply ->
            val actual = reply.readback?.let { Tier1Protocol.parseKeyFunctions(it.toCompatFrameBytes()) }
            if (actual != null) updateTier1State(session) { it.copy(keyFunctions = actual) }
            if (reply.rejected || actual == null || !actual.containsAll(entries)) {
                controlFailure(session, reply.rejected)
            }
        }
    }

    private fun setTier1AncCycle(session: PodSession, type: Int, mask: Int) {
        val caps = capabilitiesFor(session)
        if (!caps.ancSupported || !caps.control.supportsCycle || mask == 0 || type !in setOf(1, 3, 4)) return
        if (caps.tier1.linkAudio != null && (!LinkAudio.validCycle(type, mask) ||
            !LinkAudio.validCycle(type, session.tier1State.ancCycleMasks[type] ?: 0))) return
        val allowed = caps.control.ancCycleModes.fold(0) { bits, item -> bits or (1 shl item.protocolIndex) }
        if ((mask and allowed) != mask) return
        val payload = decodeLegacyFrameToOpoPacket(Tier1Protocol.buildSetAncCycle(type, mask))?.payload ?: return
        val address = session.address
        submitControl(
            session, 0x040400 + type, packetFactory.create(address, OpoCmd.SET_ANC_CYCLE, payload),
            query = { packetFactory.create(address, OpoCmd.QUERY_ANC_MODE, byteArrayOf(2, type.toByte())) },
            settleMs = 160,
        ) { reply ->
            val actual = reply.readback?.let { Tier1Protocol.parseAncCycle(it.toCompatFrameBytes()) }
                ?.takeIf { it.type == type }
            Log.i(TAG, "ANC cycle kind=$type requested=$mask status=" + reply.status + " read=" + actual?.mask)
            if (actual != null) {
                updateTier1State(session) { it.copy(ancCycleMasks = it.ancCycleMasks + (type to actual.mask)) }
            }
            if (reply.rejected || actual?.mask != mask) controlFailure(session, reply.rejected)
        }
    }

    private fun isAnyEarbudWearing(session: PodSession): Boolean =
        session.currentWearStatus.left == WearState.WEARING || session.currentWearStatus.right == WearState.WEARING

    private fun isPhoneCallActive(): Boolean {
        val audio = mContext?.getSystemService(AudioManager::class.java) ?: return false
        return audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION
    }

    private fun setTier1FindDevice(session: PodSession, ringing: Boolean) {
        if (ringing && !capabilitiesFor(session).tier1.findDeviceSupported) return
        if (ringing && (isAnyEarbudWearing(session) || isPhoneCallActive())) {
            Log.w(TAG, "[${session.address}] FindDevice blocked for ear/call safety")
            controlFailure(session, checkWear = isAnyEarbudWearing(session))
            return
        }
        if (ringing && (session.link.parked || session.yieldedForHeytap || session.socket == null)) {
            controlFailure(session)
            return
        }
        if (ringing) updateTier1State(session) { it.copy(findDeviceStarting = true) }
        val packet = packetFactory.create(
            session.address, Tier1Cmd.FIND_DEVICE_SET, byteArrayOf(if (ringing) 1 else 0),
        )
        // A stop replaces a pending start immediately. Replies belong to the request sequence.
        submitControl(session, Tier1Cmd.FIND_DEVICE_SET, packet, query = null) { reply ->
            if (reply.acknowledged && !reply.rejected) {
                if (ringing && (isAnyEarbudWearing(session) || isPhoneCallActive())) {
                    setTier1FindDevice(session, false)
                } else {
                    updateTier1State(session) { it.copy(findDeviceRinging = ringing, findDeviceStarting = false) }
                }
            } else {
                controlFailure(session, reply.rejected)
                if (ringing && !reply.acknowledged) {
                    // The earbuds may have started even if the ACK was lost.
                    setTier1FindDevice(session, false)
                } else if (ringing) {
                    updateTier1State(session) { it.copy(findDeviceStarting = false) }
                }
            }
        }
    }

    private fun performTier1PersonalNoiseAction(session: PodSession, action: Int) {
        if (action != PersonalNoiseConst.ACTION_CANCEL && !capabilitiesFor(session).tier1.personalNoiseSupported) return
        session.lastPersonalNoiseRequestedAction = action
        when (action) {
            PersonalNoiseConst.ACTION_START -> {
                updateTier1State(session) {
                    it.copy(personalNoiseMeasuring = true, personalNoiseResultCode = null, personalNoiseErrorCode = null)
                }
            }
            PersonalNoiseConst.ACTION_CANCEL -> {
                updateTier1State(session) { it.copy(personalNoiseMeasuring = false) }
            }
        }
        CoroutineScope(Dispatchers.IO).launch {
            sendPacketSafe(session, Tier1Protocol.buildPersonalNoiseAction(action), "personal noise action=$action")
        }
    }

    private fun controlFailure(session: PodSession, rejected: Boolean = false, checkWear: Boolean = false) {
        sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_CONTROL_FAILURE) {
            putExtra(OppoPodsAction.EXTRA_CHECK_WEAR, checkWear)
            putExtra(OppoPodsAction.EXTRA_CONTROL_REJECTED, rejected)
        }
    }

    private fun submitControl(
        session: PodSession,
        key: Int,
        write: OpoPacket,
        query: (() -> OpoPacket)?,
        settleMs: Long = 220,
        complete: (ControlTransactions.Reply) -> Unit,
    ): Unit = synchronized(session) {
        val socket = session.socket
        if (socket == null || session.link.parked || session.yieldedForHeytap || sessions[session.address] !== session) {
            FeedbackFaults.record("control_error", "control_unavailable", command = write.baseCmd)
            controlFailure(session)
            reconnectNowForRequest(session, "control unavailable")
            return
        }
        session.controls.submit(
            key, write, query, settleMs,
            send = { packet ->
                if (session.socket === socket && sessions[session.address] === session) {
                    try {
                        writeOpoPacket(session, socket, packet)
                    } catch (error: IOException) {
                        if (session.socket === socket) {
                            FeedbackFaults.record("control_error", "control_send", error, packet.baseCmd)
                            scheduleReconnect(session, "control send failed", failedSocket = socket)
                        }
                    }
                }
            },
        ) { reply ->
            if (session.socket === socket && !session.link.parked && sessions[session.address] === session) {
                val failure = when {
                    reply.rejected -> "control_rejected"
                    !reply.acknowledged && reply.readback == null -> "control_timeout"
                    query != null && reply.readback == null -> "control_readback_missing"
                    else -> null
                }
                if (failure != null) {
                    FeedbackFaults.record("control_error", failure, command = write.baseCmd, status = reply.status)
                }
                complete(reply)
            }
        }
    }

    private fun writeFeature(session: PodSession, id: Int, enabled: Boolean) {
        // Hi-Res uses a reserved legacy sequence even when its ACK has no feature ID.
        var seq = packetFactory.nextSeq(session.address)
        if (seq == Enums.HI_RES_SEQ) seq = packetFactory.nextSeq(session.address)
        val command = OpoProtocolCodec.buildFeatureSet(id, enabled, seq)
        submitControl(
            session, id, command,
            query = { OpoProtocolCodec.buildFeatureQuery(listOf(id), packetFactory.nextSeq(session.address)) },
        ) { reply ->
            val profile = capabilitiesFor(session).tier1.linkAudio?.takeIf { id in it.switches }
            val actual = reply.readback?.let {
                if (profile != null) profile.features(it)[id] else DeviceControlPolicy.readFeature(it, id)
            }
            if (actual != null) {
                if (profile != null) applyLinkSwitches(session, mapOf(id to actual))
                when (id) {
                    GameModeFeature.DUAL_DEVICE_CONNECTION -> {
                        session.currentDualDeviceConnection = actual
                        changeUIDualDeviceConnectionStatus(session, actual)
                        if (!reply.rejected && actual == enabled) restoreAutoSwitch(session)
                    }
                    GameModeFeature.MAIN, GameModeFeature.LOW_LATENCY -> {
                        session.currentGameMode = actual
                        session.lastGameModeStatusUpdateMs = SystemClock.elapsedRealtime()
                        changeUIGameModeStatus(session, actual)
                    }
                    else -> applyTier1FeatureMap(session, mapOf(id to actual))
                }
            }
            if (id == Tier1FeatureId.CAMERA_SHUTTER) {
                saveCameraArm(session, enabled && actual == true && !reply.rejected)
            }
            if (!reply.rejected && reply.readback != null && actual != enabled) {
                FeedbackFaults.record("control_error", "control_mismatch", command = command.baseCmd, status = reply.status)
            }
            if (reply.rejected || actual != enabled) controlFailure(session, reply.rejected)
        }
    }

    private fun setTier1FeatureSwitch(session: PodSession, featureId: Int, enabled: Boolean) {
        if (!DeviceControlPolicy.canWriteSwitch(capabilitiesFor(session), session.tier1State, featureId)) {
            controlFailure(session)
            return
        }
        writeFeature(session, featureId, enabled)
    }

    private fun setTier1SmartCall(session: PodSession, enabled: Boolean) {
        if (!capabilitiesFor(session).tier1.smartCallSupported) return
        submitControl(
            session, Tier1FeatureId.SMART_CALL,
            packetFactory.create(session.address, OpoCmd.SET_SMART_CALL, byteArrayOf(if (enabled) 1 else 0)),
            query = { packetFactory.create(session.address, OpoCmd.QUERY_SMART_CALL) },
        ) { reply ->
            val actual = reply.readback?.let { Tier1Protocol.parseSmartCall(it.toCompatFrameBytes()) }
            if (actual != null) updateTier1State(session) { it.copy(smartCallEnabled = actual) }
            if (reply.rejected || actual != enabled) controlFailure(session, reply.rejected)
        }
    }

    private fun setLinkSound(session: PodSession, band: Int, value: Int) {
        val profile = capabilitiesFor(session).tier1.linkAudio ?: return
        val operation = profile.write(session.tier1State.linkAudio, band, value) ?: return
        val address = session.address
        submitControl(session, operation.cmd * 256 + band,
            packetFactory.create(address, operation.cmd, operation.payload),
            query = { packetFactory.create(address, operation.query) },
        ) { reply ->
            val actual = reply.readback?.let { packet ->
                profile.decode(packet, session.tier1State.linkAudio)
            }
            if (actual != null) {
                updateTier1State(session) { state ->
                    val sound = if (band == 0) state.linkAudio.copy(enhanced = actual.enhanced)
                        else state.linkAudio.copy(levels = actual.levels)
                    state.copy(linkAudio = sound)
                }
            }
            if (reply.rejected || actual?.value(band) != value) controlFailure(session, reply.rejected)
        }
    }

    private fun setTier1BassEngine(session: PodSession, minValue: Int, maxValue: Int, value: Int) {
        val caps = capabilitiesFor(session).tier1
        if (caps.linkAudio != null || !caps.bassEngineSupported || minValue > maxValue) return
        val clamped = value.coerceIn(minValue, maxValue)
        updateTier1State(session) { cur ->
            cur.copy(bassEngine = BassEngineState(minValue, maxValue, clamped, known = true))
        }
        CoroutineScope(Dispatchers.IO).launch {
            sendPacketSafe(session, Tier1Protocol.buildBassEngineSet(minValue, maxValue, clamped), "set bass engine $clamped")
        }
    }

    private fun setTier1PromptVolume(session: PodSession, volume: Int) {
        val t1 = capabilitiesFor(session).tier1
        if (!t1.promptVolumeSupported) return
        val clamped = volume.coerceIn(t1.promptVolumeMin, t1.promptVolumeMax)
        updateTier1State(session) { it.copy(promptVolume = clamped) }
        CoroutineScope(Dispatchers.IO).launch {
            sendPacketSafe(session, Tier1Protocol.buildPromptVolumeSet(clamped), "set prompt volume $clamped")
        }
    }

    private fun setTier1TapLevel(session: PodSession, level: Int) {
        if (!capabilitiesFor(session).control.tapLevelSettingSupported) return
        val clamped = level.coerceIn(1, 5)
        updateTier1State(session) { cur -> cur.copy(tapLevel = cur.tapLevel.copy(value = clamped, known = true)) }
        CoroutineScope(Dispatchers.IO).launch {
            sendPacketSafe(session, Tier1Protocol.buildTapLevelSet(clamped), "set tap level $clamped")
        }
    }

    private fun setTier1GameSound(session: PodSession, type: Int) {
        val caps = capabilitiesFor(session).tier1
        if (caps.gameSoundTypes.isEmpty()) return
        if (type !in caps.gameSoundTypes) return
        val normalized = type
        updateTier1State(session) { cur ->
            cur.copy(gameSound = cur.gameSound.copy(selectedType = normalized, known = true))
        }
        CoroutineScope(Dispatchers.IO).launch {
            sendPacketSafe(session, Tier1Protocol.buildSetGameSound(normalized), "set game sound $normalized")
            delay(220)
            sendPacketSafe(session, Tier1Protocol.buildGameSoundQuery(), "refresh game sound")
        }
    }

    private fun saveCameraArm(session: PodSession, enabled: Boolean) {
        advancedPrefs()?.edit()
            ?.putBoolean(advancedPrefKey(session.address, PREF_CAMERA_SHUTTER_ARMED), enabled)?.apply()
        updateTier1State(session) { it.copy(cameraShutterArmed = enabled) }
    }

    private fun setCameraShutterArmed(session: PodSession, enabled: Boolean) {
        // Disarm locally immediately. Require a positive readback before enabling the trigger.
        if (!enabled) saveCameraArm(session, false)
        if (!capabilitiesFor(session).tier1.cameraShutterSupported) return
        writeFeature(session, Tier1FeatureId.CAMERA_SHUTTER, enabled)
    }

    private fun triggerCameraShutter(session: PodSession) {
        if (!session.tier1State.cameraShutterArmed) return
        if (!capabilitiesFor(session).tier1.cameraShutterSupported) return
        val now = SystemClock.elapsedRealtime()
        if (now - session.lastCameraShutterTriggerMs < 1_500L) return
        session.lastCameraShutterTriggerMs = now
        val ctx = mContext ?: return
        val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
        val intent = Intent(OppoPodsAction.ACTION_PODS_CAMERA_SHUTTER_TRIGGER).apply {
            putSessionIdentityExtras(session)
            setClassName(BuildConfig.APPLICATION_ID, "moe.chenxy.oppopods.utils.CameraShutterReceiver")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND or Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
        }
        runCatching { ctx.sendBroadcast(intent, null, options) }
            .onFailure { Log.w(TAG, "[${session.address}] camera shutter broadcast failed", it) }
        Log.i(TAG, "[${session.address}] Remote camera shutter requested by the buds")
    }

    private fun operateMultiConnect(session: PodSession, operation: Int, targetDeviceMac: String): Unit = synchronized(session) {
        if (operation == Tier1Cmd.MULTI_CONNECT_OP_CONNECT &&
            HeadsetStateDispatcher.leConnection?.blocksDual(session.device) == true
        ) {
            controlFailure(session, rejected = true)
            return
        }
        val caps = capabilitiesFor(session).tier1
        if (!DeviceControlPolicy.canManage(caps, session.tier1State.multiDeviceControlSupported)) return
        if (operation == Tier1Cmd.MULTI_CONNECT_OP_REMOVE && !caps.unpairDeviceSupported) return
        val target = RfcommSessionRouter.normalizeMacOrNull(targetDeviceMac) ?: return
        val packet = OpoProtocolCodec.buildMultiConnectActionForAddress(
            opType = operation, address = target, seq = packetFactory.nextSeq(session.address),
        )
        updateTier1State(session) { it.copy(multiDeviceLastError = null) }
        submitControl(
            session, DeviceControlPolicy.MANAGEMENT, packet,
            query = { OpoProtocolCodec.buildMultiConnectQuery(packetFactory.nextSeq(session.address)) },
            settleMs = 800,
        ) { reply ->
            val devices = reply.readback?.let { Tier1Protocol.parseSourceDevices(it.toCompatFrameBytes()) }
            updateTier1State(session) { state ->
                state.copy(
                    sourceDevices = devices ?: state.sourceDevices,
                    sourceDevicesKnown = devices != null || state.sourceDevicesKnown,
                    multiDeviceLastError = reply.status?.takeIf { it != 0 },
                )
            }
            if (!reply.rejected && (devices == null || !DeviceControlPolicy.matchesOperation(operation, target, devices))) {
                controlFailure(session)
            }
            if (DeviceControlPolicy.canPrioritize(caps, session.tier1State)) {
                CoroutineScope(Dispatchers.IO).launch {
                    sendOpoCommand(session, OpoCmd.QUERY_PRIORITY_DEVICE, byteArrayOf(0x02))
                }
            }
        }
    }

    private fun setPreferredDevice(session: PodSession, targetDeviceMac: String?) {
        val caps = capabilitiesFor(session).tier1
        if (!DeviceControlPolicy.canPrioritize(caps, session.tier1State)) return
        val target = targetDeviceMac?.let { RfcommSessionRouter.normalizeMacOrNull(it) ?: return }
        val packet = OpoProtocolCodec.buildMultiConnectActionForAddress(
            opType = moe.chenxy.melody.core.protocol.MultiConnectOp.SET_PRIORITY,
            address = target, autoPriority = target == null, seq = packetFactory.nextSeq(session.address),
        )
        updateTier1State(session) { it.copy(multiDeviceLastError = null) }
        submitControl(
            session, DeviceControlPolicy.MANAGEMENT, packet,
            query = { OpoProtocolCodec.buildPriorityDeviceQuery(seq = packetFactory.nextSeq(session.address)) },
            settleMs = 450,
        ) { reply ->
            val preferred = reply.readback?.let { Tier1Protocol.parsePreferredDevice(it.toCompatFrameBytes()) }
            updateTier1State(session) { state ->
                state.copy(
                    preferredDevice = preferred ?: state.preferredDevice,
                    priorityUnavailable = preferred == null && reply.status == null,
                    multiDeviceLastError = reply.status?.takeIf { it != 0 },
                )
            }
            // A missing priority reply does not invalidate connect/disconnect support.
            if (!reply.rejected && (preferred == null || !preferred.address.equals(target, ignoreCase = true))) {
                controlFailure(session)
            }
        }
    }

    private fun restoreAutoSwitch(session: PodSession) {
        val saved = DeviceControlPolicy.hostSetting(capabilitiesFor(session).tier1, savedAutoSwitch(session.address))
            ?: return
        if (!session.controls.pending(DeviceControlPolicy.HOST)) setAutoSwitchLink(session, saved, restore = true)
    }

    private fun setAutoSwitchLink(session: PodSession, enabled: Boolean, restore: Boolean = false) {
        if (!capabilitiesFor(session).tier1.autoSwitchLinkSupported) return
        val packet = packetFactory.create(
            session.address, OpoCmd.SET_HOST_STATE, byteArrayOf(0x08, 0x00, if (enabled) 1 else 0),
        )
        submitControl(session, DeviceControlPolicy.HOST, packet, query = null) { reply ->
            if (reply.rejected) {
                if (!restore) controlFailure(session, rejected = true)
                return@submitControl
            }
            // This command has no reliable readback. Store only the host preference and
            // indicate separately whether the buds acknowledged it on the current link.
            advancedPrefs()?.edit()
                ?.putBoolean(advancedPrefKey(session.address, PREF_AUTO_SWITCH_LINK), enabled)?.apply()
            updateTier1State(session) {
                it.copy(autoSwitchLinkEnabled = enabled, autoSwitchAcknowledged = reply.status == 0)
            }
        }
    }

    private fun setHeadMotionType(session: PodSession, type: Int) {
        val caps = capabilitiesFor(session).tier1
        if (!caps.headMotionSupported) return
        val normalized = type.coerceIn(0, 1)
        updateTier1State(session) { it.copy(headMotionType = normalized) }
        CoroutineScope(Dispatchers.IO).launch {
            sendPacketSafe(session, Tier1Protocol.buildSetHeadMotionType(normalized), "set head motion type $normalized")
            delay(220)
            sendPacketSafe(session, Tier1Protocol.buildHeadMotionQuery(), "refresh head motion type")
        }
    }

    private fun setDeviceAlias(session: PodSession, alias: String) {
        val device = session.device
        val ok = runCatching {
            val declared = runCatching {
                device.javaClass.getMethod("setAlias", String::class.java)
            }.getOrElse {
                device.javaClass.getDeclaredMethod("setAlias", String::class.java).apply {
                    isAccessible = true
                }
            }
            (declared.invoke(device, alias) as? Boolean) ?: true
        }.getOrDefault(false)
        if (ok) session.cachedDeviceName = alias
        sendAppStatusBroadcast(session, OppoPodsAction.ACTION_PODS_ALIAS_RESULT) {
            putExtra(OppoPodsAction.EXTRA_ALIAS_SUCCESS, ok)
        }
    }

    private fun handleDeviceRequest(
        session: PodSession,
        opoPacket: OpoPacket,
        compatFrame: ByteArray,
    ): Boolean {
        val cmd = opoPacket.cmd and 0xFFFF
        val seq = opoPacket.seq
        return when (cmd) {
            Tier1Cmd.TIME_REQUEST -> {
                CoroutineScope(Dispatchers.IO).launch {
                    sendPacketSafe(
                        session,
                        Tier1Protocol.buildReplyTime(seq, System.currentTimeMillis() / 1000),
                        "time request reply",
                    )
                }
                true
            }
            Tier1Cmd.APP_CAPABILITIES_REQUEST -> {
                CoroutineScope(Dispatchers.IO).launch {
                    sendPacketSafe(session, Tier1Protocol.buildReplyAppCapabilities(seq), "app capabilities reply")
                }
                true
            }
            Tier1Cmd.FREE_MUSIC_REQUEST -> {
                CoroutineScope(Dispatchers.IO).launch {
                    sendPacketSafe(session, Tier1Protocol.buildReplyFreeMusic(seq), "free music reply")
                }
                true
            }
            Tier1Cmd.GAME_EQ_REQUEST -> {
                CoroutineScope(Dispatchers.IO).launch {
                    sendPacketSafe(session, Tier1Protocol.buildReplyGameEq(seq), "game eq reply")
                }
                true
            }
            Tier1Cmd.PHONE_SPATIAL_REQUEST -> {
                CoroutineScope(Dispatchers.IO).launch {
                    sendPacketSafe(session, Tier1Protocol.buildReplyPhoneSpatial(seq), "phone spatial reply")
                }
                true
            }
            Tier1Cmd.CAMERA_STATE_REQUEST -> {
                Log.i(TAG, "[${session.address}] Camera state request from the buds")
                true
            }
            Tier1Cmd.CAMERA_SHUTTER_REQUEST -> {
                // realme 将 0x0502 05/06 复用于寻找手机响铃，不可误触发拍照快门
                val action = CalibrationProtocol.payloadOf(compatFrame)
                    ?.firstOrNull()?.toInt()?.and(0xFF) ?: 0
                if (action != 5 && action != 6) triggerCameraShutter(session)
                true
            }
            else -> false
        }
    }

    fun disconnectAudio(context: Context, device: BluetoothDevice?) {
        val bluetoothAdapter = context.getSystemService(BluetoothManager::class.java).adapter
        MediaControl.sendPause()
        bluetoothAdapter?.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                if (profile == BluetoothProfile.HEADSET) {
                    try {
                        val method = proxy.javaClass.getMethod("disconnect", BluetoothDevice::class.java)
                        method.invoke(proxy, device)
                    } catch (e: Exception) {
                        e.printStackTrace()
                    } finally {
                        bluetoothAdapter.closeProfileProxy(BluetoothProfile.HEADSET, proxy)
                    }
                }
            }

            override fun onServiceDisconnected(profile: Int) {}
        }, BluetoothProfile.HEADSET)

        CoroutineScope(Dispatchers.Default).launch {
            delay(500)
            for (route in routes) {
                if (route.type == MediaRoute2Info.TYPE_BUILTIN_SPEAKER) {
                    Log.d(TAG, "found speaker route $route")
                    mediaRouter?.transferTo(route)
                }
            }
        }

        val session = device?.address?.let(::sessionFor) ?: activeSession()
        if (session != null) {
            setRegularBatteryLevel(session, session.lastTempBatt)
        }
    }

    fun connectAudio(context: Context, device: BluetoothDevice?) {
        val bluetoothAdapter = context.getSystemService(BluetoothManager::class.java).adapter
        bluetoothAdapter?.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                if (profile == BluetoothProfile.HEADSET) {
                    try {
                        val method = proxy.javaClass.getMethod("connect", BluetoothDevice::class.java)
                        method.invoke(proxy, device)
                    } catch (e: Exception) {
                        e.printStackTrace()
                    } finally {
                        bluetoothAdapter.closeProfileProxy(BluetoothProfile.HEADSET, proxy)
                    }
                }
            }

            override fun onServiceDisconnected(profile: Int) {}
        }, BluetoothProfile.HEADSET)

        val target = device?.address?.let(::sessionFor)
        val route = target?.let { session ->
            val allowLe = HeadsetStateDispatcher.preferConnectedLe(session.address)
            val le = if (allowLe) findWearHeadsetRoute(
                session, routes.filter { it.type == MediaRoute2Info.TYPE_BLE_HEADSET },
            ) else null
            le ?: findWearHeadsetRoute(session, routes.filter { it.type == MediaRoute2Info.TYPE_BLUETOOTH_A2DP })
        }
            ?: routes.singleOrNull { candidate ->
                candidate.type == MediaRoute2Info.TYPE_BLUETOOTH_A2DP && candidate.name == device?.name &&
                    (runCatching { callMethod(candidate, "getAddress") as? String }.getOrNull()).isNullOrBlank()
            }
        if (route != null) mediaRouter?.transferTo(route)

        val statusBarManager = context.getSystemService("statusbar") as StatusBarManager
        statusBarManager.setIconVisibility("wireless_headset", true)
        val session = device?.address?.let(::sessionFor) ?: activeSession()
        if (session != null) {
            setRegularBatteryLevel(session, session.lastTempBatt)
        }
    }

    private fun setRegularBatteryLevel(session: PodSession, level: Int) {
        if (level !in 0..100 || sessions[session.address] !== session || session.link.parked) return
        val device = session.device
        if (HeadsetStateDispatcher.publishBatteryLevel(device, level)) {
            if (session.lastVerifiedBattery != level) {
                val actual = runCatching { callMethod(device, "getBatteryLevel") as? Int }.getOrNull()
                Log.i(TAG, "system battery requested=$level readback=$actual")
                session.lastVerifiedBattery = level
            }
            return
        }
        runCatching {
            callMethod(device, "setBatteryLevel", level)
        }.recoverCatching {
            val service = listOf("mAdapterService", "mService")
                .firstNotNullOfOrNull { field -> runCatching { getObjectField(mContext, field) }.getOrNull() }
                ?: throw it
            callMethod(service, "setBatteryLevel", device, level, false)
        }.onFailure {
            Log.w(TAG, "[${session.address}] setRegularBatteryLevel unsupported on this Bluetooth stack: ${it.message}")
        }
    }

    private fun getObjectField(instance: Any?, fieldName: String): Any? {
        if (instance == null) return null
        var cls: Class<*>? = instance.javaClass
        while (cls != null) {
            runCatching {
                return cls.getDeclaredField(fieldName).apply { isAccessible = true }.get(instance)
            }
            cls = cls.superclass
        }
        throw NoSuchFieldException(fieldName)
    }

    private fun callMethod(instance: Any?, methodName: String, vararg args: Any?): Any? {
        if (instance == null) return null
        var cls: Class<*>? = instance.javaClass
        while (cls != null) {
            cls.declaredMethods.firstOrNull { it.name == methodName && it.parameterTypes.size == args.size }?.let {
                it.isAccessible = true
                return it.invoke(instance, *args)
            }
            cls = cls.superclass
        }
        throw NoSuchMethodException(methodName)
    }
}

/**
 * 纯 Kotlin 的 Hi-Res 与 LHDC 状态协调策略（无 Android 运行时依赖，供 JVM 单元测试验证）。
 */
internal object HiResCoordinationPolicy {
    enum class SpatialChange { APPLY, WAIT, CONFIRM, TURN_OFF_HI_RES }

    fun spatialChange(mutualExclusion: Boolean, hiRes: Boolean?, busy: Boolean, confirmed: Boolean): SpatialChange = when {
        !mutualExclusion -> SpatialChange.APPLY
        busy || hiRes == null -> SpatialChange.WAIT
        !hiRes -> SpatialChange.APPLY
        confirmed -> SpatialChange.TURN_OFF_HI_RES
        else -> SpatialChange.CONFIRM
    }

    enum class HiResReconcileAction {
        NONE,
        ENSURE_CODEC_KEEP_ACTIVE,
        CLEAR_CODEC_LOCK,
        RESTORE_DESIRED,
    }

    /**
     * 决定收到耳机上报的 Hi-Res 真值后应当执行的协调动作：
     * - 优先尊重空间音频互斥与用户持久化偏好 `desired`，避免先调 `requestHiResCodec` 造成状态自锁。
     */
    fun decideHiResReconcileAction(
        reportedEnabled: Boolean,
        desired: Boolean?,
        spatialBlocked: Boolean,
        writeSettled: Boolean,
        reconcileIntervalElapsed: Boolean,
        restoreAttempts: Int,
        maxRestoreAttempts: Int,
        operationInFlight: Boolean,
    ): HiResReconcileAction {
        if (spatialBlocked) {
            return HiResReconcileAction.CLEAR_CODEC_LOCK
        }
        if (desired != null && desired != reportedEnabled) {
            val canRestore = !operationInFlight &&
                writeSettled &&
                reconcileIntervalElapsed &&
                restoreAttempts < maxRestoreAttempts
            if (canRestore) {
                return HiResReconcileAction.RESTORE_DESIRED
            }
        }
        return if (reportedEnabled) {
            HiResReconcileAction.ENSURE_CODEC_KEEP_ACTIVE
        } else {
            HiResReconcileAction.CLEAR_CODEC_LOCK
        }
    }

    /** 仅当关闭 Hi-Res，或开启 Hi-Res 且 A2DP 已明确处于 LHDC 时，才允许向耳机发送写命令。 */
    fun shouldSendBudHiResCommand(enabled: Boolean, codecResult: HiresCodecResult?): Boolean {
        if (!enabled) return true
        return codecResult == HiresCodecResult.APPLIED || codecResult == HiresCodecResult.ALREADY_LHDC
    }

    /** 根据耳机上报的编码列表或当前编码选择 `0x041A` 协议枚举（优先 LHDC V5，其次 LHDC V3）。 */
    fun selectOpoHighAudioCodecType(supportedOpoCodecs: Set<Int>, currentOpoCodec: Int?): Int = when {
        OpoCodecType.LHDC_V5 in supportedOpoCodecs || currentOpoCodec == OpoCodecType.LHDC_V5 -> OpoCodecType.LHDC_V5
        OpoCodecType.LHDC_V3 in supportedOpoCodecs || currentOpoCodec == OpoCodecType.LHDC_V3 -> OpoCodecType.LHDC_V3
        else -> OpoCodecType.LHDC_V5
    }

    /** 判断是否应改用 `OpoCmd.SET_HIGH_AUDIO` (`0x041A`) 写耳机高清音频开关。 */
    fun shouldUseHighAudioCommand(
        protocolBitmapReceived: Boolean,
        supportsSetHighAudio: Boolean,
        supportsSetFeatureSwitch: Boolean,
        featureWriteRejected: Boolean,
    ): Boolean {
        if (!protocolBitmapReceived || !supportsSetHighAudio) return false
        return !supportsSetFeatureSwitch || featureWriteRejected
    }
}

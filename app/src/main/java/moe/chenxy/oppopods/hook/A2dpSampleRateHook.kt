package moe.chenxy.oppopods.hook

import android.Manifest
import android.annotation.SuppressLint
import android.app.BroadcastOptions
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import java.lang.reflect.Method
import java.util.Locale
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.Json
import moe.chenxy.oppopods.BuildConfig
import moe.chenxy.oppopods.bluetooth.ACTION_A2DP_STATUS
import moe.chenxy.oppopods.bluetooth.ACTION_AUDIO_PARAMETER_RESULT
import moe.chenxy.oppopods.bluetooth.ACTION_CHANGE_AUDIO_PARAMETERS
import moe.chenxy.oppopods.bluetooth.ACTION_CLEAR_HIRES_CODEC
import moe.chenxy.oppopods.bluetooth.ACTION_ENSURE_AUDIO_PROFILES
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.bluetooth.ACTION_ENSURE_HIRES_CODEC
import moe.chenxy.oppopods.bluetooth.ACTION_HIRES_CODEC_RESULT
import moe.chenxy.oppopods.bluetooth.ACTION_QUERY_A2DP_STATUS
import moe.chenxy.oppopods.bluetooth.EXTRA_HIRES_CODEC_RESULT
import moe.chenxy.oppopods.bluetooth.EXTRA_HIRES_REQUEST
import moe.chenxy.oppopods.bluetooth.HiresCodecResult
import moe.chenxy.oppopods.bluetooth.A2dpCodecOption
import moe.chenxy.oppopods.bluetooth.lhdcQualityBits
import moe.chenxy.oppopods.bluetooth.lhdcQualityIndex
import moe.chenxy.oppopods.bluetooth.supportsLhdcQuality
import moe.chenxy.oppopods.bluetooth.A2dpFormatCapability
import moe.chenxy.oppopods.bluetooth.A2dpLockState
import moe.chenxy.oppopods.bluetooth.A2dpStatus
import moe.chenxy.oppopods.bluetooth.AudioParameterCommand
import moe.chenxy.oppopods.bluetooth.AudioParameterReply
import moe.chenxy.oppopods.bluetooth.AudioParameterResult
import moe.chenxy.oppopods.bluetooth.EXTRA_AUDIO_PARAMETER_COMMAND
import moe.chenxy.oppopods.bluetooth.EXTRA_A2DP_ADDRESS
import moe.chenxy.oppopods.bluetooth.EXTRA_A2DP_STATUS
import moe.chenxy.oppopods.bluetooth.MediaTransport
import moe.chenxy.oppopods.pods.RfcommController
import moe.chenxy.oppopods.bluetooth.canApplyA2dpPreference
import moe.chenxy.oppopods.bluetooth.supportsA2dpSampleRate
import moe.chenxy.oppopods.config.A2dpPreference
import moe.chenxy.oppopods.config.A2dpPreferences
import moe.chenxy.oppopods.config.LiveAudioPreferences
import moe.chenxy.oppopods.hook.leaudio.LeAudioAddressLookup
import moe.chenxy.oppopods.hook.leaudio.LeAudioParameters

internal class A2dpSampleRateHook(private val audioPrefs: SharedPreferences) : HookContext() {
    private class Session {
        var attempts = 0
        var readinessChecks = 0
        var nextAttemptAt = 0L
        var pending: Runnable? = null
        var scheduledAt = Long.MAX_VALUE
    }

    private data class Route(
        val connected: List<BluetoothDevice>,
        val active: BluetoothDevice?,
        val sharing: Boolean,
    ) {
        fun allows(address: String) =
            canApplyA2dpPreference(address, active?.address, connected.map { it.address }, sharing)

        fun allowsActiveDevice(address: String) =
            A2dpLhdcHelper.canRouteActiveDevice(address, active?.address, connected.map { it.address }, sharing)
    }

    private data class SelectableCodec(
        val id: String,
        val name: String?,
        val config: Any,
        val format: A2dpFormatCapability,
        val lhdcAbr: Int?,
    )

    private data class Codec(
        val current: Any,
        val id: String,
        val name: String?,
        val rate: Int,
        val bits: Int,
        val channel: Int,
        val selectable: List<SelectableCodec>,
        val hasVendorScanMode: Boolean,
        val lhdcQuality: Int?,
        val lhdcLowLatency: Boolean,
    ) {
        fun options(target: String): List<SelectableCodec> = selectable.filter { it.id == target }

        val formats = options(id).map { it.format }.filter { channel == 0 || (it.channels and channel) != 0 }
        val supportedRates = formats.fold(0) { mask, format -> mask or format.rates }
        val supportedBits = formats.fold(0) { mask, format -> mask or format.bits }
    }

    private lateinit var worker: Handler
    private lateinit var setPreference: Method
    private lateinit var prefsListener: SharedPreferences.OnSharedPreferenceChangeListener
    private var receiverRegistered = false

    // Bluetooth callbacks hand off to this worker before accessing service state or preferences.
    private var service: Any? = null
    private var adapter: Any? = null
    private val adapterGetter by lazy {
        listOf("deprecatedGetAdapterService", "getAdapterService").firstNotNullOfOrNull { name ->
            runCatching { findMethod(ADAPTER_SERVICE, name) }.getOrNull()
        }
    }
    private val leAudio by lazy {
        val addressLookup = runCatching { LeAudioAddressLookup(findClass(ADAPTER_SERVICE)) }.getOrNull()
        val builder = runCatching {
            findClass("android.bluetooth.BluetoothLeAudioCodecConfig" + '$' + "Builder").getDeclaredConstructor()
        }.getOrNull()
        val dualMode = runCatching { findMethod("com.android.bluetooth.Utils", "isDualModeAudioEnabled") }.getOrNull()
        LeAudioParameters(::adapterService, addressLookup, builder?.let { { it.newInstance() } }) {
            dualMode?.invoke(null) == true
        }
    }
    @Volatile
    private var profiles = emptyMap<String, A2dpPreference>()
    private val sessions = mutableMapOf<String, Session>()

    // 跨线程可读写的 Hi-Res 状态集合，确保 hookBefore（Binder/蓝牙线程）与 worker 线程判断一致。
    private val hiresActive = ConcurrentHashMap.newKeySet<String>()
    private val hiresRequests = ConcurrentHashMap<String, Long>()
    private val hiresPending get() = hiresRequests.keys
    // 自动记忆“最后一次有效链路配置”，与手动 A2DP 锁定配置（profiles）分离。
    private val rememberJobs = mutableMapOf<String, Runnable>()
    private val restoreJobs = mutableMapOf<String, Runnable>()
    private val linkRestoring = mutableSetOf<String>()
    // 已记录过 LHDC 链路记忆但尚未完成恢复的设备（例如多设备非 Active 时），禁止默认 AAC 覆盖记忆。
    private val restoreProtected = mutableSetOf<String>()

    override fun onHook() {
        val a2dp = runCatching { findClass(SERVICE) }
            .onFailure { Log.w(TAG, "A2DP service unavailable", it) }.getOrNull()
        val codecClass = runCatching { findClass("android.bluetooth.BluetoothCodecConfig") }.getOrNull()
        val preferenceMethod = a2dp?.declaredMethods?.firstOrNull {
            codecClass != null && it.name == "setCodecConfigPreference" && it.parameterCount == 2 &&
                it.parameterTypes[0] == BluetoothDevice::class.java &&
                (it.parameterTypes[1] == codecClass || it.parameterTypes[1].componentType == codecClass)
        }
        if (preferenceMethod != null) setPreference = preferenceMethod.apply { isAccessible = true }

        worker = Handler(HandlerThread(TAG).apply { start() }.looper)
        prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == A2dpPreferences.KEY || key == null) worker.post { refreshProfiles() }
        }
        audioPrefs.registerOnSharedPreferenceChangeListener(prefsListener)
        worker.post {
            refreshProfiles()
            ensureContextAndReceiver()
        }

        runCatching {
            hookAfter(findMethod(ADAPTER_SERVICE, "onCreate")) {
                val source = instance as? Context ?: return@hookAfter
                worker.post {
                    adapter = source
                    registerStatusReceiver(source.applicationContext ?: source)
                }
            }
        }.onFailure { Log.w(TAG, "A2DP status receiver hook unavailable", it) }

        if (a2dp == null) return
        a2dp.declaredMethods.filter { it.name == "onCreate" && it.parameterCount == 0 }.forEach { method ->
            runCatching {
                hookAfter(method) {
                    val source = instance ?: return@hookAfter
                    worker.post {
                        if (service !== source) service = source
                        ensureContextAndReceiver()
                    }
                }
            }.onFailure { Log.w(TAG, "A2DP onCreate hook unavailable", it) }
        }
        hookLhdcDefaultCloseMethods(a2dp)
        hookActiveDeviceBefore(a2dp)
        if (::setPreference.isInitialized) {
            hookSetCodecPreferenceBefore(setPreference)
        }
        hookEvent("handleConnectionStateChanged", Void.TYPE, Integer.TYPE, Integer.TYPE) { address, args ->
            if (args[1] != args[2]) {
                clearSession(address)
                if (args[2] == BluetoothProfile.STATE_CONNECTED) {
                    schedule(address, 800)
                    scheduleLinkRestore(address)
                }
                if (args[2] == BluetoothProfile.STATE_DISCONNECTED) {
                    rememberJobs.remove(address)?.let(worker::removeCallbacks)
                    restoreJobs.remove(address)?.let(worker::removeCallbacks)
                    linkRestoring.remove(address)
                    restoreProtected.remove(address)
                    activeAddress()?.takeIf { it != address }?.let { schedule(it, 800) }
                }
            }
        }
        hookEvent("setActiveDevice", java.lang.Boolean.TYPE) { address, _ ->
            schedule(address, 500)
            scheduleLinkRestore(address)
        }
        hookEvent("codecConfigUpdated", Void.TYPE, android.bluetooth.BluetoothCodecStatus::class.java, java.lang.Boolean.TYPE) { address, _ ->
            schedule(address, 350)
            scheduleLinkRemember(address)
        }
        a2dp.declaredMethods.filter { it.parameterCount == 0 && it.name in setOf("cleanup", "stop") }
            .forEach { method ->
                runCatching {
                    hookBefore(method) {
                        val source = instance
                        worker.post {
                            if (source === service) {
                                clearSessions()
                                service = null
                            }
                        }
                    }
                }.onFailure { Log.w(TAG, "A2DP ${method.name} hook unavailable", it) }
            }
    }

    private fun hookLhdcDefaultCloseMethods(a2dp: Class<*>) {
        for (methodName in listOf("handleLHDCdefaultCloseBond", "handleLHDCdefaultCloseConnected")) {
            val methods = a2dp.declaredMethods.filter { it.name == methodName }
            if (methods.isEmpty()) {
                Log.d(TAG, "A2DP $methodName not found on ${a2dp.name}")
                continue
            }
            for (method in methods) {
                runCatching {
                    hookBefore(method) {
                        val source = instance ?: return@hookBefore
                        val device = args.firstNotNullOfOrNull { it as? BluetoothDevice } ?: return@hookBefore
                        val address = A2dpPreferences.addressKey(device.address) ?: return@hookBefore
                        if (!shouldKeepLhdcForAddress(address)) return@hookBefore
                        Log.i(TAG, "Hi-Res: blocking $methodName for remembered LHDC device $address")
                        ensureLhdcGateEnabledForDevice(source, device)
                        if (method.returnType == Void.TYPE) {
                            result = null
                        }
                    }
                    if (method.returnType != Void.TYPE) {
                        hookAfter(method) {
                            val source = instance ?: return@hookAfter
                            val device = args.firstNotNullOfOrNull { it as? BluetoothDevice } ?: return@hookAfter
                            val address = A2dpPreferences.addressKey(device.address) ?: return@hookAfter
                            if (shouldKeepLhdcForAddress(address)) {
                                ensureLhdcGateEnabledForDevice(source, device)
                            }
                        }
                    }
                }.onFailure { Log.w(TAG, "A2DP $methodName hook unavailable", it) }
            }
        }
    }

    private fun hookActiveDeviceBefore(a2dp: Class<*>) {
        runCatching {
            val method = a2dp.declaredMethods.first {
                it.name == "setActiveDevice" && it.parameterCount == 1 &&
                    it.parameterTypes[0] == BluetoothDevice::class.java
            }
            hookBefore(method) {
                val source = instance ?: return@hookBefore
                val device = args.getOrNull(0) as? BluetoothDevice ?: return@hookBefore
                val address = A2dpPreferences.addressKey(device.address) ?: return@hookBefore
                if (shouldKeepLhdcForAddress(address)) {
                    ensureLhdcGateEnabledForDevice(source, device)
                }
            }
        }.onFailure { Log.w(TAG, "A2DP setActiveDevice before hook unavailable", it) }
    }

    private fun hookSetCodecPreferenceBefore(method: Method) {
        runCatching {
            hookBefore(method) {
                val source = instance ?: return@hookBefore
                val device = args.getOrNull(0) as? BluetoothDevice ?: return@hookBefore
                val rawArg = args.getOrNull(1) ?: return@hookBefore
                val config = if (rawArg.javaClass.isArray) {
                    if (java.lang.reflect.Array.getLength(rawArg) > 0) java.lang.reflect.Array.get(rawArg, 0) else null
                } else {
                    rawArg
                } ?: return@hookBefore
                val codecType = runCatching { int(config, "getCodecType") }.getOrNull()
                val name = runCatching { codecName(config) }.getOrNull()
                if (codecType == A2dpLhdcHelper.LHDC_CODEC_TYPE_V5 ||
                    codecType == A2dpLhdcHelper.LHDC_CODEC_TYPE_V3 ||
                    codecType == A2dpLhdcHelper.LHDC_CODEC_TYPE_LEGACY ||
                    name?.contains("LHDC", ignoreCase = true) == true
                ) {
                    ensureLhdcGateEnabledForDevice(source, device)
                }
            }
        }.onFailure { Log.w(TAG, "A2DP setCodecConfigPreference before hook unavailable", it) }
    }

    private fun hookEvent(name: String, resultType: Class<*>, vararg extra: Class<*>, event: (String, List<Any?>) -> Unit) {
        runCatching {
            val method = HyperCompatibility.exactInstance(
                findClass(SERVICE), name, resultType, BluetoothDevice::class.java, *extra,
            )
            hookAfter(method) {
                val source = instance ?: return@hookAfter
                val eventArgs = args.toList()
                val device = eventArgs.first() as? BluetoothDevice ?: return@hookAfter
                val address = A2dpPreferences.addressKey(device.address) ?: return@hookAfter
                worker.post {
                    if (service !== source) {
                        clearSessions()
                        service = source
                    }
                    ensureContextAndReceiver()
                    runCatching { event(address, eventArgs) }.onFailure { Log.w(TAG, "A2DP event failed", it) }
                }
            }
        }.onFailure { Log.w(TAG, "A2DP $name hook unavailable", it) }
    }

    private val livePreferences = LiveAudioPreferences()

    private fun refreshProfiles() {
        val previous = profiles
        profiles = livePreferences.merge(A2dpPreferences.load(audioPrefs))
        for (address in previous.keys + profiles.keys) {
            if (previous[address] == profiles[address]) continue
            clearSession(address)
            schedule(address, 0)
        }
    }

    private fun clearSession(address: String) {
        sessions.remove(address)?.pending?.let { worker.removeCallbacks(it) }
    }

    private fun clearSessions() {
        sessions.values.forEach { it.pending?.let { task -> worker.removeCallbacks(task) } }
        sessions.clear()
    }

    private fun schedule(address: String, delay: Long) {
        if (!::setPreference.isInitialized) return
        if (address !in profiles && address !in hiresActive && address !in hiresPending) return
        val session = sessions.getOrPut(address) { Session() }
        val whenToRun = maxOf(SystemClock.uptimeMillis() + delay, session.nextAttemptAt)
        if (session.scheduledAt <= whenToRun) return
        session.pending?.let { worker.removeCallbacks(it) }
        val task = Runnable {
            session.pending = null
            session.scheduledAt = Long.MAX_VALUE
            if (sessions[address] === session) check(address, session)
        }
        session.pending = task
        session.scheduledAt = whenToRun
        worker.postAtTime(task, whenToRun)
    }

    private fun check(address: String, session: Session) {
        if (address in hiresPending) return
        val source = a2dpService() ?: return
        runCatching {
            val route = readRoute(source)
            if (address in hiresActive) {
                // Hi-Res 开启期间，只要目标设备是当前 Active Device（允许同时连多台耳机），就保持链路为 LHDC。
                if (!route.allowsActiveDevice(address)) return
                val device = route.active ?: return
                val codec = readCodec(source, device)
                if (codec == null || isLhdc(codec)) return
                if (requestLhdc(source, device, codec)) {
                    session.nextAttemptAt = SystemClock.uptimeMillis() + VERIFY_DELAY
                    schedule(address, VERIFY_DELAY)
                }
                return
            }
            if (!route.allows(address)) return
            val device = route.active ?: return
            val codec = readCodec(source, device)
            val profile = profiles[address] ?: return
            if (session.attempts >= MAX_ATTEMPTS) return
            val state = codec.preferenceState(profile)
            if (state == A2dpLockState.WAITING) {
                // HyperOS can report an A2DP connection before the selectable list is ready.
                if (session.readinessChecks < MAX_ATTEMPTS) {
                    session.readinessChecks++
                    schedule(address, VERIFY_DELAY)
                }
                return
            }
            session.readinessChecks = 0
            if (codec == null || state != A2dpLockState.APPLYING) return
            val request = buildPreference(codec, profile)
            if (profiles[address] != profile || !readRoute(source).allows(address)) return
            session.attempts++
            invokePreference(source, device, request)
        }.onFailure {
            session.attempts = MAX_ATTEMPTS
            Log.w(TAG, "A2DP audio parameter request failed", it)
        }
        session.nextAttemptAt = SystemClock.uptimeMillis() + VERIFY_DELAY
        // Re-read even if Bluetooth does not emit a codec update after the request.
        if (session.attempts < MAX_ATTEMPTS) schedule(address, VERIFY_DELAY)
    }

    private fun isLhdc(codec: Codec): Boolean =
        A2dpLhdcHelper.isLhdcCodecIdOrName(codec.id, codec.name)

    private fun invokePreference(source: Any, device: BluetoothDevice, request: Any) {
        val argument = if (setPreference.parameterTypes[1].isArray) {
            java.lang.reflect.Array.newInstance(request.javaClass, 1).also {
                java.lang.reflect.Array.set(it, 0, request)
            }
        } else {
            request
        }
        setPreference.invoke(source, device, argument)
    }

    private fun selectBestLhdcTarget(codec: Codec): SelectableCodec? {
        val candidates = codec.selectable.map {
            A2dpLhdcHelper.LhdcCandidateInfo(
                codecType = runCatching { int(it.config, "getCodecType") }.getOrDefault(-1),
                name = it.name,
                sampleRates = it.format.rates,
                bitsPerSample = it.format.bits,
                channelMode = it.format.channels,
            )
        }
        val bestIndex = A2dpLhdcHelper.selectBestLhdcCandidateIndex(candidates)
        return codec.selectable.getOrNull(bestIndex)
    }

    /**
     * 仅切手机侧链路至 LHDC（不写入用户手动 A2DP 锁定配置）。
     * 优先选择 LHDC V5 (19)，其次 LHDC V3 (13)，并挑选单个可用 bit 参数及保留 ExtendedCodecType / encoderFormat。
     */
    private fun requestLhdc(source: Any, device: BluetoothDevice, codec: Codec): Boolean {
        val target = selectBestLhdcTarget(codec) ?: return false
        ensureLhdcGateEnabledForDevice(source, device, codec)
        // setCodecConfigPreference 在 mActiveDevice 为 null 时会静默返回，先确保激活。
        runCatching {
            val activated = callMethod(source, "setActiveDevice", device) as? Boolean
            val current = callMethod(source, "getActiveDevice")
            Log.i(TAG, "Hi-Res: setActiveDevice=$activated current=$current")
        }.onFailure { Log.w(TAG, "setActiveDevice failed", it) }
        val request = buildTargetRequest(target, codec)
        invokePreference(source, device, request)
        val specifics = (1..4).joinToString("/") { codecSpecific(target.config, it).toString() }
        Log.i(
            TAG,
            "Hi-Res: requested ${target.name} type=${int(target.config, "getCodecType")} " +
                "rate=${int(request, "getSampleRate")} bits=${int(request, "getBitsPerSample")} " +
                "channel=${int(request, "getChannelMode")} specifics=$specifics",
        )
        return true
    }

    private fun buildTargetRequest(target: SelectableCodec, currentCodec: Codec? = null, priority: Int = 1_000_000): Any {
        val config = target.config
        val builderClass = findClass("android.bluetooth.BluetoothCodecConfig" + '$' + "Builder")
        val builder = builderClass.getDeclaredConstructor().newInstance()
        val type = extendedType(config)
        if (type != null) {
            callMethod(builder, "setExtendedCodecType", type)
        } else {
            callMethod(builder, "setCodecType", int(config, "getCodecType"))
        }
        callMethod(builder, "setCodecPriority", priority)
        val format = A2dpLhdcHelper.selectLhdcTargetFormat(
            capabilityRates = int(config, "getSampleRate"),
            capabilityBits = int(config, "getBitsPerSample"),
            capabilityChannels = int(config, "getChannelMode"),
            currentRate = currentCodec?.rate ?: 0,
            currentBits = currentCodec?.bits ?: 0,
            currentChannel = currentCodec?.channel ?: 0,
        )
        callMethod(builder, "setSampleRate", format.rate)
        callMethod(builder, "setBitsPerSample", format.bits)
        callMethod(builder, "setChannelMode", format.channel)
        for (index in 1..4) {
            val value = codecSpecific(config, index).let { raw ->
                if (index == 1 && raw == 0L && target.lhdcAbr != null) {
                    lhdcQualityBits(target.lhdcAbr)
                } else {
                    raw
                }
            }
            callMethod(builder, "setCodecSpecific$index", value)
        }
        val request = requireNotNull(callMethod(builder, "build"))
        val encoderFormat = runCatching { callMethod(config, "getEncoderFormat") as? Int }.getOrNull()
        if (encoderFormat != null) callMethod(request, "setEncoderFormat", encoderFormat)
        return request
    }

    /**
     * 协调 HyperOS 将指定设备切换至 LHDC：
     * 1. 移除 LHDC 默认关闭白名单并启用全局与设备级可选编码开关；
     * 2. 多设备连接时只为当前活动设备切码，不主动抢占另一副耳机的播放路由；
     * 3. 消除旧版 enableOptionalCodecs 后盲等 2 秒的问题，同轮评估并直接下发 requestLhdc。
     */
    private fun ensureHiresCodec(context: Context, address: String, request: Long) {
        hiresRequests[address] = request
        val deadline = SystemClock.uptimeMillis() + HIRES_ENSURE_TIMEOUT_MS
        var requests = 0
        var lastRequestAt = 0L
        val finish: (HiresCodecResult) -> Unit = finish@{ result ->
            if (!hiresRequests.remove(address, request)) return@finish
            if (result == HiresCodecResult.APPLIED || result == HiresCodecResult.ALREADY_LHDC) {
                hiresActive += address
                restoreProtected.remove(address)
                scheduleLinkRemember(address)
            } else {
                hiresActive.remove(address)
            }
            Log.i(TAG, "Hi-Res codec coordination: $result (requests=$requests)")
            sendHiresResult(context, address, result, request)
            if (result == HiresCodecResult.APPLIED) sendStatus(context, address)
        }
        lateinit var poll: Runnable
        poll = Runnable {
            if (hiresRequests[address] != request) return@Runnable
            val source = a2dpService()
            if (source == null) {
                finish(HiresCodecResult.FAILED)
                return@Runnable
            }
            val route = runCatching { readRoute(source) }.getOrNull()
            val device = route?.connected?.firstOrNull { it.address.equals(address, ignoreCase = true) }
            if (route == null || device == null) {
                finish(HiresCodecResult.UNAVAILABLE)
                return@Runnable
            }
            if (route.sharing) {
                Log.w(TAG, "Hi-Res: multi-A2DP sharing active, cannot switch codec for $address")
                finish(HiresCodecResult.INACTIVE)
                return@Runnable
            }
            // A background bud must not seize playback when its stored preference is restored.
            if (!route.allowsActiveDevice(address)) {
                if (route.active != null || SystemClock.uptimeMillis() >= deadline) {
                    finish(HiresCodecResult.INACTIVE)
                } else {
                    worker.postDelayed(poll, HIRES_ENSURE_POLL_MS)
                }
                return@Runnable
            }
            val codec = runCatching { readCodec(source, device) }.getOrNull()
            if (isLhdcOrNull(codec)) {
                finish(if (requests == 0) HiresCodecResult.ALREADY_LHDC else HiresCodecResult.APPLIED)
                return@Runnable
            }
            val now = SystemClock.uptimeMillis()
            if (now >= deadline) {
                finish(HiresCodecResult.TIMEOUT)
                return@Runnable
            }
            if (codec == null || codec.selectable.isEmpty()) {
                worker.postDelayed(poll, HIRES_ENSURE_POLL_MS)
                return@Runnable
            }
            if (selectBestLhdcTarget(codec) == null) {
                val selectableSummary = codec.selectable.joinToString { "${it.id}:${it.name}" }
                Log.w(
                    TAG,
                    "Hi-Res: LHDC missing from selectable capabilities for $address " +
                        "(current=${codec.id}:${codec.name}, selectable=[$selectableSummary]), " +
                        "likely hidden during AVDTP discovery",
                )
                finish(HiresCodecResult.UNSUPPORTED)
                return@Runnable
            }
            if (requests >= HIRES_ENSURE_REQUESTS) {
                if (now - lastRequestAt >= HIRES_ENSURE_REQUEST_INTERVAL_MS) {
                    finish(HiresCodecResult.TIMEOUT)
                    return@Runnable
                }
            } else if (requests == 0 || now - lastRequestAt >= HIRES_ENSURE_REQUEST_INTERVAL_MS) {
                // 放行 HyperOS LHDC Gate 后立刻重读并按需显式下发 requestLhdc，避免 2 秒空等。
                ensureLhdcGateEnabledForDevice(source, device, codec)
                val postGateCodec = runCatching { readCodec(source, device) }.getOrNull()
                if (isLhdcOrNull(postGateCodec)) {
                    finish(HiresCodecResult.APPLIED)
                    return@Runnable
                }
                val activeCodec = postGateCodec ?: codec
                val requested = runCatching { requestLhdc(source, device, activeCodec) }.getOrDefault(false)
                if (!requested) {
                    finish(HiresCodecResult.UNSUPPORTED)
                    return@Runnable
                }
                requests++
                lastRequestAt = SystemClock.uptimeMillis()
            }
            worker.postDelayed(poll, HIRES_ENSURE_POLL_MS)
        }
        worker.post(poll)
    }

    private fun isLhdcOrNull(codec: Codec?): Boolean = codec != null && isLhdc(codec)

    private val inGateSetup = ThreadLocal.withInitial { false }

    /**
     * 放行 HyperOS 对指定设备的 LHDC Gate：
     * 1. 移除 `persist.vendor.bt.a2dp.lhdc.whitelist` / `persist.vendor.bluetooth.a2dp.lhdc.whitelist`
     *    及 `miui_bluetooth_lhdc_whitelist_cache` 中的当前设备 MAC；
     * 2. 确保 `persist.vendor.bt.a2dp.lhdc.enabled=true`；
     * 3. 若可选编码器开关未开启，设为 1 并触发 `enableOptionalCodecs`；
     * 4. 通过 `AdapterService.setSpecificCodecStatus` 打开 `LHDC V5` / `LHDC_V5`（按需兼容 `LHDC_V3`）。
     */
    private fun ensureLhdcGateEnabledForDevice(source: Any, device: BluetoothDevice, codec: Codec? = null) {
        if (inGateSetup.get() == true) return
        inGateSetup.set(true)
        try {
            val address = A2dpPreferences.addressKey(device.address) ?: device.address
            val macLower = device.address.lowercase(Locale.ROOT)
            runCatching { callMethod(source, "removeDeviceFromLHDCWhiteList", device) }
                .onSuccess { Log.i(TAG, "Hi-Res: removeDeviceFromLHDCWhiteList($address)=$it") }
                .onFailure { Log.d(TAG, "removeDeviceFromLHDCWhiteList unavailable: ${it.message}") }

            for (prop in A2dpLhdcHelper.LHDC_WHITELIST_PROPS) {
                val current = getSystemProperty(prop)
                val cleaned = A2dpLhdcHelper.cleanLhdcWhitelistProperty(current, macLower)
                if (cleaned != current) {
                    val updated = setSystemProperty(prop, cleaned)
                    Log.i(TAG, "Hi-Res: cleaned $prop for $address updated=$updated")
                }
            }
            if (getSystemProperty(A2dpLhdcHelper.LHDC_ENABLED_PROP) != "true") {
                setSystemProperty(A2dpLhdcHelper.LHDC_ENABLED_PROP, "true")
            }

            appContext()?.let { ctx ->
                runCatching {
                    val cachePrefs = ctx.getSharedPreferences(LHDC_WHITELIST_CACHE_PREFS, Context.MODE_PRIVATE)
                    val matchingKeys = cachePrefs.all.keys.filter { it.equals(device.address, ignoreCase = true) }
                    if (matchingKeys.isNotEmpty()) {
                        cachePrefs.edit().apply { matchingKeys.forEach(::remove) }.apply()
                    }
                }
            }

            val optionalState = runCatching {
                callMethod(source, "getOptionalCodecsEnabled", device) as? Int
            }.getOrNull()
            if (optionalState != 1) {
                enableOptionalCodecs(source, device)
            }

            val resolvedCodec = codec ?: runCatching { readCodec(source, device) }.getOrNull()
            val selectableTypes = resolvedCodec?.selectable.orEmpty()
                .mapNotNull { runCatching { int(it.config, "getCodecType") }.getOrNull() }
                .toSet()
            val adapterTarget = adapterService()
            if (adapterTarget != null) {
                val hasV5 = selectableTypes.isEmpty() || A2dpLhdcHelper.LHDC_CODEC_TYPE_V5 in selectableTypes
                val hasV3 = A2dpLhdcHelper.LHDC_CODEC_TYPE_V3 in selectableTypes
                val statusKeys = buildList {
                    if (hasV5) {
                        add("LHDC V5")
                        add("LHDC_V5")
                    }
                    if (hasV3) {
                        add("LHDC V3")
                        add("LHDC_V3")
                    }
                }
                for (key in statusKeys) {
                    runCatching { callMethod(adapterTarget, "setSpecificCodecStatus", device, key, 1) }
                        .onFailure { Log.d(TAG, "setSpecificCodecStatus($key) unavailable: ${it.message}") }
                }
            }
        } finally {
            inGateSetup.set(false)
        }
    }

    private fun enableOptionalCodecs(source: Any, device: BluetoothDevice): Boolean {
        val enabled = runCatching {
            callMethod(source, "setOptionalCodecsEnabled", device, 1)
        }.onFailure { Log.w(TAG, "setOptionalCodecsEnabled failed", it) }.isSuccess
        if (!enabled) return false
        runCatching { callMethod(source, "enableOptionalCodecs", device) }
            .onFailure { Log.d(TAG, "enableOptionalCodecs unavailable: ${it.message}") }
        Log.i(TAG, "Hi-Res: enabled optional codecs (HD audio path)")
        return true
    }

    private fun clearHiresCodec(address: String) {
        hiresPending.remove(address)
        restoreProtected.remove(address)
        if (hiresActive.remove(address)) {
            Log.i(TAG, "Hi-Res codec coordination cleared")
            schedule(address, 0)
        }
    }

    private fun sendHiresResult(context: Context, address: String, result: HiresCodecResult, request: Long) {
        val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true)
        context.sendBroadcast(Intent(ACTION_HIRES_CODEC_RESULT).apply {
            putExtra(EXTRA_A2DP_ADDRESS, address)
            putExtra(EXTRA_HIRES_CODEC_RESULT, result.name)
            putExtra(EXTRA_HIRES_REQUEST, request)
        }, null, options.toBundle())
    }

    private fun appContext(): Context? {
        val ctx = (adapter as? Context) ?: (adapterService() as? Context)?.also { adapter = it }
        return ctx?.applicationContext ?: ctx
    }

    private fun linkPrefs(): SharedPreferences? =
        appContext()?.getSharedPreferences(LINK_PREFS, Context.MODE_PRIVATE)

    private fun hiResMemoryPrefs(): SharedPreferences? =
        appContext()?.getSharedPreferences(HIRES_MEMORY_PREFS, Context.MODE_PRIVATE)

    private fun shouldKeepLhdcForAddress(address: String): Boolean {
        if (address in hiresActive || address in hiresPending) return true
        val profile = profiles[address]
        if (profile != null && (A2dpLhdcHelper.isLhdcCodecIdOrName(profile.codecId, null) || profile.lhdcQuality != null)) {
            return true
        }
        val savedLink = A2dpLhdcHelper.decodeLinkMemory(linkPrefs()?.getString(address, null))
        if (savedLink != null && A2dpLhdcHelper.isLhdcCodecIdOrName(savedLink.codecId, null)) {
            return true
        }
        return hiResMemoryPrefs()?.getBoolean("hi_res_desired_$address", false) == true
    }

    private fun scheduleLinkRemember(address: String) {
        if (address in hiresPending || address in linkRestoring || linkPrefs() == null) return
        rememberJobs.remove(address)?.let(worker::removeCallbacks)
        val task = Runnable {
            rememberJobs.remove(address)
            rememberLink(address)
        }
        rememberJobs[address] = task
        worker.postDelayed(task, LINK_SETTLE_MS)
    }

    private fun rememberLink(address: String) {
        if (address in hiresPending || address in linkRestoring || address in restoreJobs) return
        val prefs = linkPrefs() ?: return
        val source = a2dpService() ?: return
        val route = runCatching { readRoute(source) }.getOrNull() ?: return
        val device = route.connected.firstOrNull { it.address.equals(address, ignoreCase = true) } ?: return
        val codec = runCatching { readCodec(source, device) }.getOrNull() ?: return
        if (address in hiresPending) return
        val existingSaved = A2dpLhdcHelper.decodeLinkMemory(prefs.getString(address, null))
        val hiResDesired = hiResMemoryPrefs()?.getBoolean("hi_res_desired_$address", false) == true
        val protect = A2dpLhdcHelper.shouldProtectSavedLhdcLink(
            saved = existingSaved,
            currentCodecId = codec.id,
            currentCodecName = codec.name,
            hiresActive = address in hiresActive,
            hiresPending = address in hiresPending,
            hiResDesired = hiResDesired,
            restoreIncompleteOrBlocked = address in restoreProtected,
        )
        if (protect) {
            Log.d(TAG, "Skipped overwriting LHDC link memory for $address with ${codec.id} (${codec.name})")
            return
        }
        if (A2dpLhdcHelper.isLhdcCodecIdOrName(codec.id, codec.name)) {
            restoreProtected.remove(address)
        }
        val record = A2dpLhdcHelper.LinkMemoryRecord(
            codecId = codec.id,
            rate = codec.rate,
            bits = codec.bits,
            channel = codec.channel,
            lhdcQuality = codec.lhdcQuality,
        )
        val value = A2dpLhdcHelper.encodeLinkMemory(record)
        prefs.edit().putString(address, value).apply()
        Log.i(TAG, "Remembered link $address = $value")
    }

    private fun scheduleLinkRestore(address: String) {
        if (address in hiresPending || address in hiresActive) return
        if (profiles[address] != null) return
        val saved = linkPrefs()?.getString(address, null) ?: return
        val parsed = A2dpLhdcHelper.decodeLinkMemory(saved) ?: return
        if (A2dpLhdcHelper.isLhdcCodecIdOrName(parsed.codecId, null)) {
            restoreProtected.add(address)
        }
        restoreJobs.remove(address)?.let(worker::removeCallbacks)
        linkRestoring.add(address)
        val task = Runnable {
            restoreJobs.remove(address)
            restoreLink(address, saved, retry = true)
        }
        restoreJobs[address] = task
        worker.postDelayed(task, LINK_RESTORE_DELAY_MS)
    }

    private fun restoreLink(address: String, saved: String, retry: Boolean) {
        var keepRestoring = false
        try {
            if (address in hiresPending || address in hiresActive) return
            if (profiles[address] != null) return
            val record = A2dpLhdcHelper.decodeLinkMemory(saved) ?: return
            val isLhdcSaved = A2dpLhdcHelper.isLhdcCodecIdOrName(record.codecId, null) || record.lhdcQuality != null
            if (isLhdcSaved) {
                restoreProtected.add(address)
            }
            val source = a2dpService() ?: return
            val route = runCatching { readRoute(source) }.getOrNull() ?: return
            if (!route.allowsActiveDevice(address)) {
                if (retry && route.connected.any { it.address.equals(address, ignoreCase = true) }) {
                    val retryTask = Runnable {
                        restoreJobs.remove(address)
                        restoreLink(address, saved, retry = false)
                    }
                    restoreJobs.remove(address)?.let(worker::removeCallbacks)
                    restoreJobs[address] = retryTask
                    worker.postDelayed(retryTask, LINK_RESTORE_RETRY_MS)
                    keepRestoring = true
                }
                return
            }
            val device = route.active ?: return
            if (isLhdcSaved) {
                ensureLhdcGateEnabledForDevice(source, device)
            }
            val codec = runCatching { readCodec(source, device) }.getOrNull() ?: return
            if (codec.id == record.codecId && codec.rate == record.rate &&
                codec.bits == record.bits && codec.channel == record.channel &&
                (record.lhdcQuality == null || codec.lhdcQuality == record.lhdcQuality)
            ) {
                restoreProtected.remove(address)
                return
            }
            if (codec.options(record.codecId).isEmpty()) {
                if (retry) {
                    val retryTask = Runnable {
                        restoreJobs.remove(address)
                        restoreLink(address, saved, retry = false)
                    }
                    restoreJobs.remove(address)?.let(worker::removeCallbacks)
                    restoreJobs[address] = retryTask
                    worker.postDelayed(retryTask, LINK_RESTORE_RETRY_MS)
                    keepRestoring = true
                }
                return
            }
            val baseProfile = A2dpPreference(
                rate = record.rate,
                bits = record.bits,
                codecId = record.codecId,
                channel = record.channel,
                lhdcQuality = record.lhdcQuality,
            )
            val request = runCatching { buildPreference(codec, baseProfile) }.getOrNull()
                ?: runCatching { buildPreference(codec, baseProfile.copy(lhdcQuality = null)) }.getOrNull()
                ?: return
            runCatching { invokePreference(source, device, request) }
                .onSuccess {
                    Log.i(TAG, "Restored remembered link $address = ${record.codecId} ${record.rate}/${record.bits}/${record.channel}/${record.lhdcQuality}")
                }
            if (retry) {
                val retryTask = Runnable {
                    restoreJobs.remove(address)
                    restoreLink(address, saved, retry = false)
                }
                restoreJobs.remove(address)?.let(worker::removeCallbacks)
                restoreJobs[address] = retryTask
                worker.postDelayed(retryTask, LINK_RESTORE_RETRY_MS)
                keepRestoring = true
            } else if (isLhdcSaved) {
                val postCodec = runCatching { readCodec(source, device) }.getOrNull()
                if (postCodec != null && A2dpLhdcHelper.isLhdcCodecIdOrName(postCodec.id, postCodec.name)) {
                    restoreProtected.remove(address)
                }
            }
        } finally {
            if (!keepRestoring) {
                linkRestoring.remove(address)
            }
        }
    }

    /**
     * The module opens its own SPP control channel before (or instead of) the system profile
     * connection, so HyperOS can end up with an ACL-only earbud: Settings shows it as "saved",
     * media keeps playing on the speaker and MiLink never lists it. Connect the audio profiles
     * only if they are still idle after the peer's initial negotiation window.
     */
    private fun ensureAudioProfiles(context: Context, address: String) {
        val device = remoteDevice(context, address) ?: return
        // The delayed Classic fallback must not replace a working, preferred LC3 link.
        val preferLe = HeadsetStateDispatcher.preferConnectedLe(device.address)
        if (!preferLe) ensureProfile("getA2dpService", device)
        // HFP still carries vendor initialization unless its separate gate is selected.
        if (!preferLe || !ConfigManager.current().leAudio.gateHfp) ensureProfile("getHeadsetService", device)
        sendStatus(context, address)
    }

    private fun profileService(adapterGetter: String): Any? = runCatching {
        val source = callMethod(adapterService(), adapterGetter)
        if (source is Optional<*>) source.orElse(null) else source
    }.getOrNull()

    private fun ensureProfile(adapterGetter: String, device: BluetoothDevice) {
        val service = profileService(adapterGetter) ?: return
        val state = runCatching { callMethod(service, "getConnectionState", device) as? Int }.getOrNull()
            ?: return
        if (state != BluetoothProfile.STATE_DISCONNECTED) {
            Log.i(TAG, "Ensure profile $adapterGetter: skip state=$state")
            return
        }
        val policy = runCatching { callMethod(service, "getConnectionPolicy", device) as? Int }.getOrNull()
        if (policy != CONNECTION_POLICY_ALLOWED) {
            Log.i(TAG, "Ensure profile $adapterGetter: state=$state policy=$policy not allowed")
            return
        }
        val connected = runCatching { callMethod(service, "connect", device) as? Boolean }.getOrNull()
        Log.i(TAG, "Ensure profile $adapterGetter: state=$state policy=$policy connect=$connected")
    }

    private val systemPropertiesClass by lazy {
        runCatching { Class.forName("android.os.SystemProperties", false, appClassLoader) }.getOrNull()
            ?: runCatching { Class.forName("android.os.SystemProperties") }.getOrNull()
    }

    private fun getSystemProperty(key: String, default: String = ""): String =
        runCatching {
            systemPropertiesClass?.getMethod("get", String::class.java, String::class.java)
                ?.invoke(null, key, default) as? String
        }.getOrNull() ?: default

    private fun setSystemProperty(key: String, value: String): Boolean =
        runCatching {
            systemPropertiesClass?.getMethod("set", String::class.java, String::class.java)
                ?.invoke(null, key, value)
            true
        }.onFailure {
            Log.w(TAG, "SystemProperties.set($key) failed: ${it.message}")
        }.getOrDefault(false)

    private fun ensureContextAndReceiver() {
        val ctx = appContext() ?: return
        registerStatusReceiver(ctx)
    }

    private fun adapterService(): Any? = runCatching { adapterGetter?.invoke(null) }.getOrNull() ?: adapter

    private fun a2dpService(): Any? {
        // 优先实时读取 A2dpService，避免服务重建后缓存对象过时导致 mActiveDevice 校验失效。
        val fresh = runCatching {
            val source = callMethod(adapterService(), "getA2dpService")
            if (source is Optional<*>) source.orElse(null) else source
        }.getOrNull()
        if (fresh != null) {
            service = fresh
            ensureContextAndReceiver()
            return fresh
        }
        return service
    }

    private fun activeAddress() = (callMethod(a2dpService(), "getActiveDevice") as? BluetoothDevice)?.address

    private fun readRoute(source: Any): Route {
        val connected = (callMethod(source, "getConnectedDevices") as List<*>).filterIsInstance<BluetoothDevice>()
        val active = callMethod(source, "getActiveDevice") as? BluetoothDevice
        val sharing = listOf("isMultiA2dpSupported", "isMultiA2dpExiting").any { name ->
            source.javaClass.methods.any { it.name == name && it.parameterCount == 0 } &&
                callMethod(source, name) == true
        }
        return Route(connected, active, sharing)
    }

    private fun readCodec(source: Any, device: BluetoothDevice): Codec? {
        val status = callMethod(source, "getCodecStatus", device) ?: return null
        val current = callMethod(status, "getCodecConfig") ?: return null
        val capabilities = (callMethod(status, "getCodecsSelectableCapabilities") as? List<*>).orEmpty()
        val selectable = capabilities.filterNotNull().map { config ->
            val lhdcAbr = lhdcAbr(config)
            SelectableCodec(
                id = codecId(config),
                name = codecName(config),
                config = config,
                format = A2dpFormatCapability(
                    int(config, "getSampleRate"), int(config, "getBitsPerSample"), int(config, "getChannelMode"),
                    lhdcAbr?.let { runCatching { int(config, "getPeerMaxQuality") }.getOrNull() },
                ),
                lhdcAbr,
            )
        }
        // HyperOS uses these aptX Adaptive values as commands to its scan controller.
        val vendorScan = int(current, "getCodecType") == 7 &&
            (callMethod(current, "getCodecSpecific4") as? Number)?.toLong()?.let { it > 0 } == true
        val lhdc = lhdcAbr(current) != null
        return Codec(
            current, codecId(current), codecName(current), int(current, "getSampleRate"),
            int(current, "getBitsPerSample"), int(current, "getChannelMode"), selectable, vendorScan,
            if (lhdc) lhdcQualityIndex(codecSpecific(current, 1)) else null,
            lhdc && (codecSpecific(current, 3) and 1L) != 0L,
        )
    }

    private fun lhdcAbr(config: Any): Int? {
        if (!codecName(config).orEmpty().contains("LHDC", ignoreCase = true) ||
            config.javaClass.methods.none { it.name == "getPeerMaxQuality" && it.parameterCount == 0 }
        ) return null
        return when (int(config, "getCodecType")) {
            12, 13 -> 8
            19 -> 9
            else -> null
        }
    }

    private fun codecSpecific(config: Any, index: Int) =
        (callMethod(config, "getCodecSpecific$index") as Number).toLong()

    private fun Codec?.preferenceState(profile: A2dpPreference): A2dpLockState {
        if (this == null) return A2dpLockState.WAITING
        if (profile.matches(rate, bits, id, channel, lhdcQuality)) return A2dpLockState.LOCKED
        if (A2dpLhdcHelper.blocksLowLatencyRetune(lhdcLowLatency, id, profile.codecId)) {
            return A2dpLockState.INACTIVE
        }
        if (selectable.isEmpty()) return A2dpLockState.WAITING
        val target = profile.codecId ?: id
        if (target == id && hasVendorScanMode) return A2dpLockState.UNSUPPORTED
        val options = options(target)
        if (options.isEmpty()) return A2dpLockState.UNSUPPORTED
        val requestedChannel = profile.channel.takeIf { it != 0 } ?: if (target == id) channel else 0
        if (options.none { it.format.supports(profile.rate, 0, 0) }) return A2dpLockState.UNSUPPORTED_RATE
        if (options.none { it.format.supports(0, profile.bits, 0) }) return A2dpLockState.UNSUPPORTED_BITS
        if (options.none {
                it.format.supports(profile.rate, profile.bits, requestedChannel) &&
                    it.format.supportsLhdcQuality(profile.lhdcQuality, it.lhdcAbr)
            }
        ) {
            return A2dpLockState.UNSUPPORTED_COMBINATION
        }
        return A2dpLockState.APPLYING
    }

    private fun extendedType(codec: Any) = runCatching { callMethod(codec, "getExtendedCodecType") }.getOrNull()

    private fun codecId(codec: Any): String {
        val id = runCatching { callMethod(extendedType(codec), "getCodecId") as? Number }.getOrNull()
        return if (id != null) "extended:${id.toLong()}" else "legacy:${int(codec, "getCodecType")}"
    }

    private fun codecName(codec: Any): String? =
        runCatching { callMethod(extendedType(codec), "getCodecName") as? String }.getOrNull()
            ?: runCatching { callMethod(codec, "getCodecName") as? String }.getOrNull()
            ?: runCatching {
                codec.javaClass.getMethod("getCodecName", Int::class.javaPrimitiveType)
                    .invoke(null, int(codec, "getCodecType")) as? String
            }.getOrNull()

    private fun int(codec: Any, getter: String) = callMethod(codec, getter) as Int

    private fun buildPreference(codec: Codec, profile: A2dpPreference): Any {
        val target = profile.codecId ?: codec.id
        val sameCodec = target == codec.id
        val channel = profile.channel.takeIf { it != 0 } ?: if (sameCodec) codec.channel else 0
        val config = if (sameCodec) codec.current else codec.options(target).let { options ->
            options.firstOrNull {
                it.format.supports(profile.rate, profile.bits, channel) &&
                    it.format.supportsLhdcQuality(profile.lhdcQuality, it.lhdcAbr)
            } ?: options.first {
                it.format.supports(profile.rate, profile.bits, channel)
            }
        }.config
        val builderClass = findClass("android.bluetooth.BluetoothCodecConfig" + '$' + "Builder")
        val builder = builderClass.getDeclaredConstructor().newInstance()
        val type = extendedType(config)
        if (type != null) {
            callMethod(builder, "setExtendedCodecType", type)
        } else {
            callMethod(builder, "setCodecType", int(config, "getCodecType"))
        }
        val priority = if (profile.codecId != null) 1_000_000 else int(config, "getCodecPriority")
        callMethod(builder, "setCodecPriority", priority)
        val qualityChange = sameCodec && profile.lhdcQuality != null
        callMethod(builder, "setSampleRate", if (qualityChange && profile.rate == 0) codec.rate else profile.rate)
        callMethod(builder, "setBitsPerSample", if (qualityChange && profile.bits == 0) codec.bits else profile.bits)
        callMethod(builder, "setChannelMode", channel)
        // Copy the codec-specific values from the chosen capability even when switching codec.
        // LHDC stores its quality/ABR in CodecSpecific1; a zeroed value is rejected and the stack
        // silently falls back to AAC.
        for (index in 1..4) {
            callMethod(builder, "setCodecSpecific$index", codecSpecific(config, index))
        }
        profile.lhdcQuality?.let { callMethod(builder, "setCodecSpecific1", lhdcQualityBits(it)) }
        val request = requireNotNull(callMethod(builder, "build"))
        val encoderFormat = runCatching { callMethod(config, "getEncoderFormat") as? Int }.getOrNull()
        if (encoderFormat != null) callMethod(request, "setEncoderFormat", encoderFormat)
        return request
    }

    private fun status(address: String): A2dpStatus {
        val hires = address in hiresActive
        val profile = profiles[address] ?: A2dpPreference()
        val disconnected = A2dpStatus(
            A2dpLockState.DISCONNECTED,
            requestedRate = profile.rate,
            requestedBits = profile.bits,
            requestedCodecId = profile.codecId,
            requestedChannel = profile.channel,
            requestedLhdcQuality = profile.lhdcQuality,
        )
        val source = a2dpService() ?: return disconnected
        val route = readRoute(source)
        val device = route.connected.firstOrNull { it.address == address } ?: return disconnected
        val codec = readCodec(source, device)
        val preferenceState = if (hires) {
            when {
                codec == null -> A2dpLockState.WAITING
                isLhdc(codec) -> A2dpLockState.LOCKED
                else -> A2dpLockState.APPLYING
            }
        } else {
            codec.preferenceState(profile)
        }
        val state = when {
            hires -> preferenceState
            profile.followsSystem -> A2dpLockState.SYSTEM
            !::setPreference.isInitialized -> A2dpLockState.UNAVAILABLE
            route.sharing || route.connected.size > 1 -> A2dpLockState.SHARED
            !route.allows(address) -> A2dpLockState.INACTIVE
            preferenceState != A2dpLockState.APPLYING -> preferenceState
            (sessions[address]?.attempts ?: 0) >= MAX_ATTEMPTS &&
                SystemClock.uptimeMillis() >= (sessions[address]?.nextAttemptAt ?: 0) -> A2dpLockState.FAILED
            else -> A2dpLockState.APPLYING
        }
        return A2dpStatus(
            state = state,
            codec = codec?.name,
            rate = codec?.rate ?: 0,
            bits = codec?.bits ?: 0,
            channel = codec?.channel ?: 0,
            supportedRates = codec?.supportedRates ?: 0,
            requestedRate = profile.rate,
            supportedBits = codec?.supportedBits ?: 0,
            requestedBits = profile.bits,
            codecId = codec?.id,
            codecs = codec?.selectable.orEmpty().groupBy { it.id }.map { (id, options) ->
                A2dpCodecOption(id, options.first().name, options.map { it.format }.distinct(), options.first().lhdcAbr)
            },
            active = route.active?.address == address,
            canApply = ::setPreference.isInitialized && (route.allows(address) || (hires && route.allowsActiveDevice(address))),
            lhdcQuality = codec?.lhdcQuality,
            requestedLhdcQuality = profile.lhdcQuality,
            requestedCodecId = profile.codecId,
            requestedChannel = profile.channel,
        )
    }

    @SuppressLint("MissingPermission")
    private fun remoteDevice(context: Context, address: String): BluetoothDevice? =
        context.getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(address)

    @Synchronized
    private fun registerStatusReceiver(context: Context) {
        if (receiverRegistered) return
        runCatching {
            context.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    Log.i(TAG, "A2DP broadcast action=${intent.action} from=$sentFromPackage/$sentFromUid")
                    val appUid = runCatching { context.packageManager.getPackageUid(BuildConfig.APPLICATION_ID, 0) }
                        .getOrNull()
                    val bluetoothUid = runCatching { context.packageManager.getPackageUid("com.android.bluetooth", 0) }
                        .getOrNull()
                    val fromModule = sentFromUid == appUid && sentFromPackage == BuildConfig.APPLICATION_ID
                    if (intent.action == ConfigManager.ACTION_SYNC_LE_AUDIO) {
                        if (!fromModule) return
                        val raw = intent.getStringExtra(ConfigManager.EXTRA_LE_CONFIG) ?: return
                        val updated = ConfigManager.acceptLeAudio(raw)
                        HeadsetStateDispatcher.leConnection?.applyLeConfigChange()
                        val le = ConfigManager.current().leAudio
                        Log.i(TAG, "LE config sync revision=${le.revision} updated=$updated selected=${le.deviceAddresses.size}")
                        return
                    }
                    val address = intent.getStringExtra(EXTRA_A2DP_ADDRESS)?.let(A2dpPreferences::addressKey) ?: return
                    val fromBluetooth = sentFromPackage == "com.android.bluetooth" || sentFromUid == bluetoothUid
                    when (intent.action) {
                        ACTION_QUERY_A2DP_STATUS -> sendStatus(context, address)
                        ACTION_CHANGE_AUDIO_PARAMETERS -> {
                            if (!fromModule) return
                            val payload = intent.getStringExtra(EXTRA_AUDIO_PARAMETER_COMMAND) ?: return
                            val command = runCatching { Json.decodeFromString<AudioParameterCommand>(payload) }.getOrNull()
                                ?: return
                            val result = runCatching { applyCommand(context, address, command) }.getOrElse {
                                Log.w(TAG, "Bluetooth audio request failed", it)
                                AudioParameterResult.FAILED
                            }
                            context.sendBroadcast(Intent(ACTION_AUDIO_PARAMETER_RESULT).apply {
                                setPackage(BuildConfig.APPLICATION_ID)
                                putExtra(EXTRA_A2DP_ADDRESS, address)
                                putExtra(EXTRA_AUDIO_PARAMETER_COMMAND, Json.encodeToString(AudioParameterReply(command.id, result)))
                            })
                        }
                        ACTION_ENSURE_AUDIO_PROFILES -> if (fromModule || fromBluetooth) {
                            ensureAudioProfiles(context, address)
                        }
                        ACTION_ENSURE_HIRES_CODEC -> if (fromModule || fromBluetooth) {
                            val request = intent.getLongExtra(EXTRA_HIRES_REQUEST, 0L)
                            worker.post { ensureHiresCodec(context, address, request) }
                        }
                        ACTION_CLEAR_HIRES_CODEC -> if (fromModule || fromBluetooth) {
                            worker.post { clearHiresCodec(address) }
                        }
                    }
                }
            }, IntentFilter(ACTION_QUERY_A2DP_STATUS).apply {
                addAction(ACTION_CHANGE_AUDIO_PARAMETERS)
                addAction(ConfigManager.ACTION_SYNC_LE_AUDIO)
                addAction(ACTION_ENSURE_AUDIO_PROFILES)
                addAction(ACTION_ENSURE_HIRES_CODEC)
                addAction(ACTION_CLEAR_HIRES_CODEC)
            }, Manifest.permission.BLUETOOTH_CONNECT, worker, Context.RECEIVER_EXPORTED)
            receiverRegistered = true
            Log.i(TAG, "A2DP status receiver registered")
        }.onFailure { Log.w(TAG, "A2DP status receiver unavailable", it) }
    }

    private fun sendStatus(context: Context, address: String) {
        val snapshot = runCatching { status(address) }.getOrElse {
            Log.w(TAG, "A2DP status read failed", it)
            val profile = profiles[address]
            A2dpStatus(
                A2dpLockState.UNAVAILABLE,
                requestedRate = profile?.rate ?: 0,
                requestedBits = profile?.bits ?: 0,
                requestedCodecId = profile?.codecId,
                requestedChannel = profile?.channel ?: 0,
                requestedLhdcQuality = profile?.lhdcQuality,
            )
        }
        val outputs = runCatching {
            val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
            context.getSystemService(AudioManager::class.java)?.getAudioDevicesForAttributes(attributes).orEmpty()
        }.getOrDefault(emptyList())
        val leOutputs = outputs.filter {
            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
        }.map { it.address }
        val leStatus = runCatching { remoteDevice(context, address)?.let { leAudio.read(it, leOutputs) } }.onFailure {
            Log.w(TAG, "LE Audio status read failed", it)
        }.getOrNull()
        val a2dpRouted = outputs.any {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && it.address.equals(address, ignoreCase = true)
        }
        val leRouted = leStatus?.routedForMedia == true
        val routedTransport = when {
            a2dpRouted && !leRouted -> MediaTransport.A2DP
            leRouted && !a2dpRouted -> MediaTransport.LE_AUDIO
            else -> null
        }
        val hasMediaRoute = outputs.isNotEmpty() && outputs.none {
            it.address.isBlank() && (it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
        }
        context.sendBroadcast(Intent(ACTION_A2DP_STATUS).apply {
            setPackage(BuildConfig.APPLICATION_ID)
            putExtra(EXTRA_A2DP_ADDRESS, address)
            putExtra(
                EXTRA_A2DP_STATUS,
                Json.encodeToString(snapshot.copy(
                    leAudio = leStatus,
                    dualBlockingLe = runCatching { RfcommController.dualBlocksLe(address) }.getOrDefault(true),
                    lowEnergy = runCatching {
                        remoteDevice(context, address)?.let { HeadsetStateDispatcher.leConnection?.lowEnergyState(it) }
                    }.getOrNull(),
                    routedTransport = routedTransport,
                    hasMediaRoute = hasMediaRoute,
                )),
            )
        })
    }

    private fun applyCommand(context: Context, address: String, command: AudioParameterCommand): AudioParameterResult {
        if (listOfNotNull(command.output, command.transport, command.lowEnergy, command.classic).size != 1) return AudioParameterResult.UNSUPPORTED
        val device = remoteDevice(context, address) ?: return AudioParameterResult.UNAVAILABLE
        command.classic?.let { preference ->
            if (!A2dpPreferences.validRequest(preference)) return AudioParameterResult.UNSUPPORTED
            if (!preference.followsSystem) {
                val current = status(address)
                if (!current.active || !current.canApply) return AudioParameterResult.INACTIVE
                if (preference.codecId != null && current.codecs.none { it.id == preference.codecId }) {
                    return AudioParameterResult.UNSUPPORTED
                }
            }
            livePreferences.submit(address, preference)
            refreshProfiles()
            Log.i(TAG, "Applied classic preference revision=${preference.revision} codec=${preference.codecId}")
            sendStatus(context, address)
            return AudioParameterResult.SUBMITTED
        }
        if (command.lowEnergy != null) {
            return HeadsetStateDispatcher.leConnection?.changeLowEnergy(device, command.lowEnergy)
                ?: AudioParameterResult.UNAVAILABLE
        }
        return if (command.output != null) {
            val codecType = command.outputCodecType ?: return AudioParameterResult.UNSUPPORTED
            leAudio.apply(device, codecType, command.output)
        } else {
            if (command.transport == MediaTransport.LE_AUDIO && RfcommController.dualBlocksLe(address)) {
                return AudioParameterResult.INACTIVE
            }
            leAudio.switchTransport(device, requireNotNull(command.transport))
        }
    }

    private companion object {
        const val TAG = "OppoPods-A2dp"
        const val ADAPTER_SERVICE = "com.android.bluetooth.btservice.AdapterService"
        const val SERVICE = "com.android.bluetooth.a2dp.A2dpService"
        const val MAX_ATTEMPTS = 5
        const val VERIFY_DELAY = 1_600L
        const val CONNECTION_POLICY_ALLOWED = 100
        const val CHANNEL_STEREO = 1 shl 1
        const val HIRES_ENSURE_TIMEOUT_MS = 8_000L
        const val HIRES_ENSURE_POLL_MS = 350L
        const val HIRES_ENSURE_REQUESTS = 3
        const val HIRES_ENSURE_REQUEST_INTERVAL_MS = 1_500L
        const val LINK_PREFS = "oppopods_link_memory"
        const val HIRES_MEMORY_PREFS = "oppopods_hires_memory"
        const val LHDC_WHITELIST_CACHE_PREFS = "miui_bluetooth_lhdc_whitelist_cache"
        const val LINK_SETTLE_MS = 1_500L
        const val LINK_RESTORE_DELAY_MS = 1_800L
        const val LINK_RESTORE_RETRY_MS = 3_000L
    }
}

/**
 * 纯 Kotlin 的 LHDC 门控清洗、编解码能力选型与链路记忆辅助工具（无 Android 运行时依赖，供 JVM 单测直接覆盖）。
 */
internal object A2dpLhdcHelper {
    // The low-latency bit describes the current encoder. Keep its parameters stable,
    // but let a different codec go through the normal capability and route checks.
    fun blocksLowLatencyRetune(lowLatency: Boolean, currentId: String, requestedId: String?) =
        lowLatency && (requestedId == null || requestedId == currentId)

    const val LHDC_CODEC_TYPE_LEGACY = 12
    const val LHDC_CODEC_TYPE_V3 = 13
    const val LHDC_CODEC_TYPE_V5 = 19
    const val LHDC_ENABLED_PROP = "persist.vendor.bt.a2dp.lhdc.enabled"
    val LHDC_WHITELIST_PROPS: List<String> = listOf(
        "persist.vendor.bt.a2dp.lhdc.whitelist",
        "persist.vendor.bluetooth.a2dp.lhdc.whitelist",
    )

    private const val CHANNEL_MONO = 1 shl 0
    private const val CHANNEL_STEREO = 1 shl 1
    private const val RATE_44_1_KHZ = 1 shl 0
    private const val RATE_48_KHZ = A2dpPreferences.RATE_48_KHZ
    private const val RATE_88_2_KHZ = 1 shl 2
    private const val RATE_96_KHZ = 1 shl 3
    private const val RATE_176_4_KHZ = 1 shl 4
    private const val RATE_192_KHZ = A2dpPreferences.RATE_192_KHZ

    data class LhdcCandidateInfo(
        val codecType: Int,
        val name: String?,
        val sampleRates: Int,
        val bitsPerSample: Int,
        val channelMode: Int,
    )

    data class LhdcTargetFormat(
        val rate: Int,
        val bits: Int,
        val channel: Int,
    )

    data class LinkMemoryRecord(
        val codecId: String,
        val rate: Int,
        val bits: Int,
        val channel: Int,
        val lhdcQuality: Int? = null,
    )

    /**
     * 从分号分隔的 LHDC 黑名单属性中移除指定 MAC（忽略大小写），并尽量保持原有的尾分号格式。
     */
    fun cleanLhdcWhitelistProperty(raw: String, mac: String): String {
        val target = mac.trim().lowercase(Locale.ROOT)
        if (target.isEmpty() || raw.isEmpty()) return raw
        val remaining = raw.split(';')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals(target, ignoreCase = true) }
        if (remaining.isEmpty()) return ""
        val keepTrailing = raw.trimEnd().endsWith(";")
        return if (keepTrailing) remaining.joinToString(";", postfix = ";") else remaining.joinToString(";")
    }

    /** 判断 codecId 或编解码名称是否属于 LHDC 家族。 */
    fun isLhdcCodecIdOrName(codecId: String?, codecName: String?): Boolean {
        if (codecName?.contains("LHDC", ignoreCase = true) == true) return true
        if (codecId.isNullOrBlank()) return false
        if (codecId.contains("lhdc", ignoreCase = true)) return true
        return codecId == "legacy:$LHDC_CODEC_TYPE_V5" ||
            codecId == "legacy:$LHDC_CODEC_TYPE_V3" ||
            codecId == "legacy:$LHDC_CODEC_TYPE_LEGACY"
    }

    /** 多设备连接下，只要当前未处于音频共享且目标设备即为 Active Device，就允许执行 LHDC 切换或链路恢复。 */
    fun canRouteActiveDevice(
        address: String,
        activeAddress: String?,
        connectedAddresses: List<String>,
        sharing: Boolean,
    ): Boolean = !sharing &&
        activeAddress != null &&
        activeAddress.equals(address, ignoreCase = true) &&
        connectedAddresses.any { it.equals(address, ignoreCase = true) }

    /** 按 LHDC V5 (19) > LHDC V3 (13) > 其他 LHDC (12) 优先级选取最优可选编解码器下标。 */
    fun selectBestLhdcCandidateIndex(candidates: List<LhdcCandidateInfo>): Int {
        if (candidates.isEmpty()) return -1
        fun priorityOf(candidate: LhdcCandidateInfo): Int {
            val name = candidate.name.orEmpty()
            val isLhdc = name.contains("LHDC", ignoreCase = true) ||
                candidate.codecType in setOf(LHDC_CODEC_TYPE_V5, LHDC_CODEC_TYPE_V3, LHDC_CODEC_TYPE_LEGACY)
            if (!isLhdc) return Int.MAX_VALUE
            return when {
                candidate.codecType == LHDC_CODEC_TYPE_V5 || name.contains("V5", ignoreCase = true) -> 0
                candidate.codecType == LHDC_CODEC_TYPE_V3 || name.contains("V3", ignoreCase = true) -> 1
                else -> 2
            }
        }
        var bestIdx = -1
        var bestScore = Int.MAX_VALUE
        for (i in candidates.indices) {
            val score = priorityOf(candidates[i])
            if (score < bestScore) {
                bestScore = score
                bestIdx = i
            }
        }
        return if (bestScore == Int.MAX_VALUE) -1 else bestIdx
    }

    /** 从能力掩码中按优先级挑选单个置位 bit，避免向底层传入多 bit 掩码。 */
    fun pickSingleBit(mask: Int, vararg preferredOrder: Int): Int {
        if (mask == 0) return 0
        for (preferred in preferredOrder) {
            if (preferred > 0 && (preferred and (preferred - 1)) == 0 && (mask and preferred) != 0) {
                return preferred
            }
        }
        return mask and -mask
    }

    private fun isSingleBit(value: Int): Boolean = value > 0 && (value and (value - 1)) == 0

    /** 为 LHDC 请求挑选单一采样率、位深与声道模式。 */
    fun selectLhdcTargetFormat(
        capabilityRates: Int,
        capabilityBits: Int,
        capabilityChannels: Int,
        currentRate: Int = 0,
        currentBits: Int = 0,
        currentChannel: Int = 0,
    ): LhdcTargetFormat {
        val preferredRate = if (isSingleBit(currentRate) && currentRate >= RATE_48_KHZ) currentRate else 0
        val rate = pickSingleBit(
            capabilityRates,
            preferredRate,
            RATE_48_KHZ,
            RATE_96_KHZ,
            RATE_192_KHZ,
            RATE_88_2_KHZ,
            RATE_176_4_KHZ,
            RATE_44_1_KHZ,
        )
        val preferredBits = if (isSingleBit(currentBits) && currentBits >= A2dpPreferences.BITS_24) currentBits else 0
        val bits = pickSingleBit(
            capabilityBits,
            preferredBits,
            A2dpPreferences.BITS_24,
            A2dpPreferences.BITS_32,
            A2dpPreferences.BITS_16,
        )
        val preferredChannel = if (isSingleBit(currentChannel)) currentChannel else 0
        val channel = pickSingleBit(
            capabilityChannels,
            preferredChannel,
            CHANNEL_STEREO,
            CHANNEL_MONO,
        )
        return LhdcTargetFormat(rate = rate, bits = bits, channel = channel)
    }

    fun encodeLinkMemory(record: LinkMemoryRecord): String =
        if (record.lhdcQuality != null) {
            "${record.codecId}|${record.rate}|${record.bits}|${record.channel}|${record.lhdcQuality}"
        } else {
            "${record.codecId}|${record.rate}|${record.bits}|${record.channel}"
        }

    fun decodeLinkMemory(raw: String?): LinkMemoryRecord? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.split('|')
        if (parts.size != 4 && parts.size != 5) return null
        val codecId = parts[0].takeIf { it.isNotBlank() } ?: return null
        val rate = parts[1].toIntOrNull() ?: return null
        val bits = parts[2].toIntOrNull() ?: return null
        val channel = parts[3].toIntOrNull() ?: return null
        val quality = parts.getOrNull(4)?.takeIf { it.isNotBlank() }?.toIntOrNull()?.takeIf { it in 4..9 }
        return LinkMemoryRecord(codecId = codecId, rate = rate, bits = bits, channel = channel, lhdcQuality = quality)
    }

    /**
     * 判断是否应阻止 `rememberLink` 将当前链路写回 `oppopods_link_memory`：
     * - 正在切 LHDC 或处于恢复保护阶段且当前上报非 LHDC（典型如连接初期的默认 AAC）时禁止覆盖；
     * - Hi-Res 处于活跃或用户记忆开启状态时，禁止被非 LHDC 覆盖；
     * - 已保存 LHDC 记忆但本轮因多设备非 Active 等原因尚未恢复完成时，禁止默认 AAC 覆盖。
     */
    fun shouldProtectSavedLhdcLink(
        saved: LinkMemoryRecord?,
        currentCodecId: String?,
        currentCodecName: String?,
        hiresActive: Boolean,
        hiresPending: Boolean,
        hiResDesired: Boolean,
        restoreIncompleteOrBlocked: Boolean,
    ): Boolean {
        val currentIsLhdc = isLhdcCodecIdOrName(currentCodecId, currentCodecName)
        if (currentIsLhdc) return false
        if (hiresPending || hiresActive || hiResDesired) return true
        if (restoreIncompleteOrBlocked && saved != null && (isLhdcCodecIdOrName(saved.codecId, null) || saved.lhdcQuality != null)) {
            return true
        }
        return false
    }
}

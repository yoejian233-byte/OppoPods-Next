package moe.chenxy.oppopods.hook

import android.annotation.SuppressLint
import android.app.BroadcastOptions
import android.app.StatusBarManager
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import moe.chenxy.oppopods.hook.leaudio.LeAudioConnectionHook
import moe.chenxy.oppopods.hook.leaudio.LeAudioSessions
import moe.chenxy.oppopods.hook.leaudio.LeAudioVolumeLogic
import android.os.SystemClock
import moe.chenxy.melody.core.session.MacAddressKey
import moe.chenxy.oppopods.BuildConfig
import moe.chenxy.oppopods.bluetooth.EarphoneAddresses
import moe.chenxy.oppopods.bluetooth.earphoneProfiles
import moe.chenxy.oppopods.bluetooth.isLeAudioOnly
import moe.chenxy.oppopods.bluetooth.isOppoEarphoneName
import moe.chenxy.oppopods.bluetooth.queryConnectedEarphones
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.hook.leaudio.LeAudioAddressLookup
import moe.chenxy.oppopods.pods.RfcommController
import moe.chenxy.oppopods.utils.SystemApisUtils.setIconVisibility
import moe.chenxy.oppopods.utils.miuiStrongToast.data.OppoPodsAction
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object HeadsetStateDispatcher : HookContext() {
    private const val ADAPTER_SERVICE = "com.android.bluetooth.btservice.AdapterService"

    @Volatile
    private var adapterService: Context? = null
    private val addressLookup by lazy {
        runCatching { LeAudioAddressLookup(findClass(ADAPTER_SERVICE)) }.getOrNull()
    }
    private val getAdapterService by lazy {
        runCatching { findMethod(ADAPTER_SERVICE, "getAdapterService") }.getOrNull()
    }
    private val getProfileAdapterService by lazy {
        HyperCompatibility.profileClasses.firstNotNullOfOrNull { name ->
            runCatching { findMethod(name, "getAdapterService") }.getOrNull()
        }
    }

    private fun activeAdapterService(): Context? =
        runCatching { getAdapterService?.invoke(null) as? Context }.getOrNull() ?: adapterService

    private val batterySetter by lazy {
        runCatching {
            findMethod(ADAPTER_SERVICE, "setBatteryLevel", BluetoothDevice::class.java,
                Int::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!)
        }.getOrNull()
    }

    internal fun publishBatteryLevel(device: BluetoothDevice, level: Int): Boolean {
        val setter = batterySetter ?: return false
        val service = activeAdapterService() ?: return false
        return runCatching { setter.invoke(service, device, level, false) }.isSuccess
    }

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val leSessions = LeAudioSessions()
    @Volatile internal var leConnection: LeAudioConnectionHook? = null
    private var appRequestReceiverRegistered = false

    internal fun isLeRoute(endpoint: String, control: String): Boolean =
        ConfigManager.current().leAudio.enabled && leSessions.owner(canonicalKey(endpoint)) == canonicalKey(control)

    private fun keepForLe(mac: String) = ConfigManager.current().leAudio.enabled && leSessions.online(mac)

    internal fun preferConnectedLe(address: String): Boolean =
        ConfigManager.current().leAudio.leFirst && keepForLe(canonicalKey(address))

    internal fun leEndpointChanged(endpoint: BluetoothDevice, connected: Boolean) {
        main.post {
            val context = activeAdapterService() ?: return@post
            val key = canonicalKey(endpoint.address)
            if (!connected) {
                leSessions.disconnected(key)?.let { releaseLeControl(context, it) }
                return@post
            }
            if (leConnection?.acceptsEndpoint(endpoint) != true) return@post
            val device = controlDevice(context, endpoint, fromLeAudioProfile = true) ?: return@post
            val mac = canonicalKey(device.address)
            if (!isOppoPod(device) || leConnection?.isTarget(device) != true) return@post
            val previous = leSessions.owner(key)
            if (previous == mac) return@post
            if (previous != null) leSessions.disconnected(key)?.let { releaseLeControl(context, it) }
            registerAppRequestReceiver(context)
            val token = leSessions.connected(key, mac)
            publishAddressMappings(context, readAddressMappings(context))
            if (token == null) return@post
            connectedAddresses.add(mac)
            if (ConfigManager.forceHeadsetIcon()) updateHeadsetIconVisibility(context)
            main.postDelayed({
                if (leSessions.claim(mac, token) && leConnection?.acceptsEndpoint(device) == true &&
                    isBondedForLeControl(device) &&
                    !RfcommController.isTrackingPod(device) && mac !in appRequestedAddresses
                ) RfcommController.connectPod(context, device, prefs)
            }, LeAudioSessions.SETTLE_MS)
        }
    }

    private fun isBondedForLeControl(device: BluetoothDevice): Boolean = try {
        device.bondState == BluetoothDevice.BOND_BONDED
    } catch (_: SecurityException) {
        false
    }

    internal fun resetLeEndpoints() {
        main.post {
            val controls = leSessions.reset()
            val context = activeAdapterService() ?: return@post
            controls.forEach { releaseLeControl(context, it) }
        }
    }

    private fun releaseLeControl(context: Context, mac: String) {
        val device = context.getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(mac) ?: return
        if (hasLiveLink(device) || keepForLe(mac)) return
        connectedAddresses.remove(mac)
        appRequestedAddresses.remove(mac)
        if (ConfigManager.forceHeadsetIcon()) updateHeadsetIconVisibility(context)
        if (RfcommController.isTrackingPod(device)) RfcommController.disconnectedPod(context, device)
    }
    /** 当前已建立/活跃连接的 OPPO 耳机规范化 MAC 集合（支持多设备并发）。 */
    private val connectedAddresses = ConcurrentHashMap.newKeySet<String>()
    /** 由 App 主动发起连接请求的 MAC 集合，避免并发发现阶段重复抢连。 */
    private val appRequestedAddresses = ConcurrentHashMap.newKeySet<String>()

    private fun canonicalKey(address: String): String =
        MacAddressKey.normalizeOrNull(address) ?: address.trim().uppercase(Locale.ROOT)

    private val iconGuard = HookHealth.guard("状态栏图标")
    private fun updateHeadsetIconVisibility(context: Context) = iconGuard.run(Unit) {
        val manager = context.getSystemService("statusbar") as? StatusBarManager ?: return@run
        if (connectedAddresses.isEmpty()) {
            // 仅当所有 OPPO 耳机均已断开时才隐藏状态栏图标，避免多设备断开其一时误消图标。
            ForceStatusBarHeadsetIconGuard.allowModuleHide()
            manager.setIconVisibility("wireless_headset", false)
        } else if (ConfigManager.forceHeadsetIcon()) {
            manager.setIconVisibility("wireless_headset", true)
        }
    }

    private val dispatchGuard = HookHealth.guard("连接.A2DP 事件")
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    override fun onHook() {
        runCatching {
            hookAfter(findMethod(ADAPTER_SERVICE, "onCreate")) {
                adapterService = instance as? Context
                registerAppRequestReceiver(adapterService)
            }
        }.onFailure {
            HookHealth.note("蓝牙服务", "等待 A2DP 连接回调")
            Log.w("OppoPods", "AdapterService.onCreate hook skipped", it)
        }

        val changed = HyperCompatibility.exactInstance(
            findClass("com.android.bluetooth.a2dp.A2dpService"), "handleConnectionStateChanged",
            Void.TYPE, BluetoothDevice::class.java, Integer.TYPE, Integer.TYPE,
        )
        hookAfter(changed) {
            val currState = args[2] as? Int ?: return@hookAfter
            val fromState = args[1] as? Int ?: return@hookAfter
            val device = args[0] as? BluetoothDevice ?: return@hookAfter
            if (currState == fromState) return@hookAfter
            val context = instance as? Context ?: activeAdapterService() ?: return@hookAfter
            val handler = runCatching { getObjectField(instance, "mHandler") as? Handler }.getOrNull() ?: mainHandler
            handler.post {
                dispatchGuard.run(Unit) event@{
                    if (adapterService == null) {
                        adapterService = runCatching { getProfileAdapterService?.invoke(context) as? Context }.getOrNull()
                    }
                    registerAppRequestReceiver(context)
                    if (!isOppoPod(device) || isAudioOnly(device)) return@event

                    val mac = canonicalKey(device.address)
                    if (currState == BluetoothHeadset.STATE_CONNECTED) {
                        leSessions.cancel(mac)
                        connectedAddresses.add(mac)
                        // 关闭"强制状态栏图标显示"时完全不碰图标，保留系统默认行为。
                        if (ConfigManager.forceHeadsetIcon()) {
                            updateHeadsetIconVisibility(context)
                        }
                        if (!RfcommController.isTrackingPod(device)) {
                            RfcommController.connectPod(context, device, prefs)
                        } else {
                            RfcommController.notifyTransportReady(device, "a2dp_connected")
                        }
                    } else if (currState == BluetoothHeadset.STATE_DISCONNECTING || currState == BluetoothHeadset.STATE_DISCONNECTED) {
                        // One profile can drop while ACL and HFP still carry this session.
                        // ACL loss or an explicit disconnect will clean up the control socket.
                        if (currState == BluetoothProfile.STATE_DISCONNECTED &&
                            fromState == BluetoothProfile.STATE_CONNECTING &&
                            (RfcommController.isStartingAudio(device) || hasLiveLink(device))
                        ) {
                            Log.i("OppoPods", "Preserving SPP after failed initial A2DP attempt: $mac")
                            return@event
                        }
                        if (keepForLe(mac) || hasLiveLink(device)) return@event
                        connectedAddresses.remove(mac)
                        appRequestedAddresses.remove(mac)
                        updateHeadsetIconVisibility(context)
                        if (RfcommController.isTrackingPod(device)) {
                            RfcommController.disconnectedPod(context, device)
                        }
                    }
                }
            }
        }
    }

    private fun hasLiveLink(device: BluetoothDevice): Boolean = runCatching {
        BluetoothDevice::class.java.getMethod("isConnected").invoke(device) == true
    }.getOrDefault(false)

    @Synchronized
    private fun registerAppRequestReceiver(context: Context?) {
        if (context == null || appRequestReceiverRegistered) return
        context.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (context == null) return
                when (intent?.action) {
                    OppoPodsAction.ACTION_PODS_UI_INIT,
                    OppoPodsAction.ACTION_REFRESH_STATUS -> {
                        // The paired refresh still reaches RfcommController for real queries.
                        if (intent.action == OppoPodsAction.ACTION_REFRESH_STATUS &&
                            intent.getBooleanExtra(OppoPodsAction.EXTRA_AFTER_UI_INIT, false)
                        ) return
                        val fromCard = intent.action == OppoPodsAction.ACTION_PODS_UI_INIT &&
                            intent.getBooleanExtra(OppoPodsAction.EXTRA_MILINK_SNAPSHOT, false)
                        if (!fromCard) publishAddressMappings(
                            context, readAddressMappings(context),
                            includeSessions = intent.action == OppoPodsAction.ACTION_PODS_UI_INIT,
                        )
                        discoverExistingConnection(context, appRequested = !fromCard)
                    }
                    OppoPodsAction.ACTION_CONNECT_POD_REQUEST -> {
                        val incoming = intent.getParcelableExtra("device", BluetoothDevice::class.java) ?: return
                        val device = controlDevice(context, incoming)
                        if (device == null) {
                            publishAddressMappings(context, EarphoneAddresses.decode(listOf(incoming.address)))
                            context.sendBroadcast(Intent(OppoPodsAction.ACTION_PODS_CONNECTION_STATE_CHANGED).apply {
                                setPackage(BuildConfig.APPLICATION_ID)
                                putExtra("state", "error")
                                putExtra("address", incoming.address)
                            })
                            return
                        }
                        if (device.address != incoming.address) {
                            val resolved = EarphoneAddresses.decode(listOf("${incoming.address}=${device.address}"))
                            publishAddressMappings(context, resolved)
                        }
                        val mac = canonicalKey(device.address)
                        appRequestedAddresses.add(mac)
                        connectedAddresses.add(mac)
                        updateHeadsetIconVisibility(context)
                        Log.d("OppoPods", "connect request from app")
                        RfcommController.connectPod(context, device, prefs, appRequested = true, explicitRequest = true)
                    }
                    OppoPodsAction.ACTION_DISCONNECT_POD_REQUEST -> {
                        val incoming = intent.getParcelableExtra("device", BluetoothDevice::class.java) ?: return
                        val device = if (RfcommController.isTrackingPod(incoming)) {
                            incoming
                        } else {
                            controlDevice(context, incoming) ?: return
                        }
                        val mac = canonicalKey(device.address)
                        connectedAddresses.remove(mac)
                        appRequestedAddresses.remove(mac)
                        updateHeadsetIconVisibility(context)
                        leSessions.cancel(mac)
                        RfcommController.clearAudioSwitch(device)
                        Log.d("OppoPods", "disconnect request from app")
                        if (RfcommController.isTrackingPod(device)) {
                            RfcommController.disconnectedPod(context, device)
                        }
                    }
                    OppoPodsAction.ACTION_BLE_PRECONNECT_HINT, OppoPodsAction.ACTION_BLE_CASE_CLOSED -> {
                        if (sentFromPackage != "com.xiaomi.bluetooth" ||
                            "com.xiaomi.bluetooth" !in context.packageManager.getPackagesForUid(sentFromUid).orEmpty()
                        ) return
                        val incoming = intent.getParcelableExtra("device", BluetoothDevice::class.java) ?: return
                        val observedAt = intent.getLongExtra(OppoPodsAction.EXTRA_CASE_EDGE_TIME, -1L)
                        if (observedAt < 0L || SystemClock.elapsedRealtime() - observedAt !in 0L..5_000L) return
                        if (intent.action == OppoPodsAction.ACTION_BLE_CASE_CLOSED) {
                            val check = intent.getParcelableExtra(
                                OppoPodsAction.EXTRA_COVER_CHECK, android.os.ResultReceiver::class.java,
                            )
                            RfcommController.notifyBleCaseClosed(incoming, observedAt, check)
                        } else {
                            handleEarlyConnectTrigger(context, incoming, "ble_hint", observedAt)
                        }
                    }
                    BluetoothDevice.ACTION_ACL_CONNECTED -> {
                        val transport = intent.getIntExtra(
                            "android.bluetooth.device.extra.TRANSPORT",
                            BluetoothDevice.TRANSPORT_AUTO,
                        )
                        if (transport == BluetoothDevice.TRANSPORT_LE) return
                        val incoming = intent.getParcelableExtra(
                            BluetoothDevice.EXTRA_DEVICE,
                            BluetoothDevice::class.java,
                        ) ?: return
                        handleEarlyConnectTrigger(context, incoming, "acl_connected")
                    }
                    BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                        val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                        if (state != BluetoothProfile.STATE_CONNECTED) return
                        val incoming = intent.getParcelableExtra(
                            BluetoothDevice.EXTRA_DEVICE,
                            BluetoothDevice::class.java,
                        ) ?: return
                        handleEarlyConnectTrigger(context, incoming, "hfp_connected")
                    }
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                        val transport = intent.getIntExtra(
                            "android.bluetooth.device.extra.TRANSPORT",
                            BluetoothDevice.TRANSPORT_AUTO,
                        )
                        if (transport == BluetoothDevice.TRANSPORT_LE) return
                        val incoming = intent.getParcelableExtra(
                            BluetoothDevice.EXTRA_DEVICE,
                            BluetoothDevice::class.java,
                        ) ?: return
                        if (!RfcommController.isTrackingPod(incoming)) return
                        if (keepForLe(canonicalKey(incoming.address)) || hasLiveLink(incoming)) return
                        Log.d("OppoPods", "early ACL disconnected")
                        val mac = canonicalKey(incoming.address)
                        connectedAddresses.remove(mac)
                        appRequestedAddresses.remove(mac)
                        updateHeadsetIconVisibility(context)
                        RfcommController.disconnectedPod(context, incoming)
                    }
                }
            }
        }, IntentFilter().apply {
            addAction(OppoPodsAction.ACTION_PODS_UI_INIT)
            addAction(OppoPodsAction.ACTION_REFRESH_STATUS)
            addAction(OppoPodsAction.ACTION_CONNECT_POD_REQUEST)
            addAction(OppoPodsAction.ACTION_BLE_PRECONNECT_HINT)
            addAction(OppoPodsAction.ACTION_BLE_CASE_CLOSED)
            addAction(OppoPodsAction.ACTION_DISCONNECT_POD_REQUEST)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
        }, Context.RECEIVER_EXPORTED)
        appRequestReceiverRegistered = true
    }

    @SuppressLint("MissingPermission")
    private fun handleEarlyConnectTrigger(
        context: Context,
        incoming: BluetoothDevice,
        source: String,
        observedAt: Long? = null,
    ) {
        val device = controlDevice(context, incoming) ?: return
        if (!isOppoPod(device) || isAudioOnly(device)) return
        val mac = canonicalKey(device.address)
        if (ConfigManager.current().leAudio.enabled && leConnection?.isPaused(device) == true) return
        if (source == "ble_hint") RfcommController.clearAudioSwitch(device, observedAt)
        leSessions.cancel(mac)
        connectedAddresses.add(mac)
        if (RfcommController.isTrackingPod(device)) {
            RfcommController.notifyTransportReady(device, source, observedAt)
            return
        }
        Log.d("OppoPods", "early connect trigger ($source) device=${device.name}/${device.address}")
        if (ConfigManager.forceHeadsetIcon()) {
            updateHeadsetIconVisibility(context)
        }
        RfcommController.connectPod(context, device, prefs, bleOpenedAt = observedAt)
        RfcommController.notifyTransportReady(device, source, observedAt)
    }

    @SuppressLint("MissingPermission")
    private fun discoverExistingConnection(context: Context, appRequested: Boolean) {
        earphoneProfiles.forEach { profile ->
            queryConnectedEarphones(context, profile) { devices ->
                devices.asSequence()
                    .mapNotNull { candidate ->
                        val le = profile == BluetoothProfile.LE_AUDIO
                        if (le && ConfigManager.current().leAudio.enabled && leConnection?.isTarget(candidate) == true) {
                            leEndpointChanged(candidate, true)
                            return@mapNotNull null
                        }
                        controlDevice(context, candidate, fromLeAudioProfile = le)
                    }
                    .filter(::isOppoPod)
                    .distinctBy { canonicalKey(it.address) }
                    .forEach { device ->
                        val mac = canonicalKey(device.address)
                        connectedAddresses.add(mac)
                        if (RfcommController.isTrackingPod(device)) {
                            RfcommController.recoverActiveProfile(device)
                        } else if (!appRequestedAddresses.contains(mac)) {
                            if (ConfigManager.forceHeadsetIcon()) {
                                updateHeadsetIconVisibility(context)
                            }
                            RfcommController.connectPod(context, device, prefs, appRequested = appRequested)
                        }
                    }
            }
        }
    }

    private fun publishAddressMappings(
        context: Context, addresses: EarphoneAddresses, includeSessions: Boolean = false,
    ) {
        val response = Intent(OppoPodsAction.ACTION_MODULE_BLUETOOTH_SERVICE_ALIVE).apply {
            setPackage(BuildConfig.APPLICATION_ID)
            putStringArrayListExtra(OppoPodsAction.EXTRA_LE_AUDIO_ADDRESSES, ArrayList(addresses.encode()))
            if (includeSessions) {
                putStringArrayListExtra(OppoPodsAction.EXTRA_TRACKED_PODS, ArrayList(RfcommController.trackedAddresses()))
            }
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        }
        val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true)
        context.sendBroadcast(response, null, options.toBundle())
    }

    @SuppressLint("MissingPermission")
    private fun readAddressMappings(context: Context): EarphoneAddresses {
        val service = activeAdapterService()
        val lookup = addressLookup
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        val bonded = runCatching { adapter?.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        val audioOnly = bonded.filter(::isAudioOnly).mapTo(mutableSetOf()) { it.address }
        val direct = bonded.mapNotNull { device ->
            val classic = lookup?.classicDevice(service, device.address) ?: return@mapNotNull null
            if (classic.address == device.address || isAudioOnly(classic)) null else device.address to classic.address
        }.toMap()
        val classicAddresses = direct.values + bonded.filter {
            it.address !in direct && it.address !in audioOnly &&
                (it.type == BluetoothDevice.DEVICE_TYPE_CLASSIC || it.type == BluetoothDevice.DEVICE_TYPE_DUAL)
        }.map { it.address }
        val entries = buildList {
            addAll(audioOnly)
            direct.forEach { (le, classic) -> add("$le=$classic") }
            for (address in classicAddresses.distinct()) {
                lookup?.leDevices(service, address).orEmpty().forEach { le ->
                    if (le.address !in direct) add("${le.address}=$address")
                }
            }
        }
        val config = ConfigManager.current().leAudio
        if (!config.enabled || config.deviceAddresses.isEmpty() || service == null) return EarphoneAddresses.decode(entries)
        val persisted = service.getSharedPreferences("oppopods_le_audio_buds", Context.MODE_PRIVATE)
        val groups = LeAudioVolumeLogic.deserializeGroups(persisted.getStringSet("groups", emptySet()))
        val mapped = entries.filter { '=' in it }.mapTo(mutableSetOf()) { it.substringBefore('=') }
        val fallback = LeAudioSessions.fallbackMappings(
            groups.values, config.deviceAddresses, classicAddresses.toSet(), audioOnly, mapped,
        )
        return EarphoneAddresses.decode(entries + fallback)
    }

    private fun isAudioOnly(device: BluetoothDevice, fromLeAudioProfile: Boolean = false): Boolean =
        addressLookup?.isAudioOnly(device, fromLeAudioProfile) ?: device.isLeAudioOnly(fromLeAudioProfile)

    private fun controlDevice(
        context: Context,
        device: BluetoothDevice,
        fromLeAudioProfile: Boolean = false,
    ): BluetoothDevice? {
        val direct = addressLookup?.classicDevice(activeAdapterService(), device.address)
        if (direct != null && direct.address != device.address && !isAudioOnly(direct)) return direct

        val address = readAddressMappings(context).controlAddress(device.address) ?: return null
        if (address == device.address) return device.takeUnless { isAudioOnly(it, fromLeAudioProfile) }
        val main = context.getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(address)
        return main?.takeUnless { isAudioOnly(it) }
    }

    @SuppressLint("MissingPermission")
    fun isOppoPod(device: BluetoothDevice): Boolean = isOppoEarphoneName(device.name, activeAdapterService())
}

package moe.chenxy.oppopods.hook

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import moe.chenxy.oppopods.BuildConfig
import moe.chenxy.oppopods.bluetooth.isOppoEarphoneName
import moe.chenxy.oppopods.hook.milink.MiLinkDeviceStore
import moe.chenxy.oppopods.pods.DeviceCapabilities
import moe.chenxy.oppopods.pods.detectDeviceCapabilities
import moe.chenxy.oppopods.utils.miuiStrongToast.data.BatteryParams
import moe.chenxy.oppopods.utils.miuiStrongToast.data.OppoPodsAction
import moe.chenxy.oppopods.utils.miuiStrongToast.data.PodParams

@SuppressLint("MissingPermission")
object SettingsHeadsetHook : HookContext() {
    private const val TAG = "OppoPods-Settings"
    private const val PREFS_NAME = "oppopods_milink_state"
    private const val SETTINGS_REFRESH_INTERVAL_MS = 3_000L

    private val knownOppoAddresses = ConcurrentHashMap.newKeySet<String>()
    private val store = MiLinkDeviceStore()
    private val batteryViews = WeakHashMap<Any, BluetoothDevice>()
    private val headsetFragments = WeakHashMap<Any, Boolean>()
    private var context: Context? = null
    private var receiverRegistered = false
    private var proxyCheckSupportCalls = 0
    private var proxySetCommonCommandCalls = 0
    private var proxyGetDeviceConfigCalls = 0
    private var proxyGetCommonConfigCalls = 0
    private val refreshHandler = Handler(Looper.getMainLooper())
    private var refreshLoopStarted = false
    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (headsetFragments.keys.any { isOppoFragment(it) }) {
                requestBluetoothStatus("settings-periodic")
                refreshHandler.postDelayed(this, SETTINGS_REFRESH_INTERVAL_MS)
            } else {
                refreshLoopStarted = false
                Log.d(TAG, "settings periodic refresh stopped: no active fragment")
            }
        }
    }

    override fun onHook() {
        hookActivityEntry()
        hookSupportChecks()
        hookServiceProxy()
        hookBatteryView()
        hookFragmentState()
    }

    private fun attachContext(ctx: Context?) {
        val appCtx = ctx?.applicationContext ?: ctx ?: return
        context = appCtx
        runCatching {
            store.attachPrefs(appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
        }
    }

    private fun hookActivityEntry() {
        runCatching {
            hookBefore(findMethod("com.android.settings.bluetooth.MiuiHeadsetActivity", "onCreate", Bundle::class.java)) {
                val activity = instance as? Context ?: return@hookBefore
                registerStatusReceiver(activity)
                val intent = callMethod(instance, "getIntent") as? Intent ?: return@hookBefore
                val device = intent.parcelableDevice("android.bluetooth.device.extra.DEVICE")
                Log.d(TAG, "Activity.onCreate before device=${device.describe()} support=${intent.getStringExtra("MIUI_HEADSET_SUPPORT")} comeFrom=${intent.getStringExtra("COME_FROM")} btAddress=${intent.getStringExtra("bluetoothaddress")} known=$knownOppoAddresses active=${store.getActiveAddress()}")
                if (!isOppoPod(device)) return@hookBefore
                val support = supportStringForDevice(device)
                intent.putExtra("MIUI_HEADSET_SUPPORT", support)
                intent.putExtra("COME_FROM", intent.getStringExtra("COME_FROM") ?: "MIUI_BLUETOOTH_SETTINGS")
                intent.putExtra("DEVICE_ID", fakeDeviceId())
                Log.d(TAG, "MiuiHeadsetActivity intent patched address=${device?.address} support=$support")
            }
            hookActivityStringGetter("getDeviceID") { _ -> fakeDeviceId() }
            hookActivityStringGetter("getSupport") { device -> supportStringForDevice(device) }
        }.onFailure { Log.w(TAG, "hook MiuiHeadsetActivity skipped", it) }

        runCatching {
            hookBefore(findMethod("com.android.settings.bluetooth.MiuiHeadsetActivityPlugin", "onCreate", Bundle::class.java)) {
                val activity = instance as? Context ?: return@hookBefore
                registerStatusReceiver(activity)
                val intent = callMethod(instance, "getIntent") as? Intent ?: return@hookBefore
                val device = intent.parcelableDevice("android.bluetooth.device.extra.DEVICE")
                Log.d(TAG, "Plugin.onCreate before device=${device.describe()} support=${intent.getStringExtra("MIUI_HEADSET_SUPPORT")} comeFrom=${intent.getStringExtra("COME_FROM")} btAddress=${intent.getStringExtra("bluetoothaddress")} known=$knownOppoAddresses active=${store.getActiveAddress()}")
                if (!isOppoPod(device)) return@hookBefore
                val support = supportStringForDevice(device)
                intent.putExtra("MIUI_HEADSET_SUPPORT", support)
                intent.putExtra("DEVICE_ID", fakeDeviceId())
                Log.d(TAG, "MiuiHeadsetActivityPlugin intent patched address=${device?.address} support=$support")
            }
        }.onFailure { Log.w(TAG, "hook MiuiHeadsetActivityPlugin skipped", it) }
    }

    private fun hookActivityStringGetter(methodName: String, value: (BluetoothDevice?) -> String) {
        runCatching {
            hookAfter(findMethodByParamCount("com.android.settings.bluetooth.MiuiHeadsetActivity", methodName, 0)) {
                val device = runCatching { getObjectField(instance, "mDevice") as? BluetoothDevice }.getOrNull()
                Log.d(TAG, "Activity.$methodName old=$result device=${device.describe()} isOppo=${isOppoPod(device)}")
                if (!isOppoPod(device)) return@hookAfter
                result = value(device)
                Log.d(TAG, "Activity.$methodName forced=$result")
            }
        }.onFailure { Log.w(TAG, "hook MiuiHeadsetActivity.$methodName skipped", it) }
    }

    private fun hookSupportChecks() {
        hookStringStaticResult("com.android.settings.bluetooth.HeadsetIDConstants", "checkSupport") { support ->
            support.startsWith(fakeDeviceId()) || support.contains(fakeDeviceId())
        }
        hookStringStaticResult("com.android.settings.bluetooth.HeadsetIDConstants", "isTWS01Headset") { it == fakeDeviceId() }
        hookStringStaticResult("com.android.settings.bluetooth.HeadsetIDConstants", "isK77sHeadset") { false }
        hookBleMmaConnectByContext()
        hookBleMmaConnectByService()
    }

    private fun hookStringStaticResult(className: String, methodName: String, resultForValue: (String) -> Any) {
        runCatching {
            hookAfter(findMethod(className, methodName, String::class.java)) {
                val value = args[0] as? String ?: return@hookAfter
                Log.d(TAG, "$className.$methodName value=$value old=$result")
                val deviceId = fakeDeviceId()
                if (value != deviceId && !value.startsWith(deviceId)) return@hookAfter
                result = resultForValue(value)
                Log.d(TAG, "$className.$methodName forced value=$value result=$result")
            }
        }.onFailure { Log.w(TAG, "hook $className.$methodName(String) skipped", it) }
    }

    private fun hookBleMmaConnectByContext() {
        runCatching {
            hookAfter(findMethod("com.android.settings.bluetooth.HeadsetIDConstants", "isBleMmaConnect", Context::class.java, BluetoothDevice::class.java, String::class.java)) {
                val device = args[1] as? BluetoothDevice
                val deviceId = args[2] as? String
                Log.d(TAG, "isBleMmaConnect(Context) old=$result device=${device.describe()} deviceId=$deviceId service=${runCatching { callMethod(args[0], "getService") }.getOrNull()}")
                if (deviceId == fakeDeviceId() || isOppoPod(device)) {
                    result = true
                    Log.d(TAG, "isBleMmaConnect(Context) forced true")
                }
            }
        }.onFailure { Log.w(TAG, "hook HeadsetIDConstants.isBleMmaConnect(Context) skipped", it) }
    }

    private fun hookBleMmaConnectByService() {
        runCatching {
            val serviceClass = findClass("com.android.bluetooth.ble.app.IMiuiHeadsetService")
            hookAfter(findMethod("com.android.settings.bluetooth.HeadsetIDConstants", "isBleMmaConnect", serviceClass, BluetoothDevice::class.java, String::class.java)) {
                val device = args[1] as? BluetoothDevice
                val deviceId = args[2] as? String
                Log.d(TAG, "isBleMmaConnect(Service) old=$result service=${args[0]} device=${device.describe()} deviceId=$deviceId")
                if (deviceId == fakeDeviceId() || isOppoPod(device)) {
                    result = true
                    Log.d(TAG, "isBleMmaConnect(Service) forced true")
                }
            }
        }.onFailure { Log.w(TAG, "hook HeadsetIDConstants.isBleMmaConnect(Service) skipped", it) }
    }

    private fun hookServiceProxy() {
        val proxyClass = "com.android.bluetooth.ble.app.IMiuiHeadsetService\$Stub\$Proxy"
        hookProxyStringResult(proxyClass, "checkSupport", BluetoothDevice::class.java) { device ->
            supportStringForDevice(device)
        }
        hookProxyStringArgResult(proxyClass, "getDeviceInfo") { callArgs ->
            val address = callArgs.firstOrNull { it is String } as? String
            val device = callArgs.firstOrNull { it is BluetoothDevice } as? BluetoothDevice
            supportStringForAddress(device?.address ?: address, deviceNameOf(device))
        }
        hookProxyStringArgResult(proxyClass, "isSupportAudioSwitch") { "1" }
        hookProxyStringArgResult(proxyClass, "setCommonCommand", Int::class.java, String::class.java, BluetoothDevice::class.java) { commandArgs ->
            val command = commandArgs[0] as? Int
            if (command == 102) "0" else "1"
        }
        hookProxyVoidDeviceNoop(proxyClass, "connect", BluetoothDevice::class.java)
        hookProxyVoidDeviceNoop(proxyClass, "getDeviceConfig", BluetoothDevice::class.java)
        hookProxyVoidDeviceStringNoop(proxyClass, "getCommonConfig", BluetoothDevice::class.java, String::class.java)
        hookProxyBooleanStringResult(proxyClass, "isMiTWS") { true }
        hookProxyBooleanStringResult(proxyClass, "checkIsMiTWS") { true }
        hookProxyBooleanStringResult(proxyClass, "getRingFindState") { false }
        hookProxyVoidDeviceCommand(proxyClass, "changeAncMode", Int::class.java, BluetoothDevice::class.java) { commandArgs, address ->
            val miMode = commandArgs[0] as? Int ?: return@hookProxyVoidDeviceCommand null
            oppoAncFromSettings(miMode)
        }
        hookProxyVoidDeviceCommand(proxyClass, "changeAncLevel", String::class.java, BluetoothDevice::class.java) { commandArgs, address ->
            val level = commandArgs[0] as? String ?: return@hookProxyVoidDeviceCommand null
            oppoAncFromLevelCommand(level, address)
        }
    }

    private fun hookProxyStringResult(
        className: String,
        methodName: String,
        vararg parameterTypes: Class<*>,
        result: (BluetoothDevice?) -> String,
    ) {
        runCatching {
            hookBefore(findMethod(className, methodName, *parameterTypes)) {
                val device = args.firstOrNull { it is BluetoothDevice } as? BluetoothDevice
                val isOppo = isOppoPod(device)
                if (methodName == "checkSupport") proxyCheckSupportCalls++
                Log.d(TAG, "$methodName proxy call#${if (methodName == "checkSupport") proxyCheckSupportCalls else -1} device=${device.describe()} isOppo=$isOppo")
                if (!isOppo) return@hookBefore
                this.result = result(device)
                Log.d(TAG, "$methodName proxy forced result=${this.result} address=${device?.address}")
            }
        }.onFailure { Log.w(TAG, "hook proxy $methodName skipped", it) }
    }

    private fun hookProxyStringArgResult(className: String, methodName: String, vararg parameterTypes: Class<*>, result: (List<Any?>) -> String) {
        runCatching {
            hookBefore(findMethod(className, methodName, *parameterTypes)) {
                val device = args.firstOrNull { it is BluetoothDevice } as? BluetoothDevice
                val address = args.firstOrNull { it is String } as? String
                val isOppo = isOppoPod(device) || (address != null && isOppoAddress(address))
                if (methodName == "setCommonCommand") proxySetCommonCommandCalls++
                Log.d(TAG, "$methodName proxy call#${if (methodName == "setCommonCommand") proxySetCommonCommandCalls else -1} args=${args.describeArgs()} device=${device.describe()} addressArg=$address isOppo=$isOppo")
                if (!isOppo) return@hookBefore
                this.result = result(args)
                Log.d(TAG, "$methodName proxy forced result=${this.result} address=${device?.address ?: address}")
            }
        }.onFailure { Log.w(TAG, "hook proxy $methodName skipped", it) }
    }

    private fun hookProxyBooleanStringResult(className: String, methodName: String, result: () -> Boolean) {
        runCatching {
            hookBefore(findMethod(className, methodName, String::class.java)) {
                val address = args[0] as? String ?: return@hookBefore
                val isOppo = isOppoAddress(address)
                Log.d(TAG, "$methodName proxy string call address=$address isOppo=$isOppo oldKnown=$knownOppoAddresses active=${store.getActiveAddress()}")
                if (!isOppo) return@hookBefore
                this.result = result()
                Log.d(TAG, "$methodName proxy forced result=${this.result} address=$address")
            }
        }.onFailure { Log.w(TAG, "hook proxy $methodName skipped", it) }
    }

    private fun hookProxyVoidDeviceCommand(
        className: String,
        methodName: String,
        vararg parameterTypes: Class<*>,
        mode: (List<Any?>, String?) -> Int?,
    ) {
        runCatching {
            hookBefore(findMethod(className, methodName, *parameterTypes)) {
                val device = args.firstOrNull { it is BluetoothDevice } as? BluetoothDevice
                Log.d(TAG, "$methodName proxy command args=${args.describeArgs()} device=${device.describe()} isOppo=${isOppoPod(device)}")
                if (!isOppoPod(device)) return@hookBefore
                val mac = MiLinkDeviceStore.normalizeMac(device?.address)
                if (!capabilitiesFor(mac, deviceNameOf(device)).ancSupported) {
                    this.result = null
                    return@hookBefore
                }
                val oppoMode = mode(args, mac) ?: run {
                    this.result = null
                    return@hookBefore
                }
                store.update(mac, makeActive = true) { it.copy(anc = oppoMode) }
                sendOppoAnc(oppoMode, mac)
                sendAncChanged(oppoMode, mac)
                this.result = null
                Log.d(TAG, "$methodName proxy command handled address=$mac oppoMode=$oppoMode")
            }
        }.onFailure { Log.w(TAG, "hook proxy $methodName skipped", it) }
    }

    private fun hookProxyVoidDeviceNoop(className: String, methodName: String, vararg parameterTypes: Class<*>) {
        runCatching {
            hookBefore(findMethod(className, methodName, *parameterTypes)) {
                val device = args.firstOrNull { it is BluetoothDevice } as? BluetoothDevice
                if (methodName == "getDeviceConfig") proxyGetDeviceConfigCalls++
                val isOppo = isOppoPod(device)
                Log.d(TAG, "$methodName proxy before#${if (methodName == "getDeviceConfig") proxyGetDeviceConfigCalls else -1} device=${device.describe()} isOppo=$isOppo")
                if (!isOppo) return@hookBefore
                this.result = null
                Log.d(TAG, "$methodName proxy swallowed for virtual Oppo device")
            }
        }.onFailure { Log.w(TAG, "hook proxy noop $methodName skipped", it) }
    }

    private fun hookProxyVoidDeviceStringNoop(className: String, methodName: String, vararg parameterTypes: Class<*>) {
        runCatching {
            hookBefore(findMethod(className, methodName, *parameterTypes)) {
                val device = args.firstOrNull { it is BluetoothDevice } as? BluetoothDevice
                proxyGetCommonConfigCalls++
                val isOppo = isOppoPod(device)
                Log.d(TAG, "$methodName proxy before#$proxyGetCommonConfigCalls args=${args.describeArgs()} device=${device.describe()} isOppo=$isOppo")
                if (!isOppo) return@hookBefore
                this.result = null
                Log.d(TAG, "$methodName proxy swallowed for virtual Oppo device")
            }
        }.onFailure { Log.w(TAG, "hook proxy noop $methodName skipped", it) }
    }

    private fun hookBatteryView() {
        runCatching {
            hookConstructorAfter(findConstructorByParamCount("com.android.settings.bluetooth.tws.MiuiHeadsetBattery", 4)) {
                val device = args[0] as? BluetoothDevice ?: return@hookConstructorAfter
                val ctx = args[1] as? Context
                registerStatusReceiver(ctx)
                Log.d(TAG, "Battery.<init> device=${device.describe()} isOppo=${isOppoPod(device)} ctx=$ctx currentBattery=${settingsBatteryString(device.address)}")
                if (!isOppoPod(device)) return@hookConstructorAfter
                batteryViews[instance ?: return@hookConstructorAfter] = device
                requestBluetoothStatus("battery-init")
                updateBatteryView(instance, device.address)
                Log.d(TAG, "MiuiHeadsetBattery registered address=${device.address}")
            }
        }.onFailure { Log.w(TAG, "hook MiuiHeadsetBattery constructor skipped", it) }

        runCatching {
            hookBefore(findMethod("com.android.settings.bluetooth.tws.MiuiHeadsetBattery", "onBatteryChanged", String::class.java)) {
                val device = batteryViews[instance]
                Log.d(TAG, "Battery.onBatteryChanged(String) original=${args[0]} mappedDevice=${device.describe()} isOppo=${isOppoPod(device)} forced=${settingsBatteryString(device?.address)}")
                if (!isOppoPod(device)) return@hookBefore
                result = null
                updateBatteryView(instance, device?.address)
            }
        }.onFailure { Log.w(TAG, "hook MiuiHeadsetBattery.onBatteryChanged(String) skipped", it) }
    }

    private fun hookFragmentState() {
        runCatching {
            hookAfter(findMethodByParamCount("com.android.settings.bluetooth.MiuiHeadsetFragment", "onCreateView", 3)) {
                registerStatusReceiver(runCatching { getObjectField(instance, "mActivity") as? Context }.getOrNull())
                Log.d(TAG, "Fragment.onCreateView after ${fragmentDebug(instance)} isOppo=${isOppoFragment(instance)}")
                if (!isOppoFragment(instance)) return@hookAfter
                instance?.let { headsetFragments[it] = true }
                requestBluetoothStatus("fragment-create")
                startPeriodicRefresh()
                injectFragmentStatus(instance)
            }
        }.onFailure { Log.w(TAG, "hook MiuiHeadsetFragment.onCreateView skipped", it) }

        runCatching {
            hookAfter(findMethodByParamCount("com.android.settings.bluetooth.MiuiHeadsetFragment", "onServiceConnected", 0)) {
                Log.d(TAG, "Fragment.onServiceConnected after ${fragmentDebug(instance)} isOppo=${isOppoFragment(instance)}")
                if (!isOppoFragment(instance)) return@hookAfter
                instance?.let { headsetFragments[it] = true }
                requestBluetoothStatus("service-connected")
                startPeriodicRefresh()
                injectFragmentStatus(instance)
            }
        }.onFailure { Log.w(TAG, "hook MiuiHeadsetFragment.onServiceConnected skipped", it) }

        runCatching {
            hookBefore(findMethod("com.android.settings.bluetooth.MiuiHeadsetFragment", "refreshStatus", String::class.java, String::class.java)) {
                val key = args[0] as? String
                val data = args[1] as? String
                Log.d(TAG, "Fragment.refreshStatus before key=$key data=$data ${fragmentDebug(instance)} isOppo=${isOppoFragment(instance)}")
                if (isOppoFragment(instance) && key?.startsWith("MMA_CONNECTION_FAILED") == true) {
                    Log.w(TAG, "Fragment.refreshStatus swallowed MMA failure for virtual Oppo device key=$key")
                    injectFragmentStatus(instance)
                    result = null
                }
            }
        }.onFailure { Log.w(TAG, "hook MiuiHeadsetFragment.refreshStatus skipped", it) }

        runCatching {
            hookBefore(findMethod("com.android.settings.bluetooth.MiuiHeadsetFragment", "handleConnectMmaFailed", String::class.java)) {
                Log.w(TAG, "Fragment.handleConnectMmaFailed arg=${args[0]} ${fragmentDebug(instance)} isOppo=${isOppoFragment(instance)}")
                if (isOppoFragment(instance)) {
                    injectFragmentStatus(instance)
                    result = null
                    Log.w(TAG, "Fragment.handleConnectMmaFailed swallowed for virtual Oppo device")
                }
            }
        }.onFailure { Log.w(TAG, "hook MiuiHeadsetFragment.handleConnectMmaFailed skipped", it) }

        hookFragmentAncCommand("updateAncMode", Int::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!) { commandArgs, _ ->
            oppoAncFromSettings(commandArgs[0] as? Int ?: 0)
        }
        hookFragmentAncCommand("updateAncLevel", String::class.java, Boolean::class.javaPrimitiveType!!) { commandArgs, address ->
            val level = commandArgs[0] as? String ?: ""
            oppoAncFromLevelCommand(level, address)
        }
    }

    private fun hookFragmentAncCommand(
        methodName: String,
        vararg parameterTypes: Class<*>,
        mode: (List<Any?>, String?) -> Int?,
    ) {
        runCatching {
            hookBefore(findMethod("com.android.settings.bluetooth.MiuiHeadsetFragment", methodName, *parameterTypes)) {
                Log.d(TAG, "MiuiHeadsetFragment.$methodName before args=${args.describeArgs()} ${fragmentDebug(instance)} isOppo=${isOppoFragment(instance)}")
                if (!isOppoFragment(instance)) return@hookBefore
                val updateDevice = args.getOrNull(1) as? Boolean ?: true
                if (!updateDevice) return@hookBefore
                val device = runCatching { getObjectField(instance, "mDevice") as? BluetoothDevice }.getOrNull()
                val mac = MiLinkDeviceStore.normalizeMac(device?.address) ?: store.getActiveAddress()
                if (!capabilitiesFor(mac, deviceNameOf(device)).ancSupported) {
                    result = null
                    return@hookBefore
                }
                val oppoMode = mode(args, mac) ?: run {
                    injectFragmentStatus(instance)
                    result = null
                    return@hookBefore
                }
                store.update(mac, makeActive = true) { it.copy(anc = oppoMode) }
                sendOppoAnc(oppoMode, mac)
                sendAncChanged(oppoMode, mac)
                runCatching { callMethod(instance, "updateAncUi", settingsAncLevel(mac), false) }
                injectFragmentStatus(instance)
                result = null
                Log.d(TAG, "MiuiHeadsetFragment.$methodName handled address=$mac oppoMode=$oppoMode")
            }
        }.onFailure { Log.w(TAG, "hook MiuiHeadsetFragment.$methodName skipped", it) }
    }

    private fun registerStatusReceiver(ctx: Context?) {
        if (ctx == null || receiverRegistered) return
        attachContext(ctx)
        val filter = IntentFilter().apply {
            addAction(OppoPodsAction.ACTION_PODS_CONNECTED)
            addAction(OppoPodsAction.ACTION_PODS_DISCONNECTED)
            addAction(OppoPodsAction.ACTION_PODS_BATTERY_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_ANC_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_TRANSPARENCY_VOCAL_ENHANCEMENT_CHANGED)
            addAction(OppoPodsAction.ACTION_CONFIG_CHANGED)
        }
        context?.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (context != null) attachContext(context)
                val incoming = intent ?: return
                val incomingMac = MiLinkDeviceStore.normalizeMac(incoming.getStringExtra("address"))
                val targetMac = incomingMac ?: store.getActiveAddress()
                val incomingName = incoming.getStringExtra("device_name")?.takeIf { it.isNotBlank() }
                val incomingProductId = incoming.getStringExtra("product_id")?.takeIf { it.isNotBlank() }

                if (targetMac != null && incoming.action != OppoPodsAction.ACTION_PODS_DISCONNECTED) {
                    knownOppoAddresses.add(targetMac)
                    if (incomingName != null || incomingProductId != null) {
                        store.update(targetMac) { state ->
                            state.copy(
                                deviceName = incomingName ?: state.deviceName,
                                productId = incomingProductId ?: state.productId,
                            )
                        }
                    }
                }

                when (incoming.action) {
                    OppoPodsAction.ACTION_CONFIG_CHANGED -> {
                        refreshConfig()
                        updateFragments(null)
                    }
                    OppoPodsAction.ACTION_PODS_CONNECTED -> {
                        if (targetMac != null) {
                            store.markConnected(targetMac, incomingName, incomingProductId)
                            updateFragments(targetMac)
                        }
                    }
                    OppoPodsAction.ACTION_PODS_DISCONNECTED -> {
                        val disconnectMac = incomingMac ?: store.getActiveAddress()
                        if (disconnectMac != null) {
                            store.clearDevice(disconnectMac)
                            knownOppoAddresses.remove(disconnectMac)
                            updateBatteryViews(disconnectMac)
                            updateFragments(disconnectMac)
                        }
                    }
                    OppoPodsAction.ACTION_PODS_BATTERY_CHANGED -> {
                        val battery = incoming.batteryStatusFromExtras() ?: incoming.parcelableStatus()
                        if (targetMac != null && battery != null) {
                            store.update(targetMac) { it.withBattery(battery) }
                            updateBatteryViews(targetMac)
                            updateFragments(targetMac)
                        }
                    }
                    OppoPodsAction.ACTION_PODS_ANC_CHANGED -> {
                        if (targetMac != null && incoming.hasExtra("status")) {
                            val anc = incoming.getIntExtra("status", 1)
                            store.update(targetMac) { it.copy(anc = anc) }
                            updateFragments(targetMac)
                        }
                    }
                    OppoPodsAction.ACTION_PODS_TRANSPARENCY_VOCAL_ENHANCEMENT_CHANGED -> {
                        if (targetMac != null && incoming.hasExtra("enabled")) {
                            val enabled = incoming.getBooleanExtra("enabled", false)
                            store.update(targetMac) { it.copy(transparencyVocal = enabled) }
                            updateFragments(targetMac)
                        }
                    }
                }
                Log.d(TAG, "state action=${incoming.action} address=$targetMac anc=${store.stateFor(targetMac)?.anc} battery=${settingsBatteryString(targetMac)}")
            }
        }, filter, Context.RECEIVER_EXPORTED)
        receiverRegistered = true
        requestBluetoothStatus("receiver-register")
        Log.d(TAG, "registered status receiver context=$context")
    }

    private fun requestBluetoothStatus(reason: String) {
        val ctx = context ?: return
        listOf(OppoPodsAction.ACTION_PODS_UI_INIT, OppoPodsAction.ACTION_REFRESH_STATUS).forEach { action ->
            ctx.sendBroadcast(Intent(action).apply {
                setPackage("com.android.bluetooth")
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            })
        }
        Log.d(TAG, "requested bluetooth status reason=$reason")
    }

    private fun startPeriodicRefresh() {
        if (refreshLoopStarted) return
        refreshLoopStarted = true
        refreshHandler.removeCallbacks(refreshRunnable)
        refreshHandler.postDelayed(refreshRunnable, SETTINGS_REFRESH_INTERVAL_MS)
        Log.d(TAG, "settings periodic refresh started")
    }

    private fun updateBatteryViews(targetAddress: String? = null) {
        batteryViews.entries.toList().forEach { (view, device) ->
            if (!MiLinkDeviceStore.matchesTargetAddress(device.address, targetAddress)) return@forEach
            runCatching { updateBatteryView(view, device.address) }
                .onFailure { Log.w(TAG, "update battery view failed", it) }
        }
    }

    private fun updateBatteryView(view: Any?, address: String?) {
        val values = settingsBatteryValues(address)
        callMethod(view, "onBatteryChanged", values[0], values[1], values[2])
        Log.d(TAG, "Battery.onBatteryChanged(int,int,int) address=$address forced=${values.joinToString(",")}")
    }

    private fun updateFragments(targetAddress: String? = null) {
        headsetFragments.keys.toList().forEach { fragment ->
            if (!isOppoFragment(fragment)) return@forEach
            val fragmentDevice = runCatching { getObjectField(fragment, "mDevice") as? BluetoothDevice }.getOrNull()
            if (targetAddress != null && fragmentDevice != null &&
                !MiLinkDeviceStore.matchesTargetAddress(fragmentDevice.address, targetAddress)
            ) {
                return@forEach
            }
            injectFragmentStatus(fragment)
        }
    }

    private fun injectFragmentStatus(fragment: Any?) {
        runCatching {
            val device = runCatching { getObjectField(fragment, "mDevice") as? BluetoothDevice }.getOrNull()
            val mac = MiLinkDeviceStore.normalizeMac(device?.address) ?: store.getActiveAddress()
            val caps = capabilitiesFor(mac, deviceNameOf(device))
            val batteryStr = settingsBatteryString(mac)
            val payload = MiLinkDeviceStore.settingsAtUiInfoPayload(
                ancSupported = caps.ancSupported,
                ancModeCode = settingsAncMode(mac),
                batteryString = batteryStr,
            )
            Log.d(TAG, "injectFragmentStatus payload=$payload ancSupported=${caps.ancSupported} ${fragmentDebug(fragment)}")
            callMethod(fragment, "updateAtUiInfo", payload)
            if (caps.ancSupported) {
                callMethod(fragment, "updateAncUi", settingsAncLevel(mac), false)
            }
            val refreshAddress = device?.address ?: mac
            if (refreshAddress != null) {
                val refreshPayload = settingsRefreshPayload(refreshAddress, caps.ancSupported)
                Log.d(TAG, "injectFragmentStatus refreshPayload=$refreshPayload address=$refreshAddress")
                callMethod(fragment, "refreshStatus", refreshAddress, refreshPayload)
            }
            Log.d(TAG, "fragment status injected address=$mac ancSupported=${caps.ancSupported} anc=${store.stateFor(mac)?.anc} battery=$batteryStr")
        }.onFailure { Log.w(TAG, "inject fragment status failed", it) }
    }

    private fun isOppoFragment(fragment: Any?): Boolean {
        val device = runCatching { getObjectField(fragment, "mDevice") as? BluetoothDevice }.getOrNull()
        val deviceId = runCatching { getObjectField(fragment, "mDeviceId") as? String }.getOrNull()
        val support = runCatching { getObjectField(fragment, "mSupport") as? String }.getOrNull()
        val fakeDeviceId = fakeDeviceId()
        return isOppoPod(device) || deviceId == fakeDeviceId || support?.startsWith(fakeDeviceId) == true
    }

    private fun isOppoPod(device: BluetoothDevice?): Boolean {
        if (device == null) return false
        val mac = MiLinkDeviceStore.normalizeMac(runCatching { device.address }.getOrNull())
        if (mac != null && isOppoAddress(mac)) return true
        val name = deviceNameOf(device).orEmpty()
        val result = isOppoEarphoneName(name, context)
        if (result && mac != null) {
            knownOppoAddresses.add(mac)
            store.update(mac) { state ->
                state.copy(deviceName = name.takeIf { it.isNotBlank() } ?: state.deviceName)
            }
            if (store.getActiveAddress() == null) {
                store.setActiveAddress(mac)
            }
        }
        return result
    }

    private fun deviceNameOf(device: BluetoothDevice?): String? {
        if (device == null) return null
        return runCatching { device.name?.takeIf { it.isNotBlank() } ?: device.alias?.takeIf { it.isNotBlank() } }
            .getOrNull()
    }

    private fun capabilitiesFor(address: String?, deviceName: String? = null): DeviceCapabilities {
        val mac = MiLinkDeviceStore.normalizeMac(address) ?: store.getActiveAddress()
        val state = mac?.let { store.stateFor(it) }
        val remoteName = mac?.let { m ->
            runCatching {
                val adapter = context?.getSystemService(BluetoothManager::class.java)?.adapter
                    ?: BluetoothAdapter.getDefaultAdapter()
                val dev = adapter?.getRemoteDevice(m)
                deviceNameOf(dev)
            }.getOrNull()
        }
        val resolvedName = deviceName?.takeIf { it.isNotBlank() }
            ?: state?.deviceName?.takeIf { it.isNotBlank() }
            ?: remoteName
            ?: ""
        val resolvedProductId = state?.productId?.takeIf { it.isNotBlank() }
        return detectDeviceCapabilities(
            context = context,
            deviceName = resolvedName,
            productId = resolvedProductId,
        )
    }

    private fun supportStringForDevice(device: BluetoothDevice?): String =
        supportStringForAddress(device?.address, deviceNameOf(device))

    private fun supportStringForAddress(address: String?, deviceName: String? = null): String {
        val caps = capabilitiesFor(address, deviceName)
        return MiLinkDeviceStore.buildSupportString(fakeDeviceId(), caps.ancSupported)
    }

    private fun BluetoothDevice?.describe(): String {
        if (this == null) return "null"
        val address = runCatching { this.address }.getOrNull()
        val name = runCatching { this.name }.getOrNull()
        val alias = runCatching { this.alias }.getOrNull()
        return "BluetoothDevice(address=$address,name=$name,alias=$alias)"
    }

    private fun List<Any?>.describeArgs(): String {
        return joinToString(prefix = "[", postfix = "]") { arg ->
            when (arg) {
                is BluetoothDevice -> arg.describe()
                else -> arg?.toString() ?: "null"
            }
        }
    }

    private fun fragmentDebug(fragment: Any?): String {
        val device = runCatching { getObjectField(fragment, "mDevice") as? BluetoothDevice }.getOrNull()
        val deviceId = runCatching { getObjectField(fragment, "mDeviceId") as? String }.getOrNull()
        val support = runCatching { getObjectField(fragment, "mSupport") as? String }.getOrNull()
        val service = runCatching { getObjectField(fragment, "mService") }.getOrNull()
        val hfp = runCatching { getObjectField(fragment, "mBluetoothHfp") }.getOrNull()
        val cached = runCatching { getObjectField(fragment, "mCachedDevice") }.getOrNull()
        val supportAnc = runCatching { getObjectField(fragment, "mSupportAnc") }.getOrNull()
        val ancCached = runCatching { getObjectField(fragment, "mAncCached") }.getOrNull()
        val pendingAnc = runCatching { getObjectField(fragment, "mPendingAnc") }.getOrNull()
        val ancPendingStatus = runCatching { getObjectField(fragment, "mAncPendingStatus") }.getOrNull()
        return "fragment(device=${device.describe()},deviceId=$deviceId,support=$support,service=$service,hfp=$hfp,cached=$cached,supportAnc=$supportAnc,ancCached=$ancCached,pendingAnc=$pendingAnc,ancPending=$ancPendingStatus)"
    }

    private fun isOppoAddress(address: String): Boolean {
        val normalized = MiLinkDeviceStore.normalizeMac(address) ?: return false
        return normalized in knownOppoAddresses || store.stateFor(normalized) != null
    }

    private fun settingsBatteryString(address: String?): String =
        settingsBatteryValues(address).joinToString(",")

    private fun settingsBatteryValues(address: String?): List<Int> {
        val battery = store.stateFor(address ?: store.getActiveAddress())?.toBatteryParams() ?: BatteryParams()
        return listOf(
            batteryValue(battery.left),
            batteryValue(battery.right),
            batteryValue(battery.case),
        )
    }

    private fun batteryValue(params: PodParams?): Int {
        if (params?.isConnected != true) return 255
        val value = params.battery.coerceIn(0, 100)
        return if (params.isCharging) value or 128 else value
    }

    private fun settingsAncMode(address: String?): String {
        val anc = store.stateFor(address ?: store.getActiveAddress())?.anc ?: 1
        return when (anc) {
            2, 5, 6, 7, 8 -> "1"
            3 -> "2"
            else -> "0"
        }
    }

    private fun settingsAncLevel(address: String?): String {
        val state = store.stateFor(address ?: store.getActiveAddress())
        val anc = state?.anc ?: 1
        val vocal = state?.transparencyVocal == true
        // MIUI Settings 降噪档位码：0103=智能 0101=轻度 0100=中度 0102=深度 0201=通透人声增强
        return when (anc) {
            5 -> "0103"
            6 -> "0101"
            7 -> "0100"
            8 -> "0102"
            3 -> if (vocal) "0201" else "0200"
            else -> "0000"
        }
    }

    private fun settingsRefreshPayload(address: String?, ancSupported: Boolean): String {
        val battery = settingsBatteryString(address).split(",")
        val left = battery.getOrNull(0).orEmpty()
        val right = battery.getOrNull(1).orEmpty()
        val box = battery.getOrNull(2).orEmpty()
        val values = MutableList(16) { "" }
        values[0] = left
        values[1] = right
        values[2] = box
        values[7] = if (ancSupported) settingsAncLevel(address) else "0000"
        values[8] = "false"
        values[11] = "00"
        values[13] = "00"
        values[14] = "00"
        return values.joinToString(",")
    }

    private fun oppoAncFromSettings(mode: Int): Int = when (mode) {
        1 -> 2
        2 -> 3
        else -> 1
    }

    private fun oppoAncFromLevel(level: String): Int {
        return when {
            level.startsWith("0103") -> 5
            level.startsWith("0101") -> 6
            level.startsWith("0100") -> 7
            level.startsWith("0102") -> 8
            level.startsWith("01") -> 7
            level.startsWith("02") -> 3
            else -> 1
        }
    }

    private fun sendOppoTransparencyVocalEnhancementFromLevel(level: String, address: String?) {
        when {
            level.startsWith("0201") -> sendOppoTransparencyVocalEnhancement(true, address)
            level.startsWith("0200") -> sendOppoTransparencyVocalEnhancement(false, address)
        }
    }

    private fun oppoAncFromLevelCommand(level: String, address: String?): Int? {
        if (level.startsWith("02")) {
            store.update(address, makeActive = true) { it.copy(anc = 3) }
            sendOppoTransparencyVocalEnhancementFromLevel(level, address)
            return null
        }
        return oppoAncFromLevel(level)
    }

    private fun sendOppoAnc(mode: Int, address: String?) {
        val ctx = context ?: run {
            Log.w(TAG, "sendOppoAnc skipped: context is null mode=$mode")
            return
        }
        val mac = MiLinkDeviceStore.normalizeMac(address)
        ctx.sendBroadcast(Intent(OppoPodsAction.ACTION_ANC_SELECT).apply {
            mac?.let { putExtra("address", it) }
            putExtra("status", mode)
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
    }

    private fun sendOppoTransparencyVocalEnhancement(enabled: Boolean, address: String?) {
        val ctx = context ?: run {
            Log.w(TAG, "sendOppoTransparencyVocalEnhancement skipped: context is null enabled=$enabled")
            return
        }
        val mac = MiLinkDeviceStore.normalizeMac(address)
        store.update(mac, makeActive = true) { it.copy(transparencyVocal = enabled) }
        ctx.sendBroadcast(Intent(OppoPodsAction.ACTION_TRANSPARENCY_VOCAL_ENHANCEMENT_SET).apply {
            mac?.let { putExtra("address", it) }
            putExtra("enabled", enabled)
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
        ctx.sendBroadcast(Intent(OppoPodsAction.ACTION_PODS_TRANSPARENCY_VOCAL_ENHANCEMENT_CHANGED).apply {
            mac?.let { putExtra("address", it) }
            putExtra("enabled", enabled)
            setPackage(BuildConfig.APPLICATION_ID)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
        ctx.sendBroadcast(Intent(OppoPodsAction.ACTION_REFRESH_STATUS).apply {
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
        Log.d(TAG, "sendOppoTransparencyVocalEnhancement broadcast sent address=$mac enabled=$enabled")
    }

    private fun sendAncChanged(mode: Int, address: String?) {
        val ctx = context ?: return
        val mac = MiLinkDeviceStore.normalizeMac(address)
        listOf(BuildConfig.APPLICATION_ID, "com.android.settings", "com.milink.service").forEach { targetPackage ->
            ctx.sendBroadcast(Intent(OppoPodsAction.ACTION_PODS_ANC_CHANGED).apply {
                mac?.let { putExtra("address", it) }
                putExtra("status", mode)
                setPackage(targetPackage)
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            })
        }
    }

    @Suppress("DEPRECATION")
    private fun Intent.parcelableDevice(key: String): BluetoothDevice? {
        return runCatching { getParcelableExtra(key, BluetoothDevice::class.java) }.getOrNull()
            ?: runCatching { getParcelableExtra<BluetoothDevice>(key) }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun Intent.parcelableStatus(): BatteryParams? {
        return runCatching { getParcelableExtra("status", BatteryParams::class.java) }.getOrNull()
            ?: runCatching { getParcelableExtra<BatteryParams>("status") }.getOrNull()
    }

    private fun Intent.batteryStatusFromExtras(): BatteryParams? {
        if (!hasExtra("left_connected") && !hasExtra("right_connected") && !hasExtra("case_connected")) return null
        return BatteryParams(
            left = PodParams(
                getIntExtra("left_battery", 0),
                getBooleanExtra("left_charging", false),
                getBooleanExtra("left_connected", false),
                0
            ),
            right = PodParams(
                getIntExtra("right_battery", 0),
                getBooleanExtra("right_charging", false),
                getBooleanExtra("right_connected", false),
                0
            ),
            case = PodParams(
                getIntExtra("case_battery", 0),
                getBooleanExtra("case_charging", false),
                getBooleanExtra("case_connected", false),
                0
            )
        )
    }
}

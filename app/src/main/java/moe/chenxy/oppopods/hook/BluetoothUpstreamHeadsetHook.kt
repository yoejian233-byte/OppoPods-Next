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
import android.os.DeadObjectException
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import moe.chenxy.oppopods.BuildConfig
import moe.chenxy.oppopods.bluetooth.isOppoEarphoneName
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.hook.milink.MiLinkDeviceStore
import moe.chenxy.oppopods.pods.DeviceCapabilities
import moe.chenxy.oppopods.pods.RfcommController
import moe.chenxy.oppopods.pods.detectDeviceCapabilities
import moe.chenxy.oppopods.utils.miuiStrongToast.data.BatteryParams
import moe.chenxy.oppopods.utils.miuiStrongToast.data.OppoPodsAction
import moe.chenxy.oppopods.utils.miuiStrongToast.data.PodParams
import org.json.JSONObject

/**
 * 蓝牙上游服务中的单设备运行时状态（按规范化 MAC 隔离）。
 */
internal data class UpstreamDeviceState(
    val address: String,
    val device: BluetoothDevice? = null,
    val deviceName: String? = null,
    val productId: String? = null,
    val battery: BatteryParams? = null,
    val anc: Int = 1,
    val transparencyVocalEnhancement: Boolean = false,
    val hasTransparencyVocalEnhancementState: Boolean = false,
)

@SuppressLint("MissingPermission")
class BluetoothUpstreamHeadsetHook : HookContext() {
    private val TAG = "OppoPods-Upstream"
    private val DESCRIPTOR = "com.android.bluetooth.ble.app.IMiuiHeadsetService"
    private val knownOppoAddresses = ConcurrentHashMap.newKeySet<String>()
    private val deviceStates = ConcurrentHashMap<String, UpstreamDeviceState>()
    private val callbacks = linkedMapOf<IBinder, Any>()
    private val handler = Handler(Looper.getMainLooper())
    private val hookedBinderClasses = linkedSetOf<String>()

    @Volatile
    private var activeAddress: String? = null
    private var context: Context? = null
    private var receiverRegistered = false

    override fun onHook() {
        hookHeadsetServiceBinder()
        hookNotificationBatteryUpstream()
        hookMiuiHeadsetBinder()
    }

    private fun hookNotificationBatteryUpstream() {
        val notificationApiClass = findClassOrNull("com.android.bluetooth.ble.app.MiuiBluetoothNotificationApi")
        if (notificationApiClass != null) {
            runCatching {
                hookBefore(
                    notificationApiClass.method(
                        "showNewConnectedToast",
                        Int::class.java,
                        Int::class.java,
                        Int::class.java,
                        Int::class.java,
                        BluetoothDevice::class.java,
                        String::class.java
                    )
                ) {
                    val device = args[4] as? BluetoothDevice
                    if (!isOppoPod(device)) return@hookBefore
                    val battery = effectiveBattery(device?.address) ?: return@hookBefore
                    val leftBattery = displayBattery(battery.left) ?: (args[1] as? Int ?: 0)
                    val rightBattery = displayBattery(battery.right) ?: (args[2] as? Int ?: 0)
                    val wearState = displayWearState(battery, args[3] as? Int ?: 1)
                    val notification = currentMiuiBluetoothNotification() ?: return@hookBefore
                    result = null
                    callMethod(
                        notification,
                        "showConnectedToast",
                        args[0] as? Int ?: 2,
                        leftBattery,
                        rightBattery,
                        wearState,
                        device,
                        args[5] as? String
                    )
                    Log.d(TAG, "showNewConnectedToast patched device=${device.describe()} left=$leftBattery right=$rightBattery wear=$wearState oldLeft=${args[1]} oldRight=${args[2]} oldWear=${args[3]}")
                }
                Log.d(TAG, "MiuiBluetoothNotificationApi.showNewConnectedToast hook installed")
            }.onFailure { Log.w(TAG, "hook MiuiBluetoothNotificationApi.showNewConnectedToast skipped", it) }
        }

        val notificationClass = findClassOrNull("com.android.bluetooth.ble.app.MiuiBluetoothNotification")
        val requestClass = findClassOrNull("com.android.bluetooth.ble.app.C4705R2")
        if (notificationClass != null) {
            runCatching {
                hookBefore(notificationClass.method("invokeStatusBar", Context::class.java, String::class.java, Bundle::class.java)) {
                    val bundle = args[2] as? Bundle
                    if (shouldInterceptHeadsetWearIsland(bundle)) {
                        when (ConfigManager.islandMode()) {
                            ConfigManager.ISLAND_MODE_NONE, ConfigManager.ISLAND_MODE_MODULE -> {
                                result = null
                                Log.d(TAG, "invokeStatusBar swallowed headset_wear_notification island mode=${ConfigManager.islandMode()}")
                                return@hookBefore
                            }
                        }
                    }
                    patchHeadsetWearIslandBundle(bundle)
                    Log.d(TAG, "invokeStatusBar upstream action=${args[1]} bundle=$bundle focus=${bundle?.getString("miui.focus.param")}")
                }
                Log.d(TAG, "MiuiBluetoothNotification.invokeStatusBar debug hook installed")
            }.onFailure { Log.w(TAG, "hook MiuiBluetoothNotification.invokeStatusBar skipped", it) }
        }
        if (notificationClass != null && requestClass != null) {
            runCatching {
                hookAfter(notificationClass.method("updateParameters", requestClass)) {
                    val request = args[0] ?: return@hookAfter
                    val device = getObjectField(request, "f18110e") as? BluetoothDevice
                    if (!isOppoPod(device)) return@hookAfter
                    val battery = effectiveBattery(device?.address) ?: return@hookAfter
                    val leftBattery = displayBattery(battery.left)
                    val rightBattery = displayBattery(battery.right)
                    val wearState = displayWearState(battery, getObjectField(request, "f18109d") as? Int ?: 1)
                    leftBattery?.let { setObjectField(request, "f18107b", it) }
                    rightBattery?.let { setObjectField(request, "f18108c", it) }
                    setObjectField(request, "f18109d", wearState)
                    Log.d(TAG, "updateParameters patched device=${device.describe()} left=$leftBattery right=$rightBattery wear=$wearState")
                }
                Log.d(TAG, "MiuiBluetoothNotification.updateParameters hook installed")
            }.onFailure { Log.w(TAG, "hook MiuiBluetoothNotification.updateParameters skipped", it) }
        }
    }

    private fun hookHeadsetServiceBinder() {
        val serviceClassName = "com.android.bluetooth.ble.app.headset.BluetoothHeadsetService"
        val serviceClass = findClassOrNull(serviceClassName)
        if (serviceClass != null) {
            runCatching {
                hookAfter(serviceClass.method("onBind", Intent::class.java)) {
                    registerStatusReceiver(instance as? Context)
                    val binder = result ?: return@hookAfter
                    installHeadsetBinderHooks(binder.javaClass)
                }
                Log.d(TAG, "BluetoothHeadsetService.onBind hook installed package=$packageName")
            }.onFailure { Log.w(TAG, "hook BluetoothHeadsetService.onBind failed package=$packageName", it) }
            runCatching {
                hookAfter(serviceClass.method("onCreate")) {
                    registerStatusReceiver(instance as? Context)
                }
                Log.d(TAG, "BluetoothHeadsetService.onCreate hook installed package=$packageName")
            }.onFailure { Log.d(TAG, "hook BluetoothHeadsetService.onCreate skipped package=$packageName: ${it.message}") }
        } else {
            Log.d(TAG, "BluetoothHeadsetService class not present package=$packageName")
        }

        listOf(
            "com.android.bluetooth.ble.app.headset.BluetoothHeadsetService\$HeadsetBinder",
            "com.android.bluetooth.ble.app.headset.BinderC6776v",
            "com.android.bluetooth.ble.app.headset.v"
        ).forEach { className ->
            findClassOrNull(className)?.let { installHeadsetBinderHooks(it) }
        }
    }

    private fun findClassOrNull(className: String): Class<*>? =
        runCatching { findClass(className) }.getOrNull()

    private fun registerStatusReceiver(ctx: Context?) {
        if (ctx == null || receiverRegistered) return
        context = ctx.applicationContext ?: ctx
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
                val incoming = intent ?: return
                val incomingMac = normalizeMac(incoming.getStringExtra("address"))
                val incomingName = incoming.getStringExtra("device_name")?.takeIf { it.isNotBlank() }
                val incomingProductId = incoming.getStringExtra("product_id")?.takeIf { it.isNotBlank() }
                var notifyMac: String? = null

                when (incoming.action) {
                    OppoPodsAction.ACTION_CONFIG_CHANGED -> {
                        refreshConfig()
                        notifyRealStatus("config-changed")
                        return
                    }
                    OppoPodsAction.ACTION_PODS_CONNECTED -> {
                        val mac = incomingMac ?: return
                        knownOppoAddresses.add(mac)
                        activeAddress = mac
                        deviceStates.compute(mac) { _, existing ->
                            (existing ?: UpstreamDeviceState(mac)).copy(
                                deviceName = incomingName ?: existing?.deviceName,
                                productId = incomingProductId ?: existing?.productId,
                            )
                        }
                        notifyMac = mac
                    }
                    OppoPodsAction.ACTION_PODS_DISCONNECTED -> {
                        val mac = incomingMac ?: activeAddress ?: return
                        deviceStates.remove(mac)
                        if (activeAddress == mac) {
                            activeAddress = deviceStates.keys.firstOrNull()
                        }
                        notifyMac = mac
                    }
                    OppoPodsAction.ACTION_PODS_BATTERY_CHANGED -> {
                        val mac = incomingMac ?: activeAddress ?: return
                        val battery = incoming.batteryStatusFromExtras() ?: incoming.parcelableStatus()
                        knownOppoAddresses.add(mac)
                        if (activeAddress == null) activeAddress = mac
                        deviceStates.compute(mac) { _, existing ->
                            (existing ?: UpstreamDeviceState(mac)).copy(
                                deviceName = incomingName ?: existing?.deviceName,
                                productId = incomingProductId ?: existing?.productId,
                                battery = battery ?: existing?.battery,
                            )
                        }
                        notifyMac = mac
                    }
                    OppoPodsAction.ACTION_PODS_ANC_CHANGED -> {
                        val mac = incomingMac ?: activeAddress ?: return
                        val anc = incoming.getIntExtra("status", 1)
                        knownOppoAddresses.add(mac)
                        if (activeAddress == null) activeAddress = mac
                        deviceStates.compute(mac) { _, existing ->
                            (existing ?: UpstreamDeviceState(mac)).copy(
                                deviceName = incomingName ?: existing?.deviceName,
                                productId = incomingProductId ?: existing?.productId,
                                anc = anc,
                            )
                        }
                        notifyMac = mac
                    }
                    OppoPodsAction.ACTION_PODS_TRANSPARENCY_VOCAL_ENHANCEMENT_CHANGED -> {
                        val mac = incomingMac ?: activeAddress ?: return
                        val enabled = incoming.getBooleanExtra("enabled", false)
                        knownOppoAddresses.add(mac)
                        if (activeAddress == null) activeAddress = mac
                        deviceStates.compute(mac) { _, existing ->
                            (existing ?: UpstreamDeviceState(mac)).copy(
                                deviceName = incomingName ?: existing?.deviceName,
                                productId = incomingProductId ?: existing?.productId,
                                transparencyVocalEnhancement = enabled,
                                hasTransparencyVocalEnhancementState = true,
                            )
                        }
                        notifyMac = mac
                    }
                }
                val state = notifyMac?.let { deviceStates[it] }
                Log.d(TAG, "state action=${incoming.action} address=$notifyMac name=${state?.deviceName} anc=${state?.anc} battery=${state?.battery.debugString()}")
                if (notifyMac != null) {
                    sendRealStatus(notifyMac, "broadcast:${incoming.action}")
                }
            }
        }, filter, Context.RECEIVER_EXPORTED)
        receiverRegistered = true
        context?.sendBroadcast(Intent(OppoPodsAction.ACTION_REFRESH_STATUS).apply {
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
        Log.d(TAG, "registered status receiver context=$context")
    }

    private fun installHeadsetBinderHooks(binderClass: Class<*>) {
        val className = binderClass.name
        if (!hookedBinderClasses.add(className)) return
        Log.d(TAG, "BluetoothHeadsetService binder class=$className")

        runCatching {
            hookBefore(binderClass.method("checkSupport", BluetoothDevice::class.java)) {
                val device = args[0] as? BluetoothDevice
                if (!isOppoPod(device)) return@hookBefore
                rememberDevice(device)
                result = supportStringForDevice(device)
                Log.d(TAG, "BinderC6776v.checkSupport forced device=${device.describe()} support=$result")
            }
            Log.d(TAG, "BinderC6776v.checkSupport hook installed")
        }.onFailure { Log.w(TAG, "hook BinderC6776v.checkSupport skipped", it) }

        hookAddressStringResult(binderClass, listOf("getDeviceInfo"), "getDeviceInfo") { address ->
            supportStringForAddress(address)
        }
        hookAddressStringResult(binderClass, listOf("isSupportAudioSwitch", "mo19775z1", "z1"), "isSupportAudioSwitch") { "1" }
        hookAddressBooleanResult(binderClass, listOf("isMiTWS", "mo19771O0", "O0"), "isMiTWS", true)
        hookAddressBooleanResult(binderClass, listOf("checkIsMiTWS", "mo19766B", "B"), "checkIsMiTWS", true)
        hookAddressBooleanResult(binderClass, listOf("getRingFindState", "mo19772m0", "m0"), "getRingFindState", false)
        hookAddressBooleanResult(binderClass, listOf("checkIsThirdPartyHeadset"), "checkIsThirdPartyHeadset", false)
        hookAddressBooleanResult(binderClass, listOf("getRingFindStateForThirdParty"), "getRingFindStateForThirdParty", false)

        runCatching {
            hookBefore(binderClass.method("setCommonCommand", Int::class.java, String::class.java, BluetoothDevice::class.java)) {
                val command = args[0] as? Int
                val value = args[1] as? String
                val device = args[2] as? BluetoothDevice
                if (!isOppoPod(device)) return@hookBefore
                rememberDevice(device)
                val caps = capabilitiesForDevice(device)
                result = when (command) {
                    102 -> if (caps.ancSupported) "1" else "0"
                    123 -> "4"
                    else -> "1"
                }
                Log.d(TAG, "BinderC6776v.setCommonCommand forced command=$command value=$value device=${device.describe()} result=$result")
                sendRealStatus(device, "setCommonCommand:$command")
            }
            Log.d(TAG, "BinderC6776v.setCommonCommand hook installed")
        }.onFailure { Log.w(TAG, "hook BinderC6776v.setCommonCommand skipped", it) }

        hookBinderVoidDevice(binderClass, "connect") { device, method -> sendRealStatus(device, method) }
        hookBinderVoidDevice(binderClass, "getDeviceConfig") { device, method -> sendRealStatus(device, method) }
        hookBinderVoidDeviceString(binderClass, "getCommonConfig") { device, method -> sendRealStatus(device, method) }
        hookBinderAncMode(binderClass)
        hookBinderAncLevel(binderClass)

        runCatching {
            val callbackClass = findClass("com.android.bluetooth.ble.app.IMiuiHeadsetCallback")
            hookBefore(binderClass.method("register", callbackClass)) {
                val callback = args[0]
                val target = activeDeviceOrAddress()
                if (callback != null && target != null) {
                    rememberCallback(callback)
                    result = null
                    Log.d(TAG, "BinderC6776v.register swallowed callback=$callback target=$target")
                    requestBluetoothStatus("register")
                    sendRealStatus(target, "register")
                    sendRealStatusDelayed(target, "register-refresh", 350L)
                }
            }
            hookBefore(binderClass.method("registerCallbackDevice", callbackClass, BluetoothDevice::class.java)) {
                val callback = args[0]
                val device = args[1] as? BluetoothDevice
                if (!isOppoPod(device) || callback == null) return@hookBefore
                rememberDevice(device)
                rememberCallback(callback)
                result = null
                Log.d(TAG, "BinderC6776v.registerCallbackDevice swallowed callback=$callback device=${device.describe()}")
                requestBluetoothStatus("registerCallbackDevice")
                sendRealStatus(device, "registerCallbackDevice")
                sendRealStatusDelayed(device?.address, "registerCallbackDevice-refresh", 350L)
            }
            hookBefore(binderClass.method("unregister", callbackClass, BluetoothDevice::class.java)) {
                val callback = args[0]
                val device = args[1] as? BluetoothDevice
                if (!isOppoPod(device) || callback == null) return@hookBefore
                forgetCallback(callback)
                result = null
                Log.d(TAG, "BinderC6776v.unregister swallowed callback=$callback device=${device.describe()}")
            }
            Log.d(TAG, "BinderC6776v callback hooks installed")
        }.onFailure { Log.w(TAG, "hook BinderC6776v callback methods skipped", it) }
    }

    private fun hookBinderVoidDevice(binderClass: Class<*>, methodName: String, after: (BluetoothDevice?, String) -> Unit) {
        runCatching {
            hookBefore(binderClass.method(methodName, BluetoothDevice::class.java)) {
                val device = args[0] as? BluetoothDevice
                if (!isOppoPod(device)) return@hookBefore
                rememberDevice(device)
                result = null
                Log.d(TAG, "BinderC6776v.$methodName swallowed device=${device.describe()}")
                requestBluetoothStatus(methodName)
                after(device, methodName)
                sendRealStatusDelayed(device?.address, "$methodName-refresh", 350L)
            }
        }.onFailure { Log.w(TAG, "hook BinderC6776v.$methodName skipped", it) }
    }

    private fun hookAddressStringResult(binderClass: Class<*>, methodNames: List<String>, label: String, forced: (String) -> String) {
        val methodName = methodNames.firstOrNull { name ->
            runCatching { binderClass.method(name, String::class.java) }.isSuccess
        } ?: run {
            Log.w(TAG, "hook BinderC6776v.$label skipped: no method in $methodNames")
            return
        }
        runCatching {
            hookBefore(binderClass.method(methodName, String::class.java)) {
                val address = args[0] as? String
                if (address == null || !isOppoAddress(address)) return@hookBefore
                result = forced(address)
                Log.d(TAG, "BinderC6776v.$label forced address=$address result=$result method=$methodName")
            }
            Log.d(TAG, "BinderC6776v.$label hook installed method=$methodName")
        }.onFailure { Log.w(TAG, "hook BinderC6776v.$label skipped", it) }
    }

    private fun hookAddressBooleanResult(binderClass: Class<*>, methodNames: List<String>, label: String, forced: Boolean) {
        val methodName = methodNames.firstOrNull { name ->
            runCatching { binderClass.method(name, String::class.java) }.isSuccess
        } ?: run {
            Log.w(TAG, "hook BinderC6776v.$label skipped: no method in $methodNames")
            return
        }
        runCatching {
            hookBefore(binderClass.method(methodName, String::class.java)) {
                val address = args[0] as? String
                if (address == null || !isOppoAddress(address)) return@hookBefore
                result = forced
                Log.d(TAG, "BinderC6776v.$label forced address=$address result=$forced method=$methodName")
            }
            Log.d(TAG, "BinderC6776v.$label hook installed method=$methodName")
        }.onFailure { Log.w(TAG, "hook BinderC6776v.$label skipped", it) }
    }

    private fun hookBinderVoidDeviceString(binderClass: Class<*>, methodName: String, after: (BluetoothDevice?, String) -> Unit) {
        runCatching {
            hookBefore(binderClass.method(methodName, BluetoothDevice::class.java, String::class.java)) {
                val device = args[0] as? BluetoothDevice
                val value = args[1] as? String
                if (!isOppoPod(device)) return@hookBefore
                rememberDevice(device)
                result = null
                Log.d(TAG, "BinderC6776v.$methodName swallowed value=$value device=${device.describe()}")
                requestBluetoothStatus("$methodName:$value")
                after(device, "$methodName:$value")
                sendRealStatusDelayed(device?.address, "$methodName-refresh:$value", 350L)
            }
        }.onFailure { Log.w(TAG, "hook BinderC6776v.$methodName skipped", it) }
    }

    private fun hookBinderAncMode(binderClass: Class<*>) {
        runCatching {
            hookBefore(binderClass.method("changeAncMode", Int::class.java, BluetoothDevice::class.java)) {
                val mode = args[0] as? Int
                val device = args[1] as? BluetoothDevice
                if (!isOppoPod(device)) return@hookBefore
                rememberDevice(device)
                result = null
                if (!capabilitiesForDevice(device).ancSupported) {
                    Log.d(TAG, "BinderC6776v.changeAncMode blocked for non-ANC device=${device.describe()}")
                    sendRealStatus(device, "changeAncMode-blocked:$mode")
                    return@hookBefore
                }
                Log.d(TAG, "BinderC6776v.changeAncMode swallowed mode=$mode device=${device.describe()}")
                mode?.let { sendOppoAnc(oppoAncFromMiuiMode(it), device?.address) }
                sendRealStatus(device, "changeAncMode:$mode")
            }
        }.onFailure { Log.w(TAG, "hook BinderC6776v.changeAncMode skipped", it) }
    }

    private fun hookBinderAncLevel(binderClass: Class<*>) {
        runCatching {
            hookBefore(binderClass.method("changeAncLevel", String::class.java, BluetoothDevice::class.java)) {
                val level = args[0] as? String
                val device = args[1] as? BluetoothDevice
                if (!isOppoPod(device)) return@hookBefore
                rememberDevice(device)
                result = null
                if (!capabilitiesForDevice(device).ancSupported) {
                    Log.d(TAG, "BinderC6776v.changeAncLevel blocked for non-ANC device=${device.describe()}")
                    sendRealStatus(device, "changeAncLevel-blocked:$level")
                    return@hookBefore
                }
                Log.d(TAG, "BinderC6776v.changeAncLevel swallowed level=$level device=${device.describe()}")
                level?.let { sendOppoAncLevel(it, device?.address) }
                sendRealStatus(device, "changeAncLevel:$level")
            }
        }.onFailure { Log.w(TAG, "hook BinderC6776v.changeAncLevel skipped", it) }
    }

    private fun rememberCallback(callback: Any) {
        val binder = runCatching { callMethod(callback, "asBinder") as? IBinder }.getOrNull() ?: return
        if (!binder.isBinderAlive) return
        callbacks[binder] = callback
    }

    private fun forgetCallback(callback: Any) {
        val binder = runCatching { callMethod(callback, "asBinder") as? IBinder }.getOrNull() ?: return
        callbacks.remove(binder)
    }

    private fun firstExistingClass(vararg classNames: String): String? =
        classNames.firstOrNull { className -> runCatching { findClass(className) }.isSuccess }

    private fun Class<*>.method(name: String, vararg parameterTypes: Class<*>): Method =
        getDeclaredMethod(name, *parameterTypes).apply { isAccessible = true }

    private fun hookMiuiHeadsetBinder() {
        val stubClass = firstExistingClass(
            "com.android.bluetooth.ble.app.IMiuiHeadsetService\$Stub",
            "com.android.bluetooth.ble.app.IMiuiHeadsetService\$a",
        ) ?: run {
            Log.d(TAG, "IMiuiHeadsetService.Stub fallback not found")
            return
        }
        runCatching {
            hookBefore(findMethod(stubClass, "onTransact", Int::class.java, Parcel::class.java, Parcel::class.java, Int::class.java)) {
                val code = args[0] as? Int ?: return@hookBefore
                val data = args[1] as? Parcel ?: return@hookBefore
                val reply = args[2] as? Parcel ?: return@hookBefore
                handleTransaction(code, data, reply)?.let { handled ->
                    result = handled
                }
            }
            Log.d(TAG, "IMiuiHeadsetService.Stub.onTransact hooked class=$stubClass")
        }.onFailure { Log.w(TAG, "hook IMiuiHeadsetService.Stub.onTransact skipped", it) }
    }

    private fun handleTransaction(code: Int, data: Parcel, reply: Parcel): Boolean? {
        val originalPosition = data.dataPosition()
        return runCatching {
            data.enforceInterface(DESCRIPTOR)
            when (code) {
                1 -> handleCheckSupport(data, reply)
                2 -> handleRegister(data, reply)
                3 -> handleUnregister(data)
                4 -> handleDeviceVoid("connect", data, reply)
                9 -> handleAncMode(data, reply)
                10 -> handleAncLevel(data, reply)
                11 -> handleAddressString("getDeviceInfo", data, reply) { address -> supportStringForAddress(address) }
                12 -> handleDeviceVoid("getDeviceConfig", data, reply)
                14 -> handleSetCommonCommand(data, reply)
                15 -> handleCommonConfig(data, reply)
                16 -> handleRegisterCallbackDevice(data, reply)
                18 -> handleAddressBoolean("isMiTWS", data, reply, true)
                19 -> handleAddressBoolean("checkIsMiTWS", data, reply, true)
                20 -> handleAddressString("isSupportAudioSwitch", data, reply) { "1" }
                24 -> handleAddressBoolean("getRingFindState", data, reply, false)
                25 -> handleAddressBoolean("checkIsThirdPartyHeadset", data, reply, false)
                28 -> handleAddressBoolean("getRingFindStateForThirdParty", data, reply, false)
                else -> null
            }
        }.onFailure {
            Log.w(TAG, "onTransact inspect failed code=$code", it)
        }.also {
            data.setDataPosition(originalPosition)
        }.getOrNull()
    }

    private fun handleCheckSupport(data: Parcel, reply: Parcel): Boolean? {
        val device = data.readDevice()
        val isOppo = isOppoPod(device)
        Log.d(TAG, "checkSupport upstream device=${device.describe()} isOppo=$isOppo")
        if (!isOppo) return null
        rememberDevice(device)
        reply.writeNoException()
        val support = supportStringForDevice(device)
        reply.writeString(support)
        Log.d(TAG, "checkSupport upstream forced $support")
        return true
    }

    private fun handleRegister(data: Parcel, reply: Parcel): Boolean? {
        val callback = data.readCallbackBinder()
        val target = activeDeviceOrAddress()
        Log.d(TAG, "register upstream callback=$callback target=$target")
        if (callback == null || target == null) return null
        (callMethod(callback, "asBinder") as? IBinder)?.let { callbacks[it] = callback }
        reply.writeNoException()
        sendRealStatus(target, "register")
        return true
    }

    private fun handleUnregister(data: Parcel): Boolean? {
        val binder = data.readStrongBinder() ?: return null
        callbacks.remove(binder)
        Log.d(TAG, "unregister upstream callback removed=$binder")
        return null
    }

    private fun handleDeviceVoid(method: String, data: Parcel, reply: Parcel): Boolean? {
        val device = data.readDevice()
        val isOppo = isOppoPod(device)
        Log.d(TAG, "$method upstream device=${device.describe()} isOppo=$isOppo")
        if (!isOppo) return null
        rememberDevice(device)
        reply.writeNoException()
        Log.d(TAG, "$method upstream no-op for Oppo")
        sendRealStatus(device, method)
        return true
    }

    private fun handleAncMode(data: Parcel, reply: Parcel): Boolean? {
        val mode = data.readInt()
        val device = data.readDevice()
        val isOppo = isOppoPod(device)
        Log.d(TAG, "changeAncMode upstream mode=$mode device=${device.describe()} isOppo=$isOppo")
        if (!isOppo) return null
        rememberDevice(device)
        if (capabilitiesForDevice(device).ancSupported) {
            sendOppoAnc(oppoAncFromMiuiMode(mode), device?.address)
        }
        reply.writeNoException()
        sendRealStatus(device, "changeAncMode:$mode")
        return true
    }

    private fun handleAncLevel(data: Parcel, reply: Parcel): Boolean? {
        val level = data.readString()
        val device = data.readDevice()
        val isOppo = isOppoPod(device)
        Log.d(TAG, "changeAncLevel upstream level=$level device=${device.describe()} isOppo=$isOppo")
        if (!isOppo) return null
        rememberDevice(device)
        if (capabilitiesForDevice(device).ancSupported) {
            level?.let { sendOppoAncLevel(it, device?.address) }
        }
        reply.writeNoException()
        sendRealStatus(device, "changeAncLevel:$level")
        return true
    }

    private fun handleAddressString(method: String, data: Parcel, reply: Parcel, forced: (String) -> String): Boolean? {
        val address = data.readString()
        val isOppo = address != null && isOppoAddress(address)
        Log.d(TAG, "$method upstream address=$address isOppo=$isOppo")
        if (!isOppo || address == null) return null
        val value = forced(address)
        reply.writeNoException()
        reply.writeString(value)
        Log.d(TAG, "$method upstream forced $value")
        return true
    }

    private fun handleAddressBoolean(method: String, data: Parcel, reply: Parcel, forced: Boolean): Boolean? {
        val address = data.readString()
        val isOppo = address != null && isOppoAddress(address)
        Log.d(TAG, "$method upstream address=$address isOppo=$isOppo")
        if (!isOppo) return null
        reply.writeNoException()
        reply.writeInt(if (forced) 1 else 0)
        Log.d(TAG, "$method upstream forced $forced")
        return true
    }

    private fun handleSetCommonCommand(data: Parcel, reply: Parcel): Boolean? {
        val command = data.readInt()
        val value = data.readString()
        val device = data.readDevice()
        val isOppo = isOppoPod(device)
        Log.d(TAG, "setCommonCommand upstream command=$command value=$value device=${device.describe()} isOppo=$isOppo")
        if (!isOppo) return null
        rememberDevice(device)
        val caps = capabilitiesForDevice(device)
        reply.writeNoException()
        reply.writeString(
            when (command) {
                102 -> if (caps.ancSupported) "1" else "0"
                123 -> "4"
                else -> "1"
            }
        )
        sendRealStatus(device, "setCommonCommand:$command")
        return true
    }

    private fun handleCommonConfig(data: Parcel, reply: Parcel): Boolean? {
        val device = data.readDevice()
        val type = data.readString()
        val isOppo = isOppoPod(device)
        Log.d(TAG, "getCommonConfig upstream type=$type device=${device.describe()} isOppo=$isOppo")
        if (!isOppo) return null
        rememberDevice(device)
        reply.writeNoException()
        sendRealStatus(device, "getCommonConfig:$type")
        return true
    }

    private fun handleRegisterCallbackDevice(data: Parcel, reply: Parcel): Boolean? {
        val callback = data.readCallbackBinder()
        val device = data.readDevice()
        val isOppo = isOppoPod(device)
        Log.d(TAG, "registerCallbackDevice upstream callback=$callback device=${device.describe()} isOppo=$isOppo")
        if (!isOppo || callback == null) return null
        rememberDevice(device)
        (callMethod(callback, "asBinder") as? IBinder)?.let { callbacks[it] = callback }
        reply.writeNoException()
        sendRealStatus(device, "registerCallbackDevice")
        return true
    }

    private fun Parcel.readCallbackBinder(): Any? {
        val binder = readStrongBinder() ?: return null
        val interfaceClass = findClassOrNull("com.android.bluetooth.ble.app.IMiuiHeadsetCallback")
        val stubCandidates = listOf(
            "com.android.bluetooth.ble.app.IMiuiHeadsetCallback\$Stub",
            "com.android.bluetooth.ble.app.IMiuiHeadsetCallback\$a",
        )
        for (className in stubCandidates) {
            val stub = findClassOrNull(className) ?: continue
            val resolved = runCatching {
                val factory = stub.declaredMethods.firstOrNull { candidate ->
                    Modifier.isStatic(candidate.modifiers) &&
                        candidate.parameterTypes.size == 1 &&
                        candidate.parameterTypes[0] == IBinder::class.java &&
                        (interfaceClass == null || interfaceClass.isAssignableFrom(candidate.returnType))
                } ?: stub.getDeclaredMethod("asInterface", IBinder::class.java)
                factory.isAccessible = true
                factory.invoke(null, binder)
            }.getOrNull()
            if (resolved != null) return resolved
        }
        Log.w(TAG, "read callback binder failed: no compatible IMiuiHeadsetCallback stub")
        return null
    }

    private fun Parcel.readDevice(): BluetoothDevice? =
        if (readInt() != 0) BluetoothDevice.CREATOR.createFromParcel(this) else null

    private fun rememberDevice(device: BluetoothDevice?) {
        val mac = normalizeMac(runCatching { device?.address }.getOrNull()) ?: return
        val name = runCatching { device?.name?.takeIf { it.isNotBlank() } ?: device?.alias?.takeIf { it.isNotBlank() } }.getOrNull()
        knownOppoAddresses.add(mac)
        activeAddress = mac
        deviceStates.compute(mac) { _, existing ->
            (existing ?: UpstreamDeviceState(mac)).copy(
                device = device ?: existing?.device,
                deviceName = name ?: existing?.deviceName,
            )
        }
    }

    private fun activeDeviceOrAddress(): String? = activeAddress ?: deviceStates.keys.firstOrNull()

    private fun isOppoPod(device: BluetoothDevice?): Boolean {
        if (device == null) return false
        val mac = normalizeMac(runCatching { device.address }.getOrNull())
        val name = runCatching { device.name ?: device.alias }.getOrNull().orEmpty()
        val result = isOppoEarphoneName(name, context) || (mac != null && (mac in knownOppoAddresses || deviceStates.containsKey(mac)))
        if (result && mac != null) {
            knownOppoAddresses.add(mac)
            deviceStates.compute(mac) { _, existing ->
                (existing ?: UpstreamDeviceState(mac)).copy(
                    device = device,
                    deviceName = name.takeIf { it.isNotBlank() } ?: existing?.deviceName,
                )
            }
        }
        return result
    }

    private fun notifyRealStatus(reason: String) {
        val mac = activeDeviceOrAddress() ?: return
        sendRealStatus(mac, reason)
    }

    private fun sendRealStatus(device: BluetoothDevice?, reason: String) {
        val address = device?.address ?: return
        sendRealStatus(address, reason)
    }

    private fun sendRealStatusDelayed(address: String?, reason: String, delayMs: Long) {
        val mac = normalizeMac(address) ?: return
        handler.postDelayed({ sendRealStatus(mac, reason) }, delayMs)
    }

    private fun sendRealStatus(address: String, reason: String) {
        if (callbacks.isEmpty()) {
            Log.d(TAG, "send real status skipped: no callback reason=$reason address=$address")
            return
        }
        val payload = realRefreshPayload(address)
        handler.post {
            callbacks.entries.toList().forEach { (binder, callback) ->
                if (!binder.isBinderAlive) {
                    callbacks.remove(binder)
                    Log.d(TAG, "pruned dead headset callback reason=$reason binder=$binder")
                    return@forEach
                }
                runCatching {
                    callMethod(callback, "refreshStatus", address, payload)
                    Log.d(TAG, "sent real refreshStatus reason=$reason address=$address payload=$payload callback=$callback")
                }.onFailure { err ->
                    callbacks.remove(binder)
                    val rootCause = (err as? InvocationTargetException)?.targetException ?: err
                    if (rootCause is DeadObjectException) {
                        Log.d(TAG, "pruned DeadObject headset callback reason=$reason callback=$callback")
                    } else {
                        Log.w(TAG, "send real refreshStatus failed reason=$reason callback=$callback", rootCause)
                    }
                }
            }
        }
    }

    private fun inProcessSnapshotFor(address: String?): RfcommController.StatusSnapshot? {
        if (packageName != "com.android.bluetooth") return null
        val mac = normalizeMac(address)
        val snapshot = runCatching { RfcommController.currentStatusSnapshot() }.getOrNull() ?: return null
        val snapMac = normalizeMac(snapshot.address)
        if (mac != null && snapMac != null && mac != snapMac) return null
        return snapshot.takeIf { it.address != null || it.battery != null }
    }

    private fun realRefreshPayload(address: String): String {
        val mac = normalizeMac(address)
        val localSnapshot = inProcessSnapshotFor(mac)
        val state = mac?.let { deviceStates[it] }
        val battery = localSnapshot?.battery ?: state?.battery
        val anc = state?.anc ?: 1
        val vocal = when {
            state?.hasTransparencyVocalEnhancementState == true -> state.transparencyVocalEnhancement
            localSnapshot != null -> localSnapshot.transparencyVocalEnhancement
            else -> false
        }
        val caps = capabilitiesForAddress(
            address = mac,
            fallbackName = localSnapshot?.deviceName,
            fallbackProductId = localSnapshot?.productId,
        )
        return buildRefreshPayload(battery, anc, vocal, caps.ancSupported)
    }

    private fun effectiveBattery(address: String?): BatteryParams? {
        val mac = normalizeMac(address) ?: activeAddress
        val localSnapshot = inProcessSnapshotFor(mac)
        return localSnapshot?.battery ?: mac?.let { deviceStates[it]?.battery }
    }

    private fun capabilitiesForDevice(device: BluetoothDevice?): DeviceCapabilities {
        val mac = normalizeMac(runCatching { device?.address }.getOrNull())
        val name = runCatching { device?.name?.takeIf { it.isNotBlank() } ?: device?.alias?.takeIf { it.isNotBlank() } }.getOrNull()
        return capabilitiesForAddress(mac, fallbackName = name)
    }

    private fun capabilitiesForAddress(
        address: String?,
        fallbackName: String? = null,
        fallbackProductId: String? = null,
    ): DeviceCapabilities {
        val mac = normalizeMac(address) ?: activeAddress
        val state = mac?.let { deviceStates[it] }
        val localSnapshot = inProcessSnapshotFor(mac)
        val remoteName = mac?.let { m ->
            runCatching {
                val adapter = context?.getSystemService(BluetoothManager::class.java)?.adapter
                    ?: BluetoothAdapter.getDefaultAdapter()
                val dev = adapter?.getRemoteDevice(m)
                dev?.name?.takeIf { it.isNotBlank() } ?: dev?.alias?.takeIf { it.isNotBlank() }
            }.getOrNull()
        }
        val deviceName = state?.deviceName?.takeIf { it.isNotBlank() }
            ?: fallbackName?.takeIf { it.isNotBlank() }
            ?: localSnapshot?.deviceName?.takeIf { it.isNotBlank() }
            ?: remoteName
            ?: ""
        val productId = state?.productId?.takeIf { it.isNotBlank() }
            ?: fallbackProductId?.takeIf { it.isNotBlank() }
            ?: localSnapshot?.productId?.takeIf { it.isNotBlank() }
        return detectDeviceCapabilities(
            context = context,
            deviceName = deviceName,
            productId = productId,
        )
    }

    private fun supportStringForDevice(device: BluetoothDevice?): String {
        val caps = capabilitiesForDevice(device)
        return MiLinkDeviceStore.buildSupportString(fakeDeviceId(), caps.ancSupported)
    }

    private fun supportStringForAddress(address: String?): String {
        val caps = capabilitiesForAddress(address)
        return MiLinkDeviceStore.buildSupportString(fakeDeviceId(), caps.ancSupported)
    }

    private fun displayBattery(params: PodParams?): Int? {
        if (params?.isConnected != true) return null
        return params.battery.coerceIn(0, 100)
    }

    private fun displayWearState(battery: BatteryParams, fallback: Int): Int {
        val leftConnected = battery.left?.isConnected == true
        val rightConnected = battery.right?.isConnected == true
        return when {
            leftConnected && rightConnected -> 1
            leftConnected -> 3
            rightConnected -> 2
            fallback != 0 -> fallback
            else -> 1
        }
    }

    private fun currentMiuiBluetoothNotification(): Any? {
        return runCatching {
            findClass("com.android.bluetooth.ble.app.headset.BluetoothHeadsetService")
                .getField("mMiuiBluetoothNotification")
                .apply { isAccessible = true }
                .get(null)
        }.getOrNull()
    }

    private fun patchHeadsetWearIslandBundle(bundle: Bundle?) {
        if (bundle == null) return
        if (!shouldInterceptHeadsetWearIsland(bundle)) return
        if (ConfigManager.islandMode() != ConfigManager.ISLAND_MODE_OFFICIAL) return
        val battery = effectiveBattery(activeAddress) ?: return
        val leftText = displayBattery(battery.left)?.let { "$it%" }
        val rightText = displayBattery(battery.right)?.let { "$it%" }
        if (leftText == null && rightText == null) return
        patchIslandJson(bundle, "param", leftText, rightText)
        patchIslandJson(bundle, "island_param", leftText, rightText)
        Log.d(TAG, "patched headset_wear_notification island text left=$leftText right=$rightText")
    }

    private fun shouldInterceptHeadsetWearIsland(bundle: Bundle?): Boolean =
        bundle?.getString("notifyId") == "headset_wear_notification"

    private fun patchIslandJson(bundle: Bundle, key: String, leftText: String?, rightText: String?) {
        val raw = bundle.getString(key) ?: return
        runCatching {
            val json = JSONObject(raw)
            leftText?.let { putTextParams(json.optJSONObject("left"), it) }
            rightText?.let { putTextParams(json.optJSONObject("right"), it) }
            bundle.putString(key, json.toString())
        }.onFailure {
            Log.w(TAG, "patch island json failed key=$key raw=$raw", it)
        }
    }

    private fun putTextParams(area: JSONObject?, text: String) {
        if (area == null) return
        area.put(
            "textParams",
            JSONObject().apply {
                put("text", text)
                put("textColor", -1)
                put("turnAnim", true)
            }
        )
    }

    private fun requestBluetoothStatus(reason: String) {
        runCatching {
            if (packageName == "com.android.bluetooth") {
                RfcommController.queryStatus()
            } else {
                context?.sendBroadcast(Intent(OppoPodsAction.ACTION_REFRESH_STATUS).apply {
                    setPackage("com.android.bluetooth")
                    addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                })
            }
            Log.d(TAG, "requested bluetooth status reason=$reason package=$packageName")
        }.onFailure {
            Log.w(TAG, "request bluetooth status failed reason=$reason package=$packageName", it)
        }
    }

    private fun oppoAncFromMiuiMode(mode: Int): Int = when (mode) {
        1 -> 2
        2 -> 3
        else -> 1
    }

    private fun oppoAncFromMiuiLevel(level: String): Int {
        // MIUI binder level codes: 0103=Smart, 0101=Light, 0100=Medium, 0102=Deep.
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

    private fun sendOppoAncLevel(level: String, address: String?) {
        val mac = normalizeMac(address) ?: activeAddress
        when {
            level.startsWith("0201") -> {
                if (mac != null) {
                    deviceStates.compute(mac) { _, existing ->
                        (existing ?: UpstreamDeviceState(mac)).copy(anc = 3)
                    }
                }
                sendOppoTransparencyVocalEnhancement(true, mac)
            }
            level.startsWith("0200") -> {
                if (mac != null) {
                    deviceStates.compute(mac) { _, existing ->
                        (existing ?: UpstreamDeviceState(mac)).copy(anc = 3)
                    }
                }
                sendOppoTransparencyVocalEnhancement(false, mac)
            }
            else -> sendOppoAnc(oppoAncFromMiuiLevel(level), mac)
        }
    }

    private fun sendOppoAnc(mode: Int, address: String?) {
        val mac = normalizeMac(address) ?: activeAddress
        if (mac != null) {
            deviceStates.compute(mac) { _, existing ->
                (existing ?: UpstreamDeviceState(mac)).copy(anc = mode)
            }
        }
        val ctx = context ?: run {
            Log.w(TAG, "sendOppoAnc skipped: context is null mode=$mode")
            return
        }
        ctx.sendBroadcast(Intent(OppoPodsAction.ACTION_ANC_SELECT).apply {
            mac?.let { putExtra("address", it) }
            putExtra("status", mode)
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
        ctx.sendBroadcast(Intent(OppoPodsAction.ACTION_PODS_ANC_CHANGED).apply {
            mac?.let { putExtra("address", it) }
            putExtra("status", mode)
            setPackage(BuildConfig.APPLICATION_ID)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
        ctx.sendBroadcast(Intent(OppoPodsAction.ACTION_REFRESH_STATUS).apply {
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
        Log.d(TAG, "sendOppoAnc broadcast sent address=$mac mode=$mode")
    }

    private fun sendOppoTransparencyVocalEnhancement(enabled: Boolean, address: String?) {
        val mac = normalizeMac(address) ?: activeAddress
        if (mac != null) {
            deviceStates.compute(mac) { _, existing ->
                (existing ?: UpstreamDeviceState(mac)).copy(
                    transparencyVocalEnhancement = enabled,
                    hasTransparencyVocalEnhancementState = true,
                )
            }
        }
        val ctx = context ?: run {
            Log.w(TAG, "sendOppoTransparencyVocalEnhancement skipped: context is null enabled=$enabled")
            return
        }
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

    private fun BatteryParams?.debugString(): String {
        if (this == null) return "null"
        return "left=${left?.battery}/${left?.isCharging}/${left?.isConnected} right=${right?.battery}/${right?.isCharging}/${right?.isConnected} case=${case?.battery}/${case?.isCharging}/${case?.isConnected}"
    }

    private fun isOppoAddress(address: String): Boolean {
        val normalized = normalizeMac(address) ?: return false
        if (normalized in knownOppoAddresses || deviceStates.containsKey(normalized)) return true
        val adapter = context?.getSystemService(BluetoothManager::class.java)?.adapter
            ?: runCatching { BluetoothAdapter.getDefaultAdapter() }.getOrNull()
        val remote = runCatching { adapter?.getRemoteDevice(normalized) }.getOrNull() ?: return false
        return isOppoPod(remote)
    }

    private fun BluetoothDevice?.describe(): String {
        if (this == null) return "null"
        val address = runCatching { this.address }.getOrNull()
        val name = runCatching { this.name }.getOrNull()
        val alias = runCatching { this.alias }.getOrNull()
        return "BluetoothDevice(address=$address,name=$name,alias=$alias)"
    }

    internal companion object {
        fun normalizeMac(address: String?): String? =
            address?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }

        /**
         * 生成上报给 MIUI 上游的 refreshStatus 字符串，并在不支持 ANC 的机型上屏蔽 ANC 档位与能力标志位。
         */
        fun buildRefreshPayload(
            battery: BatteryParams?,
            anc: Int,
            transparencyVocalEnhancement: Boolean,
            ancSupported: Boolean,
        ): String {
            val effectiveAnc = if (ancSupported) anc else 1
            val effectiveVocal = if (ancSupported) transparencyVocalEnhancement else false
            val raw = RfcommController.miuiRefreshPayload(battery, effectiveAnc, effectiveVocal)
            if (ancSupported) return raw
            val parts = raw.split(",").toMutableList()
            if (parts.size > 8) {
                parts[7] = "0000"
                parts[8] = "false"
            }
            return parts.joinToString(",")
        }
    }
}

package moe.chenxy.oppopods.hook.popup

import moe.chenxy.oppopods.hook.HookHealth
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.app.Application
import android.app.BroadcastOptions
import android.app.KeyguardManager
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.AnimationDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.widget.ImageView
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.IInterface
import android.os.Looper
import android.os.Parcel
import android.os.PowerManager
import android.os.Process
import android.os.RemoteException
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import moe.chenxy.oppopods.R
import moe.chenxy.oppopods.artwork.EarphonePref
import moe.chenxy.oppopods.artwork.PodImageLoader
import moe.chenxy.oppopods.artwork.PodImagePrefs
import java.io.File
import java.util.Locale
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.config.ConnectionPopupPreferences
import moe.chenxy.oppopods.hook.HookContext
import moe.chenxy.oppopods.hook.HookResourceResolver
import moe.chenxy.oppopods.hook.Log
import moe.chenxy.oppopods.hook.callMethod
import moe.chenxy.oppopods.hook.getObjectField
import moe.chenxy.oppopods.hook.setObjectField
import moe.chenxy.oppopods.utils.miuiStrongToast.data.OppoPodsAction
import java.lang.reflect.Proxy
import java.util.IdentityHashMap
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Bridges connected OPPO earphones into Xiaomi's native `com.xiaomi.bluetooth:ui`
 * AirPods-style FastConnect dialog (`MiuiFastConnectActivity` + `MiuiAirPodsFastConnectController`)
 * without initializing OppoPods's heavy Filament 3D overlay.
 */
@SuppressLint("MissingPermission")
class MiuiNativePopupHook : HookContext() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var launcher: NativePopupLauncher? = null
    private var uiBridge: NativePopupUiBridge? = null
    private var appContext: Context? = null

    override fun onHook() {
        val process = Application.getProcessName()
        val isUiProcess = process == "$packageName:ui"
        Log.i(TAG, "init MiuiNativePopupHook process=$process isUi=$isUiProcess")

        runCatching {
            hookAfter(findMethod("com.android.bluetooth.ble.MiuiApplication", "onCreate")) {
                val ctx = (instance as? Context)?.applicationContext ?: (instance as? Context) ?: return@hookAfter
                onProcessReady(ctx, ctx.classLoader, isUiProcess)
            }
        }.onFailure { Log.w(TAG, "hook MiuiApplication.onCreate skipped", it) }

        runCatching {
            hookAfter(
                findMethod(
                    "com.xiaomi.bluetooth.qigsaw.reporter.SampleSplitLoadReporter",
                    "onLoadOK",
                    String::class.java,
                    List::class.java,
                    Long::class.javaPrimitiveType!!,
                )
            ) {
                val ctx = (getObjectField(instance, "mContext") as? Context) ?: appContext ?: return@hookAfter
                val app = ctx.applicationContext ?: ctx
                val action = Runnable { onProcessReady(app, app.classLoader, isUiProcess) }
                if (Looper.myLooper() == Looper.getMainLooper()) action.run() else mainHandler.post(action)
            }
        }.onFailure { Log.w(TAG, "SampleSplitLoadReporter hook unavailable: ${it.message}") }
    }

    private fun onProcessReady(context: Context, loader: ClassLoader, isUiProcess: Boolean) {
        appContext = context
        if (isUiProcess) {
            ensureUiBridgeReady(context, loader)
        } else {
            ensureLauncherReady(context, loader)
        }
    }

    private fun ensureLauncherReady(context: Context, loader: ClassLoader) {
        val currentLauncher = launcher ?: NativePopupLauncher(context, prefs).also {
            it.register()
            launcher = it
        }
        val scene = runCatching { NativeHomeScreenScene.resolve(loader) }
            .onFailure { Log.w(TAG, "HomeScreenChecker unavailable: ${it.message}") }
            .getOrNull()
        val symbolsReady = MiuiNativePopupSymbols.resolve(loader)
            .onFailure { Log.w(TAG, "native popup symbols not yet ready in main", it) }
            .isSuccess
        Log.i(TAG, "launcher ready symbolsReady=$symbolsReady scene=${scene != null}")
        HookHealth.note("弹窗接口", when {
            symbolsReady -> "已解析"
            currentLauncher.missingNativeApi -> "缺少系统接口，使用模块弹窗"
            else -> "等待插件或接口未匹配"
        })
        currentLauncher.onPluginReady(symbolsReady, scene)
    }

    private fun ensureUiBridgeReady(context: Context, loader: ClassLoader) {
        val existingBridge = uiBridge
        if (existingBridge != null) {
            existingBridge.registerIfNeeded()
            return
        }
        val symbols = MiuiNativePopupSymbols.resolve(loader).getOrElse {
            HookHealth.note("弹窗窗口", "接口未匹配或仍在加载")
            Log.w(TAG, "native popup symbols not yet ready in :ui", it)
            return
        }
        val bridge = NativePopupUiBridge(this, context, prefs, symbols)
        bridge.install()
        bridge.registerIfNeeded()
        uiBridge = bridge
        HookHealth.note("弹窗窗口", "已注册")
        Log.i(TAG, "native popup :ui bridge installed")
    }

    internal data class NativePopupState(
        val address: String,
        val deviceName: String,
        val leftBattery: Int,
        val leftCharging: Boolean,
        val rightBattery: Int,
        val rightCharging: Boolean,
        val caseBattery: Int,
        val caseCharging: Boolean,
        val productId: String? = null,
    ) {
        val hasAnyBattery: Boolean get() = leftBattery >= 0 || rightBattery >= 0 || caseBattery >= 0
        val hasCase: Boolean get() = caseBattery >= 0
        val chargingMask: Int
            get() = (if (leftCharging) 1 else 0) or
                (if (rightCharging) 2 else 0) or
                (if (caseCharging) 4 else 0)

        fun toAirPodsStateArray(): Array<String> = arrayOf(
            if (leftBattery >= 0) leftBattery.toString() else "-",
            if (rightBattery >= 0) rightBattery.toString() else "-",
            if (caseBattery >= 0) caseBattery.toString() else "-",
            "false",
            "false",
            leftCharging.toString(),
            rightCharging.toString(),
            caseCharging.toString(),
            address,
            "2",
            deviceName,
        )

        companion object {
            internal fun resolveIdentity(
                incomingAddress: String?,
                incomingDeviceName: String?,
                incomingProductId: String?,
                fallbackAddress: String?,
                fallbackName: String?,
                fallbackProductId: String?,
            ): Triple<String, String, String?>? {
                val address = incomingAddress?.trim()?.takeIf { it.isNotEmpty() }
                    ?: fallbackAddress?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return null
                // 仅当 incoming 地址与缓存地址相同时才继承 deviceName 与 productId，防止切换新耳机时串用旧名
                val sameAddress = !fallbackAddress.isNullOrBlank() &&
                    address.equals(fallbackAddress.trim(), ignoreCase = true)
                val deviceName = incomingDeviceName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: fallbackName?.trim()?.takeIf { sameAddress && it.isNotEmpty() }
                    ?: address
                val productId = incomingProductId?.trim()?.takeIf { it.isNotEmpty() }
                    ?: fallbackProductId?.trim()?.takeIf { sameAddress && it.isNotEmpty() }
                return Triple(address, deviceName, productId)
            }

            fun fromIntent(
                intent: Intent,
                fallbackAddress: String? = null,
                fallbackName: String? = null,
                fallbackProductId: String? = null,
            ): NativePopupState? {
                val (address, deviceName, productId) = resolveIdentity(
                    incomingAddress = intent.getStringExtra("address"),
                    incomingDeviceName = intent.getStringExtra("device_name"),
                    incomingProductId = intent.getStringExtra("product_id"),
                    fallbackAddress = fallbackAddress,
                    fallbackName = fallbackName,
                    fallbackProductId = fallbackProductId,
                ) ?: return null
                if (!intent.hasExtra("left_connected") && !intent.hasExtra("right_connected")) return null
                val leftConnected = intent.getBooleanExtra("left_connected", false)
                val rightConnected = intent.getBooleanExtra("right_connected", false)
                val caseConnected = intent.getBooleanExtra("case_connected", false)
                return NativePopupState(
                    address = address,
                    deviceName = deviceName,
                    leftBattery = if (leftConnected) intent.getIntExtra("left_battery", -1).coerceIn(0, 100) else -1,
                    leftCharging = leftConnected && intent.getBooleanExtra("left_charging", false),
                    rightBattery = if (rightConnected) intent.getIntExtra("right_battery", -1).coerceIn(0, 100) else -1,
                    rightCharging = rightConnected && intent.getBooleanExtra("right_charging", false),
                    caseBattery = if (caseConnected) intent.getIntExtra("case_battery", -1).coerceIn(0, 100) else -1,
                    caseCharging = caseConnected && intent.getBooleanExtra("case_charging", false),
                    productId = productId,
                )
            }
        }
    }

    private class NativePopupLauncher(
        private val context: Context,
        private val prefs: SharedPreferences,
    ) {
        private val handler = Handler(Looper.getMainLooper())
        private val tickets = NativePopupTickets()

        // Android 15 Civi 3 ships FastConnect but its service lacks the AirPods interface.
        // Missing classes alone may simply mean Qigsaw is still loading.
        val missingNativeApi: Boolean by lazy {
            runCatching {
                val service = Class.forName("com.android.bluetooth.ble.app.IFastConnectService", false, context.classLoader)
                service.getMethod("getDeviceConnectStateForAirPods", String::class.java)
            }.exceptionOrNull() is NoSuchMethodException
        }
        private val producerToken = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code != CHECK_WINDOW) return super.onTransact(code, data, reply, flags)
                if (getCallingUid() != Process.myUid() || reply == null) return false
                val id = data.readString() ?: return false
                reply.writeInt(if (tickets.isCurrent(id)) 1 else 0)
                return true
            }
        }
        private var registered = false
        private var symbolsReady = false
        private var homeScene: NativeHomeScreenScene? = null
        private var latestState: NativePopupState? = null
        private val activeWindowId get() = tickets.current?.id
        private val activeAddress get() = tickets.current?.address
        private var windowLifetime: IBinder? = null
        private var windowDeath: IBinder.DeathRecipient? = null
        private var windowDeadlineRunnable: Runnable? = null
        private val pendingPopup = PendingPopup<Intent>()
        private val bleMonitor = OppoBleFastConnectMonitor(
            context = context,
            prefs = prefs,
            activePopupAddress = { activeAddress },
            visibleTicket = { address ->
                activeWindowId?.takeIf { windowLifetime != null && address.equals(activeAddress, ignoreCase = true) }
            },
            onBoxClosed = { address, reason ->
                handleBleBoxClosed(address, reason)
            },
        )

        private val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val incoming = intent ?: return
                val action = incoming.action ?: return
                when (action) {
                    OppoPodsAction.ACTION_CONFIG_CHANGED -> {
                        ConfigManager.refreshFromPrefs(prefs)
                        bleMonitor.onConfigChanged()
                        return
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        pendingPopup.cancel()
                        closeActiveWindow(activeAddress, "screen_off")
                        return
                    }
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                        val device = incoming.parcelableBluetoothDevice() ?: return
                        pendingPopup.cancel(device.address)
                        if (device.address.equals(activeAddress, ignoreCase = true)) {
                            closeActiveWindow(device.address, "acl_disconnected")
                        }
                        return
                    }
                }

                if (!isTrustedBluetoothSender(sentFromPackage, sentFromUid)) {
                    Log.w(TAG, "ignored untrusted broadcast action=$action sender=$sentFromPackage uid=$sentFromUid")
                    return
                }

                when (action) {
                    OppoPodsAction.ACTION_PODS_CONNECTED -> {
                        val addr = incoming.getStringExtra("address")?.trim()?.takeIf { it.isNotEmpty() }
                            ?: latestState?.address
                        if (addr != null) {
                            val name = incoming.getStringExtra("device_name")?.trim()?.takeIf { it.isNotEmpty() }
                            val productId = incoming.getStringExtra("product_id")?.trim()?.takeIf { it.isNotEmpty() }
                            val current = latestState
                            latestState = if (current != null && current.address.equals(addr, ignoreCase = true)) {
                                current.copy(
                                    deviceName = name ?: current.deviceName,
                                    productId = productId ?: current.productId,
                                )
                            } else {
                                NativePopupState(
                                    address = addr,
                                    deviceName = name ?: addr,
                                    leftBattery = -1,
                                    leftCharging = false,
                                    rightBattery = -1,
                                    rightCharging = false,
                                    caseBattery = -1,
                                    caseCharging = false,
                                    productId = productId,
                                )
                            }
                        }
                    }
                    OppoPodsAction.ACTION_PODS_BATTERY_CHANGED -> {
                        val updated = NativePopupState.fromIntent(
                            incoming,
                            latestState?.address,
                            latestState?.deviceName,
                            latestState?.productId,
                        ) ?: return
                        latestState = updated
                        if (activeWindowId != null && updated.address.equals(activeAddress, ignoreCase = true)) {
                            sendUiControlBroadcast(OppoPodsAction.ACTION_NATIVE_POPUP_UPDATE, updated, activeWindowId!!)
                        }
                    }
                    OppoPodsAction.ACTION_PODS_DISCONNECTED -> {
                        val address = incoming.getStringExtra("address") ?: latestState?.address
                        val reason = incoming.getStringExtra("reason") ?: "pods_disconnected"
                        if (address != null && address.equals(latestState?.address, ignoreCase = true)) {
                            latestState = null
                        }
                        pendingPopup.cancel(address)
                        bleMonitor.onPopupClosedExternally(address, reason)
                        closeActiveWindow(address, reason)
                    }
                    OppoPodsAction.ACTION_NATIVE_POPUP_CLOSE -> {
                        // The UI and launcher share a package. Do not echo a ticketed UI close.
                        if (incoming.hasExtra(EXTRA_TICKET_ID)) return
                        val address = incoming.getStringExtra("address") ?: activeAddress
                        val reason = incoming.getStringExtra("reason") ?: "external_close"
                        pendingPopup.cancel(address)
                        bleMonitor.onPopupClosedExternally(address, reason)
                        closeActiveWindow(address, reason)
                    }
                    OppoPodsAction.ACTION_NATIVE_POPUP_SHOW -> {
                        handleShowRequest(incoming)
                    }
                    ACTION_INTERNAL_WINDOW_EVENT -> {
                        handleWindowEvent(incoming)
                    }
                }
            }
        }

        private fun isTrustedBluetoothSender(senderPkg: String?, senderUid: Int): Boolean {
            if (senderUid == Process.myUid() && senderPkg == MIUI_BT_PACKAGE) return true
            if (senderPkg != ANDROID_BT_PACKAGE || senderUid < 0) return false
            val pkgs = context.packageManager.getPackagesForUid(senderUid).orEmpty()
            return ANDROID_BT_PACKAGE in pkgs
        }

        fun register() {
            if (registered) return
            val filter = IntentFilter().apply {
                addAction(OppoPodsAction.ACTION_CONFIG_CHANGED)
                addAction(OppoPodsAction.ACTION_PODS_CONNECTED)
                addAction(OppoPodsAction.ACTION_PODS_BATTERY_CHANGED)
                addAction(OppoPodsAction.ACTION_PODS_DISCONNECTED)
                addAction(OppoPodsAction.ACTION_NATIVE_POPUP_SHOW)
                addAction(OppoPodsAction.ACTION_NATIVE_POPUP_CLOSE)
                addAction(ACTION_INTERNAL_WINDOW_EVENT)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            }
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            registered = true
            bleMonitor.start()
            Log.d(TAG, "main launcher receiver registered")
        }

        fun onPluginReady(ready: Boolean, scene: NativeHomeScreenScene?) {
            symbolsReady = ready
            if (scene != null) homeScene = scene
            if (ready) pendingPopup.take()?.let(::handleShowRequest)
        }

        private fun handleBleBoxClosed(address: String, reason: String) {
            pendingPopup.cancel(address)
            if (address.equals(latestState?.address, ignoreCase = true)) {
                latestState = null
            }
            closeActiveWindow(address, reason)
        }

        private fun handleShowRequest(intent: Intent) {
            val eventTime = intent.getLongExtra(OppoPodsAction.EXTRA_CONNECTION_POPUP_EVENT_TIME, 0L)
            if (eventTime > 0L && SystemClock.elapsedRealtime() - eventTime !in 0L..REQUEST_FRESHNESS_MS) {
                Log.i(TAG, "skip native popup: stale request")
                return
            }
            val state = NativePopupState.fromIntent(
                intent,
                latestState?.address,
                latestState?.deviceName,
                latestState?.productId,
            ) ?: run {
                Log.w(TAG, "skip native popup: invalid state")
                return
            }
            val reopenedAt = intent.getLongExtra(OppoPodsAction.EXTRA_CASE_REOPEN_TIME, 0L)
            if (reopenedAt > 0L && bleMonitor.confirmReopen(state.address, reopenedAt, eventTime)) {
                Log.i(TAG, "native popup confirmed case reopen")
            }
            val device = intent.parcelableBluetoothDevice()
                ?: context.getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(state.address)
            launchIfAllowed(
                state = state,
                device = device,
                source = "rfcomm",
                pendingIntent = intent,
            )
        }

        private fun launchIfAllowed(
            state: NativePopupState,
            device: BluetoothDevice?,
            source: String,
            pendingIntent: Intent?,
        ) {
            val config = ConfigManager.refreshFromPrefs(prefs)
            if (config.popupMode != ConfigManager.POPUP_MODE_NATIVE) {
                Log.i(TAG, "skip native popup ($source): mode=${config.popupMode}")
                return
            }
            latestState = state
            if (!state.hasAnyBattery) {
                Log.i(TAG, "skip native popup ($source): no valid battery")
                return
            }
            if (activeWindowId != null && state.address.equals(activeAddress, ignoreCase = true)) {
                sendUiControlBroadcast(OppoPodsAction.ACTION_NATIVE_POPUP_UPDATE, state, activeWindowId!!)
                Log.d(TAG, "updated active native popup from $source address=${state.address}")
                return
            }
            if (bleMonitor.wasRecentlyClosed(state.address)) {
                Log.i(TAG, "skip native popup ($source): box recently closed address=${state.address}")
                return
            }
            if (!symbolsReady) {
                val loader = context.classLoader
                val resolvedScene = homeScene ?: runCatching { NativeHomeScreenScene.resolve(loader) }.getOrNull()
                val resolvedNow = MiuiNativePopupSymbols.resolve(loader)
                    .onFailure { Log.w(TAG, "on-demand symbol resolve failed", it) }
                    .isSuccess
                if (resolvedScene != null) homeScene = resolvedScene
                symbolsReady = resolvedNow
                if (resolvedNow) {
                    // 按需解析成功后立即清除旧的待重放意图，避免后续 onPluginReady 重复弹出
                    pendingPopup.cancel()
                }
            }
            if (!symbolsReady && !missingNativeApi) {
                if (pendingIntent != null) {
                    Log.i(TAG, "deferring native popup until preloadedFeature is ready")
                    pendingPopup.defer(state.address, Intent(pendingIntent))
                }
                return
            }
            if (ConnectionPopupPreferences.skipsLandscape(prefs) &&
                context.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            ) {
                Log.i(TAG, "skip native popup ($source): landscape orientation")
                return
            }

            val power = context.getSystemService(PowerManager::class.java)
            val keyguard = context.getSystemService(KeyguardManager::class.java)
            val user = context.getSystemService(UserManager::class.java)
            if (user == null || !user.isUserUnlocked || !user.isUserForeground ||
                power == null || !power.isInteractive || keyguard == null || keyguard.isKeyguardLocked
            ) {
                Log.i(TAG, "skip native popup ($source): screen locked or not interactive")
                return
            }
            val nativeBusy = isNativeDialogBusy()
            if (nativeBusy && activeWindowId == null) {
                Log.i(TAG, "skip native popup ($source): system dialog busy")
                return
            }
            if (config.nativePopupHomeOnly) {
                val onHome = runCatching { homeScene?.isOnHomeOrCoverScreen(context) }.getOrNull()
                if (onHome != true) {
                    Log.i(TAG, "skip native popup ($source): not on home screen ($onHome)")
                    return
                }
            }

            if (device == null) {
                Log.w(TAG, "skip native popup ($source): BluetoothDevice unavailable")
                return
            }
            val connected = runCatching {
                BluetoothDevice::class.java.getMethod("isConnected").invoke(device) == true
            }.getOrDefault(true)
            if (!connected) {
                Log.i(TAG, "skip native popup ($source): device not connected")
                return
            }

            if (activeWindowId != null && pendingIntent != null) {
                // Only our own window may be replaced. The old activity takes
                // time to finish and must not receive the new device's intent.
                val next = Intent(pendingIntent)
                pendingPopup.defer(state.address, next)
                closeActiveWindow(activeAddress, "headset_changed")
                waitForPreviousWindow(next, 0)
                return
            }
            pendingPopup.cancel()
            if (!symbolsReady) {
                // All native display restrictions above still apply. Never request fallback for a
                // stale/closed window, an in-flight plugin load, or an unanswered broadcast.
                pendingIntent?.getParcelableExtra(OppoPodsAction.EXTRA_POPUP_FALLBACK,
                    android.os.ResultReceiver::class.java)?.send(1, null)
                return
            }
            bleMonitor.onPopupRequested(state.address)
            launchFastConnectActivity(state, device)
        }

        private fun isNativeDialogBusy() =
            !Settings.Global.getString(context.contentResolver, "miui_nearby_show_dialog").isNullOrEmpty()

        private fun waitForPreviousWindow(next: Intent, attempt: Int) {
            handler.postDelayed({
                val request = pendingPopup.takeIfCurrent(next) ?: return@postDelayed
                if (activeWindowId != null) return@postDelayed
                if (isNativeDialogBusy() && attempt < 8) {
                    val address = request.getStringExtra("address") ?: return@postDelayed
                    pendingPopup.defer(address, next)
                    waitForPreviousWindow(next, attempt + 1)
                } else {
                    handleShowRequest(request)
                }
            }, if (attempt == 0) 480L else 125L)
        }

        private fun launchFastConnectActivity(state: NativePopupState, device: BluetoothDevice) {
            val ticketId = tickets.start(state.address)
            val deadlineRunnable = Runnable {
                if (activeWindowId == ticketId && windowLifetime == null) {
                    closeActiveWindow(state.address, "launch_timeout")
                }
            }
            windowDeadlineRunnable?.let(handler::removeCallbacks)
            windowDeadlineRunnable = deadlineRunnable
            handler.postDelayed(deadlineRunnable, LAUNCH_DEADLINE_MS)

            val launchIntent = Intent("com.android.bluetooth.FAST_CONNECT_DEVICE").apply {
                setClassName(MIUI_BT_PACKAGE, MiuiNativePopupSymbols.ACTIVITY_CLASS)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(EXTRA_TICKET_ID, ticketId)
                putExtra(EXTRA_DEADLINE, SystemClock.elapsedRealtime() + LAUNCH_DEADLINE_MS)
                putExtra(EXTRA_PRODUCER_BUNDLE, Bundle().apply { putBinder(KEY_PRODUCER, producerToken) })
                putExtra("android.bluetooth.device.extra.DEVICE", device)
                putExtra("headset_addresses", state.address)
                putExtra("device_name_over_write", state.deviceName)
                putExtra("headset_extra_data", intArrayOf(0, 0, 0, 16, 0, 0))
                putStateExtras(state)
            }

            runCatching {
                context.startActivity(
                    launchIntent,
                    ActivityOptions.makeBasic().setShareIdentityEnabled(true).toBundle(),
                )
                Log.i(TAG, "launched Xiaomi native popup address=${state.address} name=${state.deviceName}")
            }.onFailure { error ->
                releaseWindowState(ticketId)
                Log.w(TAG, "failed to launch MiuiFastConnectActivity", error)
            }
        }

        private fun handleWindowEvent(intent: Intent) {
            val ticket = intent.getStringExtra(EXTRA_TICKET_ID) ?: return
            val lifetime = intent.extras?.getBinder(KEY_LIFETIME)
            when (tickets.event(ticket, created = lifetime != null)) {
                NativePopupTickets.Event.IGNORE -> return
                NativePopupTickets.Event.RELEASE -> return releaseWindowState(ticket)
                NativePopupTickets.Event.CLOSE_STALE -> {
                    Log.i(TAG, "closing late native popup after cancellation")
                    return sendTicketClose(ticket)
                }
                NativePopupTickets.Event.ATTACH -> Unit
            }
            if (lifetime == null) return
            windowDeadlineRunnable?.let(handler::removeCallbacks)
            windowDeadlineRunnable = null
            windowDeath?.let { prev -> runCatching { windowLifetime?.unlinkToDeath(prev, 0) } }
            val death = IBinder.DeathRecipient { handler.post { releaseWindowState(ticket) } }
            windowLifetime = lifetime
            windowDeath = death
            runCatching { lifetime.linkToDeath(death, 0) }
                .onSuccess { activeAddress?.let(bleMonitor::onPopupWindowAttached) }
                .onFailure { releaseWindowState(ticket) }
        }

        private fun closeActiveWindow(address: String?, reason: String) {
            val ticket = tickets.forClose(address) ?: return
            Log.i(TAG, "closing native popup reason=$reason created=${windowLifetime != null}")
            // Revoke first: a cold :ui process may not yet have a broadcast receiver.
            releaseWindowState(ticket)
            sendTicketClose(ticket)
        }

        private fun sendTicketClose(ticket: String) {
            val closeIntent = Intent(OppoPodsAction.ACTION_NATIVE_POPUP_CLOSE).apply {
                setPackage(MIUI_BT_PACKAGE)
                putExtra(EXTRA_TICKET_ID, ticket)
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            }
            sendWithIdentity(context, closeIntent)
        }

        private fun sendUiControlBroadcast(action: String, state: NativePopupState, ticket: String) {
            val intent = Intent(action).apply {
                setPackage(MIUI_BT_PACKAGE)
                putExtra(EXTRA_TICKET_ID, ticket)
                putStateExtras(state)
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            }
            sendWithIdentity(context, intent)
        }

        private fun releaseWindowState(ticket: String) {
            val prevAddress = tickets.retire(ticket)?.address ?: return
            windowDeadlineRunnable?.let(handler::removeCallbacks)
            windowDeadlineRunnable = null
            windowDeath?.let { prev -> runCatching { windowLifetime?.unlinkToDeath(prev, 0) } }
            windowDeath = null
            windowLifetime = null
            bleMonitor.onPopupClosedExternally(prevAddress, "window_released")
        }
    }

    private class NativePopupUiBridge(
        private val hook: HookContext,
        private val context: Context,
        private val prefs: SharedPreferences,
        private val symbols: MiuiNativePopupSymbols,
    ) {
        private class ActiveBinding(
            val ticketId: String,
            var state: NativePopupState,
            val device: BluetoothDevice,
            val producer: IBinder,
            val controller: Any,
            val activity: Activity,
            val serviceConnection: ServiceConnection,
        ) {
            var active = true
            var closing = false
            var bound = false
            var callback: Any? = null
            var clickWired = false
            var crossfadeActive = false
            var pendingAnim: PodImageLoader.FrameSequence? = null
            var animDrawable: AnimationDrawable? = null
            lateinit var localBinder: Binder
            lateinit var deathRecipient: IBinder.DeathRecipient
        }

        private val handler = Handler(Looper.getMainLooper())
        private val bindingsByController = IdentityHashMap<Any, ActiveBinding>()
        private val bindingsByActivity = IdentityHashMap<Any, ActiveBinding>()
        private val bindingsByResource = IdentityHashMap<Any, ActiveBinding>()
        private val creatingBinding = ThreadLocal<ActiveBinding?>()
        private val consumedTickets = mutableSetOf<String>()
        private val artworkCache = mutableMapOf<String, CachedArtwork>()
        private var uiReceiverRegistered = false
        private var hooksInstalled = false

        private data class CachedArtwork(
            val stamp: String,
            val buds: Bitmap,
            val box: Bitmap,
        )

        private val uiReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val incoming = intent ?: return
                if (sentFromPackage != MIUI_BT_PACKAGE || sentFromUid != Process.myUid()) return
                when (incoming.action) {
                    OppoPodsAction.ACTION_NATIVE_POPUP_UPDATE -> {
                        val ticket = incoming.getStringExtra(EXTRA_TICKET_ID) ?: return
                        val updated = NativePopupState.fromIntent(incoming) ?: return
                        bindingsByController.values.toList()
                            .filter { it.ticketId == ticket && it.active && !it.closing && !it.activity.isFinishing }
                            .forEach { binding ->
                                binding.state = updated
                                synchronizeModel(binding)
                                publishBattery(binding)
                            }
                    }
                    OppoPodsAction.ACTION_NATIVE_POPUP_CLOSE -> {
                        val ticket = incoming.getStringExtra(EXTRA_TICKET_ID) ?: return
                        bindingsByController.values.toList()
                            .filter { it.ticketId == ticket }
                            .forEach { closeBinding(it, "remote_close") }
                    }
                }
            }
        }

        fun registerIfNeeded() {
            if (uiReceiverRegistered) return
            val filter = IntentFilter().apply {
                addAction(OppoPodsAction.ACTION_NATIVE_POPUP_UPDATE)
                addAction(OppoPodsAction.ACTION_NATIVE_POPUP_CLOSE)
            }
            context.registerReceiver(uiReceiver, filter, Context.RECEIVER_EXPORTED)
            uiReceiverRegistered = true
        }

        fun install() {
            if (hooksInstalled) return
            hooksInstalled = true

            hook.module.hook(symbols.activityCreate).intercept { chain ->
                val controller = requireNotNull(chain.thisObject)
                val activity = symbols.activityContextField.get(controller) as Activity
                if (!activity.intent.hasExtra(EXTRA_TICKET_ID)) {
                    return@intercept chain.proceed()
                }
                val ticketId = activity.intent.getStringExtra(EXTRA_TICKET_ID)
                val authorized = authorizeLaunch(activity)
                if (authorized == null || !consumedTickets.add(authorized.ticketId)) {
                    Log.d(TAG, "ignored inactive or duplicate native popup launch")
                    ticketId?.let { notifyWindowEvent(it, null) }
                    activity.finish()
                    return@intercept null
                }
                val serviceConnection = symbols.serviceConnectionField.get(controller) as ServiceConnection
                val binding = ActiveBinding(
                    ticketId = authorized.ticketId,
                    state = authorized.state,
                    device = authorized.device,
                    producer = authorized.producer,
                    controller = controller,
                    activity = activity,
                    serviceConnection = serviceConnection,
                )
                binding.localBinder = createLocalServiceBinder(binding)
                binding.deathRecipient = IBinder.DeathRecipient {
                    handler.post { closeBinding(binding, "producer_died") }
                }
                bindingsByController[controller] = binding
                bindingsByActivity[activity] = binding
                if (runCatching { authorized.producer.linkToDeath(binding.deathRecipient, 0) }.isFailure) {
                    binding.active = false
                    binding.closing = true
                    bindingsByController.remove(controller)
                    bindingsByActivity.remove(activity)
                    notifyWindowEvent(binding.ticketId, null)
                    activity.finish()
                    return@intercept null
                }

                val prevCreating = creatingBinding.get()
                val originalDynamic = symbols.dynamicResourceFlag.getBoolean(null)
                creatingBinding.set(binding)
                try {
                    symbols.dynamicResourceFlag.setBoolean(null, false)
                    chain.proceed().also {
                        check(!activity.isFinishing) { "MiuiFastConnectActivity finished during creation" }
                        if (binding.animDrawable != null && !symbols.hasRunSuccessAnimationField.getBoolean(controller)) {
                            symbols.canRunSuccessAnimationField.setBoolean(controller, true)
                        }
                        notifyWindowEvent(binding.ticketId, binding.localBinder)
                        Log.i(TAG, "native popup dialog created address=${binding.state.address}")
                    }
                } catch (error: Throwable) {
                    releaseBinding(binding)
                    activity.finish()
                    Log.w(TAG, "native popup dialog init failed", error)
                    null
                } finally {
                    symbols.dynamicResourceFlag.setBoolean(null, originalDynamic)
                    if (prevCreating == null) creatingBinding.remove() else creatingBinding.set(prevCreating)
                }
            }

            hook.hookBefore(
                ContextWrapper::class.java.getMethod(
                    "bindService",
                    Intent::class.java,
                    ServiceConnection::class.java,
                    Int::class.javaPrimitiveType,
                )
            ) {
                val binding = bindingsByActivity[instance] ?: return@hookBefore
                val intent = args[0] as? Intent ?: return@hookBefore
                if (args[1] !== binding.serviceConnection ||
                    intent.component?.className != MiuiNativePopupSymbols.SERVICE_CLASS
                ) {
                    return@hookBefore
                }
                binding.bound = true
                handler.post {
                    if (binding.active && binding.bound) {
                        binding.serviceConnection.onServiceConnected(
                            ComponentName(MIUI_BT_PACKAGE, MiuiNativePopupSymbols.SERVICE_CLASS),
                            binding.localBinder,
                        )
                    }
                }
                result = true
            }

            hook.hookBefore(
                ContextWrapper::class.java.getMethod("unbindService", ServiceConnection::class.java)
            ) {
                val binding = bindingsByActivity[instance] ?: return@hookBefore
                if (args[0] !== binding.serviceConnection || !binding.bound) return@hookBefore
                binding.bound = false
                result = null
            }

            hook.hookBefore(symbols.loadDynamicPicture) {
                val binding = bindingsByController[instance] ?: return@hookBefore
                initializeStaticResources(binding)
                result = true
            }

            hook.hookBefore(symbols.initParameter) {
                bindingsByController[instance]?.let(::synchronizeModel)
            }
            hook.hookAfter(symbols.initParameter) {
                bindingsByController[instance]?.let(::applyEncoArtwork)
            }

            hook.hookBefore(symbols.setConnectSuccessLayout) {
                val binding = bindingsByController[instance] ?: return@hookBefore
                val drawable = binding.animDrawable ?: return@hookBefore
                if (!symbols.hasRunSuccessAnimationField.getBoolean(instance)) {
                    symbols.localResourceField.get(instance)?.let { resource ->
                        if (applyConnectSuccessAnimation(resource, drawable)) {
                            symbols.canRunSuccessAnimationField.setBoolean(instance, true)
                        }
                    }
                }
            }

            hook.hookAfter(symbols.setConnectSuccessLayout) {
                val binding = bindingsByController[instance] ?: return@hookAfter
                if (binding.animDrawable == null) return@hookAfter
                val root = args[0] as? View ?: return@hookAfter
                val animView = NativePopupBatteryLayout.findViewByEntryName(root, "imageViewFindHeadset") as? ImageView
                animView?.let { iv ->
                    if (iv.scaleType != ImageView.ScaleType.FIT_CENTER) {
                        iv.scaleType = ImageView.ScaleType.FIT_CENTER
                    }
                }
                val alphaState = symbols.localResourceField.get(instance)?.let {
                    runCatching { symbols.alphaAnimationStateField.getInt(it) }.getOrNull()
                } ?: 0
                if (alphaState >= 4 || (!binding.crossfadeActive && alphaState == 2)) {
                    binding.crossfadeActive = false
                    resetTransitionViews(root)
                }
            }

            hook.hookAfter(symbols.setAlphaAnimationState) {
                val binding = bindingsByResource[instance] ?: return@hookAfter
                if (binding.animDrawable == null || !binding.active || binding.closing) return@hookAfter
                val state = args[0] as? Int ?: return@hookAfter
                val root = symbols.contentViewField.get(binding.controller) as? View ?: return@hookAfter
                val findLayout = (args[1] as? View)
                    ?: NativePopupBatteryLayout.findViewByEntryName(root, "imageFindHeadsetLayout")
                handleAlphaTransitionState(binding, root, findLayout, state)
            }

            hook.hookAfter(symbols.buildPodsStatus) {
                val binding = creatingBinding.get() ?: return@hookAfter
                if (args[0] != binding.state.address) return@hookAfter
                val info = result ?: return@hookAfter
                applyAirPodsInfo(info, binding.state)
            }

            hook.hookBefore(symbols.getAirPodsState) {
                val binding = bindingsByController[instance] ?: return@hookBefore
                if (binding.active && args[0] == binding.state.address) {
                    result = binding.state.toAirPodsStateArray()
                }
            }

            hook.hookAfter(symbols.batteryLayout.renderMethod) {
                val binding = bindingsByController[instance] ?: return@hookAfter
                if (!binding.active || binding.closing || binding.activity.isFinishing) return@hookAfter
                val root = args[0] as? View ?: return@hookAfter
                if (root !== symbols.contentViewField.get(binding.controller)) return@hookAfter
                runCatching {
                    symbols.batteryLayout.apply(root, binding.state.hasCase)
                }.onFailure {
                    Log.w(TAG, "battery layout adjustment failed", it)
                }
            }

            hook.hookAfter(symbols.contentReady) {
                val binding = bindingsByController[instance] ?: return@hookAfter
                if (!binding.active || binding.closing || binding.activity.isFinishing || binding.clickWired) return@hookAfter
                val view = runCatching { symbols.contentViewField.get(binding.controller) as? View }.getOrNull()
                    ?: return@hookAfter
                val alreadyClickable = view.hasOnClickListeners()
                Log.d(TAG, "contentReady mView=$view alreadyClickable=$alreadyClickable")
                if (alreadyClickable) return@hookAfter
                binding.clickWired = true
                view.isFocusable = true
                view.setOnClickListener {
                    if (!binding.active || binding.closing || binding.activity.isFinishing) return@setOnClickListener
                    if (openOppoPodsControlPanel(binding)) {
                        closeBinding(binding, "opened_oppopods_ui")
                    }
                }
            }

            hook.module.hook(symbols.activityDestroy).intercept { chain ->
                val controller = requireNotNull(chain.thisObject)
                val binding = bindingsByController[controller]
                try {
                    if (binding != null) {
                        chain.proceed()
                    } else {
                        val activity = symbols.activityContextField.get(controller) as? Activity
                        if (activity?.intent?.hasExtra(EXTRA_TICKET_ID) == true) {
                            null
                        } else {
                            chain.proceed()
                        }
                    }
                } finally {
                    binding?.let(::releaseBinding)
                }
            }
        }

        private data class AuthorizedLaunch(
            val ticketId: String,
            val state: NativePopupState,
            val device: BluetoothDevice,
            val producer: IBinder,
        )

        private fun authorizeLaunch(activity: Activity): AuthorizedLaunch? {
            val caller = activity.initialCaller
            if (caller.`package` != MIUI_BT_PACKAGE || caller.uid != Process.myUid()) return null
            val intent = activity.intent
            if (SystemClock.elapsedRealtime() > intent.getLongExtra(EXTRA_DEADLINE, -1L)) return null
            val ticketId = intent.getStringExtra(EXTRA_TICKET_ID)
                ?.takeIf { runCatching { UUID.fromString(it) }.isSuccess }
                ?: return null
            val producer = intent.getBundleExtra(EXTRA_PRODUCER_BUNDLE)
                ?.getBinder(KEY_PRODUCER)
                ?.takeIf { it.isBinderAlive }
                ?: return null
            val state = NativePopupState.fromIntent(intent) ?: return null
            val device = intent.parcelableBluetoothDevice() ?: return null
            if (!device.address.equals(state.address, ignoreCase = true)) return null
            val isConnected = runCatching {
                BluetoothDevice::class.java.getMethod("isConnected").invoke(device) == true
            }.getOrDefault(false)
            if (!isConnected) return null
            // An ACL can stay connected for seconds after the lid has closed.
            if (!isWindowCurrent(producer, ticketId)) {
                Log.i(TAG, "cancelled native popup before creation")
                return null
            }
            return AuthorizedLaunch(ticketId, state, device, producer)
        }

        private fun isWindowCurrent(producer: IBinder, ticket: String): Boolean {
            val request = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                request.writeString(ticket)
                producer.transact(CHECK_WINDOW, request, reply, 0) && reply.readInt() == 1
            } catch (_: RemoteException) {
                false
            } finally {
                request.recycle()
                reply.recycle()
            }
        }

        private fun createLocalServiceBinder(binding: ActiveBinding): Binder {
            val binder = Binder()
            val proxy = Proxy.newProxyInstance(symbols.serviceClass.classLoader, arrayOf(symbols.serviceClass)) { proxyInstance, method, args ->
                when (method.name) {
                    "asBinder" -> binder
                    "equals" -> proxyInstance === args?.get(0)
                    "hashCode" -> System.identityHashCode(proxyInstance)
                    "toString" -> "OppoPods.NativePopupService"
                    "registerForAirPods" -> {
                        if (binding.active) binding.callback = args?.getOrNull(0)
                        null
                    }
                    "unregisterForAirPods" -> {
                        binding.callback = null
                        null
                    }
                    "getDeviceConnectStateForAirPods" -> {
                        val addr = args?.getOrNull(0) as? String
                        if (binding.active && addr.equals(binding.state.address, ignoreCase = true)) 2 else 0
                    }
                    "notifyActivityIsFrontForAirPods" -> {
                        if (args?.getOrNull(0) == false) {
                            handler.post { closeBinding(binding, "backgrounded") }
                        }
                        null
                    }
                    else -> {
                        Log.w(TAG, "unsupported IFastConnectService method=${method.name}")
                        handler.post { closeBinding(binding, "unsupported_call_${method.name}") }
                        throw RemoteException("Unsupported operation: ${method.name}")
                    }
                }
            } as IInterface
            binder.attachInterface(proxy, symbols.serviceClass.name)
            return binder
        }

        private fun initializeStaticResources(binding: ActiveBinding) {
            val controller = binding.controller
            val anim = runCatching {
                PodImageLoader.loadModelAnimation(context, prefs, binding.state.address)
            }.getOrNull()
            binding.pendingAnim = anim
            val record = requireNotNull(symbols.cloudRecordField.get(controller))
            setObjectField(record, "mLayout", 1)
            setObjectField(record, "mTwsHeadset", true)
            setObjectField(record, "mAllowSync", false)
            setObjectField(record, "mDeviceName", binding.state.deviceName)
            setObjectField(record, "mRecordDocument", null)
            val resource = requireNotNull(symbols.localResourceField.get(controller))
            bindingsByResource[resource] = binding
            if (callMethod(resource, "isInit") == true) {
                callMethod(resource, "cleanUp")
            }
            val frameCount = anim?.frames?.size ?: 0
            val intervalMs = anim?.intervalMs ?: 0
            symbols.resourceInit.invoke(
                resource,
                "", "", anim != null,
                0, 0, frameCount, 0,
                0, 0, intervalMs, 0,
                30,
                if (anim != null) CROSSFADE_IN_MS.toInt() else 800,
                false, false,
            )
        }

        private fun synchronizeModel(binding: ActiveBinding) {
            val info = requireNotNull(symbols.airPodsInfoField.get(binding.controller))
            applyAirPodsInfo(info, binding.state)
            callMethod(info, "setWearType", 0)
            val record = requireNotNull(symbols.cloudRecordField.get(binding.controller))
            setObjectField(record, "mTwsHeadset", true)
            setObjectField(record, "mDeviceName", binding.state.deviceName)
        }

        private fun applyAirPodsInfo(info: Any, state: NativePopupState) {
            callMethod(info, "setConnectState", 2)
            callMethod(info, "setLeftBattery", state.leftBattery)
            callMethod(info, "setRightBattery", state.rightBattery)
            callMethod(info, "setBoxBattery", state.caseBattery)
            callMethod(info, "setChargingState", state.chargingMask)
            callMethod(info, "setInEarState", 0)
        }

        @Suppress("UNCHECKED_CAST")
        private fun applyEncoArtwork(binding: ActiveBinding) {
            val artwork = resolveArtwork(binding.state.address) ?: return
            val icons = symbols.headsetIconsField.get(binding.controller) as? Array<Drawable?>
            if (icons != null) {
                icons.indices.forEach { idx ->
                    icons[idx] = BitmapDrawable(binding.activity.resources, artwork.buds)
                }
            }
            symbols.boxIconField.set(binding.controller, BitmapDrawable(binding.activity.resources, artwork.box))
            applyEncoModelAnimation(binding)
        }

        private fun applyEncoModelAnimation(binding: ActiveBinding) {
            val anim = binding.pendingAnim
            binding.pendingAnim = null
            val controller = binding.controller
            val resource = symbols.localResourceField.get(controller) ?: return
            val animField = symbols.animConnectSuccessField?.takeIf { it.declaringClass.isInstance(resource) }
            if (anim == null || anim.frames.size < 2 || animField == null) {
                symbols.canRunSuccessAnimationField.setBoolean(controller, false)
                symbols.hasRunSuccessAnimationField.setBoolean(controller, false)
                binding.animDrawable = null
                return
            }
            val drawable = AnimationDrawable().apply {
                isOneShot = true
                anim.frames.forEach { frame ->
                    addFrame(BitmapDrawable(binding.activity.resources, frame), anim.intervalMs)
                }
            }
            applyConnectSuccessAnimation(resource, drawable)
            symbols.canRunSuccessAnimationField.setBoolean(controller, true)
            symbols.hasRunSuccessAnimationField.setBoolean(controller, false)
            binding.animDrawable = drawable
            Log.i(TAG, "loaded 3D frame sequence frames=${anim.frames.size} interval=${anim.intervalMs}ms address=${binding.state.address}")
        }

        /** 兼容 HyperOS 4.0.5.0 子类字段拆分与非动画资源子类，安全写入连接成功帧动画。 */
        private fun applyConnectSuccessAnimation(resource: Any, drawable: AnimationDrawable?): Boolean {
            val animField = symbols.animConnectSuccessField?.takeIf { it.declaringClass.isInstance(resource) }
                ?: return false
            val lockField = symbols.animConnectSuccessLockField?.takeIf { it.declaringClass.isInstance(resource) }
            val lock = lockField?.get(resource) ?: resource
            synchronized(lock) {
                animField.set(resource, drawable)
                if (drawable != null) {
                    symbols.isExsitTwoAnimationField.setBoolean(resource, false)
                }
            }
            return true
        }

        private fun resolveArtwork(address: String): CachedArtwork? {
            val normalized = address.uppercase(Locale.ROOT)
            val earphone = runCatching { PodImagePrefs.find(prefs, address) }.getOrNull()
            val stamp = buildArtworkCacheStamp(normalized, earphone)
            artworkCache[normalized]?.takeIf { it.stamp == stamp }?.let { return it }
            val leftRaw = PodImageLoader.loadIslandLeftBitmap(context, prefs, address)
            val rightRaw = PodImageLoader.loadIslandRightBitmap(context, prefs, address)
            val boxRaw = PodImageLoader.loadBoxBitmap(context, prefs, address)
                ?: decodeModuleFallback("img_box", R.drawable.img_box)
                ?: return null
            val budsComposite = composeBudsPairBitmap(leftRaw, rightRaw) ?: scaleDown(boxRaw, MAX_ARTWORK_DIM)
            val scaledBox = scaleDown(boxRaw, MAX_ARTWORK_DIM)
            return CachedArtwork(stamp, budsComposite, scaledBox).also {
                if (artworkCache.size > 6 && !artworkCache.containsKey(normalized)) artworkCache.clear()
                artworkCache[normalized] = it
            }
        }

        private fun decodeModuleFallback(entryName: String, fallbackResId: Int): Bitmap? = runCatching {
            val moduleCtx = context.createPackageContext(OPPOPODS_PACKAGE, Context.CONTEXT_IGNORE_SECURITY)
            val resolvedId = HookResourceResolver.getDrawableId(moduleCtx, entryName, fallbackResId)
            android.graphics.BitmapFactory.decodeResource(moduleCtx.resources, resolvedId)
        }.getOrNull()

        private fun composeBudsPairBitmap(left: Bitmap?, right: Bitmap?): Bitmap? {
            val l = left?.let { scaleDown(it, MAX_BUD_HEIGHT) }
            val r = right?.let { scaleDown(it, MAX_BUD_HEIGHT) }
            if (l == null && r == null) return null
            if (l != null && r == null) return l
            if (r != null && l == null) return r
            check(l != null && r != null)
            val targetH = max(l.height, r.height)
            val gap = (targetH * 0.14f).roundToInt().coerceAtLeast(12)
            val padX = (targetH * 0.12f).roundToInt().coerceAtLeast(10)
            val canvasWidth = l.width + r.width + gap + padX * 2
            val out = Bitmap.createBitmap(canvasWidth, targetH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(l, padX.toFloat(), (targetH - l.height) / 2f, paint)
            canvas.drawBitmap(r, (padX + l.width + gap).toFloat(), (targetH - r.height) / 2f, paint)
            return out
        }

        private fun scaleDown(bitmap: Bitmap, maxDim: Int): Bitmap {
            val maxSide = max(bitmap.width, bitmap.height)
            if (maxSide <= maxDim || maxSide <= 0) return bitmap
            val ratio = maxDim.toFloat() / maxSide.toFloat()
            val w = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
            val h = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(bitmap, w, h, true)
        }

        private fun publishBattery(binding: ActiveBinding) {
            val callback = binding.callback ?: return
            val state = binding.state
            runCatching {
                symbols.updateBatteryCallbackMethod.invoke(
                    callback,
                    state.address,
                    true,
                    state.chargingMask,
                    state.leftBattery,
                    state.rightBattery,
                    state.caseBattery,
                )
            }.onFailure { error ->
                Log.w(TAG, "live native battery update failed", error)
                closeBinding(binding, "update_failed")
            }
        }

        private fun openOppoPodsControlPanel(binding: ActiveBinding): Boolean {
            return runCatching {
                val intent = Intent("chen.action.oppopods.show_pods_ui").apply {
                    setClassName(OPPOPODS_PACKAGE, "$OPPOPODS_PACKAGE.PopupActivity")
                    putExtra("android.bluetooth.device.extra.DEVICE", binding.device)
                    putExtra("bluetoothaddress", binding.state.address)
                    putExtra("device_name", binding.state.deviceName)
                    binding.state.productId?.let { putExtra("product_id", it) }
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                binding.activity.startActivity(intent)
                true
            }.onFailure {
                Log.w(TAG, "failed to launch OppoPods PopupActivity from native dialog", it)
            }.getOrDefault(false)
        }

        private fun closeBinding(binding: ActiveBinding, reason: String) {
            if (!binding.active || binding.closing || binding.activity.isFinishing) return
            binding.closing = true
            Log.d(TAG, "closing native dialog reason=$reason address=${binding.state.address}")
            val closedViaCallback = binding.callback?.let { callback ->
                runCatching {
                    symbols.closeDialogCallbackMethod.invoke(callback, binding.state.address)
                }.isSuccess
            } == true
            if (!closedViaCallback) {
                binding.activity.finish()
            } else {
                // Some native callbacks return before their dialog is ready to dismiss.
                handler.postDelayed({
                    if (binding.active && binding.closing && !binding.activity.isFinishing &&
                        bindingsByActivity[binding.activity] === binding
                    ) {
                        Log.i(TAG, "finishing native popup after close timeout")
                        binding.activity.finish()
                    }
                }, CLOSE_GRACE_MS)
            }
        }

        private fun releaseBinding(binding: ActiveBinding) {
            if (!binding.active) return
            binding.active = false
            binding.closing = true
            binding.bound = false
            binding.crossfadeActive = false
            binding.callback = null
            binding.pendingAnim = null
            runCatching { binding.animDrawable?.stop() }
            binding.animDrawable = null
            runCatching {
                val resource = symbols.localResourceField.get(binding.controller)
                if (resource != null) {
                    bindingsByResource.remove(resource)
                    applyConnectSuccessAnimation(resource, null)
                }
            }
            runCatching {
                val root = symbols.contentViewField.get(binding.controller) as? View
                if (root != null) {
                    resetTransitionViews(root)
                    val animView = NativePopupBatteryLayout.findViewByEntryName(root, "imageViewFindHeadset") as? ImageView
                    animView?.setImageDrawable(null)
                }
            }
            bindingsByController.remove(binding.controller)
            bindingsByActivity.remove(binding.activity)
            runCatching { binding.producer.unlinkToDeath(binding.deathRecipient, 0) }
            notifyWindowEvent(binding.ticketId, null)
        }

        private fun handleAlphaTransitionState(
            binding: ActiveBinding,
            root: View,
            findLayout: View?,
            state: Int,
        ) {
            when (state) {
                1 -> {
                    binding.crossfadeActive = false
                    findLayout?.apply {
                        clearAnimation()
                        animate().cancel()
                        alpha = 0f
                        animate()
                            .alpha(1f)
                            .setDuration(ENTRANCE_FADE_MS)
                            .setInterpolator(DecelerateInterpolator())
                            .start()
                    }
                    NativePopupBatteryLayout.findViewByEntryName(root, "groupConnectSuccess")?.apply {
                        animate().cancel()
                        alpha = 0f
                    }
                }
                3 -> {
                    binding.crossfadeActive = true
                    findLayout?.apply {
                        clearAnimation()
                        animate().cancel()
                        if (width > 0 && height > 0) {
                            pivotX = width * 0.5f
                            pivotY = height * 0.5f
                        }
                        animate()
                            .alpha(0f)
                            .scaleX(0.94f)
                            .scaleY(0.94f)
                            .setDuration(CROSSFADE_OUT_MS)
                            .setInterpolator(AccelerateDecelerateInterpolator())
                            .start()
                    }
                    runCatching { symbols.batteryLayout.apply(root, binding.state.hasCase) }
                    val enterInterpolator = DecelerateInterpolator(1.5f)
                    val slidePx = dpToPx(root, 18f)
                    val risePx = dpToPx(root, 8f)
                    NativePopupBatteryLayout.findViewByEntryName(root, "groupConnectSuccess")?.apply {
                        animate().cancel()
                        visibility = View.VISIBLE
                        if (width > 0 && height > 0) {
                            pivotX = width * 0.5f
                            pivotY = height * 0.5f
                        }
                        alpha = 0f
                        translationY = risePx
                        scaleX = 0.96f
                        scaleY = 0.96f
                        animate()
                            .alpha(1f)
                            .translationY(0f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(CROSSFADE_IN_MS)
                            .setInterpolator(enterInterpolator)
                            .start()
                    }
                    NativePopupBatteryLayout.findViewByEntryName(root, "imageViewHeadsetLayout")?.apply {
                        animate().cancel()
                        translationX = slidePx
                        animate()
                            .translationX(0f)
                            .setDuration(CROSSFADE_IN_MS)
                            .setInterpolator(enterInterpolator)
                            .start()
                    }
                    NativePopupBatteryLayout.findViewByEntryName(root, "imageViewBoxLayout")
                        ?.takeIf { binding.state.hasCase }
                        ?.apply {
                            animate().cancel()
                            translationX = -slidePx
                            animate()
                                .translationX(0f)
                                .setDuration(CROSSFADE_IN_MS)
                                .setInterpolator(enterInterpolator)
                                .start()
                        }
                }
                else -> {
                    binding.crossfadeActive = false
                    findLayout?.apply {
                        clearAnimation()
                        animate().cancel()
                        visibility = View.GONE
                    }
                    resetTransitionViews(root)
                }
            }
        }

        private fun resetTransitionViews(root: View) {
            for (name in TRANSITION_VIEW_NAMES) {
                NativePopupBatteryLayout.findViewByEntryName(root, name)?.apply {
                    clearAnimation()
                    animate().cancel()
                    if (name == "imageFindHeadsetLayout" && visibility == View.VISIBLE) {
                        visibility = View.GONE
                    }
                    alpha = 1f
                    translationX = 0f
                    translationY = 0f
                    scaleX = 1f
                    scaleY = 1f
                }
            }
        }

        private fun dpToPx(view: View, dp: Float): Float =
            dp * view.resources.displayMetrics.density

        private fun notifyWindowEvent(ticketId: String, lifetime: IBinder?) {
            val intent = Intent(ACTION_INTERNAL_WINDOW_EVENT).apply {
                setPackage(MIUI_BT_PACKAGE)
                putExtra(EXTRA_TICKET_ID, ticketId)
                putExtras(Bundle().apply { putBinder(KEY_LIFETIME, lifetime) })
            }
            sendWithIdentity(context, intent)
        }
    }

    companion object {
        private const val TAG = "OppoPods-NativePopup"
        private const val OPPOPODS_PACKAGE = "moe.chenxy.oppopods"
        private const val ANDROID_BT_PACKAGE = "com.android.bluetooth"
        private const val MIUI_BT_PACKAGE = "com.xiaomi.bluetooth"

        private const val ACTION_INTERNAL_WINDOW_EVENT = "chen.action.oppopods.internal_native_window"
        private const val EXTRA_TICKET_ID = "oppopods_native_ticket"
        private const val EXTRA_DEADLINE = "oppopods_native_deadline"
        private const val EXTRA_PRODUCER_BUNDLE = "oppopods_native_producer_bundle"
        private const val CHECK_WINDOW = IBinder.FIRST_CALL_TRANSACTION
        private const val CLOSE_GRACE_MS = 600L
        private const val KEY_PRODUCER = "producer"
        private const val KEY_LIFETIME = "lifetime"
        private const val REQUEST_FRESHNESS_MS = 15_000L
        private const val LAUNCH_DEADLINE_MS = 5_000L
        private const val MAX_ARTWORK_DIM = 640
        private const val MAX_BUD_HEIGHT = 480
        private const val ENTRANCE_FADE_MS = 240L
        private const val CROSSFADE_OUT_MS = 360L
        private const val CROSSFADE_IN_MS = 380L
        private val TRANSITION_VIEW_NAMES = arrayOf(
            "imageFindHeadsetLayout",
            "groupConnectSuccess",
            "imageViewHeadsetLayout",
            "imageViewBoxLayout",
        )

        private fun sendWithIdentity(context: Context, intent: Intent) {
            context.sendBroadcast(
                intent,
                null,
                BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle(),
            )
        }

        private fun Intent.parcelableBluetoothDevice(): BluetoothDevice? =
            runCatching {
                getParcelableExtra("android.bluetooth.device.extra.DEVICE", BluetoothDevice::class.java)
                    ?: getParcelableExtra("device", BluetoothDevice::class.java)
            }.getOrNull()

        internal fun buildArtworkCacheStamp(address: String, earphone: EarphonePref?): String {
            fun fileMeta(path: String?): String {
                val clean = path?.takeIf { it.isNotBlank() } ?: return "none"
                val file = File(clean)
                val lm = runCatching { file.lastModified() }.getOrDefault(0L)
                val len = runCatching { file.length() }.getOrDefault(0L)
                return "$clean:$lm:$len"
            }
            val normalized = address.trim().uppercase(Locale.ROOT)
            val animVersion = earphone?.modelArtwork?.animVersion ?: 0
            return listOf(
                normalized,
                fileMeta(earphone?.boxImagePath),
                fileMeta(earphone?.leftImagePath),
                fileMeta(earphone?.rightImagePath),
                fileMeta(earphone?.modelArtwork?.path),
                fileMeta(earphone?.modelArtwork?.animPath),
                animVersion.toString(),
            ).joinToString("|")
        }

        private fun Intent.putStateExtras(state: NativePopupState) {
            putExtra("address", state.address)
            putExtra("device_name", state.deviceName)
            state.productId?.let { putExtra("product_id", it) }
            putExtra("left_battery", state.leftBattery.coerceAtLeast(0))
            putExtra("left_charging", state.leftCharging)
            putExtra("left_connected", state.leftBattery >= 0)
            putExtra("right_battery", state.rightBattery.coerceAtLeast(0))
            putExtra("right_charging", state.rightCharging)
            putExtra("right_connected", state.rightBattery >= 0)
            putExtra("case_battery", state.caseBattery.coerceAtLeast(0))
            putExtra("case_charging", state.caseCharging)
            putExtra("case_connected", state.caseBattery >= 0)
        }
    }
}

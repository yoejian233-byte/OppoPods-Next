package moe.chenxy.oppopods.hook

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.utils.FocusIslandUtil
import moe.chenxy.oppopods.utils.SystemApisUtils
import moe.chenxy.oppopods.utils.SystemApisUtils.cancelAsUser
import moe.chenxy.oppopods.utils.miuiStrongToast.MiuiStrongToastUtil
import moe.chenxy.oppopods.utils.miuiStrongToast.data.BatteryParams
import moe.chenxy.oppopods.utils.miuiStrongToast.data.OppoPodsAction

@SuppressLint("MissingPermission")
object MiBluetoothToastHook : HookContext() {
    private val lastOfficialIslandShapes = ConcurrentHashMap<String, Triple<Boolean, Boolean, Boolean>>()
    private var notificationReceiverRegistered = false

    override fun onHook() {
        // 保留广播接收器与通知监听注册：仅负责灵动岛/官方强提示，不再向通知栏发送焦点通知

        fun cancelNotification(bluetoothDevice: BluetoothDevice, context: Context) {
            try {
                val address = bluetoothDevice.address
                if (!address.isNullOrEmpty()) {
                    val notificationManager = context.getSystemService("notification") as NotificationManager
                    notificationManager.cancelAsUser("BTHeadset$address", 10003, SystemApisUtils.getUserAllUserHandle())
                }
            } catch (e: Exception) {
                Log.e("OppoPods", "Failed to cancel Pod Notification!", e)
            }
        }

        fun registerNotificationReceiver(context: Context) {
            if (notificationReceiverRegistered) return
            val broadcastReceiver = object : BroadcastReceiver() {
                override fun onReceive(p0: Context?, p1: Intent?) {
                    when (p1?.action) {
                        "chen.action.oppopods.sendstrongtoast" -> {
                            val batteryParams = p1.getParcelableExtra("batteryParams", BatteryParams::class.java) ?: return
                            val address = p1.getStringExtra("address").orEmpty()
                            val mac = normalizeMac(address)
                            when (ConfigManager.islandMode()) {
                                ConfigManager.ISLAND_MODE_MODULE -> {
                                    FocusIslandUtil.showBatteryIsland(context, prefs, batteryParams, address)
                                }
                                ConfigManager.ISLAND_MODE_OFFICIAL -> {
                                    MiuiStrongToastUtil.showOfficialConnectToast(context, batteryParams)
                                    if (mac != null) {
                                        lastOfficialIslandShapes[mac] = batteryShape(batteryParams)
                                    }
                                }
                            }
                        }
                        "chen.action.oppopods.updatepodsnotification" -> {
                            val batteryParams = p1.getParcelableExtra("batteryParams", BatteryParams::class.java)
                            val device = p1.getParcelableExtra("device", BluetoothDevice::class.java)
                            // 顺手清理可能残留的旧版焦点通知，确保通知栏干净
                            device?.let { cancelNotification(it, context) }
                            val mac = normalizeMac(device?.address)
                            if (batteryParams != null && ConfigManager.islandMode() == ConfigManager.ISLAND_MODE_OFFICIAL) {
                                val shape = batteryShape(batteryParams)
                                val prevShape = mac?.let { lastOfficialIslandShapes[it] }
                                if (prevShape == null || shape != prevShape) {
                                    MiuiStrongToastUtil.showOfficialConnectToast(context, batteryParams)
                                }
                                if (mac != null) {
                                    lastOfficialIslandShapes[mac] = shape
                                }
                            }
                        }
                        OppoPodsAction.ACTION_CONFIG_CHANGED -> {
                            ConfigManager.refreshFromPrefs(prefs)
                        }
                        "chen.action.oppopods.cancelpodsnotification" -> {
                            val device = p1.getParcelableExtra("device", BluetoothDevice::class.java) ?: return
                            cancelNotification(device, context)
                            normalizeMac(device.address)?.let { mac ->
                                lastOfficialIslandShapes.remove(mac)
                            }
                            MiuiStrongToastUtil.hideOfficialToast(context)
                        }
                        OppoPodsAction.ACTION_PODS_DISCONNECTED -> {
                            val mac = normalizeMac(p1.getStringExtra("address")) ?: return
                            lastOfficialIslandShapes.remove(mac)
                        }
                    }
                }
            }

            val intentFilter = IntentFilter("chen.action.oppopods.sendstrongtoast").apply {
                addAction("chen.action.oppopods.updatepodsnotification")
                addAction("chen.action.oppopods.cancelpodsnotification")
                addAction(OppoPodsAction.ACTION_CONFIG_CHANGED)
                addAction(OppoPodsAction.ACTION_PODS_DISCONNECTED)
            }
            context.registerReceiver(broadcastReceiver, intentFilter, Context.RECEIVER_EXPORTED)
            notificationReceiverRegistered = true
            context.sendBroadcast(Intent(OppoPodsAction.ACTION_REFRESH_STATUS).apply {
                setPackage("com.android.bluetooth")
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            })
        }

        fun hookNotificationConstructor(vararg parameterTypes: Class<*>) {
            runCatching {
                hookConstructorAfter(
                    findConstructor(
                        "com.android.bluetooth.ble.app.MiuiBluetoothNotification",
                        *parameterTypes,
                    )
                ) {
                    val context = args.filterIsInstance<Context>().firstOrNull()
                        ?: runCatching { getObjectField(instance, "mContext") as? Context }.getOrNull()
                        ?: return@hookConstructorAfter
                    registerNotificationReceiver(context)
                }
            }.onFailure {
                Log.d("OppoPods", "MiuiBluetoothNotification constructor unavailable: ${parameterTypes.joinToString { type -> type.name }}")
            }
        }

        hookNotificationConstructor(Context::class.java, Looper::class.java)
        runCatching {
            hookNotificationConstructor(
                Looper::class.java,
                findClass("com.android.bluetooth.ble.app.headset.BluetoothHeadsetService"),
            )
        }
    }

    internal fun normalizeMac(address: String?): String? =
        address?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }

    internal fun batteryShape(battery: BatteryParams): Triple<Boolean, Boolean, Boolean> = Triple(
        battery.left?.isConnected == true,
        battery.right?.isConnected == true,
        battery.case?.isConnected == true,
    )
}

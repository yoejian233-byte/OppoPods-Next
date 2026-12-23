package moe.chenxy.oppopods.hook.milink

import android.bluetooth.BluetoothDevice
import android.os.Bundle
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.hook.Log
import moe.chenxy.oppopods.hook.callMethod
import moe.chenxy.oppopods.hook.getObjectField
import moe.chenxy.oppopods.hook.setObjectField

internal class MiLinkSpatialAudioHook(private val hook: MiLinkServiceHook) {
    fun hookMxBluetoothRuntime(classes: List<String>) {
        classes.forEach { className ->
            hook.hookBluetoothDeviceResult(className, "getSpatialMode") { device ->
                hook.miLinkSpatialMode(device.address, hook.deviceNameOf(device))
            }
            hookSpatialCommand(className, "setSpatialMode")
        }
    }

    fun hookHeadsetRuntimeDisplay() {
        hook.hookBluetoothDeviceResult("com.miui.headset.runtime.AncBatteryController", "getMiAudioEffect") { device ->
            hook.miLinkSpatialMode(device.address, hook.deviceNameOf(device))
        }
        hookSpatialStateBlock()
        hookDeviceSpatialTypeModel()
        hookSpatialCallbacks()
        hookProfileSpatialEffect()
        hookProfileAudioEffectState()
        hook.hookHeadsetInfoNoArg("getAudioEffectState") { address ->
            hook.miLinkAudioEffectState(address)
        }
        hook.hookHeadsetInfoNoArg("component10") { address ->
            hook.miLinkAudioEffectState(address)
        }
    }

    fun hookCirculateHeadsetServiceInfo() {
        runCatching {
            hook.hookAfter(
                hook.findMethod(
                    "com.miui.circulate.api.service.CirculateServiceInfo",
                    "setHeadsetId",
                    String::class.java,
                    Int::class.javaPrimitiveType!!,
                )
            ) {
                val headsetId = args[0] as? String ?: return@hookAfter
                val address = getObjectField(instance, "deviceId") as? String ?: return@hookAfter
                if (!hook.isOppoAddress(address) && headsetId != hook.fakeDeviceId()) return@hookAfter
                if (hook.spatialAudioPanelEnabled(address)) return@hookAfter
                val serviceProperties = getObjectField(instance, "serviceProperties")
                val bundle = callMethod(serviceProperties, "getAll") as? Bundle ?: return@hookAfter
                bundle.putInt("headset_switch_state", 0)
            }
        }.onFailure { Log.w(MiLinkServiceHook.TAG, "hook CirculateServiceInfo.setHeadsetId skipped", it) }
    }

    private fun hookSpatialCommand(className: String, methodName: String) {
        runCatching {
            hook.hookBefore(hook.findMethod(className, methodName, BluetoothDevice::class.java, Int::class.javaPrimitiveType!!)) {
                val device = args[0] as? BluetoothDevice ?: return@hookBefore
                if (!hook.isOppoPod(device)) return@hookBefore
                hook.cacheRuntimeOwner(className, instance)
                hook.captureRuntimeContext(instance)
                val deviceName = hook.deviceNameOf(device)
                if (!hook.spatialAudioPanelEnabled(device.address, deviceName)) {
                    this.result = 0
                    return@hookBefore
                }
                val miLinkMode = args[1] as? Int ?: return@hookBefore
                val mode = hook.normalizeSpatialMode(hook.oppoSpatialFromMiLink(miLinkMode), device.address, deviceName)
                hook.updateSpatialAudioMode(device.address, mode, deviceName)
                hook.sendOppoSpatialAudio(mode, device.address)
                hook.sendSpatialChanged(mode, device.address)
                hook.notifySpatialUiChanged(instance, device, mode)
                this.result = 1
            }
        }.onFailure { Log.w(MiLinkServiceHook.TAG, "hook $className.$methodName spatial command skipped", it) }
    }

    private fun hookSpatialStateBlock() {
        runCatching {
            hook.hookBefore(
                hook.findMethod(
                    "com.miui.headset.runtime.AncBatteryController",
                    "setMiAudioEffect",
                    BluetoothDevice::class.java,
                    Int::class.javaPrimitiveType!!,
                )
            ) {
                val device = args[0] as? BluetoothDevice ?: return@hookBefore
                if (!hook.isOppoPod(device)) return@hookBefore
                hook.lastAncBatteryController = instance
                hook.captureRuntimeContext(instance)
                val deviceName = hook.deviceNameOf(device)
                if (!hook.spatialAudioPanelEnabled(device.address, deviceName)) {
                    this.result = null
                    return@hookBefore
                }
                val rawMode = hook.oppoSpatialFromMiLink(args[1] as? Int ?: return@hookBefore)
                val mode = hook.normalizeSpatialMode(rawMode, device.address, deviceName)
                hook.updateSpatialAudioMode(device.address, mode, deviceName)
                hook.sendOppoSpatialAudio(mode, device.address)
                hook.sendSpatialChanged(mode, device.address)
                hook.notifySpatialUiChanged(instance, device, mode)
                this.result = null
            }
        }.onFailure { Log.w(MiLinkServiceHook.TAG, "hook AncBatteryController.setMiAudioEffect skipped", it) }

        runCatching {
            hook.hookBefore(
                hook.findMethod(
                    "com.miui.headset.runtime.AncBatteryController",
                    "setHeadTracking",
                    BluetoothDevice::class.java,
                )
            ) {
                val device = args[0] as? BluetoothDevice ?: return@hookBefore
                if (!hook.isOppoPod(device)) return@hookBefore
                hook.lastAncBatteryController = instance
                hook.captureRuntimeContext(instance)
                val deviceName = hook.deviceNameOf(device)
                if (!hook.spatialAudioPanelEnabled(device.address, deviceName)) {
                    this.result = 0
                    return@hookBefore
                }
                val mode = hook.normalizeSpatialMode(ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING, device.address, deviceName)
                if (mode != ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING) {
                    this.result = 0
                    return@hookBefore
                }
                hook.updateSpatialAudioMode(device.address, mode, deviceName)
                hook.sendOppoSpatialAudio(mode, device.address)
                hook.sendSpatialChanged(mode, device.address)
                hook.notifySpatialUiChanged(instance, device, mode)
                this.result = 100
            }
        }.onFailure { Log.w(MiLinkServiceHook.TAG, "hook AncBatteryController.setHeadTracking skipped", it) }
    }

    private fun hookDeviceSpatialTypeModel() {
        runCatching {
            hook.hookAfter(hook.findMethodByParamCount("com.miui.headset.runtime.AncBatteryModel", "getDeviceSpatialType", 0)) {
                val device = hook.ancBatteryModelDevice(instance) ?: return@hookAfter
                if (!hook.isOppoPod(device)) return@hookAfter
                this.result = hook.miLinkDeviceSpatialType(device.address, hook.deviceNameOf(device))
            }
        }.onFailure { Log.w(MiLinkServiceHook.TAG, "hook AncBatteryModel.getDeviceSpatialType skipped", it) }

        runCatching {
            hook.hookAfter(hook.findMethod("com.miui.headset.runtime.AncBatteryModel", "setDeviceSpatialType", Int::class.javaPrimitiveType!!)) {
                val device = hook.ancBatteryModelDevice(instance) ?: return@hookAfter
                if (!hook.isOppoPod(device)) return@hookAfter
                setObjectField(
                    instance,
                    "deviceSpatialType",
                    hook.miLinkDeviceSpatialType(device.address, hook.deviceNameOf(device)),
                )
            }
        }.onFailure { Log.w(MiLinkServiceHook.TAG, "hook AncBatteryModel.setDeviceSpatialType skipped", it) }
    }

    private fun hookSpatialCallbacks() {
        runCatching {
            hook.hookBefore(
                hook.findMethod(
                    "com.miui.headset.runtime.AncBatteryController\$mmaCallback\$1",
                    "onDeviceSpatialType",
                    BluetoothDevice::class.java,
                    Int::class.javaPrimitiveType!!,
                )
            ) {
                val device = args[0] as? BluetoothDevice ?: return@hookBefore
                if (!hook.isOppoPod(device)) return@hookBefore
                val mode = hook.currentSpatialAudioModeFor(device.address, hook.deviceNameOf(device))
                hook.notifySpatialUiChanged(instance, device, mode)
                this.result = null
            }
        }.onFailure { Log.w(MiLinkServiceHook.TAG, "hook mmaCallback.onDeviceSpatialType skipped", it) }

        runCatching {
            hook.hookBefore(
                hook.findMethod(
                    "com.miui.headset.runtime.AncBatteryController\$mmaCallback\$1",
                    "onReportSpatialState",
                    BluetoothDevice::class.java,
                    Int::class.javaPrimitiveType!!,
                )
            ) {
                val device = args[0] as? BluetoothDevice ?: return@hookBefore
                if (!hook.isOppoPod(device)) return@hookBefore
                val mode = hook.currentSpatialAudioModeFor(device.address, hook.deviceNameOf(device))
                hook.notifySpatialUiChanged(instance, device, mode)
                this.result = null
            }
        }.onFailure { Log.w(MiLinkServiceHook.TAG, "hook mmaCallback.onReportSpatialState skipped", it) }
    }

    private fun hookProfileSpatialEffect() {
        runCatching {
            hook.hookAfter(hook.findMethod("com.miui.headset.runtime.ProfileContext", "getAudioSpatialEffectState", BluetoothDevice::class.java)) {
                val device = args[0] as? BluetoothDevice ?: return@hookAfter
                if (!hook.isOppoPod(device)) return@hookAfter
                hook.lastProfileContext = instance
                hook.captureRuntimeContext(instance)
                this.result = hook.miLinkSpatialMode(device.address, hook.deviceNameOf(device))
            }
        }.onFailure { Log.w(MiLinkServiceHook.TAG, "hook ProfileContext.getAudioSpatialEffectState skipped", it) }
    }

    private fun hookProfileAudioEffectState() {
        runCatching {
            hook.hookBefore(
                hook.findMethod(
                    "com.miui.headset.runtime.ProfileContext",
                    "setAudioEffectState",
                    BluetoothDevice::class.java,
                    String::class.java,
                    Int::class.javaPrimitiveType!!,
                )
            ) {
                val device = args[0] as? BluetoothDevice ?: return@hookBefore
                if (!hook.isOppoPod(device)) return@hookBefore
                hook.lastProfileContext = instance
                hook.captureRuntimeContext(instance)
                val deviceName = hook.deviceNameOf(device)
                if (!hook.spatialAudioPanelEnabled(device.address, deviceName)) {
                    this.result = null
                    return@hookBefore
                }
                val state = args[2] as? Int ?: return@hookBefore
                val mode = hook.normalizeSpatialMode(state, device.address, deviceName)
                hook.updateSpatialAudioMode(device.address, mode, deviceName)
                hook.sendOppoSpatialAudio(mode, device.address)
                hook.sendSpatialChanged(mode, device.address)
                hook.notifySpatialUiChanged(instance, device, mode)
                this.result = null
            }
        }.onFailure { Log.w(MiLinkServiceHook.TAG, "hook ProfileContext.setAudioEffectState skipped", it) }
    }
}

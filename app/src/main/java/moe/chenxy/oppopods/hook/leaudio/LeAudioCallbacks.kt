package moe.chenxy.oppopods.hook.leaudio

import android.bluetooth.BluetoothDevice
import moe.chenxy.oppopods.hook.HyperCompatibility
import java.lang.reflect.Method

/** Choose one verified overload per callback, even on backported Bluetooth packages. */
internal object LeAudioCallbacks {
    private val int = Integer.TYPE
    private val bool = java.lang.Boolean.TYPE
    private val device = BluetoothDevice::class.java

    fun resolve(owner: Class<*>, name: String): Method {
        val signatures = when (name) {
            "disconnectAllEnabledProfiles" -> listOf(listOf(device, int), listOf(device))
            "aclStateChangeCallback" -> listOf(7, 6).map { count ->
                List(count) { if (it == 1) ByteArray::class.java else int }
            }
            "handleVolumeControlChanged" -> listOf(
                listOf(device, int, int, int, bool, bool), listOf(device, int, int, bool, bool)
            )
            else -> throw NoSuchMethodException(name)
        }
        val result = if (name == "disconnectAllEnabledProfiles") int else Void.TYPE
        for (types in signatures) {
            try {
                return HyperCompatibility.exactInstance(owner, name, result, *types.toTypedArray())
            } catch (_: NoSuchMethodException) {
                // Try the earlier layout only when this overload is absent.
            }
        }
        throw NoSuchMethodException(name)
    }

    fun leConnected(args: List<Any?>): Boolean? {
        // In the six-argument layout slot 4 is the HCI reason, not the state.
        val index = when (args.size) { 6 -> 2; 7 -> 4; else -> return null }
        if (args[0] != 0 || (args[1] as? ByteArray)?.size != 6 || args[3] != 2) return null
        return when (args[index]) { 0 -> true; 1 -> false; else -> null }
    }

    fun autonomous(args: List<Any?>) = args.size in 5..6 && args.last() == true
}

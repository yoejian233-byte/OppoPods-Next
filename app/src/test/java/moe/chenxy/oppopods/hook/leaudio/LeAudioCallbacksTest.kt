package moe.chenxy.oppopods.hook.leaudio

import android.bluetooth.BluetoothDevice
import org.junit.Assert.*
import org.junit.Test

@Suppress("UNUSED_PARAMETER")
class LeAudioCallbacksTest {
    private class Older {
        fun disconnectAllEnabledProfiles(d: BluetoothDevice) = 0
        fun aclStateChangeCallback(s: Int, a: ByteArray, state: Int, t: Int, reason: Int, h: Int) = Unit
        fun handleVolumeControlChanged(d: BluetoothDevice, group: Int, v: Int, m: Boolean, auto: Boolean) = Unit
    }

    private class Newer {
        fun disconnectAllEnabledProfiles(d: BluetoothDevice) = 0
        fun disconnectAllEnabledProfiles(d: BluetoothDevice, reason: Int) = 0
        fun aclStateChangeCallback(s: Int, a: ByteArray, kind: Int, t: Int, state: Int, reason: Int, h: Int) = Unit
        fun handleVolumeControlChanged(d: BluetoothDevice, group: Int, v: Int, c: Int, m: Boolean, auto: Boolean) = Unit
    }

    private class Unsupported {
        fun disconnectAllEnabledProfiles(d: BluetoothDevice) = false
        fun aclStateChangeCallback(s: Int, a: String, state: Int, t: Int, reason: Int, h: Int) = Unit
        companion object {
            @JvmStatic fun handleVolumeControlChanged(d: BluetoothDevice, group: Int, v: Int, m: Boolean, auto: Boolean) = Unit
        }
    }

    private val methods = listOf("disconnectAllEnabledProfiles", "aclStateChangeCallback", "handleVolumeControlChanged")

    @Test fun exactOverloadsHaveDeterministicPriority() {
        assertEquals(listOf(1, 6, 5), methods.map { LeAudioCallbacks.resolve(Older::class.java, it).parameterCount })
        assertEquals(listOf(2, 7, 6), methods.map { LeAudioCallbacks.resolve(Newer::class.java, it).parameterCount })
    }

    @Test fun rejectsWrongTypeResultAndStaticMethod() {
        for (name in methods) assertTrue(runCatching { LeAudioCallbacks.resolve(Unsupported::class.java, name) }.isFailure)
    }

    @Test fun distinguishesStateFromReasonAndAddressType() {
        val address = ByteArray(6)
        assertEquals(false, LeAudioCallbacks.leConnected(listOf(0, address, 1, 2, 0, 4)))
        assertEquals(true, LeAudioCallbacks.leConnected(listOf(0, address, 0, 2, 19, 4)))
        assertEquals(false, LeAudioCallbacks.leConnected(listOf(0, address, 0, 2, 1, 0, 4)))
        assertEquals(true, LeAudioCallbacks.leConnected(listOf(0, address, 1, 2, 0, 0, 4)))
    }

    @Test fun ignoresClassicFailedAndUnknownAclEvents() {
        val address = ByteArray(6)
        assertNull(LeAudioCallbacks.leConnected(listOf(0, address, 0, 1, 0, 0)))
        assertNull(LeAudioCallbacks.leConnected(listOf(1, address, 0, 2, 0, 0)))
        assertNull(LeAudioCallbacks.leConnected(listOf(0, address, 3, 2, 0, 0)))
        assertNull(LeAudioCallbacks.leConnected(listOf(0, ByteArray(5), 0, 2, 0, 0)))
        assertNull(LeAudioCallbacks.leConnected(emptyList()))
    }

    @Test fun volumeUsesAutonomousFlagAndNeverMuteFlag() {
        assertTrue(LeAudioCallbacks.autonomous(listOf(null, 3, 40, false, true)))
        assertFalse(LeAudioCallbacks.autonomous(listOf(null, 3, 40, true, false)))
        assertTrue(LeAudioCallbacks.autonomous(listOf(null, 3, 40, 0, false, true)))
        assertFalse(LeAudioCallbacks.autonomous(listOf(null, 3, 40, 0, true, false)))
        assertFalse(LeAudioCallbacks.autonomous(listOf(true)))
    }
}

package moe.chenxy.oppopods.pods

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import moe.chenxy.melody.core.protocol.OpoPacket

/**
 * One instance per earbud session. An ACK reports command acceptance, not the new state.
 * Query even after a missing or negative ACK. Never retry a write (it can remove a pairing).
 */
internal class ControlTransactions(
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO),
    private val ackTimeout: Long = 600,
    private val readTimeout: Long = 1_400,
    private val completionLock: Any = Any(),
) {
    data class Reply(val status: Int?, val readback: OpoPacket?, val acknowledged: Boolean = status != null, val ack: OpoPacket? = null) {
        val rejected get() = status != null && status != 0
    }

    private class Operation(val key: Int) {
        val ack = CompletableDeferred<OpoPacket>()
        val read = CompletableDeferred<OpoPacket>()
        lateinit var job: Job
    }

    private val active = mutableMapOf<Int, Operation>()
    private val waiters = mutableMapOf<Int, CompletableDeferred<OpoPacket>>()
    // Completed request keys consume late/duplicate replies until the 8-bit sequence is reused.
    private val retired = mutableSetOf<Int>()
    private val writer = Mutex()

    @Synchronized
    fun onOtherRequest(packet: OpoPacket) {
        if (!packet.isResponse) retired.remove(packet.requestKey)
    }

    @Synchronized
    fun receive(packet: OpoPacket): Boolean {
        if (!packet.isResponse) return false
        val waiter = waiters[packet.requestKey] ?: return packet.requestKey in retired
        waiter.complete(packet)
        return true
    }

    @Synchronized
    fun reset(): Boolean {
        val interrupted = active.isNotEmpty()
        active.values.toList().forEach { finish(it) }
        retired.clear()
        return interrupted
    }

    @Synchronized
    fun pending(key: Int) = key in active

    private fun finish(op: Operation, cancel: Boolean = true) {
        active.remove(op.key)
        waiters.entries.removeAll { (key, value) ->
            if (value !== op.ack && value !== op.read) false else {
                retired.add(key)
                true
            }
        }
        if (cancel) op.job.cancel()
    }

    private suspend fun transmit(
        op: Operation, packet: OpoPacket, waiter: CompletableDeferred<OpoPacket>,
        send: (OpoPacket) -> Unit,
    ) = writer.withLock {
        synchronized(this) {
            if (active[op.key] !== op) return@withLock
            retired.remove(packet.requestKey)
            waiters[packet.requestKey] = waiter
        }
        send(packet)
    }

    @Synchronized
    fun submit(
        key: Int,
        write: OpoPacket,
        query: (() -> OpoPacket)?,
        settleMs: Long,
        send: (OpoPacket) -> Unit,
        complete: (Reply) -> Unit,
    ) {
        active[key]?.let { finish(it) }
        val op = Operation(key)
        active[key] = op
        op.job = scope.launch(start = CoroutineStart.LAZY) {
            transmit(op, write, op.ack, send)
            withTimeoutOrNull(if (query == null) readTimeout else ackTimeout) { op.ack.await() }
            val readback = if (query != null) {
                delay(settleMs)
                transmit(op, query(), op.read, send)
                withTimeoutOrNull(readTimeout) { op.read.await() }
            } else null
            val acknowledged = op.ack.isCompleted
            val ack = if (acknowledged) op.ack.await() else null
            val status = ack?.payload?.firstOrNull()?.toInt()?.and(255)
            // The session can reset transactions while parking. Acquire it first, and
            // never hold the transaction monitor across broadcasts or socket I/O.
            synchronized(completionLock) {
                synchronized(this@ControlTransactions) {
                    if (active[key] !== op) return@launch
                    finish(op, cancel = false)
                }
                complete(Reply(status, readback, acknowledged, ack))
            }
        }
        op.job.start()
    }
}

internal object DeviceControlPolicy {
    fun suggestWearing(mode: Int, status: Int?, wear: WearStatus, bothCharging: Boolean = false): Boolean {
        if (mode !in 2..8 || status == null || status == 0) return false
        // The wear notification can be absent until the first movement after connecting.
        if (wear.left == WearState.WEARING || wear.right == WearState.WEARING) return false
        if (bothCharging) return true
        return status == 0x0E && listOf(wear.left, wear.right).all {
            it == WearState.IN_CASE || it == WearState.REMOVED
        }
    }

    const val HOST = 0x0413
    const val MANAGEMENT = 0x0429

    // The model catalogue can list 0x1C even when the running firmware omits it.
    fun smartVolumeAvailable(caps: Tier1Capabilities, state: Tier1FeatureState): Boolean =
        caps.controlAutoVolumeSupported && state.controlAutoVolumeDeclared && state.controlAutoVolumeEnabled != null

    fun canWriteSwitch(device: DeviceCapabilities, state: Tier1FeatureState, id: Int): Boolean =
        if (id == Tier1FeatureId.CONTROL_AUTO_VOLUME) smartVolumeAvailable(device.tier1, state)
        else if (device.tier1.linkAudio?.switches?.contains(id) == true) id in state.linkAudio.switches
        else supportsSwitch(device, id)

    fun supportsSwitch(device: DeviceCapabilities, id: Int): Boolean = with(device.tier1) {
        if (linkAudio?.switches?.contains(id) == true) return true
        when (id) {
            Tier1FeatureId.WEAR_DETECTION -> wearDetectionSupported
            Tier1FeatureId.DEVICE_LOST_REMIND -> deviceLostRemindSupported
            Tier1FeatureId.PERSONAL_NOISE -> personalNoiseSupported
            Tier1FeatureId.VOCAL_ENHANCE -> vocalEnhanceSupported
            Tier1FeatureId.HEAD_MOTION -> headMotionSupported
            Tier1FeatureId.LONG_POWER -> longPowerSupported
            Tier1FeatureId.SLEEP_DETECTION -> sleepDetectionSupported
            Tier1FeatureId.CONTROL_AUTO_VOLUME -> controlAutoVolumeSupported
            Tier1FeatureId.ADAPTIVE_VOLUME -> adaptiveVolumeSupported
            Tier1FeatureId.LONG_PRESS_VOLUME -> device.control.longPressVolumeSupported
            else -> false
        }
    }

    fun canManage(caps: Tier1Capabilities, runtime: Boolean?) =
        caps.multiDeviceListSupported && caps.multiDeviceControlSupported && runtime != false

    fun canPrioritize(caps: Tier1Capabilities, runtime: Boolean?) =
        canManage(caps, runtime) && caps.priorityDeviceSupported

    fun canPrioritize(caps: Tier1Capabilities, state: Tier1FeatureState) =
        !state.priorityUnavailable && canPrioritize(caps, state.multiDeviceControlSupported)

    // No implicit inversion when the user changes the dual-connection setting.
    fun hostSetting(caps: Tier1Capabilities, saved: Boolean?): Boolean? =
        saved?.takeIf { caps.autoSwitchLinkSupported }

    fun matchesOperation(operation: Int, mac: String, devices: List<SourceDevice>): Boolean {
        val device = devices.firstOrNull { it.address.equals(mac, ignoreCase = true) }
        return when (operation) {
            Tier1Cmd.MULTI_CONNECT_OP_CONNECT -> device?.connected == true
            Tier1Cmd.MULTI_CONNECT_OP_DISCONNECT -> device?.connected == false
            Tier1Cmd.MULTI_CONNECT_OP_REMOVE -> device == null
            else -> false
        }
    }

    fun readFeature(packet: OpoPacket, id: Int): Boolean? {
        val p = packet.payload
        if (packet.cmd != Cmd.QUERY_STATUS_RESPONSE || p.size < 3 || p[0].toInt() != 0) return null
        // Legacy firmware can omit the count for a single feature.
        if (p.size == 3) {
            return if ((p[1].toInt() and 255) == id && p[2].toInt() in 0..1) p[2].toInt() == 1 else null
        }
        val count = p[1].toInt() and 255
        if (count == 0 || p.size < 2 + 2 * count) return null
        repeat(count) { index ->
            val offset = 2 + index * 2
            if ((p[offset].toInt() and 255) == id) {
                return when (p[offset + 1].toInt()) {
                    0 -> false
                    1 -> true
                    else -> null
                }
            }
        }
        return null
    }
}

/** Both [status, id, value] and older [id, value] replies occur. Prefer a fresh query. */
internal object SpatialSwitchResult {
    fun confirmedMode(readback: Int?, previousRevision: Long, revision: Long, notified: Int): Int? =
        readback ?: notified.takeIf { revision > previousRevision }

    fun value(readback: OpoPacket?, ack: OpoPacket?): Boolean? {
        val id = GameModeFeature.FREE4_SPATIAL_SOUND
        readback?.let { DeviceControlPolicy.readFeature(it, id) }?.let { return it }
        if (ack == null || ack.cmd != Cmd.SET_SPATIAL_SOUND_SWITCH_RESPONSE) return null
        val p = ack.payload
        if (p.size != 2 && !(p.size == 3 && p[0].toInt() == 0)) return null
        if (p[p.lastIndex - 1].toInt() != id) return null
        return when (p.last().toInt()) {
            0 -> false
            1 -> true
            else -> null
        }
    }
}

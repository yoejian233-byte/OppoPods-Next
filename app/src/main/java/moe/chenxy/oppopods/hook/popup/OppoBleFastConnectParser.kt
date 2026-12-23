package moe.chenxy.oppopods.hook.popup

import moe.chenxy.oppopods.pods.BatteryParser

/**
 * Parses OPPO / OnePlus FastConnect BLE manufacturer data (`0x079A` / `0x072F`) matching
 * HeyMelody's `ScanResultParser` (`m8/e.b`) and `BleScanElement.isBoxClose()`.
 */
object OppoBleFastConnectParser {
    const val MANUFACTURER_ID_OPPO = 0x079A
    const val MANUFACTURER_ID_ONEPLUS = 0x072F
    const val MAGIC_FAST_CONNECT = 0x9801

    const val FLAG_FAST_PAIR = 0x01
    const val FLAG_PAIR_STATE = 0x02
    const val FLAG_MAC_ADDRESS = 0x04
    const val FLAG_EARBUDS_STATUS = 0x08
    const val FLAG_BATTERY_STATUS = 0x10
    const val FLAG_COLOR = 0x20

    private const val EARBUDS_BOX_OPEN_MASK = 0x01

    data class Frame(
        val manufacturerId: Int,
        val productId: String,
        val flagMask: Int,
        val pairState: Int? = null,
        val advertisedMacBytes: ByteArray? = null,
        val earbudsStatus: Int? = null,
        val batteryStatusBytes: ByteArray? = null,
        val colorId: Int? = null,
        val rawHex: String = "",
    ) {
        val supportsEarbudsStatus: Boolean
            get() = earbudsStatus != null

        /** `true` when bit 0 of `mEarbudsStatus` is set; `null` if earbuds status wasn't advertised. */
        val isBoxOpen: Boolean?
            get() = earbudsStatus?.let { (it and EARBUDS_BOX_OPEN_MASK) != 0 }

        fun isBoxClose(deviceName: String? = null): Boolean {
            if (deviceName?.contains("OnePlus", ignoreCase = true) == true) return false
            val status = earbudsStatus ?: return false
            return (status and EARBUDS_BOX_OPEN_MASK) == 0
        }

        /**
         * Returns possible formatted MAC strings (big-endian and little-endian byte order) if the
         * frame carried the 6-byte `FLAG_MAC_ADDRESS` field.
         */
        fun candidateMacAddresses(): List<String> {
            val bytes = advertisedMacBytes ?: return emptyList()
            if (bytes.size != 6) return emptyList()
            val forward = bytes.joinToString(":") { "%02X".format(it.toInt() and 0xFF) }
            val reversed = bytes.reversedArray().joinToString(":") { "%02X".format(it.toInt() and 0xFF) }
            return if (forward == reversed) listOf(forward) else listOf(forward, reversed)
        }

        /**
         * Decodes [BatteryParser.BatteryResult] if the 3-byte `mBatteryStatus` field carries at least
         * one plausible earbud percentage (`1..100` in bits `0..6`, charging bit in `0x80`).
         */
        fun decodeBatteryOrNull(): BatteryParser.BatteryResult? {
            val bytes = batteryStatusBytes ?: return null
            if (bytes.size != 3) return null
            val left = decodeComponentBattery(bytes[0].toInt() and 0xFF)
            val right = decodeComponentBattery(bytes[1].toInt() and 0xFF)
            val case = decodeComponentBattery(bytes[2].toInt() and 0xFF)
            if (left == null && right == null) return null
            return BatteryParser.BatteryResult(left = left, right = right, case = case)
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Frame) return false
            return manufacturerId == other.manufacturerId &&
                productId == other.productId &&
                flagMask == other.flagMask &&
                pairState == other.pairState &&
                advertisedMacBytes.contentEquals(other.advertisedMacBytes) &&
                earbudsStatus == other.earbudsStatus &&
                batteryStatusBytes.contentEquals(other.batteryStatusBytes) &&
                colorId == other.colorId
        }

        override fun hashCode(): Int {
            var result = manufacturerId
            result = 31 * result + productId.hashCode()
            result = 31 * result + flagMask
            result = 31 * result + (pairState ?: 0)
            result = 31 * result + (advertisedMacBytes?.contentHashCode() ?: 0)
            result = 31 * result + (earbudsStatus ?: 0)
            result = 31 * result + (batteryStatusBytes?.contentHashCode() ?: 0)
            result = 31 * result + (colorId ?: 0)
            return result
        }
    }

    fun parseManufacturerData(manufacturerId: Int, data: ByteArray?): Frame? {
        if (manufacturerId != MANUFACTURER_ID_OPPO && manufacturerId != MANUFACTURER_ID_ONEPLUS) {
            return null
        }
        if (data == null || data.size < 7) return null

        val flagMask = readLeInt(data, 3, 2)
        if ((flagMask and FLAG_FAST_PAIR) == 0) return null

        val magic = readLeInt(data, 5, 2)
        if (magic != MAGIC_FAST_CONNECT) return null

        val productId = "%06X".format(readLeInt(data, 0, 3))
        var cursor = 7

        var pairState: Int? = null
        if ((flagMask and FLAG_PAIR_STATE) != 0 && cursor < data.size) {
            pairState = data[cursor].toInt() and 0xFF
            cursor += 1
        }

        var macBytes: ByteArray? = null
        if ((flagMask and FLAG_MAC_ADDRESS) != 0 && cursor + 6 <= data.size) {
            macBytes = data.copyOfRange(cursor, cursor + 6)
            cursor += 6
        }

        var earbudsStatus: Int? = null
        if ((flagMask and FLAG_EARBUDS_STATUS) != 0 && cursor < data.size) {
            earbudsStatus = data[cursor].toInt() and 0xFF
            cursor += 1
        }

        var batteryBytes: ByteArray? = null
        if ((flagMask and FLAG_BATTERY_STATUS) != 0 && cursor + 3 <= data.size) {
            batteryBytes = data.copyOfRange(cursor, cursor + 3)
            cursor += 3
        }

        var colorId: Int? = null
        if ((flagMask and FLAG_COLOR) != 0 && cursor < data.size) {
            colorId = data[cursor].toInt() and 0xFF
        }

        return Frame(
            manufacturerId = manufacturerId,
            productId = productId,
            flagMask = flagMask,
            pairState = pairState,
            advertisedMacBytes = macBytes,
            earbudsStatus = earbudsStatus,
            batteryStatusBytes = batteryBytes,
            colorId = colorId,
            rawHex = data.joinToString("") { "%02X".format(it.toInt() and 0xFF) },
        )
    }

    fun decodeComponentBattery(rawByte: Int): BatteryParser.BatteryInfo? {
        val level = rawByte and 0x7F
        if (level !in 1..100) return null
        return BatteryParser.BatteryInfo(
            level = level,
            isCharging = (rawByte and 0x80) != 0,
        )
    }

    private fun readLeInt(data: ByteArray, offset: Int, length: Int): Int {
        var value = 0
        for (i in 0 until length) {
            value = value or ((data[offset + i].toInt() and 0xFF) shl (i * 8))
        }
        return value
    }
}

/**
 * Edge-triggered cover open/close state machine with close-to-reopen bounce suppression so a
 * continuous stream of BLE adv frames only triggers once per physical lid transition.
 */
class BleCoverTransitionTracker(
    private val reopenCooldownMs: Long = 1_500L,
) {
    enum class Event {
        NONE,
        BOX_OPENED,
        BOX_CLOSED,
    }

    private data class TrackedDeviceState(
        var lastBoxOpen: Boolean? = null,
        var lastOpenedAtMs: Long = 0L,
        var lastClosedAtMs: Long = 0L,
        var lastClosedFrameMs: Long = 0L,
        var lastSampleMs: Long = Long.MIN_VALUE,
        var openCandidateMs: Long? = null,
        var pendingClassicMs: Long? = null,
        var contradictedCloseMs: Long? = null,
    )

    private val states = mutableMapOf<String, TrackedDeviceState>()

    // A Classic connection may beat the first advertisement. In that window a
    // close must reach the pending handshake even if no popup exists yet.
    @Synchronized
    fun onClassicConnected(address: String, nowMs: Long) {
        val entry = states.getOrPut(address.uppercase()) { TrackedDeviceState() }
        entry.pendingClassicMs = nowMs
        entry.contradictedCloseMs = null
    }

    @Synchronized
    fun onFrame(address: String, boxOpen: Boolean?, nowMs: Long, isPopupCurrentlyOpen: Boolean = false): Event {
        if (boxOpen == null) return Event.NONE
        val key = address.uppercase()
        val entry = states.getOrPut(key) { TrackedDeviceState() }
        // Batched scan callbacks can deliver a frame captured before the last lid change.
        if (nowMs < entry.lastSampleMs) return Event.NONE
        // X3 may repeat 0x60 for the entire time the lid is open. Coalesce
        // only a train disproved by a fresh query. Recheck after a quiet gap
        // or a bounded interval. Real RFCOMM lid reports always take priority.
        val gap = nowMs - entry.lastSampleMs
        entry.lastSampleMs = nowMs
        val contradicted = entry.contradictedCloseMs
        if (!boxOpen && contradicted != null && gap in 0L..3000L &&
            nowMs - contradicted in 0L until 10_000L
        ) return Event.NONE
        entry.contradictedCloseMs = null
        val previous = entry.lastBoxOpen

        return if (boxOpen) {
            if (previous == true) return Event.NONE
            if (entry.lastClosedAtMs > 0L && nowMs - entry.lastClosedAtMs < reopenCooldownMs) {
                // Before the first socket exists there can be no RFCOMM reopen report.
                // Require sustained open samples after the trailing-packet guard.
                if (nowMs - entry.lastClosedFrameMs < 300L) return Event.NONE
                val first = entry.openCandidateMs ?: nowMs.also { entry.openCandidateMs = it }
                if (nowMs - first < 300L) return Event.NONE
            }
            entry.openCandidateMs = null
            entry.lastBoxOpen = true
            entry.lastOpenedAtMs = nowMs
            entry.lastClosedAtMs = 0L
            Event.BOX_OPENED
        } else {
            entry.openCandidateMs = null
            entry.lastClosedFrameMs = nowMs
            val duringHandshake = entry.pendingClassicMs?.let { nowMs - it in 0L..2_000L } == true
            if (duringHandshake) entry.pendingClassicMs = null
            val shouldClose = previous == true || isPopupCurrentlyOpen || duringHandshake
            // A train of identical closed advertisements is one lid transition.
            if (previous != false || shouldClose) entry.lastClosedAtMs = nowMs
            entry.lastBoxOpen = false
            if (shouldClose) Event.BOX_CLOSED else Event.NONE
        }
    }

    @Synchronized
    fun isCurrentClose(address: String, observedAt: Long): Boolean {
        val state = states[address.uppercase()] ?: return false
        return state.lastBoxOpen == false && state.lastClosedAtMs == observedAt
    }

    // A delayed cover report can arrive just before a real reopen on the same socket.
    // Repeated closed frames must not extend debounce, but they invalidate older open reports.
    @Synchronized
    fun confirmReopen(address: String, reopenedAtMs: Long, requestAtMs: Long): Boolean {
        val entry = states[address.uppercase()] ?: return false
        if (entry.lastBoxOpen != false || reopenedAtMs <= maxOf(entry.lastClosedAtMs, entry.lastClosedFrameMs) ||
            reopenedAtMs > requestAtMs
        ) return false
        entry.lastBoxOpen = true
        entry.lastSampleMs = maxOf(entry.lastSampleMs, reopenedAtMs)
        entry.openCandidateMs = null
        entry.lastOpenedAtMs = reopenedAtMs
        entry.lastClosedAtMs = 0L
        return true
    }

    @Synchronized
    fun rejectBleClose(address: String, observedAt: Long, nowMs: Long) {
        if (!isCurrentClose(address, observedAt) || !confirmReopen(address, nowMs, nowMs)) return
        states[address.uppercase()]?.contradictedCloseMs = nowMs
    }

    @Synchronized
    fun markClosedExternally(address: String, nowMs: Long) {
        val key = address.uppercase()
        val entry = states.getOrPut(key) { TrackedDeviceState() }
        if (nowMs < entry.lastSampleMs) return
        entry.lastSampleMs = nowMs
        entry.lastClosedFrameMs = nowMs
        entry.pendingClassicMs = null
        entry.contradictedCloseMs = null
        entry.openCandidateMs = null
        entry.lastBoxOpen = false
        entry.lastClosedAtMs = nowMs
    }

    @Synchronized
    fun wasRecentlyClosed(address: String, nowMs: Long, windowMs: Long = reopenCooldownMs): Boolean {
        val entry = states[address.uppercase()] ?: return false
        return entry.lastBoxOpen != true &&
            entry.lastClosedAtMs > entry.lastOpenedAtMs &&
            (nowMs - entry.lastClosedAtMs) in 0L..windowMs
    }

    @Synchronized
    fun clear() {
        states.clear()
    }
}

/** Back off on scan registration failures, including Android's too-frequent-scan error. */
internal class ScanRecovery {
    private var failures = 0
    fun reset() { failures = 0 }
    fun nextDelay(throttled: Boolean): Long {
        if (throttled) failures = maxOf(failures, 3)
        val delay = minOf(60_000L, 5_000L shl failures)
        failures = minOf(4, failures + 1)
        return delay
    }
}

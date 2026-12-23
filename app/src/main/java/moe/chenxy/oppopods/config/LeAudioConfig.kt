package moe.chenxy.oppopods.config

import kotlinx.serialization.Serializable

/** OPPOLeaConnect compatibility switches, including the HyperOS connection prerequisites. */
@Serializable
data class LeAudioConfig(
    val enabled: Boolean = false,
    val deviceAddresses: Set<String> = emptySet(),
    val respondAt: Boolean = true,
    val sendVdsp: Boolean = true,
    val vendorId: String = "1946",
    val oesfMask: String = "0x3f",
    val leFirst: Boolean = true,
    val poke: Boolean = true,
    val wakeClassic: Boolean = true,
    val fixPolicy: Boolean = true,
    val gateHfp: Boolean = false,
    val holdGatt: Boolean = true,
    val adoptContexts: Boolean = true,
    val gameContext: Boolean = false,
    val completeGroup: Boolean = true,
    // Direct switches own only the entries they added, never the user's existing selection.
    val quickAdded: Set<String> = emptySet(),
    val quickStarted: Boolean = false,
    val suspendedSelection: Set<String> = emptySet(),
    val revision: Long = 0,
) {
    // One writer (the app). A restart or a clock adjustment must not roll a selection back.
    internal fun nextRevision(previous: LeAudioConfig, now: Long) =
        copy(revision = maxOf(previous.revision + 1, now))

    internal fun acceptSnapshot(incoming: LeAudioConfig): LeAudioConfig =
        if (revision > 0 && incoming.revision <= revision) this else incoming

    fun withQuickDevice(address: String, add: Boolean): LeAudioConfig {
        val key = address.uppercase(java.util.Locale.ROOT)
        if (add) {
            if (enabled && key in deviceAddresses) return this
            return if (enabled) copy(deviceAddresses = deviceAddresses + key, quickAdded = quickAdded + key)
            else copy(enabled = true, deviceAddresses = setOf(key), quickAdded = setOf(key),
                quickStarted = true, suspendedSelection = deviceAddresses)
        }
        if (key !in quickAdded) return this
        val remaining = deviceAddresses - key
        return if (quickStarted && remaining.isEmpty()) {
            copy(enabled = false, deviceAddresses = suspendedSelection, quickStarted = false,
                quickAdded = emptySet(), suspendedSelection = emptySet())
        } else copy(deviceAddresses = remaining, quickAdded = quickAdded - key)
    }

    fun manualSelection(): LeAudioConfig = copy(
        deviceAddresses = if (enabled) deviceAddresses else (deviceAddresses - quickAdded) + suspendedSelection,
        quickAdded = emptySet(), quickStarted = false, suspendedSelection = emptySet(),
    )

    fun parsedMask(): Int? = oesfMask.trim().let {
        if (it.startsWith("0x", ignoreCase = true)) it.substring(2).toIntOrNull(16)
        else it.toIntOrNull()
    }?.takeIf { it in 0..0xFFFF }

    fun normalized(): LeAudioConfig = copy(
        deviceAddresses = deviceAddresses.map { it.trim().uppercase(java.util.Locale.ROOT) }
            .filter { android.bluetooth.BluetoothAdapter.checkBluetoothAddress(it) }.toSet(),
        vendorId = vendorId.trim().takeIf { value ->
            value.isNotEmpty() && value.all { it in '0'..'9' } &&
                value.toIntOrNull()?.let { it in 0..0xFFFF } == true
        } ?: "1946",
        oesfMask = if (parsedMask() != null) oesfMask.trim() else "0x3f",
    )
}

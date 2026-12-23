package moe.chenxy.oppopods.bluetooth

import kotlinx.serialization.Serializable

/** System policy and live route are deliberately separate during a transition. */
@Serializable
internal data class LowEnergyState(
    val enabled: Boolean,
    val available: Boolean,
    val switchingTo: Boolean? = null,
    val failed: Boolean = false,
    val managed: Boolean = false,
    // Null means a Bluetooth hook from before live config delivery.
    val configRevision: Long? = null,
)

internal object QuickLeAudio {
    const val TIMEOUT_MS = 16000L

    fun confirmed(state: LowEnergyState?, expectedRevision: Long) =
        state?.managed == true && (state.configRevision == null || state.configRevision >= expectedRevision)

    fun shouldRemoveQuickEntry(autoAdded: Boolean, state: LowEnergyState?, pending: Boolean) =
        autoAdded && !pending && state != null && !state.enabled && state.switchingTo == null

    // Product policy. A pre-existing conflict must always be possible to turn off.
    fun blocksDual(enabled: Boolean, switching: Boolean, active: Boolean) =
        enabled || switching || active

    fun blocksDual(status: A2dpStatus?, pending: Boolean = false) = blocksDual(
        status?.lowEnergy?.enabled == true,
        pending || status?.lowEnergy?.switchingTo != null,
        status?.leAudio?.active == true || status?.routedTransport == MediaTransport.LE_AUDIO,
    )

    fun canToggleDual(checked: Boolean, blockedByLe: Boolean) = checked || !blockedByLe

    fun blocksLe(dual: Boolean?, supportsDual: Boolean, pending: Boolean) =
        pending || dual == true || (supportsDual && dual == null)

    fun visible(bonded: Boolean, classic: Boolean, supportedGroup: Boolean, policy: Int?): Boolean =
        bonded && classic && supportedGroup && (policy == 0 || policy == 100)

    fun ready(enable: Boolean, leActive: Boolean, classicActive: Boolean, policy: Int?): Boolean =
        if (enable) leActive && policy == 100 else classicActive && !leActive && policy == 0

    fun canStart(enable: Boolean, policy: Int?, inCall: Boolean, busy: Boolean, live: Boolean, otherActive: Boolean): Boolean =
        !inCall && !busy && live && !otherActive && policy == (if (enable) 0 else 100)
}

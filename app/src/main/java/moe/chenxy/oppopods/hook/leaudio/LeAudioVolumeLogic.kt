package moe.chenxy.oppopods.hook.leaudio

import java.util.HashSet
import java.util.Locale

/**
 * Pure decision and group-mapping logic for LE Audio dual-earbud connection and VCP volume sync.
 * Kept free of Android framework calls so all edge cases can be verified in JVM unit tests.
 */
internal object LeAudioVolumeLogic {
    const val PROFILE_HFP = 1
    const val PROFILE_A2DP = 2
    const val PROFILE_LE_AUDIO = 22
    const val PROFILE_VOLUME_CONTROL = 23
    const val PROFILE_CSIP = 25

    const val POLICY_UNKNOWN = -1
    const val POLICY_FORBIDDEN = 0
    const val POLICY_ALLOWED = 100

    const val STATE_DISCONNECTED = 0
    const val STATE_CONNECTING = 1
    const val STATE_CONNECTED = 2
    const val STATE_DISCONNECTING = 3

    const val BLE_VOLUME_MIN = 0
    const val BLE_VOLUME_MAX = 255

    fun normalizeAddress(address: String?): String? =
        address?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(Locale.ROOT)

    /**
     * Merges a newly observed set of sibling addresses into [existing], computing transitive
     * closure so Classic, Primary-LE, and Secondary-LE addresses of one headset stay unified.
     */
    fun mergeGroupAddresses(
        existing: Map<String, Set<String>>,
        observed: Collection<String>,
    ): Map<String, Set<String>> {
        val normalizedObserved = observed.mapNotNull(::normalizeAddress).toSet()
        if (normalizedObserved.isEmpty()) return existing
        val mergedCluster = LinkedHashSet<String>(normalizedObserved)
        normalizedObserved.forEach { addr ->
            existing[addr]?.forEach { mergedCluster.add(it) }
        }
        val immutableCluster = mergedCluster.toSet()
        val updated = LinkedHashMap<String, Set<String>>(existing.size + immutableCluster.size)
        existing.forEach { (k, v) ->
            if (k !in immutableCluster) updated[k] = v
        }
        immutableCluster.forEach { addr ->
            updated[addr] = immutableCluster
        }
        return updated
    }

    /** Encodes distinct address clusters as comma-separated entries in a Java [HashSet]. */
    fun serializeGroups(groups: Map<String, Set<String>>): HashSet<String> {
        val encoded = HashSet<String>()
        val seen = HashSet<String>()
        for ((key, cluster) in groups) {
            val normalizedKey = normalizeAddress(key) ?: continue
            if (!seen.add(normalizedKey)) continue
            val members = (cluster + normalizedKey).mapNotNull(::normalizeAddress).sorted()
            seen.addAll(members)
            if (members.isNotEmpty()) {
                encoded.add(members.joinToString(","))
            }
        }
        return encoded
    }

    fun deserializeGroups(entries: Set<String>?): Map<String, Set<String>> {
        if (entries.isNullOrEmpty()) return emptyMap()
        var result: Map<String, Set<String>> = emptyMap()
        for (entry in entries) {
            val cluster = entry.split(',').mapNotNull(::normalizeAddress)
            if (cluster.isNotEmpty()) {
                result = mergeGroupAddresses(result, cluster)
            }
        }
        return result
    }

    /**
     * Checks whether [address] belongs to a user-whitelisted headset in [selectedAddresses].
     * Uses persisted [knownGroups] as well as live group/adapter mappings, while immediately
     * revoking access if the user removes the parent headset from [selectedAddresses].
     */
    fun isTargetAddress(
        address: String?,
        selectedAddresses: Set<String>,
        knownGroups: Map<String, Set<String>>,
        liveGroupAddresses: Collection<String> = emptyList(),
        mappedLeAddresses: Collection<String> = emptyList(),
    ): Boolean {
        val norm = normalizeAddress(address) ?: return false
        if (selectedAddresses.isEmpty()) return false
        val normalizedSelected = selectedAddresses.mapNotNull(::normalizeAddress).toSet()
        if (norm in normalizedSelected) return true
        if (knownGroups[norm]?.any { it in normalizedSelected } == true) return true
        if (liveGroupAddresses.any { normalizeAddress(it) in normalizedSelected }) return true
        if (mappedLeAddresses.any { normalizeAddress(it) == norm }) return true
        return false
    }

    /**
     * Decides whether an incoming `setConnectionPolicy(device, FORBIDDEN)` call is an internal
     * stack write that must be swallowed to prevent classic/LEA/VCP/CSIP lockout.
     */
    fun shouldBlockInternalForbidden(
        profile: Int,
        fixPolicy: Boolean,
        isPaused: Boolean,
        explicitUserAction: Boolean,
        fromLePolicy: Boolean,
        userOffKeys: Set<String>,
        deviceAddress: String,
        groupAddresses: Collection<String>,
        groupWantsLe: Boolean,
    ): Boolean {
        if (!fixPolicy || isPaused) return false
        val normDevice = normalizeAddress(deviceAddress) ?: return false
        val normGroup = (groupAddresses.mapNotNull(::normalizeAddress) + normDevice).toSet()
        if (explicitUserAction && !fromLePolicy) return false
        if ("$normDevice/$profile" in userOffKeys) return false

        return when (profile) {
            PROFILE_HFP, PROFILE_A2DP -> true
            PROFILE_LE_AUDIO -> normGroup.none { "$it/$PROFILE_LE_AUDIO" in userOffKeys }
            PROFILE_VOLUME_CONTROL, PROFILE_CSIP -> {
                // Allow sub-profiles to disable when the user turned LE Audio off for this group.
                if (!groupWantsLe || normGroup.any { "$it/$PROFILE_LE_AUDIO" in userOffKeys }) {
                    false
                } else {
                    true
                }
            }
            else -> false
        }
    }

    /**
     * Computes which LE Audio profiles (`22`, `23`, `25`) need their stored connection policy
     * repaired to `CONNECTION_POLICY_ALLOWED (100)` for a non-classic-only group member.
     *
     * `VOLUME_CONTROL` and `CSIP` are repaired from both `FORBIDDEN (0)` and `UNKNOWN (-1)`
     * because `PhonePolicy.processConnectOtherProfiles` only connects sub-profiles whose policy
     * is explicitly `CONNECTION_POLICY_ALLOWED (100)`.
     */
    fun profilesToRepairForLeMember(
        isClassicOnly: Boolean,
        groupWantsLe: Boolean,
        userOffKeys: Set<String>,
        memberAddress: String,
        groupAddresses: Collection<String>,
        leaPolicy: Int?,
        vcPolicy: Int?,
        csipPolicy: Int?,
    ): List<Int> {
        if (isClassicOnly || !groupWantsLe) return emptyList()
        val normMember = normalizeAddress(memberAddress) ?: return emptyList()
        val normGroup = (groupAddresses.mapNotNull(::normalizeAddress) + normMember).toSet()
        if (normGroup.any { "$it/$PROFILE_LE_AUDIO" in userOffKeys }) return emptyList()

        val repairs = ArrayList<Int>(3)
        if (leaPolicy == POLICY_FORBIDDEN && "$normMember/$PROFILE_LE_AUDIO" !in userOffKeys) {
            repairs.add(PROFILE_LE_AUDIO)
        }
        val leaAllowed = leaPolicy == POLICY_ALLOWED || leaPolicy == POLICY_UNKNOWN ||
            PROFILE_LE_AUDIO in repairs
        if (leaAllowed) {
            if ((vcPolicy == POLICY_FORBIDDEN || vcPolicy == POLICY_UNKNOWN) &&
                "$normMember/$PROFILE_VOLUME_CONTROL" !in userOffKeys
            ) {
                repairs.add(PROFILE_VOLUME_CONTROL)
            }
            if ((csipPolicy == POLICY_FORBIDDEN || csipPolicy == POLICY_UNKNOWN) &&
                "$normMember/$PROFILE_CSIP" !in userOffKeys
            ) {
                repairs.add(PROFILE_CSIP)
            }
        }
        return repairs
    }

    /**
     * Defers non-fallback `setActiveDevice` when the second earbud or any connected earbud's VCP
     * state machine has not reached `STATE_CONNECTED` yet, avoiding single-ear initial volume sync.
     * When [allowFallback] is true (post-connect settle timer), never defers so single-ear out-of-case
     * usage or non-VCP firmware still activates normally.
     */
    fun shouldDeferGroupActivation(
        allLeConnected: Boolean,
        connectedLeCount: Int,
        desiredGroupSize: Int,
        connectedVcCount: Int,
        allowFallback: Boolean,
    ): Boolean {
        if (connectedLeCount <= 0) return true
        if (allowFallback) return false
        if (!allLeConnected) return true
        if (desiredGroupSize > 1 && connectedLeCount < desiredGroupSize) return true
        if (connectedVcCount < connectedLeCount) return true
        return false
    }

    fun mayConnectSubProfile(address: String, profile: Int, disabled: Set<String>): Boolean {
        val member = normalizeAddress(address) ?: return false
        return profile in listOf(PROFILE_VOLUME_CONTROL, PROFILE_CSIP) &&
            "$member/$PROFILE_LE_AUDIO" !in disabled && "$member/$profile" !in disabled
    }

    fun canActivateGroup(id: Int, activeGroup: Int?, hasOtherClassicOutput: Boolean): Boolean =
        id >= 0 && activeGroup != null && activeGroup < 0 && !hasOtherClassicOutput

    // Explicit writes come from the system group slider. During autonomous
    // recovery do not amplify one group with a different stream's volume.
    fun syncVolume(explicit: Int?, group: Int?, stream: Int?): Int? {
        val valid = BLE_VOLUME_MIN..BLE_VOLUME_MAX
        if (explicit != null) return explicit.takeIf { it in valid }
        if (group == null || group !in valid) return null
        return if (stream != null && stream in valid) minOf(group, stream) else group
    }
}

/**
 * HyperOS Settings follows an LE opt-in with a separate HFP-off Binder call
 * and may repeat it on a second Binder thread 15 ms later. The window
 * is measured from enabling LE, never extended by repeated HFP writes.
 */
internal class LeAudioHfpTransition {
    private data class Enable(val pid: Int, val time: Long)
    private val pending = mutableMapOf<String, Enable>()

    @Synchronized fun begin(address: String, pid: Int, now: Long, preserve: Boolean) {
        pending.remove(address)
        if (preserve && pid > 0) pending[address] = Enable(pid, now)
    }

    @Synchronized fun covers(address: String, pid: Int, now: Long): Boolean {
        val start = pending[address] ?: return false
        if (start.pid != pid) return false
        if (now - start.time in 0L..300L) return true
        pending.remove(address)
        return false
    }

    @Synchronized fun clear() = pending.clear()
}

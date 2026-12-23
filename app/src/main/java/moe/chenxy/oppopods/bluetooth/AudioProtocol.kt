package moe.chenxy.oppopods.bluetooth

import kotlinx.serialization.json.Json
import moe.chenxy.oppopods.config.A2dpPreferences

/** IDs come from the current phone's selectable A2DP capabilities, never from a model table. */
internal enum class ProtocolKind { CODEC, LE, CLASSIC }

internal data class ProtocolOption(val name: String, val kind: ProtocolKind, val id: String? = null)

internal enum class ProtocolStep {
    START_LE, STOP_LE, DISABLE_DUAL, DISABLE_HIRES, SAVE_CODEC, WAIT, UNAVAILABLE, CONFIRMED,
}

internal fun legacyCodecName(id: String?): String? = when (id) {
    "legacy:0" -> "SBC"
    "legacy:1" -> "AAC"
    "legacy:2" -> "aptX"
    "legacy:3" -> "aptX HD"
    "legacy:4" -> "LDAC"
    "legacy:5" -> "LC3"
    "legacy:6" -> "Opus"
    "legacy:12" -> "LHDC"
    "legacy:13" -> "LHDCv3"
    "legacy:19" -> "LHDCv5"
    else -> null
}

/** Local display hints only. Never put old capabilities into the live A2dpStatus. */
internal class ClassicCodecHistory(
    address: String,
    read: (String) -> String?,
    private val write: (String, String) -> Unit,
) {
    private val key = requireNotNull(A2dpPreferences.addressKey(address))
    private var names = read(key)?.let { raw ->
        runCatching { Json.decodeFromString<Map<String, String?>>(raw) }.getOrNull()
    }.orEmpty()

    val codecs: List<A2dpCodecOption>
        get() = names.map { (id, name) -> A2dpCodecOption(id, name, emptyList()) }

    fun record(status: A2dpStatus?) {
        if (status?.activeMediaTransport() != MediaTransport.A2DP || status.codecs.isEmpty()) return
        val current = status.codecs.associate { it.id to it.name }
        if (current == names) return
        names = current
        write(key, Json.encodeToString(current))
    }
}

internal object AudioProtocol {
    private fun A2dpCodecOption.label(): String? =
        name?.trim()?.takeIf { it.isNotEmpty() } ?: legacyCodecName(id)

    fun usesLhdc(status: A2dpStatus?): Boolean {
        if (status == null || status.activeMediaTransport() != MediaTransport.A2DP ||
            status.lowEnergy?.enabled == true || status.lowEnergy?.switchingTo != null) return false
        val name = status.codec ?: status.codecs.find { it.id == status.codecId }?.label()
            ?: legacyCodecName(status.codecId)
        return name?.startsWith("LHDC", ignoreCase = true) == true
    }

    fun canSetHiRes(
        status: A2dpStatus?, supported: Boolean, current: Boolean?, enable: Boolean, spatialBlocked: Boolean,
    ) = supported && current != null && current != enable && usesLhdc(status) && (!enable || !spatialBlocked)

    fun options(status: A2dpStatus, lastClassic: List<A2dpCodecOption> = emptyList()): List<ProtocolOption> = buildList {
        val leavingLe = status.lowEnergy?.enabled == true
        // While LE is active the stack may retain only a partial classic capability list.
        val useHistory = leavingLe && lastClassic.isNotEmpty() &&
            (status.codecs.isEmpty() || status.activeMediaTransport() != MediaTransport.A2DP)
        val codecs = if (useHistory) lastClassic else status.codecs
        codecs.distinctBy { it.id }.mapNotNull { option ->
            option.label()?.let { ProtocolOption(it, ProtocolKind.CODEC, option.id) }
        }.filterNot { status.lowEnergy != null && it.name.equals("LC3", true) }
            .sortedBy {
                when {
                    it.name.startsWith("LHDC", true) -> 0
                    it.name.equals("AAC", true) -> 1
                    it.name.equals("SBC", true) -> 3
                    else -> 2
                }
            }.forEach { add(it) }
        // Until the first A2DP connection we cannot know which classic codecs will be selectable.
        if (leavingLe && isEmpty()) add(ProtocolOption("A2DP", ProtocolKind.CLASSIC))
        if (status.lowEnergy != null) add(ProtocolOption("LC3", ProtocolKind.LE))
    }

    fun matches(option: ProtocolOption, status: A2dpStatus): Boolean = when (option.kind) {
        ProtocolKind.LE -> status.activeMediaTransport() == MediaTransport.LE_AUDIO &&
            status.leAudio?.codecName.equals("LC3", true)
        ProtocolKind.CODEC -> status.activeMediaTransport() == MediaTransport.A2DP &&
            option.id != null && option.id == status.codecId
        ProtocolKind.CLASSIC -> status.activeMediaTransport() == MediaTransport.A2DP
    }

    // A failed LE attempt may leave classic audio audible with the LE policy still enabled.
    // Tapping the active classic row must then be able to restore the classic policy.
    fun canSelect(option: ProtocolOption, status: A2dpStatus): Boolean =
        !matches(option, status) || (option.kind != ProtocolKind.LE && status.lowEnergy?.enabled == true)

    /** Selecting a codec never enables the earbud Hi-Res feature. Wait for each prerequisite
     * to be read back before sending the next command, even across a firmware reconnect. */
    fun next(target: ProtocolOption, status: A2dpStatus, hiRes: Boolean?, dual: Boolean): ProtocolStep {
        val le = status.lowEnergy
        if (le?.switchingTo != null) return ProtocolStep.WAIT
        if (target.kind == ProtocolKind.LE) return when {
            le == null -> ProtocolStep.UNAVAILABLE
            le.enabled -> if (matches(target, status)) ProtocolStep.CONFIRMED else ProtocolStep.WAIT
            !le.available -> ProtocolStep.UNAVAILABLE
            hiRes == null || status.activeMediaTransport() != MediaTransport.A2DP -> ProtocolStep.WAIT
            dual -> ProtocolStep.DISABLE_DUAL
            // The controller also reports a pending write or an unknown dual state here.
            // Do not advance until the earbud has confirmed that dual mode is off.
            status.dualBlockingLe -> ProtocolStep.WAIT
            hiRes -> ProtocolStep.DISABLE_HIRES
            else -> ProtocolStep.START_LE
        }
        if (le?.enabled == true) return if (le.available) ProtocolStep.STOP_LE else ProtocolStep.UNAVAILABLE
        if (status.activeMediaTransport() != MediaTransport.A2DP) return ProtocolStep.WAIT
        if (target.kind == ProtocolKind.CLASSIC) return ProtocolStep.CONFIRMED
        if (!status.canApply || hiRes == null || status.codecs.isEmpty()) return ProtocolStep.WAIT
        // A cached option from before LE must still exist on the freshly connected route.
        if (status.codecs.none { it.id == target.id && it.label() == target.name }) return ProtocolStep.UNAVAILABLE
        if (matches(target, status) && (status.requestedCodecId == null || status.requestedCodecId == target.id)) {
            return ProtocolStep.CONFIRMED
        }
        if (hiRes) return ProtocolStep.DISABLE_HIRES
        return ProtocolStep.SAVE_CODEC
    }
}

package moe.chenxy.oppopods.pods

import kotlinx.serialization.Serializable
import moe.chenxy.melody.core.protocol.OpoPacket

/** Only selected by the reviewed product IDs in RealmeLinkProfiles. */
enum class LinkAudio(val bands: Int, val switches: List<Int>) {
    TWS(0, emptyList()),
    NECK(1, listOf(8, 38)),
    ANC_NECK(3, listOf(8, 9, 26, 38));

    val bassQuery: Int? get() = when (bands) {
        1 -> Tier1Cmd.BASS_ENGINE_QUERY
        3 -> 0x012C
        else -> null
    }

    // Ignore truncated batches and contradictory duplicates, even when the legacy
    // feature parser can recover a partial list for other earphones.
    fun features(packet: OpoPacket): Map<Int, Boolean> {
        val p = packet.payload
        if (packet.cmd != 0x810D || p.size < 3 || p[0].toInt() != 0) return emptyMap()
        val start = if (p.size == 3) 1 else 2
        if (start == 2 && p.size != 2 + 2 * (p[1].toInt() and 255)) return emptyMap()
        val result = mutableMapOf<Int, Boolean>()
        for (i in start until p.size step 2) {
            val id = p[i].toInt() and 255
            if (id !in switches) continue
            if (id in result || p[i+1].toInt() !in 0..1) return emptyMap()
            result[id] = p[i+1].toInt() == 1
        }
        return result
    }

    // Reject the whole response if a band is missing, duplicated or outside its signed range.
    fun decode(packet: OpoPacket, state: LinkAudioState): LinkAudioState? {
        val p = packet.payload
        if (p.firstOrNull()?.toInt() != 0) return null
        if (packet.cmd == (VOLUME_QUERY or 0x8000)) {
            if (p.size != 2 || p[1].toInt() !in 0..1) return null
            return state.copy(enhanced = p[1].toInt() == 1)
        }
        val query = bassQuery ?: return null
        if (packet.cmd != (query or 0x8000)) return null
        if (bands == 1 && p.size != 4) return null
        if (bands == 3 && (p.size != 14 || p[1].toInt() != 3)) return null
        val values = mutableMapOf<Int, BassEngineState>()
        repeat(bands) { i ->
            val pos = if (bands == 1) 1 else 2 + i * 4
            val min = p[pos].toInt()
            val max = p[pos+1].toInt()
            val current = p[pos+2].toInt()
            val band = if (bands == 1) 1 else p[pos+3].toInt()
            if (min >= max || current !in min..max || band !in 1..bands || band in values) return null
            values[band] = BassEngineState(min, max, current, known = true)
        }
        return state.copy(levels = values)
    }

    data class Write(val cmd: Int, val payload: ByteArray, val query: Int)

    /** 0 is volume enhancement. Positive numbers are hardware band IDs. */
    fun write(state: LinkAudioState, band: Int, value: Int): Write? {
        if (band == 0) {
            if (state.enhanced == null || value !in 0..1) return null
            return Write(VOLUME_SET, byteArrayOf(value.toByte()), VOLUME_QUERY)
        }
        if (band !in 1..bands || state.levels.size != bands) return null
        val level = state.levels[band] ?: return null
        if (!level.known || value !in level.minValue..level.maxValue) return null
        val bytes = byteArrayOf(level.minValue.toByte(), level.maxValue.toByte(), value.toByte())
        return Write(Tier1Cmd.BASS_ENGINE_SET, if (bands == 1) bytes else bytes + band.toByte(),
            bassQuery ?: return null)
    }

    companion object {
        const val AUTO_ANSWER = 8
        const val WIND = 26
        const val FIND_PHONE = 38
        const val VOLUME_QUERY = 0x0110
        const val VOLUME_SET = 0x0407
        const val CYCLE = 1
        fun validCycle(type: Int, mask: Int) =
            type == CYCLE && mask in setOf(3, 9, 10, 11) // at least two of off, transparency, ANC
    }
}

@Serializable
data class LinkAudioState(
    val enhanced: Boolean? = null,
    val levels: Map<Int, BassEngineState> = emptyMap(),
    val switches: Map<Int, Boolean> = emptyMap(),
) {
    fun value(band: Int): Int? = if (band == 0) enhanced?.let { if (it) 1 else 0 }
        else levels[band]?.currentValue
}

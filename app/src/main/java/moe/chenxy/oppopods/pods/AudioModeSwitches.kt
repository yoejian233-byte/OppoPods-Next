package moe.chenxy.oppopods.pods

/** Hi-Res changes can restart the bud's Bluetooth link. Never retain a socket or a Context. */
internal class AudioModeSwitches {
    private class Change(val start: Long, val link: Int, var spatial: Int?, var resumedLink: Int? = null) {
        var restarting = false
        fun valid(now: Long) = now - start in 0L..(if (restarting) REBOOT_WINDOW_MS else WINDOW_MS)
    }
    private val changes = mutableMapOf<String, Change>()

    @Synchronized
    fun begin(mac: String, now: Long, link: Int, spatial: Int? = null) {
        changes.entries.removeAll { !it.value.valid(now) }
        changes[mac] = Change(now, link, spatial)
    }

    // Clip2 with two sources can take nearly nine seconds to return. Only extend
    // the original deadline if this exact control channel dropped soon after the write.
    @Synchronized
    fun linkLost(mac: String, now: Long, link: Int) {
        val change = changes[mac] ?: return
        if (change.link == link && now - change.start in 0L..2_000L) change.restarting = true
    }

    @Synchronized
    fun clear(mac: String) { changes.remove(mac) }

    // A batched advertisement captured before this write is not a new lid edge.
    @Synchronized
    fun clearForCover(mac: String, observedAt: Long) {
        if (changes[mac]?.let { observedAt >= it.start } == true) changes.remove(mac)
    }

    @Synchronized
    fun cancelSpatial(mac: String) { changes[mac]?.spatial = null }

    private fun recent(mac: String, now: Long): Change? =
        changes[mac]?.takeIf { it.valid(now) }

    @Synchronized
    fun consumeReconnect(mac: String, now: Long, link: Int): Boolean {
        val change = recent(mac, now) ?: return false
        if (link == change.link || change.resumedLink != null) return false
        change.resumedLink = link
        return true
    }

    @Synchronized
    fun waiting(mac: String, now: Long) = recent(mac, now)?.spatial != null

    @Synchronized
    fun settling(mac: String, now: Long, link: Int): Boolean =
        recent(mac, now)?.let { it.link == link && now - it.start < SETTLE_MS } == true

    /** Only claim a request after a real Hi-Res OFF readback. On non-restarting models
     * leave time for a late disconnect before writing to the original socket. */
    @Synchronized
    fun takeSpatial(mac: String, now: Long, link: Int, hiRes: Boolean): Int? {
        val change = recent(mac, now) ?: return null
        if (change.resumedLink != null && link != change.resumedLink) return null
        if (hiRes || (link == change.link && now - change.start < SETTLE_MS)) return null
        return change.spatial.also { change.spatial = null }
    }

    companion object {
        const val SETTLE_MS = 1_600L
        const val WINDOW_MS = 8_000L
        private const val REBOOT_WINDOW_MS = 15_000L
    }
}

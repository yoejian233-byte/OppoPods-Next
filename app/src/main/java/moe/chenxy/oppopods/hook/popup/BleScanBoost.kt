package moe.chenxy.oppopods.hook.popup

/** Main-thread deadlines in elapsedRealtime. Window lifetime never renews a boost. */
internal class BleScanBoost {
    private var radioUntil = 0L
    private val openingUntil = mutableMapOf<String, Long>()

    fun onUnlock(now: Long) {
        radioUntil = maxOf(radioUntil, now + 15_000L)
    }

    fun onAclConnected(now: Long) {
        radioUntil = maxOf(radioUntil, now + 10_000L)
    }

    fun onOpening(address: String, now: Long) {
        openingUntil[address.uppercase()] = now + 20_000L
    }

    // Only a window created for the current ticket can shorten this device's deadline.
    // A slow or duplicate receipt must never extend it or shorten another handshake.
    fun onWindowAttached(address: String, now: Long) {
        val key = address.uppercase()
        val deadline = openingUntil[key] ?: return
        openingUntil[key] = minOf(deadline, now + 10_000L)
    }

    fun remainingMs(now: Long): Long {
        openingUntil.values.removeAll { it <= now }
        return maxOf(radioUntil, openingUntil.values.maxOrNull() ?: 0L, now) - now
    }

    fun clear() {
        openingUntil.clear()
        radioUntil = 0L
    }
}

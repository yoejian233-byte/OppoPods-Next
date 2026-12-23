package moe.chenxy.oppopods.pods

/** Per MAC. A closed case can keep a perfectly live RFCOMM socket long after UI dismissal. */
internal class PodLinkState {
    enum class Change { PARK, RESUME, NONE }

    @Volatile var parked = false
        private set
    // A surviving socket can miss the capability / notification queries while parked.
    // A normal reopen only needs a fresh status query.
    @Volatile var needsBootstrap = true
        private set

    @Synchronized fun socketOpened() { needsBootstrap = true }
    @Synchronized fun bootstrapSent() { if (!parked) needsBootstrap = false }

    // A complete, matching query is required. Battery or radio liveness cannot
    // independently establish the state of a lid.
    fun reportsOpen(expected: Int?, seq: Int, payload: ByteArray): Boolean =
        readCover(expected, seq, payload)?.boxCoverClosed == false

    @Synchronized fun recoveryStatus(expected: Int?, seq: Int, payload: ByteArray): WearStatus? {
        if (!parked) return null
        val status = readCover(expected, seq, payload) ?: return null
        return status.takeIf { it.boxCoverClosed == false || earbudOutside(it) }
    }

    private fun readCover(expected: Int?, seq: Int, payload: ByteArray): WearStatus? {
        if (expected != seq || payload.size < 4 || payload[0].toInt() != 0) return null
        val count = payload[1].toInt() and 0xff
        if (payload.size != 2 + count * 2) return null
        fun raw(component: Int): Int? {
            val i = (0 until count).singleOrNull { payload[2 + it * 2].toInt() == component } ?: return null
            return payload[3 + i * 2].toInt() and 0xff
        }
        val lid = raw(WearComponent.CASE) ?: return null
        return WearStatus(
            left = raw(WearComponent.LEFT)?.let(WearState::fromValue),
            right = raw(WearComponent.RIGHT)?.let(WearState::fromValue),
            boxCoverClosed = (lid and 4) == 0,
        )
    }

    @Synchronized fun canProbeCover(nowMs: Long, live: Boolean): Boolean =
        live && canRecoverOnNewAcl(nowMs)

    private var lastRefresh: Long? = null
    private var retries = 0
    private var readySince: Long? = null
    private var latestCoverReportMs = Long.MIN_VALUE
    private var tentativeCloseMs: Long? = null
    @Volatile var backingOff = false
        private set

    @Synchronized
    fun acceptBleCoverReport(observedAt: Long): Boolean {
        if (observedAt <= latestCoverReportMs) return false
        latestCoverReportMs = observedAt
        return true
    }

    @Synchronized
    fun recordCoverReport(observedAt: Long) {
        latestCoverReportMs = maxOf(latestCoverReportMs, observedAt)
    }

    @Synchronized
    fun canParkOnBleClose(wear: WearStatus, handshakeReady: Boolean, bothCharging: Boolean): Boolean {
        // The case may be closed while one earbud is in use.
        if (earbudOutside(wear)) return false
        return !handshakeReady || bothCharging ||
            (wear.left == WearState.IN_CASE && wear.right == WearState.IN_CASE)
    }

    @Synchronized
    fun canRecoverOnNewAcl(nowMs: Long): Boolean =
        parked && tentativeCloseMs?.let { nowMs - it >= BLE_CLOSE_RECOVERY_MS } == true

    fun earbudOutside(wear: WearStatus): Boolean =
        wear.left == WearState.WEARING || wear.left == WearState.REMOVED ||
            wear.right == WearState.WEARING || wear.right == WearState.REMOVED

    // A connected socket alone is not a handshake. Don't allow a socket that
    // immediately drops on every attempt to reset the retry budget forever.
    @Synchronized
    fun ready(now: Long) {
        readySince = now
        backingOff = false
    }

    @Synchronized
    fun resetRetries() {
        retries = 0
        readySince = null
        backingOff = false
    }

    @Synchronized
    fun retryDelay(now: Long): Long {
        if (readySince?.let { now - it >= 5_000L } == true) retries = 0
        readySince = null
        val delay = QUICK_RETRIES.getOrNull(retries)
        backingOff = delay == null
        if (delay != null) retries++
        return delay ?: 120_000L
    }

    companion object {
        private val QUICK_RETRIES = longArrayOf(120, 200, 350, 600, 1_000)
        // A new Classic ACL outside the early connection window can recover a missed BLE open.
        private const val BLE_CLOSE_RECOVERY_MS = 2_000L
    }

    @Synchronized
    fun update(mergedWear: WearStatus, reportAtMs: Long? = null, confirmedCover: Boolean = false): Change {
        val shouldPark = mergedWear.boxCoverClosed == true && !earbudOutside(mergedWear)
        if (!shouldPark || confirmedCover) {
            tentativeCloseMs = null
        } else if (!parked) {
            tentativeCloseMs = reportAtMs
        }
        if (parked == shouldPark) return Change.NONE
        parked = shouldPark
        resetRetries()
        lastRefresh = null
        return if (shouldPark) Change.PARK else Change.RESUME
    }

    // Caller holds the per-session lock from this check through scheduling.
    // A null source means a request to restore a missing socket, never to replace a live one.
    fun allowRetry(
        liveSocket: Any?, failedSocket: Any?, connecting: Boolean, scheduled: Boolean,
        connectFailed: Boolean, immediate: Boolean,
    ): Boolean {
        if (parked || liveSocket !== failedSocket) return false
        if (scheduled && !(immediate && backingOff)) return false
        return failedSocket != null || connectFailed || !connecting
    }

    fun connectionState(tracked: Boolean, hasBatteryOnSocket: Boolean, pending: Boolean): String = when {
        parked || !tracked -> "disconnected"
        hasBatteryOnSocket -> "connected"
        pending && !backingOff -> "connecting"
        else -> "disconnected"
    }

    @Synchronized
    fun allowRefresh(now: Long): Boolean {
        if (parked || lastRefresh?.let { now - it < 1_000L } == true) return false
        lastRefresh = now
        return true
    }
}

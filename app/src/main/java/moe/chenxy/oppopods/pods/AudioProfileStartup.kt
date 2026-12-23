package moe.chenxy.oppopods.pods

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull

/** One startup window per device. ACL, SPP and HFP can all arrive on different threads. */
internal class AudioProfileStartup {
    // X3 initiates Classic while advertising its lid. Repeatedly paging it from
    // the phone can cause CONTROLLER_BUSY followed by a ~3 s security timeout.
    private val classicReady = CompletableDeferred<Unit>()

    fun transportReady() { classicReady.complete(Unit) }

    suspend fun awaitIncomingClassic(openedAt: Long, now: Long): Boolean {
        val remaining = (CLASSIC_GRACE_MS - (now - openedAt)).coerceIn(0L, CLASSIC_GRACE_MS)
        return classicReady.isCompleted || withTimeoutOrNull(remaining) { classicReady.await() } != null
    }

    private var firstReadyMs: Long? = null
    private var fallback: Job? = null

    @Synchronized
    fun inStartupWindow(nowMs: Long): Boolean =
        firstReadyMs?.let { nowMs - it in 0L until STARTUP_MS } == true

    @Synchronized
    fun schedule(nowMs: Long, start: () -> Job) {
        if (inStartupWindow(nowMs) || fallback?.isActive == true) return
        firstReadyMs = nowMs
        fallback = start()
    }

    @Synchronized
    fun cancel() {
        firstReadyMs = null
        fallback?.cancel()
        fallback = null
    }

    companion object {
        const val CLASSIC_GRACE_MS = 800L
        const val FALLBACK_MS = 600L
        private const val STARTUP_MS = 2_000L
    }
}

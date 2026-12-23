package moe.chenxy.oppopods.pods

import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AudioProfileStartupTest {
    @Test fun incomingClassicReleasesOnlyMatchingBleAttempt() = runBlocking {
        val x3 = AudioProfileStartup()
        val clip = AudioProfileStartup()
        val wait = async(start = CoroutineStart.UNDISPATCHED) { x3.awaitIncomingClassic(100L, 155L) }
        clip.transportReady()
        assertFalse(wait.isCompleted)
        x3.transportReady()
        assertTrue(wait.await())
        assertTrue(x3.awaitIncomingClassic(100L, 1050L))
    }

    @Test fun missedAclFallsBackAndCancelledHintDoesNotStartLate() = runBlocking {
        val x3 = AudioProfileStartup()
        assertFalse(x3.awaitIncomingClassic(0L, AudioProfileStartup.CLASSIC_GRACE_MS))
        val wait = async(start = CoroutineStart.UNDISPATCHED) { x3.awaitIncomingClassic(0L, 60L) }
        wait.cancel()
        x3.transportReady()
        wait.join()
        assertTrue(wait.isCancelled)
    }

    @Test fun x3CollisionDoesNotEndStartupOrRestartTimer() {
        val session = AudioProfileStartup()
        val fallback = Job()
        session.schedule(0L) { fallback } // ACL
        for (time in listOf(140L, 178L)) assertTrue(session.inStartupWindow(time))
        session.schedule(195L) { error("SPP must not rearm") }
        fallback.complete()
        session.schedule(680L) { error("HFP must not rearm") }
        assertFalse(session.inStartupWindow(2_000L))
    }

    @Test fun bleHintAloneDoesNotProtectAConnection() {
        val session = AudioProfileStartup()
        assertFalse(session.inStartupWindow(0L))
        assertFalse(session.inStartupWindow(10_000L))
    }

    @Test fun closingOrDisconnectingCancelsPendingWorkAndReopenStartsFresh() {
        val session = AudioProfileStartup()
        val first = Job()
        session.schedule(100L) { first }
        session.cancel()
        assertTrue(first.isCancelled)
        assertFalse(session.inStartupWindow(101L))
        val next = Job()
        session.schedule(102L) { next }
        assertTrue(session.inStartupWindow(103L))
        session.cancel()
        assertTrue(next.isCancelled)
    }

    @Test fun separateDevicesDoNotCancelEachOther() {
        val clip = AudioProfileStartup()
        val x3 = AudioProfileStartup()
        val secondJob = Job()
        x3.schedule(10L) { Job() }
        clip.schedule(10L) { secondJob }
        x3.cancel()
        assertTrue(secondJob.isActive)
        assertTrue(clip.inStartupWindow(20L))
        clip.cancel()
    }
}

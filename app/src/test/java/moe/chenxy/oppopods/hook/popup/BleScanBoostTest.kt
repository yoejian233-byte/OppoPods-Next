package moe.chenxy.oppopods.hook.popup

import org.junit.Assert.assertEquals
import org.junit.Test

class BleScanBoostTest {
    private val boost = BleScanBoost()
    private val x3 = "AA:01"
    private val clip = "BB:02"

    @Test fun aVisibleWindowDoesNotKeepScanningAtHighDuty() {
        boost.onOpening(x3, 1_000)
        boost.onWindowAttached(x3.lowercase(), 1_500)
        assertEquals(10_000L, boost.remainingMs(1_500))
        assertEquals(1L, boost.remainingMs(11_499))
        assertEquals(0L, boost.remainingMs(11_500))
        assertEquals(0L, boost.remainingMs(301_000))
    }

    @Test fun handshakeWithoutWindowHasAFiniteDeadline() {
        boost.onOpening(x3, 100)
        assertEquals(1L, boost.remainingMs(20_099))
        assertEquals(0L, boost.remainingMs(20_100))
        boost.onWindowAttached(x3, 21_000)
        assertEquals(0L, boost.remainingMs(21_000))
    }

    @Test fun slowOrRepeatedWindowReceiptsNeverExtendTheDeadline() {
        boost.onOpening(x3, 0)
        boost.onWindowAttached(x3, 16_000)
        assertEquals(4_000L, boost.remainingMs(16_000))
        boost.onWindowAttached(x3, 19_900)
        assertEquals(100L, boost.remainingMs(19_900))
    }

    @Test fun secondHeadsetKeepsItsOwnHandshakeDuringHandover() {
        boost.onOpening(clip, 0)
        boost.onOpening(x3, 4_000)
        boost.onWindowAttached(clip, 4_200)
        assertEquals(19_800L, boost.remainingMs(4_200))
        boost.onWindowAttached(x3, 6_000)
        assertEquals(10_000L, boost.remainingMs(6_000))
        assertEquals(0L, boost.remainingMs(16_000))
    }

    @Test fun quickReopenReplacesOnlyItsOwnWindowGracePeriod() {
        boost.onOpening(x3, 0)
        boost.onWindowAttached(x3, 500)
        boost.onOpening(x3, 9_500)
        assertEquals(19_000L, boost.remainingMs(10_500))
        boost.onWindowAttached(x3, 10_600)
        assertEquals(0L, boost.remainingMs(20_600))
    }

    @Test fun independentUnlockAndAclDeadlinesSurviveWindowConfirmation() {
        boost.onUnlock(0)
        boost.onOpening(x3, 100)
        boost.onWindowAttached(x3, 200)
        assertEquals(4_800L, boost.remainingMs(10_200))
        boost.onAclConnected(13_000)
        assertEquals(8_000L, boost.remainingMs(15_000))
        assertEquals(0L, boost.remainingMs(23_000))
    }

    @Test fun stoppingForScreenOffClearsAllBoosts() {
        boost.onUnlock(200)
        boost.onAclConnected(300)
        boost.onOpening(x3, 400)
        boost.onOpening(clip, 500)
        boost.clear()
        boost.onWindowAttached(clip, 550)
        assertEquals(0L, boost.remainingMs(550))
        boost.onUnlock(1_000)
        assertEquals(0L, boost.remainingMs(16_000))
    }
}

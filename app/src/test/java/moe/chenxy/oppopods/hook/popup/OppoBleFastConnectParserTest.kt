package moe.chenxy.oppopods.hook.popup

import moe.chenxy.oppopods.pods.BatteryParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OppoBleFastConnectParserTest {
    @Test fun scanRegistrationFailureRecoversWithoutTightLoop() {
        val recovery = ScanRecovery()
        assertEquals(5000L, recovery.nextDelay(false))
        assertEquals(10000L, recovery.nextDelay(false))
        assertEquals(40000L, recovery.nextDelay(true))
        repeat(8) { assertEquals(60000L, recovery.nextDelay(false)) }
        recovery.reset()
        assertEquals(5000L, recovery.nextDelay(false))
    }

    @Test
    fun `parses full OPPO 0x079A payload including box open and batteries`() {
        // productId = 0x067410 (LE: 10 74 06)
        // flagMask  = 0x003F (LE: 3F 00) -> fastPair + state + mac + earbuds + battery + color
        // magic     = 0x9801 (LE: 01 98)
        // pairState = 0x02
        // mac       = 40:72:18:D1:66:7D
        // earbuds   = 0x05 (bit0 == 1 -> box open)
        // battery   = L=95 charging (0x80|95 = 0xDF), R=90 (0x5A), Case=80 (0x50)
        // color     = 0x01
        val payload = byteArrayOf(
            0x10, 0x74, 0x06,
            0x3F, 0x00,
            0x01, 0x98.toByte(),
            0x02,
            0x40, 0x72, 0x18, 0xD1.toByte(), 0x66, 0x7D,
            0x05,
            0xDF.toByte(), 0x5A, 0x50,
            0x01,
        )

        val frame = OppoBleFastConnectParser.parseManufacturerData(
            OppoBleFastConnectParser.MANUFACTURER_ID_OPPO,
            payload,
        )!!

        assertEquals("067410", frame.productId)
        assertEquals(0x3F, frame.flagMask)
        assertEquals(0x02, frame.pairState)
        assertTrue(frame.candidateMacAddresses().contains("40:72:18:D1:66:7D"))
        assertTrue(frame.candidateMacAddresses().contains("7D:66:D1:18:72:40"))
        assertEquals(true, frame.isBoxOpen)
        assertFalse(frame.isBoxClose("OPPO Enco X3"))
        assertEquals(1, frame.colorId)

        val battery = frame.decodeBatteryOrNull()!!
        assertEquals(BatteryParser.BatteryInfo(95, true), battery.left)
        assertEquals(BatteryParser.BatteryInfo(90, false), battery.right)
        assertEquals(BatteryParser.BatteryInfo(80, false), battery.case)
    }

    @Test
    fun `detects box closed when earbuds status bit 0 is zero unless OnePlus`() {
        val payload = byteArrayOf(
            0x10, 0x74, 0x06,
            0x09, 0x00, // fastPair + earbudsStatus
            0x01, 0x98.toByte(),
            0x00, // bit 0 == 0 -> cover closed
        )

        val frame = OppoBleFastConnectParser.parseManufacturerData(
            OppoBleFastConnectParser.MANUFACTURER_ID_ONEPLUS,
            payload,
        )!!

        assertEquals(false, frame.isBoxOpen)
        assertTrue(frame.isBoxClose("OPPO Enco X3"))
        assertFalse(frame.isBoxClose("OnePlus Buds Pro 3"))
    }

    @Test
    fun `rejects wrong magic missing flag or unsupported manufacturer`() {
        val badMagic = byteArrayOf(0x10, 0x74, 0x06, 0x01, 0x00, 0x00, 0x98.toByte())
        val noFastPairFlag = byteArrayOf(0x10, 0x74, 0x06, 0x08, 0x00, 0x01, 0x98.toByte())
        val valid = byteArrayOf(0x10, 0x74, 0x06, 0x01, 0x00, 0x01, 0x98.toByte())

        assertNull(OppoBleFastConnectParser.parseManufacturerData(OppoBleFastConnectParser.MANUFACTURER_ID_OPPO, badMagic))
        assertNull(OppoBleFastConnectParser.parseManufacturerData(OppoBleFastConnectParser.MANUFACTURER_ID_OPPO, noFastPairFlag))
        assertNull(OppoBleFastConnectParser.parseManufacturerData(0x038F, valid))
        assertNull(OppoBleFastConnectParser.parseManufacturerData(OppoBleFastConnectParser.MANUFACTURER_ID_OPPO, valid.copyOf(6)))
    }

    @Test
    fun `battery decode treats 0x7F and invalid percentages safely`() {
        val payload = byteArrayOf(
            0x10, 0x74, 0x06,
            0x11, 0x00, // fastPair + battery
            0x01, 0x98.toByte(),
            0x7F, 0x7F, 0x50,
        )
        val frame = OppoBleFastConnectParser.parseManufacturerData(
            OppoBleFastConnectParser.MANUFACTURER_ID_OPPO,
            payload,
        )!!
        assertNull(frame.decodeBatteryOrNull())
    }

    @Test
    fun `transition tracker debounces repeated open frames and close bounce`() {
        val tracker = BleCoverTransitionTracker(reopenCooldownMs = 1_500L)
        val addr = "40:72:18:D1:66:7D"

        assertEquals(BleCoverTransitionTracker.Event.BOX_OPENED, tracker.onFrame(addr, true, nowMs = 1_000L))
        assertEquals(BleCoverTransitionTracker.Event.NONE, tracker.onFrame(addr, true, nowMs = 1_200L))
        assertEquals(BleCoverTransitionTracker.Event.BOX_CLOSED, tracker.onFrame(addr, false, nowMs = 2_000L))
        assertEquals(BleCoverTransitionTracker.Event.NONE, tracker.onFrame(addr, false, nowMs = 2_100L))
        // Bounce within 1500ms is ignored
        assertEquals(BleCoverTransitionTracker.Event.NONE, tracker.onFrame(addr, true, nowMs = 2_800L))
        assertTrue(tracker.wasRecentlyClosed(addr, nowMs = 2_800L))
        // After cooldown expires, genuine reopen fires again and clears recent-closed state
        assertEquals(BleCoverTransitionTracker.Event.BOX_OPENED, tracker.onFrame(addr, true, nowMs = 3_600L))
        assertFalse(tracker.wasRecentlyClosed(addr, nowMs = 3_600L))
    }

    @Test
    fun `transition tracker closes active popup even without prior BLE open`() {
        val tracker = BleCoverTransitionTracker(reopenCooldownMs = 1_500L)
        val addr = "40:72:18:D1:66:7D"

        assertEquals(
            BleCoverTransitionTracker.Event.NONE,
            tracker.onFrame(addr, false, nowMs = 1_000L, isPopupCurrentlyOpen = false),
        )
        assertEquals(
            BleCoverTransitionTracker.Event.BOX_CLOSED,
            tracker.onFrame(addr, false, nowMs = 1_500L, isPopupCurrentlyOpen = true),
        )
    }
    @Test fun repeatedContradictedX3FramesAreBoundedButFreshEdgesStillWork() {
        val tracker = BleCoverTransitionTracker()
        val close = BleCoverTransitionTracker.Event.BOX_CLOSED
        val none = BleCoverTransitionTracker.Event.NONE
        tracker.onFrame("X3", true, 100L)
        assertEquals(close, tracker.onFrame("X3", false, 1079L, true))
        tracker.rejectBleClose("X3", 1079L, 1182L)
        for (t in 1210L..11000L step 140L) assertEquals(none, tracker.onFrame("X3", false, t, true))
        assertEquals(close, tracker.onFrame("X3", false, 11182L, true))
        tracker.rejectBleClose("X3", 11182L, 11282L)
        assertEquals(close, tracker.onFrame("X3", false, 14500L, true))
        tracker.rejectBleClose("X3", 14500L, 14600L)
        tracker.onFrame("X3", true, 14700L, true)
        assertEquals(close, tracker.onFrame("X3", false, 14800L, true))
        tracker.rejectBleClose("X3", 14800L, 14900L)
        tracker.markClosedExternally("X3", 15000L)
        assertTrue(tracker.wasRecentlyClosed("X3", 15001L))
    }

    @Test fun x3DelayedCloseOnlyTargetsTheOriginalVisibleWindow() {
        val tracker = BleCoverTransitionTracker()
        tracker.onFrame("X3", true, 45672L)
        assertEquals(BleCoverTransitionTracker.Event.BOX_CLOSED, tracker.onFrame("X3", false, 46491L, true))
        assertEquals(BleCoverTransitionTracker.Event.NONE, tracker.onFrame("X3", false, 46513L))
        assertTrue(tracker.isCurrentClose("X3", 46491L))
        assertFalse(tracker.isCurrentClose("Clip2", 46491L))
        assertTrue(tracker.confirmReopen("X3", 46600L, 46600L))
        assertFalse(tracker.isCurrentClose("X3", 46491L))
        tracker.onFrame("X3", false, 47000L, true)
        assertFalse(tracker.isCurrentClose("X3", 46491L))
        assertTrue(tracker.isCurrentClose("X3", 47000L))
    }

    @Test fun classicFirstCloseCancelsOnlyThatPendingHandshakeOnce() {
        val tracker = BleCoverTransitionTracker()
        tracker.onClassicConnected("x3", 1000L)
        assertEquals(BleCoverTransitionTracker.Event.NONE, tracker.onFrame("Clip2", false, 1150L))
        assertEquals(BleCoverTransitionTracker.Event.NONE, tracker.onFrame("X3", false, 900L))
        assertEquals(BleCoverTransitionTracker.Event.BOX_CLOSED, tracker.onFrame("X3", false, 1200L))
        assertEquals(BleCoverTransitionTracker.Event.NONE, tracker.onFrame("X3", false, 1300L))
        assertEquals(BleCoverTransitionTracker.Event.BOX_OPENED, tracker.onFrame("X3", true, 3000L))
        tracker.onClassicConnected("Clip2", 4000L)
        assertEquals(BleCoverTransitionTracker.Event.NONE, tracker.onFrame("Clip2", false, 6100L))
    }

    @Test
    fun repeatedClosedFramesDoNotPostponeGenuineReopen() {
        val tracker = BleCoverTransitionTracker()
        val addr = "40:72:18:D1:66:7D"
        tracker.onFrame(addr, true, 100L)
        tracker.markClosedExternally(addr, 1_000L)
        for (t in 1_100L..3_300L step 100L) tracker.onFrame(addr, false, t)
        assertFalse(tracker.wasRecentlyClosed(addr, 3_354L, windowMs = 600L))
        assertEquals(BleCoverTransitionTracker.Event.BOX_OPENED, tracker.onFrame(addr, true, 3_354L))
        assertEquals(BleCoverTransitionTracker.Event.BOX_CLOSED, tracker.onFrame(addr, false, 3_400L))
        assertTrue(tracker.wasRecentlyClosed(addr, 3_410L, windowMs = 600L))
    }

    @Test fun clip2ReopenAfterDelayedCloseCanShowAndCloseAgain() {
        val tracker = BleCoverTransitionTracker()
        tracker.markClosedExternally("Clip2", 24_815L)
        assertTrue(tracker.wasRecentlyClosed("Clip2", 25_056L, 600L))
        assertTrue(tracker.confirmReopen("clip2", 24_973L, 25_055L))
        assertFalse(tracker.wasRecentlyClosed("Clip2", 25_056L, 600L))
        assertFalse(tracker.confirmReopen("clip2", 24_973L, 25_055L))
        assertEquals(BleCoverTransitionTracker.Event.BOX_CLOSED, tracker.onFrame("clip2", false, 25_260L))
    }

    @Test fun lateBatteryOrStaleReopenCannotUndoNewerClose() {
        val tracker = BleCoverTransitionTracker()
        tracker.onFrame("X3", true, 32_245L)
        tracker.onFrame("X3", false, 34_050L)
        assertFalse(tracker.confirmReopen("X3", 0L, 34_463L))
        assertFalse(tracker.confirmReopen("X3", 33_990L, 34_463L))
        assertFalse(tracker.confirmReopen("X3", 34_500L, 34_463L))
        assertFalse(tracker.confirmReopen("Clip2", 34_200L, 34_463L))
        assertTrue(tracker.wasRecentlyClosed("X3", 34_464L, 600L))
    }

    @Test fun sustainedBleReopenBeforeFirstHandshakeNeedsMoreThanOneFrame() {
        val tracker = BleCoverTransitionTracker()
        val none = BleCoverTransitionTracker.Event.NONE
        tracker.onFrame("X3", true, 900L)
        tracker.onFrame("X3", false, 1000L)
        assertEquals(none, tracker.onFrame("X3", true, 1150L))
        assertEquals(none, tracker.onFrame("X3", true, 1400L))
        assertEquals(none, tracker.onFrame("X3", false, 1500L))
        assertEquals(none, tracker.onFrame("X3", true, 1850L))
        assertEquals(none, tracker.onFrame("X3", true, 1900L))
        assertEquals(BleCoverTransitionTracker.Event.BOX_OPENED, tracker.onFrame("X3", true, 2150L))
        assertEquals(none, tracker.onFrame("X3", true, 2200L))
        assertEquals(none, tracker.onFrame("X3", false, 2010L))
        assertEquals(BleCoverTransitionTracker.Event.BOX_CLOSED, tracker.onFrame("X3", false, 2210L))
    }

    @Test fun repeatedClosedFrameInvalidatesQueuedReopenWithoutExtendingCooldown() {
        val tracker = BleCoverTransitionTracker()
        tracker.markClosedExternally("X3", 1_000L)
        tracker.onFrame("X3", false, 1_450L)
        assertFalse(tracker.confirmReopen("X3", 1_250L, 1_500L))
        assertFalse(tracker.wasRecentlyClosed("X3", 1_601L, 600L))
    }
}

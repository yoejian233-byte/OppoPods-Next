package moe.chenxy.oppopods.pods

import moe.chenxy.melody.core.protocol.OpoPacket
import org.junit.Assert.*
import org.junit.Test

class AudioControlRegressionTest {
    @Test fun systemRouteTransitionIsNotAManualChange() {
        val restore = WearRoutePolicy.Restore()
        restore.remember("X3", "speaker")
        assertFalse(restore.observe(null))
        assertFalse(restore.observe("X3"))
        assertFalse(restore.observe("speaker"))
        assertEquals("X3", restore.consume("speaker"))
        restore.remember("X3", "speaker")
        restore.observe("speaker")
        assertTrue(restore.observe("X3"))
        assertNull(restore.consume("speaker"))
    }

    @Test fun switchingToClip2AndThenBackToSpeakerCancelsX3Restore() {
        val restore = WearRoutePolicy.Restore()
        restore.remember("X3", "speaker")
        assertFalse(restore.observe("speaker"))
        assertTrue(restore.observe("Clip2"))
        restore.observe("speaker")
        assertNull(restore.consume("speaker"))
    }

    @Test fun restoreOnlyOnceAndNeverAcrossASessionOrDifferentSelection() {
        val restore = WearRoutePolicy.Restore()
        restore.remember("X3", "speaker")
        assertEquals("X3", restore.consume("speaker"))
        assertNull(restore.consume("speaker"))
        restore.remember("X3", "speaker")
        assertNull(restore.consume("Clip2"))
        assertNull(restore.consume("speaker"))
        restore.remember("X3", "speaker")
        restore.clear()
        assertNull(restore.consume("speaker"))
    }

    @Test fun firstSnapshotAndOneEarOutDoNotTriggerSpeaker() {
        val worn = WearStatus(WearState.WEARING, WearState.WEARING)
        val one = WearStatus(WearState.REMOVED, WearState.WEARING)
        val none = WearStatus(WearState.REMOVED, WearState.IN_CASE)
        val tracker = WearRoutePolicy.Tracker()
        assertNull(tracker.update(none))
        assertEquals(WearRoutePolicy.Target.HEADSET, tracker.update(worn))
        assertNull(tracker.update(one))
        assertEquals(WearRoutePolicy.Target.SPEAKER, tracker.update(none))
        assertEquals(WearRoutePolicy.Target.HEADSET, tracker.update(one))
        assertNull(tracker.update(worn))
    }

    @Test fun splitEarReportsWaitForBothAndForgetThePreviousConnection() {
        val tracker = WearRoutePolicy.Tracker()
        assertNull(tracker.update(WearStatus(left = WearState.WEARING)))
        assertNull(tracker.update(WearStatus(left = WearState.REMOVED)))
        assertNull(tracker.update(WearStatus(WearState.REMOVED, WearState.DISCONNECTED)))
        val out = WearStatus(WearState.REMOVED, WearState.IN_CASE)
        assertEquals(WearRoutePolicy.Target.SPEAKER, tracker.update(out))
        assertNull(tracker.update(out.copy(boxCoverClosed = true)))
        tracker.reset()
        assertNull(tracker.update(WearStatus(right = WearState.WEARING)))
        assertNull(WearRoutePolicy.Tracker().update(out))
    }

    @Test fun singleBudRemovalNeedsEvidenceForTheOtherSide() {
        val out = WearStatus(left = WearState.REMOVED, boxCoverClosed = true)
        assertNull(WearRoutePolicy.target(WearRoutePolicy.withCharging(out, false, false)))
        assertEquals(WearRoutePolicy.Target.SPEAKER,
            WearRoutePolicy.target(WearRoutePolicy.withCharging(out, false, true)))
        val wearing = out.copy(right = WearState.WEARING)
        assertEquals(wearing, WearRoutePolicy.withCharging(wearing, true, true))
    }

    @Test fun x3InCaseBudPowersDownBeforeOtherSideIsRemoved() {
        val tracker = WearRoutePolicy.Tracker()
        val one = WearStatus(WearState.WEARING, WearState.IN_CASE)
        val sleeping = one.copy(right = WearState.DISCONNECTED)
        val removed = sleeping.copy(left = WearState.REMOVED)
        assertNull(tracker.update(one))
        assertNull(tracker.update(sleeping))
        assertEquals(WearRoutePolicy.Target.SPEAKER, tracker.update(removed))
        val pending = tracker.revision
        assertEquals(WearRoutePolicy.Target.HEADSET, tracker.update(sleeping))
        assertNotEquals(pending, tracker.revision)
        tracker.reset()
        assertNull(tracker.update(sleeping))
        assertNull(tracker.update(removed))
        assertNull(tracker.current(removed))
    }

    @Test fun staleSpatialModeIsNotAConfirmationAndQueryWinsOverPush() {
        assertNull(SpatialSwitchResult.confirmedMode(null, 8, 8, 1))
        assertEquals(1, SpatialSwitchResult.confirmedMode(null, 8, 9, 1))
        assertEquals(0, SpatialSwitchResult.confirmedMode(0, 8, 9, 1))
    }

    @Test fun switchReadbackWinsAndUnknownValuesAreNotOff() {
        val id = GameModeFeature.FREE4_SPATIAL_SOUND.toByte()
        val on = OpoPacket(Cmd.SET_SPATIAL_SOUND_SWITCH_RESPONSE, 1, byteArrayOf(id, 1))
        val off = OpoPacket(Cmd.QUERY_STATUS_RESPONSE, 2, byteArrayOf(0, 1, id, 0))
        assertEquals(false, SpatialSwitchResult.value(off, on))
        assertEquals(true, SpatialSwitchResult.value(null, on))
        assertEquals(true, SpatialSwitchResult.value(null, on.copy(payload = byteArrayOf(0, id, 1))))
        assertNull(SpatialSwitchResult.value(null, on.copy(payload = byteArrayOf(2, id, 1))))
        assertNull(SpatialSwitchResult.value(null, on.copy(payload = byteArrayOf(0, 5, 1))))
        assertNull(SpatialSwitchResult.value(null, on.copy(payload = byteArrayOf(id, 2))))
        assertNull(SpatialSwitchResult.value(null, null))
    }
}

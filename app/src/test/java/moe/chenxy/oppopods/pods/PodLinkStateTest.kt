package moe.chenxy.oppopods.pods

import org.junit.Assert.*
import org.junit.Test

class PodLinkStateTest {
    @Test fun x3CloseSeventeenMillisecondsAfterAclCanOnlyProbeTheSurvivingLink() {
        val state = PodLinkState()
        state.update(WearStatus(boxCoverClosed = true), 29843L)
        assertFalse(state.canProbeCover(30000L, true))
        assertFalse(state.canProbeCover(32000L, false))
        assertTrue(state.canProbeCover(32000L, true))
        assertNull(state.recoveryStatus(1, 1, byteArrayOf(0, 3, 1, 4, 2, 4, 3, 0)))
        assertNull(state.recoveryStatus(1, 2, byteArrayOf(0, 1, 3, 4)))
        val outside = state.recoveryStatus(1, 1, byteArrayOf(0, 3, 1, 4, 2, 7, 3, 0))!!
        assertEquals(WearState.WEARING, outside.right)
        assertEquals(true, outside.boxCoverClosed)
        assertEquals(PodLinkState.Change.RESUME, state.update(outside))
        assertFalse(state.canProbeCover(33000L, true))
        state.update(WearStatus(boxCoverClosed = true), 35000L, confirmedCover = true)
        assertFalse(state.canProbeCover(38000L, true))
    }

    @Test fun visibleWindowRequiresCurrentExplicitCoverReplyToVetoBleClose() {
        val link = PodLinkState()
        val reply = byteArrayOf(0, 3, 1, 4, 2, 4, 3, 4)
        assertTrue(link.reportsOpen(6, 6, reply))
        assertFalse(link.reportsOpen(6, 5, reply))
        assertFalse(link.reportsOpen(6, 6, byteArrayOf(0, 1, 3, 0)))
        assertFalse(link.reportsOpen(6, 6, byteArrayOf(0, 1, 1, 4)))
    }

    @Test fun x3ReopensWithoutAnotherBleFrameOrClassicConnection() {
        val link = PodLinkState()
        link.socketOpened()
        val closedAt = 8360L
        val initial = WearStatus()
        assertTrue(link.acceptBleCoverReport(6207L))
        assertTrue(link.acceptBleCoverReport(closedAt))
        assertTrue(link.canParkOnBleClose(initial, handshakeReady = false, bothCharging = false))
        assertEquals(PodLinkState.Change.PARK, link.update(initial.copy(boxCoverClosed = true), closedAt))
        assertEquals("disconnected", link.connectionState(true, true, false))
        assertFalse(link.recoveryStatus(4, 4, byteArrayOf(0, 1, 3, 0))?.boxCoverClosed == false)
        assertTrue(link.recoveryStatus(5, 5, byteArrayOf(0, 1, 3, 4))?.boxCoverClosed == false)
        link.recordCoverReport(9810L)
        assertEquals(PodLinkState.Change.RESUME, link.update(initial.copy(boxCoverClosed = false), confirmedCover = true))
        assertFalse(link.acceptBleCoverReport(9400L))
        assertTrue(link.needsBootstrap)
        assertEquals("connecting", link.connectionState(true, false, true))
        link.bootstrapSent()
        assertEquals("connected", link.connectionState(true, true, false))
    }

    @Test fun parkedProbeRequiresAnExplicitNewOpenFromTheSameRequest() {
        val state = PodLinkState()
        val open = byteArrayOf(0, 3, 1, 4, 2, 4, 3, 4)
        assertFalse(state.recoveryStatus(11, 11, open)?.boxCoverClosed == false)
        state.update(WearStatus(boxCoverClosed = true))
        assertFalse(state.recoveryStatus(null, 11, open)?.boxCoverClosed == false)
        assertFalse(state.recoveryStatus(12, 11, open)?.boxCoverClosed == false)
        assertFalse(state.recoveryStatus(11, 11, open.copyOf(7))?.boxCoverClosed == false)
        assertFalse(state.recoveryStatus(11, 11, byteArrayOf(1, 1, 3, 4))?.boxCoverClosed == false)
        assertFalse(state.recoveryStatus(11, 11, byteArrayOf(0, 1, 3, 0))?.boxCoverClosed == false)
        assertFalse(state.recoveryStatus(11, 11, byteArrayOf(0, 2, 1, 4, 2, 4))?.boxCoverClosed == false)
        assertFalse(state.recoveryStatus(11, 11, byteArrayOf(0, 2, 3, 4, 3, 0))?.boxCoverClosed == false)
        assertTrue(state.recoveryStatus(11, 11, open)?.boxCoverClosed == false)
    }

    @Test fun interruptedBootstrapMustReplayOnSurvivingSocket() {
        val state = PodLinkState()
        state.socketOpened()
        val shut = WearStatus(boxCoverClosed = true)
        val open = WearStatus(boxCoverClosed = false)
        assertEquals(PodLinkState.Change.PARK, state.update(shut))
        state.bootstrapSent()
        assertEquals(PodLinkState.Change.RESUME, state.update(open))
        assertTrue(state.needsBootstrap)
        state.bootstrapSent()
        state.update(shut)
        state.update(open)
        assertFalse(state.needsBootstrap)
        state.socketOpened()
        assertTrue(state.needsBootstrap)
    }

    @Test fun simultaneousReaderAndWriterFailuresCannotReplaceTheRecoverySocket() {
        val link = PodLinkState()
        val old = Any()
        val fresh = Any()
        assertTrue(link.allowRetry(old, old, true, false, false, false))
        assertFalse(link.allowRetry(null, old, false, true, false, false))
        assertFalse(link.allowRetry(fresh, old, false, false, false, false))
        assertFalse(link.allowRetry(fresh, null, false, false, false, true))
        assertFalse(link.allowRetry(null, null, true, false, false, false))
        assertFalse(link.allowRetry(null, null, false, true, false, true))
        assertTrue(link.allowRetry(null, null, true, false, true, false))
        repeat(6) { link.retryDelay(0L) }
        assertTrue(link.allowRetry(null, null, false, true, false, true))
        link.update(closed)
        assertFalse(link.allowRetry(null, null, false, false, false, true))
    }

    @Test fun recoveredSessionGetsFastRetryWithoutAnEndlessLoop() {
        val link = PodLinkState()
        link.ready(100L)
        assertEquals(120L, link.retryDelay(8000L))
        for (delay in listOf(200L, 350L, 600L, 1000L)) {
            link.ready(8200L)
            assertEquals(delay, link.retryDelay(8400L))
            assertFalse(link.backingOff)
        }
        assertEquals(120_000L, link.retryDelay(9500L))
        assertTrue(link.backingOff)
        assertEquals("disconnected", link.connectionState(true, false, true))
        link.ready(12_000L)
        assertFalse(link.backingOff)
        assertEquals(120L, link.retryDelay(18_000L))
    }

    @Test fun repeatedCloseAndReopenNeverReplaysTheOldConnection() {
        val link = PodLinkState()
        repeat(100) {
            repeat(6) { link.retryDelay(20L) }
            assertEquals(PodLinkState.Change.PARK, link.update(closed))
            assertEquals("disconnected", link.connectionState(true, true, true))
            assertEquals(PodLinkState.Change.NONE, link.update(closed))
            assertEquals(PodLinkState.Change.RESUME, link.update(closed.copy(boxCoverClosed = false)))
            assertEquals("connecting", link.connectionState(true, false, true))
            assertEquals(120L, link.retryDelay(23L))
            link.ready(28L)
            assertEquals("connected", link.connectionState(true, true, true))
        }
    }

    @Test fun chargingCarriesWearEvidenceUntilFirstWearNotification() {
        assertTrue(DeviceControlPolicy.suggestWearing(3, 14, WearStatus(), bothCharging = true))
        assertFalse(DeviceControlPolicy.suggestWearing(3, 0, WearStatus(), bothCharging = true))
        assertFalse(DeviceControlPolicy.suggestWearing(3, 14, WearStatus(left = WearState.WEARING), true))
    }

    @Test fun rejectedAncRequiresPositiveEvidenceBeforeSuggestingWear() {
        val notWorn = WearStatus(WearState.REMOVED, WearState.IN_CASE)
        assertTrue(DeviceControlPolicy.suggestWearing(3, 14, notWorn))
        assertFalse(DeviceControlPolicy.suggestWearing(1, 14, notWorn))
        assertFalse(DeviceControlPolicy.suggestWearing(5, null, notWorn))
        assertFalse(DeviceControlPolicy.suggestWearing(5, 14, WearStatus()))
        assertFalse(DeviceControlPolicy.suggestWearing(5, 14, notWorn.copy(right = WearState.WEARING)))
    }

    private val x3 = PodLinkState()
    private val closed = WearStatus(WearState.IN_CASE, WearState.IN_CASE, boxCoverClosed = true)

    @Test fun closeWhileRfcommStillLiveCannotReplayConnected() {
        assertEquals("connected", x3.connectionState(true, true, false))
        assertEquals(PodLinkState.Change.PARK, x3.update(closed))
        repeat(1500) {
            assertEquals("disconnected", x3.connectionState(true, true, true))
            assertFalse(x3.allowRefresh(it * 32L))
            assertEquals(PodLinkState.Change.NONE, x3.update(closed))
        }
    }

    @Test fun closeBeforeFirstBatteryThenReopenWaitsForFreshBattery() {
        x3.update(WearStatus(boxCoverClosed = true))
        assertEquals("disconnected", x3.connectionState(true, false, true))
        assertEquals(PodLinkState.Change.RESUME, x3.update(closed.copy(boxCoverClosed = false)))
        assertEquals("connecting", x3.connectionState(true, false, true))
        assertEquals("connected", x3.connectionState(true, true, false))
        assertEquals("disconnected", x3.connectionState(false, true, true))
    }

    @Test fun eitherBudOutKeepsConnectionAndReturningLastBudParksIt() {
        assertEquals(PodLinkState.Change.NONE, x3.update(closed.copy(left = WearState.WEARING)))
        assertEquals(PodLinkState.Change.NONE, x3.update(closed.copy(right = WearState.REMOVED)))
        assertEquals("connected", x3.connectionState(true, true, false))
        assertEquals(PodLinkState.Change.PARK, x3.update(closed))
        assertEquals(PodLinkState.Change.RESUME, x3.update(closed.copy(right = WearState.WEARING)))
    }

    @Test fun bleCloseProtectsPendingHandshakeAndBecomesRecoverableOnNewClassicAcl() {
        val link = PodLinkState()
        assertTrue(link.acceptBleCoverReport(100L))
        assertTrue(link.canParkOnBleClose(WearStatus(), handshakeReady = false, bothCharging = false))
        assertEquals(PodLinkState.Change.PARK, link.update(closed, reportAtMs = 100L))
        assertEquals("disconnected", link.connectionState(true, true, false))
        assertFalse(link.canRecoverOnNewAcl(1_999L))
        assertTrue(link.canRecoverOnNewAcl(2_100L))
        assertEquals(PodLinkState.Change.RESUME, link.update(closed.copy(boxCoverClosed = false)))
        assertFalse(link.canRecoverOnNewAcl(2_100L))
    }

    @Test fun explicitCaseReportOverridesLateBleAndRequiresFreshReopen() {
        val link = PodLinkState()
        link.acceptBleCoverReport(500L)
        link.update(closed, reportAtMs = 500L)
        link.recordCoverReport(600L)
        assertEquals(PodLinkState.Change.NONE, link.update(closed, confirmedCover = true))
        assertFalse(link.acceptBleCoverReport(550L))
        assertFalse(link.canRecoverOnNewAcl(100_000L))
        assertTrue(link.acceptBleCoverReport(700L))
        assertEquals(PodLinkState.Change.RESUME, link.update(closed.copy(boxCoverClosed = false)))
        assertFalse(link.acceptBleCoverReport(650L))
    }

    @Test fun bleCloseUsesPerEarbudEvidenceAndPreservesActiveUnknownWear() {
        val link = PodLinkState()
        assertFalse(link.canParkOnBleClose(closed.copy(left = WearState.WEARING), true, true))
        assertFalse(link.canParkOnBleClose(closed.copy(right = WearState.REMOVED), false, false))
        assertFalse(link.canParkOnBleClose(WearStatus(), true, false))
        assertTrue(link.canParkOnBleClose(closed, true, false))
        assertTrue(link.canParkOnBleClose(WearStatus(), true, true))
    }

    @Test fun coalescesRefreshBurstsButNeverBlocksAnotherMac() {
        val clip = PodLinkState()
        assertTrue(x3.allowRefresh(0))
        repeat(60) { assertFalse(x3.allowRefresh(15L * it)) }
        assertTrue(x3.allowRefresh(1000))
        x3.update(closed)
        assertTrue(clip.allowRefresh(1001))
        assertEquals("connected", clip.connectionState(true, true, false))
        x3.update(closed.copy(boxCoverClosed = false))
        assertTrue(x3.allowRefresh(1002))
    }
}

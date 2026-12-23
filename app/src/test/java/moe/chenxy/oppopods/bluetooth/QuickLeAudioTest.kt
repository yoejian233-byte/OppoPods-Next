package moe.chenxy.oppopods.bluetooth

import kotlinx.serialization.json.Json
import moe.chenxy.oppopods.config.LeAudioConfig
import org.junit.Assert.*
import org.junit.Test

class QuickLeAudioTest {
    private val x = "00:11:22:33:44:55"
    private val y = "AA:BB:CC:DD:EE:FF"

    @Test fun doesNotExposeUnbondedUnsupportedOrLeOnlyEndpoints() {
        assertTrue(QuickLeAudio.visible(true, true, true, 0))
        assertTrue(QuickLeAudio.visible(true, true, true, 100))
        assertFalse(QuickLeAudio.visible(true, true, false, 0))
        assertFalse(QuickLeAudio.visible(true, false, true, 100))
        assertFalse(QuickLeAudio.visible(false, true, true, 100))
        assertFalse(QuickLeAudio.visible(true, true, true, -1))
        assertFalse(QuickLeAudio.visible(true, true, true, null))
    }

    @Test fun activeOrConfiguredLeAndBothTransitionDirectionsBlockDual() {
        val classic = A2dpStatus(A2dpLockState.SYSTEM, lowEnergy = LowEnergyState(false, true))
        assertFalse(QuickLeAudio.blocksDual(classic))
        assertTrue(QuickLeAudio.blocksDual(classic, pending = true))
        for (target in listOf(true, false)) {
            assertTrue(QuickLeAudio.blocksDual(classic.copy(lowEnergy = LowEnergyState(false, false, target))))
        }
        assertTrue(QuickLeAudio.blocksDual(classic.copy(lowEnergy = LowEnergyState(true, false))))
        assertTrue(QuickLeAudio.blocksDual(classic.copy(leAudio = LeAudioStatus(true, true))))
        assertTrue(QuickLeAudio.blocksDual(classic.copy(routedTransport = MediaTransport.LE_AUDIO)))
        assertFalse(QuickLeAudio.blocksDual(classic.copy(leAudio = LeAudioStatus(true, false))))
    }

    @Test fun dualNeedsAnOffReadbackAndNoConcurrentWriteBeforeStartingLe() {
        assertTrue(QuickLeAudio.blocksLe(true, true, false))
        assertTrue(QuickLeAudio.blocksLe(null, true, false))
        assertTrue(QuickLeAudio.blocksLe(false, true, true))
        assertFalse(QuickLeAudio.blocksLe(false, true, false))
        assertFalse(QuickLeAudio.blocksLe(null, false, false))
    }

    @Test fun classicDeviceDoesNotInheritAnotherDevicesLeOrDualState() {
        val a = A2dpStatus(A2dpLockState.SYSTEM, lowEnergy = LowEnergyState(true, true))
        val b = A2dpStatus(A2dpLockState.SYSTEM, dualBlockingLe = true)
        assertTrue(QuickLeAudio.blocksDual(a))
        assertFalse(QuickLeAudio.blocksDual(b))
        assertFalse(a.dualBlockingLe)
        assertTrue(Json.decodeFromString<A2dpStatus>(Json.encodeToString(b)).dualBlockingLe)
    }

    @Test fun existingConflictCanBeClearedWithoutReenablingDual() {
        assertTrue(QuickLeAudio.canToggleDual(checked = true, blockedByLe = true))
        assertFalse(QuickLeAudio.canToggleDual(checked = false, blockedByLe = true))
        assertTrue(QuickLeAudio.canToggleDual(checked = false, blockedByLe = false))
    }

    @Test fun liveRouteAndPolicyMustAgree() {
        assertFalse(QuickLeAudio.ready(true, false, true, 100))
        assertFalse(QuickLeAudio.ready(true, true, false, 0))
        assertTrue(QuickLeAudio.ready(true, true, false, 100))
        assertFalse(QuickLeAudio.ready(false, true, true, 0))
        assertFalse(QuickLeAudio.ready(false, false, false, 0))
        assertTrue(QuickLeAudio.ready(false, false, true, 0))
    }

    @Test fun duplicateStaleCallAndOtherOutputRequestsAreRejected() {
        assertTrue(QuickLeAudio.canStart(true, 0, false, false, true, false))
        assertTrue(QuickLeAudio.canStart(false, 100, false, false, true, false))
        assertFalse(QuickLeAudio.canStart(true, 100, false, false, true, false))
        assertFalse(QuickLeAudio.canStart(true, 0, true, false, true, false))
        assertFalse(QuickLeAudio.canStart(true, 0, false, true, true, false))
        assertFalse(QuickLeAudio.canStart(true, 0, false, false, false, false))
        assertFalse(QuickLeAudio.canStart(true, 0, false, false, true, true))
    }

    @Test fun restoresEmptyOrExistingManualSelection() {
        for (original in listOf(LeAudioConfig(), LeAudioConfig(enabled = true),
            LeAudioConfig(enabled = true, deviceAddresses = setOf(x, y), gameContext = true),
            LeAudioConfig(enabled = true, deviceAddresses = setOf(y)))) {
            val active = original.withQuickDevice(x, true)
            assertTrue(active.enabled && x in active.deviceAddresses)
            assertEquals(original, active.withQuickDevice(x, false))
        }
    }

    @Test fun dormantSelectionDoesNotEnableOtherDevicesOrGetLostAfterRestart() {
        val original = LeAudioConfig(enabled = false, deviceAddresses = setOf(y))
        val active = original.withQuickDevice(x, true)
        assertEquals(setOf(x), active.deviceAddresses)
        val restored = Json.decodeFromString<LeAudioConfig>(Json.encodeToString(active))
        assertEquals(original, restored.withQuickDevice(x, false))
    }

    @Test fun quickSwitchesAreIndependent() {
        val both = LeAudioConfig().withQuickDevice(x, true).withQuickDevice(y, true)
        val one = both.withQuickDevice(x, false)
        assertEquals(setOf(y), one.deviceAddresses)
        assertTrue(one.enabled)
        assertEquals(LeAudioConfig(), one.withQuickDevice(y, false))
    }

    @Test fun oldPreferenceCallbacksCannotUndoLiveSelectionOrResurrectClearedEntries() {
        val original = LeAudioConfig(enabled = true, deviceAddresses = setOf(y))
        val active = original.withQuickDevice(x, true).nextRevision(original, 10)
        assertEquals(active, original.acceptSnapshot(active))
        assertSame(active, active.acceptSnapshot(original))
        val removed = active.withQuickDevice(x, false).nextRevision(active, 11)
        assertSame(removed, removed.acceptSnapshot(active))
        assertEquals(setOf(y), removed.deviceAddresses)
        assertTrue(removed.quickAdded.isEmpty())
    }

    @Test fun liveSelectionSurvivesRestartAndClockRollback() {
        val current = LeAudioConfig(enabled = true, revision = 900)
        val active = current.withQuickDevice(x, true).nextRevision(current, 500)
        assertEquals(901L, active.revision)
        val restored = Json.decodeFromString<LeAudioConfig>(Json.encodeToString(active))
        assertEquals(active, restored)
        assertEquals(902L, restored.withQuickDevice(x, false).nextRevision(restored, 901).revision)
        assertSame(restored, restored.acceptSnapshot(restored.copy(enabled = false)))
    }

    @Test fun unmanagedOrOutdatedStatusCannotStartSwitch() {
        val status = LowEnergyState(false, true, managed = true, configRevision = 7)
        assertFalse(QuickLeAudio.confirmed(null, 7))
        assertFalse(QuickLeAudio.confirmed(status.copy(managed = false), 7))
        assertFalse(QuickLeAudio.confirmed(status, 8))
        assertTrue(QuickLeAudio.confirmed(status, 7))
        assertTrue(QuickLeAudio.confirmed(status, 6))
        val decoded = Json.decodeFromString<LowEnergyState>(Json.encodeToString(status))
        assertEquals(status, decoded)
    }

    @Test fun oldHooksStillRequireExplicitManagedReadback() {
        val old = Json.decodeFromString<LowEnergyState>("""{"enabled":false,"available":true,"managed":true}""")
        assertNull(old.configRevision)
        assertTrue(QuickLeAudio.confirmed(old, 8))
        assertFalse(QuickLeAudio.confirmed(old.copy(managed = false), 8))
    }

    @Test fun interruptedQuickSelectionIsCleanedWithoutTouchingManualOrActiveDevices() {
        val off = LowEnergyState(false, true, managed = false)
        assertTrue(QuickLeAudio.shouldRemoveQuickEntry(true, off, false))
        assertFalse(QuickLeAudio.shouldRemoveQuickEntry(false, off, false))
        assertFalse(QuickLeAudio.shouldRemoveQuickEntry(true, off, true))
        assertFalse(QuickLeAudio.shouldRemoveQuickEntry(true, off.copy(enabled = true), false))
        assertFalse(QuickLeAudio.shouldRemoveQuickEntry(true, off.copy(switchingTo = true), false))
        assertFalse(QuickLeAudio.shouldRemoveQuickEntry(true, null, false))
    }

    @Test fun oldCommandsAndExplicitOffSurviveSerialization() {
        val old = Json.decodeFromString<AudioParameterCommand>("""{"id":45,"transport":"LE_AUDIO"}""")
        assertNull(old.lowEnergy)
        val off = AudioParameterCommand(777, lowEnergy = false)
        assertEquals(off, Json.decodeFromString<AudioParameterCommand>(Json.encodeToString(off)))
        val status = A2dpStatus(A2dpLockState.SYSTEM, lowEnergy = LowEnergyState(true, true, false))
        assertEquals(status, Json.decodeFromString<A2dpStatus>(Json.encodeToString(status)))
    }
}

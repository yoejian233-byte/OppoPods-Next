package moe.chenxy.oppopods.bluetooth

import kotlinx.serialization.json.Json
import moe.chenxy.oppopods.config.A2dpPreference
import moe.chenxy.oppopods.config.A2dpPreferences
import moe.chenxy.oppopods.config.LiveAudioPreferences
import org.junit.Assert.*
import org.junit.Test

class AudioProtocolTest {
    private val sbc = A2dpCodecOption("legacy:0", null, emptyList())
    private val aac = A2dpCodecOption("extended:2", "AAC", emptyList())
    private val lhdc = A2dpCodecOption("extended:48879", "LHDCv5", emptyList())
    private val classic = A2dpStatus(
        A2dpLockState.SYSTEM, active = true, canApply = true,
        codecId = lhdc.id, codec = lhdc.name, codecs = listOf(sbc, aac, lhdc),
        lowEnergy = LowEnergyState(false, true), routedTransport = MediaTransport.A2DP,
    )
    private val le = classic.copy(
        codecs = emptyList(), routedTransport = MediaTransport.LE_AUDIO,
        lowEnergy = LowEnergyState(true, true), leAudio = LeAudioStatus(true, true, codecName = "LC3"),
    )
    private val choices = AudioProtocol.options(classic)
    private val aacChoice = choices.single { it.name == "AAC" }
    private val lhdcChoice = choices.single { it.name == "LHDCv5" }
    private val lc3 = choices.single { it.name == "LC3" }

    @Test fun protocolLabelsAreBareAndUseLocalIds() {
        assertEquals(listOf("LHDCv5", "AAC", "SBC", "LC3"), choices.map { it.name })
        assertEquals("extended:2", aacChoice.id)
        assertEquals("AAC", legacyCodecName("legacy:1"))
        assertNull(legacyCodecName("extended:1"))
    }

    @Test fun offersOnlyAdvertisedCodecsAndDeduplicates() {
        val other = classic.copy(codecs = listOf(sbc, sbc), lowEnergy = null)
        assertEquals(listOf("SBC"), AudioProtocol.options(other, classic.codecs).map { it.name })
        assertEquals(ProtocolStep.UNAVAILABLE, AudioProtocol.next(aacChoice, other, true, false))
        assertEquals(ProtocolStep.UNAVAILABLE, AudioProtocol.next(lc3, other, false, false))
    }

    @Test fun selectionUsesActualRouteEvenWhenClassicStatusIsStale() {
        assertEquals(listOf(lc3), choices.filter { AudioProtocol.matches(it, le) })
        assertEquals(listOf(lhdcChoice), choices.filter { AudioProtocol.matches(it, classic.copy(requestedCodecId = aac.id)) })
        val unknown = classic.copy(hasMediaRoute = true, routedTransport = null)
        assertFalse(choices.any { AudioProtocol.matches(it, unknown) })
        assertFalse(AudioProtocol.usesLhdc(unknown))
    }

    @Test fun hiResRequiresConfirmedLhdcAndModelSupport() {
        assertTrue(AudioProtocol.canSetHiRes(classic, true, false, true, false))
        assertFalse(AudioProtocol.canSetHiRes(classic, false, false, true, false))
        assertFalse(AudioProtocol.canSetHiRes(classic, true, null, true, false))
        assertFalse(AudioProtocol.canSetHiRes(le, true, false, true, false))
        for (codec in listOf("AAC", "SBC", "LDAC", "LC3", "aptX")) {
            assertFalse(AudioProtocol.usesLhdc(classic.copy(codec = codec)))
        }
        assertFalse(AudioProtocol.usesLhdc(classic.copy(lowEnergy = LowEnergyState(false, true, true))))
        assertTrue(AudioProtocol.usesLhdc(classic.copy(codec = null, codecId = "legacy:13")))
    }

    @Test fun spatialConflictAllowsOnlyTurningHiResOff() {
        assertFalse(AudioProtocol.canSetHiRes(classic, true, false, true, true))
        assertTrue(AudioProtocol.canSetHiRes(classic, true, true, false, true))
    }

    @Test fun selectingLhdcDoesNotEnableHiRes() {
        val fromAac = classic.copy(codecId = aac.id, codec = "AAC")
        assertEquals(ProtocolStep.SAVE_CODEC, AudioProtocol.next(lhdcChoice, fromAac, false, false))
        assertEquals(ProtocolStep.CONFIRMED, AudioProtocol.next(lhdcChoice, classic, false, false))
        assertFalse(AudioProtocol.usesLhdc(fromAac.copy(requestedCodecId = lhdc.id)))
    }

    @Test fun selectingAacWaitsForHiResOffAndActualCodec() {
        assertEquals(ProtocolStep.WAIT, AudioProtocol.next(aacChoice, classic, null, false))
        assertEquals(ProtocolStep.DISABLE_HIRES, AudioProtocol.next(aacChoice, classic, true, false))
        assertEquals(ProtocolStep.SAVE_CODEC, AudioProtocol.next(aacChoice, classic, false, false))
        val requested = classic.copy(requestedCodecId = aac.id)
        assertFalse(AudioProtocol.matches(aacChoice, requested))
        val applied = requested.copy(codecId = aac.id, codec = "AAC")
        assertEquals(ProtocolStep.CONFIRMED, AudioProtocol.next(aacChoice, applied, false, false))
    }

    @Test fun blockedLeNeverTouchesHiRes() {
        assertEquals(ProtocolStep.DISABLE_DUAL, AudioProtocol.next(lc3, classic, true, true))
        assertEquals(ProtocolStep.WAIT, AudioProtocol.next(lc3, classic.copy(dualBlockingLe = true), true, false))
        val inCall = classic.copy(lowEnergy = LowEnergyState(false, false))
        assertEquals(ProtocolStep.UNAVAILABLE, AudioProtocol.next(lc3, inCall, true, false))
    }

    @Test fun leWaitsForBothPolicyAndActualRoute() {
        assertEquals(ProtocolStep.DISABLE_HIRES, AudioProtocol.next(lc3, classic, true, false))
        assertEquals(ProtocolStep.START_LE, AudioProtocol.next(lc3, classic, false, false))
        assertEquals(ProtocolStep.WAIT, AudioProtocol.next(lc3, classic.copy(lowEnergy = le.lowEnergy), false, false))
        assertEquals(ProtocolStep.CONFIRMED, AudioProtocol.next(lc3, le, false, false))
    }

    @Test fun returnFromLeRechecksAacSupportAndDoesNotBorrowCapabilities() {
        assertEquals(choices, AudioProtocol.options(le, classic.codecs))
        assertEquals(ProtocolStep.STOP_LE, AudioProtocol.next(aacChoice, le, false, false))
        assertEquals(ProtocolStep.WAIT, AudioProtocol.next(aacChoice, classic.copy(codecs = emptyList()), false, false))
        val reusedId = classic.copy(codecs = listOf(aac.copy(name = "Other")))
        assertEquals(ProtocolStep.UNAVAILABLE, AudioProtocol.next(aacChoice, reusedId, false, false))
        assertEquals(ProtocolStep.SAVE_CODEC, AudioProtocol.next(aacChoice, classic, false, false))
    }

    private val x3 = "AA:BB:CC:DD:EE:11"
    private val otherBuds = "AA:BB:CC:DD:EE:22"
    private val store = mutableMapOf<String, String>()
    private fun history(address: String = x3) =
        ClassicCodecHistory(address, store::get) { key, value -> store[key] = value }

    @Test fun reenteringOnLc3RestoresFullListAndSelectsAacInOneAction() {
        val v3 = A2dpCodecOption("extended:327273495295", "LHDC_V3", emptyList())
        val connected = classic.copy(codecs = classic.codecs + v3)
        history().record(connected)
        val restored = AudioProtocol.options(le, history(x3.lowercase()).codecs)
        assertEquals(listOf("LHDCv5", "LHDC_V3", "AAC", "SBC", "LC3"), restored.map { it.name })
        assertEquals(listOf(lc3), restored.filter { AudioProtocol.matches(it, le) })
        val target = restored.single { it.name == "AAC" }
        assertEquals(ProtocolStep.STOP_LE, AudioProtocol.next(target, le, false, false))
        assertEquals(ProtocolStep.WAIT, AudioProtocol.next(target, classic.copy(codecs = emptyList()), false, false))
        assertEquals(ProtocolStep.SAVE_CODEC, AudioProtocol.next(target, connected, false, false))
    }

    @Test fun historySurvivesDisconnectAndPartialClassicReportsUnderLe() {
        val page = history()
        page.record(classic)
        page.record(null)
        page.record(classic.copy(codecs = emptyList()))
        val partial = le.copy(codecs = listOf(sbc))
        page.record(partial)
        assertEquals(choices, AudioProtocol.options(partial, history().codecs))
        assertEquals(choices, AudioProtocol.options(le, history().codecs))
    }

    @Test fun classicHistoryIsIsolatedByAddress() {
        history().record(classic)
        assertTrue(history(otherBuds).codecs.isEmpty())
        history(otherBuds).record(classic.copy(codecs = listOf(sbc)))
        assertEquals(listOf(sbc), history(otherBuds).codecs)
        assertEquals(choices, AudioProtocol.options(le, history().codecs))
    }

    @Test fun changedLiveCapabilitiesReplaceHistoryAndBlockStaleChoice() {
        history().record(classic)
        val target = AudioProtocol.options(le, history().codecs).single { it.name == "AAC" }
        val changed = classic.copy(codecs = listOf(lhdc, sbc))
        assertEquals(ProtocolStep.UNAVAILABLE, AudioProtocol.next(target, changed, false, false))
        history().record(changed)
        assertEquals(listOf("LHDCv5", "SBC", "LC3"), AudioProtocol.options(le, history().codecs).map { it.name })
    }

    @Test fun damagedHistoryRecoversAndIdenticalPollsDoNotWriteAgain() {
        store[x3] = "{"
        var writes = 0
        val page = ClassicCodecHistory(x3, store::get) { key, value -> writes++; store[key] = value }
        assertTrue(page.codecs.isEmpty())
        page.record(classic)
        page.record(classic.copy(codecs = classic.codecs.reversed()))
        history().record(le)
        assertEquals(1, writes)
        assertEquals(choices, AudioProtocol.options(le, history().codecs))
    }

    @Test fun coldLeCanReturnToClassicWithoutPretendingAacIsSupported() {
        val cold = AudioProtocol.options(le)
        assertEquals(listOf("A2DP", "LC3"), cold.map { it.name })
        assertEquals(ProtocolStep.STOP_LE, AudioProtocol.next(cold.first(), le, null, true))
        assertEquals(ProtocolStep.CONFIRMED, AudioProtocol.next(cold.first(), classic, false, true))
    }

    @Test fun classicFallbackStillAllowsClearingLePolicy() {
        val fallback = classic.copy(lowEnergy = le.lowEnergy)
        assertTrue(AudioProtocol.matches(lhdcChoice, fallback))
        assertTrue(AudioProtocol.canSelect(lhdcChoice, fallback))
        assertEquals(ProtocolStep.STOP_LE, AudioProtocol.next(lhdcChoice, fallback, false, false))
        assertFalse(AudioProtocol.canSelect(lhdcChoice, classic))
        assertFalse(AudioProtocol.canSelect(lc3, le))
    }

    @Test fun transientRouteAndUnconfirmedHiResNeverTriggerLeWrite() {
        assertEquals(ProtocolStep.WAIT, AudioProtocol.next(lc3, classic, null, false))
        val other = classic.copy(routedTransport = null, hasMediaRoute = true)
        assertEquals(ProtocolStep.WAIT, AudioProtocol.next(lc3, other, true, false))
        val switching = classic.copy(lowEnergy = LowEnergyState(false, true, switchingTo = true))
        assertEquals(ProtocolStep.WAIT, AudioProtocol.next(aacChoice, switching, false, false))
    }

    @Test fun leAndA2dpLc3DoNotProduceTwoIdenticalRows() {
        val options = AudioProtocol.options(classic.copy(codecs = listOf(A2dpCodecOption("legacy:5", null, emptyList()))))
        assertEquals(listOf(lc3), options)
    }

    @Test fun lc3TakesPriorityButWaitsForDualReadback() {
        val dual = classic.copy(dualBlockingLe = true)
        assertEquals(ProtocolStep.DISABLE_DUAL, AudioProtocol.next(lc3, dual, true, true))
        assertEquals(ProtocolStep.WAIT, AudioProtocol.next(lc3, dual, true, false))
        assertEquals(ProtocolStep.DISABLE_HIRES, AudioProtocol.next(lc3, classic, true, false))
        assertEquals(ProtocolStep.START_LE, AudioProtocol.next(lc3, classic, false, false))
        assertEquals(ProtocolStep.CONFIRMED, AudioProtocol.next(lc3, le, false, false))
        assertTrue(QuickLeAudio.blocksDual(le))
        assertTrue(QuickLeAudio.blocksDual(classic, pending = true))
        assertFalse(QuickLeAudio.blocksDual(classic))
    }

    @Test fun unavailableLc3DoesNotDropDual() {
        val call = classic.copy(lowEnergy = LowEnergyState(false, false))
        assertEquals(ProtocolStep.UNAVAILABLE, AudioProtocol.next(lc3, call, true, true))
        assertEquals(ProtocolStep.WAIT, AudioProtocol.next(lc3, classic, null, true))
        assertEquals(ProtocolStep.SAVE_CODEC, AudioProtocol.next(aacChoice, classic, false, true))
    }

    @Test fun preferenceSurvivesLateRemoteUpdatesUntilConfirmed() {
        val live = LiveAudioPreferences()
        val previous = A2dpPreference(codecId = lhdc.id, revision = 1)
        val next = A2dpPreference(codecId = aac.id, revision = 2)
        live.submit("A", next)
        val stale = mapOf("A" to previous, "B" to previous)
        assertEquals(mapOf("A" to next, "B" to previous), live.merge(stale))
        assertEquals(next, live.merge(emptyMap())["A"])
        assertEquals(next, live.merge(mapOf("A" to next))["A"])
        assertEquals(stale, live.merge(stale))
    }

    @Test fun clearingPreferenceCancelsUnconfirmedChangeForThisAddressOnly() {
        val live = LiveAudioPreferences()
        val value = A2dpPreference(codecId = aac.id, revision = 1)
        live.submit("A", value)
        live.submit("B", value)
        live.submit("A", A2dpPreference())
        assertEquals(mapOf("B" to value), live.merge(mapOf("A" to value)))
        assertEquals(mapOf("B" to value), live.merge(emptyMap()))
    }

    @Test fun classicCommandUsesValidatedPerDevicePreference() {
        val preference = A2dpPreference(codecId = aac.id, revision = 1)
        val command = AudioParameterCommand(4L, classic = preference)
        assertEquals(command, Json.decodeFromString<AudioParameterCommand>(Json.encodeToString(command)))
        assertTrue(A2dpPreferences.validRequest(preference))
        assertTrue(A2dpPreferences.validRequest(A2dpPreference()))
        assertFalse(A2dpPreferences.validRequest(preference.copy(codecId = "unknown")))
        assertFalse(A2dpPreferences.validRequest(preference.copy(rate = 3)))
        assertFalse(A2dpPreferences.validRequest(preference.copy(revision = -1)))
    }
}

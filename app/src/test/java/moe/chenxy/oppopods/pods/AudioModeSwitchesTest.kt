package moe.chenxy.oppopods.pods

import moe.chenxy.melody.core.protocol.OpoCmd
import org.junit.Assert.*
import org.junit.Test

class AudioModeSwitchesTest {
    private val switches = AudioModeSwitches()

    @Test fun waitsForTheOriginatingLinkToSettleButDoesNotDelayAReconnectedLink() {
        switches.begin("X3", 5_000, 1)
        assertTrue(switches.settling("X3", 5_700, 1))
        assertFalse(switches.settling("X3", 5_700, 2))
        assertFalse(switches.settling("Clip2", 5_700, 1))
        assertFalse(switches.settling("X3", 6_600, 1))
    }

    @Test fun queuedLidHintDoesNotCancelSlowReconnectButNewLidEdgeDoes() {
        switches.begin("Clip2", 5000L, 1, 1)
        switches.linkLost("Clip2", 5800L, 1)
        switches.clearForCover("Clip2", 4999L)
        assertTrue(switches.consumeReconnect("Clip2", 14000L, 2))
        assertNull(switches.takeSpatial("Clip2", 14100L, 3, false))
        assertEquals(1, switches.takeSpatial("Clip2", 14200L, 2, false))
        switches.begin("Clip2", 16000L, 2, 1)
        switches.linkLost("Clip2", 16500L, 2)
        switches.clearForCover("Clip2", 17000L)
        assertFalse(switches.consumeReconnect("Clip2", 25000L, 3))
        assertNull(switches.takeSpatial("Clip2", 25100L, 3, false))
    }


    @Test fun x3RebootConsumesOnePopupAndContinuesOnlyAfterConfirmedOff() {
        switches.begin("X3", 0L, 1, 2)
        assertNull(switches.takeSpatial("X3", 300L, 1, false))
        assertFalse(switches.consumeReconnect("X3", 310L, 1))
        assertTrue(switches.consumeReconnect("X3", 2926L, 2))
        assertFalse(switches.consumeReconnect("X3", 3200L, 3))
        assertNull(switches.takeSpatial("X3", 3000L, 2, true))
        assertEquals(2, switches.takeSpatial("X3", 3200L, 2, false))
        assertNull(switches.takeSpatial("X3", 3300L, 2, false))
    }

    @Test fun clip2DualSourceRebootOutlivesOrdinaryWindowOnce() {
        switches.begin("Clip2", 0L, 4, 1)
        switches.linkLost("Clip2", 921L, 4)
        switches.begin("X3", 8500L, 5)
        assertFalse(switches.consumeReconnect("Clip2", 8863L, 4))
        assertTrue(switches.consumeReconnect("Clip2", 8863L, 6))
        assertFalse(switches.consumeReconnect("Clip2", 8900L, 7))
        assertEquals(1, switches.takeSpatial("Clip2", 8900L, 6, false))
    }

    @Test fun lateOrUnrelatedDropDoesNotExtendAndRebootStillExpires() {
        for ((link, elapsed) in listOf(3 to 920L, 4 to 2001L)) {
            switches.begin("Clip2", 0L, 4)
            switches.linkLost("Clip2", elapsed, link)
            assertFalse(switches.consumeReconnect("Clip2", 8863L, 5))
        }
        switches.begin("Clip2", 0L, 4, 2)
        switches.linkLost("Clip2", 921L, 4)
        assertFalse(switches.consumeReconnect("Clip2", 15001L, 5))
        assertFalse(switches.waiting("Clip2", 15001L))
        switches.begin("Clip2", 18000L, 6)
        switches.linkLost("Clip2", 18500L, 6)
        switches.clear("Clip2")
        assertFalse(switches.consumeReconnect("Clip2", 19300L, 7))
    }

    @Test fun noRebootWaitsForSettleAndReverseToggleCancelsOldRequest() {
        switches.begin("X3", 0L, 1, 1)
        assertNull(switches.takeSpatial("X3", 500L, 1, false))
        assertEquals(1, switches.takeSpatial("X3", 1800L, 1, false))
        switches.begin("X3", 2000L, 1, 2)
        switches.cancelSpatial("X3")
        assertNull(switches.takeSpatial("X3", 4300L, 2, false))
        switches.begin("X3", 4400L, 2, 2)
        switches.begin("X3", 4600L, 2, 1)
        assertEquals(1, switches.takeSpatial("X3", 7100L, 3, false))
    }

    @Test fun coverOrManualDisconnectInvalidatesBothActions() {
        switches.begin("X3", 0L, 1, 1)
        switches.clear("X3")
        assertFalse(switches.consumeReconnect("X3", 1200L, 2))
        assertNull(switches.takeSpatial("X3", 3000L, 2, false))
    }

    @Test fun cannotAffectAnotherMacOrLaterReopen() {
        switches.begin("X3", 1L, 1, 2)
        assertFalse(switches.consumeReconnect("Clip2", 1000L, 2))
        assertNull(switches.takeSpatial("Clip2", 1300L, 2, false))
        assertFalse(switches.consumeReconnect("X3", 9000L, 2))
        assertNull(switches.takeSpatial("X3", 9000L, 2, false))
    }

    @Test fun parseSpatialAcceptsOnlySuccessfulSupportedModes() {
        for (mode in 0..2) assertEquals(mode, SpatialAudioParser.parseQuery(byteArrayOf(0, mode.toByte())))
        assertNull(SpatialAudioParser.parseQuery(byteArrayOf(1, 1)))
        assertNull(SpatialAudioParser.parseQuery(byteArrayOf(0, 3)))
        assertNull(SpatialAudioParser.parseQuery(byteArrayOf(0)))
    }

    @Test fun holdCycleUsesNoiseCommandAndNeverChangesCurrentMode() {
        val packet = Tier1Protocol.buildSetAncCycle(1, 7)
        assertEquals(0x0404, CalibrationProtocol.commandOf(packet))
        assertEquals(0x0404, OpoCmd.SET_ANC_CYCLE)
        assertArrayEquals(byteArrayOf(2,1,7), CalibrationProtocol.payloadOf(packet))
        val push = OppoPackets.buildPacket(0x0204, payload = byteArrayOf(3,2,1,7,0))
        assertEquals(AncCycleConfig(1,7), Tier1Protocol.parseAncCycle(push))
        val reply = OppoPackets.buildPacket(0x810C, payload = byteArrayOf(0,2,1,1,0))
        assertNull(AncModeParser.parse(reply))
        assertEquals(AncCycleConfig(1,1), Tier1Protocol.parseAncCycle(reply))
        assertNull(Tier1Protocol.parseAncCycle(OppoPackets.buildPacket(0x0204, payload = byteArrayOf(3,1,1,4))))
    }

    @Test fun smartVolumeVisibilityAndWritesRequireModelBitmapAndReadback() {
        val id = Tier1FeatureId.CONTROL_AUTO_VOLUME
        for (model in listOf(false, true)) {
            val caps = Tier1Capabilities(controlAutoVolumeSupported = model)
            val device = DeviceCapabilities(false, true, false, AncImplementation.STANDARD, tier1 = caps)
            for (declared in listOf(false, true)) {
                for (value in listOf(null, false, true)) {
                    val state = Tier1FeatureState(
                        controlAutoVolumeDeclared = declared,
                        controlAutoVolumeEnabled = value,
                    )
                    val visible = model && declared && value != null
                    assertEquals(visible, DeviceControlPolicy.smartVolumeAvailable(caps, state))
                    assertEquals(visible, DeviceControlPolicy.canWriteSwitch(device, state, id))
                }
            }
        }
    }

    @Test fun smartVolumeUnknownIsNotOff() {
        val device = DeviceCapabilities(false, true, false, AncImplementation.STANDARD,
            tier1 = Tier1Capabilities(controlAutoVolumeSupported = true))
        val state = Tier1FeatureState(controlAutoVolumeDeclared = true)
        val id = Tier1FeatureId.CONTROL_AUTO_VOLUME
        assertEquals(0x1C, id)
        assertFalse(DeviceControlPolicy.canWriteSwitch(device, state, id))
        assertTrue(DeviceControlPolicy.canWriteSwitch(device, state.copy(controlAutoVolumeEnabled=false), id))
        assertTrue(DeviceControlPolicy.canWriteSwitch(device, state.copy(controlAutoVolumeEnabled=true), id))
        assertFalse(DeviceControlPolicy.canWriteSwitch(device.copy(tier1=Tier1Capabilities()),
            state.copy(controlAutoVolumeEnabled=false), id))
    }
}

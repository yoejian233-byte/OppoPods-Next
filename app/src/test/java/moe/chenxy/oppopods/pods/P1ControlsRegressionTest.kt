package moe.chenxy.oppopods.pods

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import moe.chenxy.melody.core.protocol.OpoPacket
import org.junit.Assert.*
import org.junit.Test
import moe.chenxy.oppopods.utils.miuiStrongToast.data.OppoPodsAction

class P1ControlsRegressionTest {
    @Test fun protectedControlsRequireAppIdentityAndMiLinkOnlyGetsFind() {
        val app = "moe.chenxy.oppopods"
        val miLink = "com.milink.service"
        val find = OppoPodsAction.ACTION_TIER1_FIND_DEVICE_SET
        for (action in listOf(find, OppoPodsAction.ACTION_TIER1_CAMERA_SHUTTER_SET,
            OppoPodsAction.ACTION_RFCOMM_DEBUG_SEND, OppoPodsAction.ACTION_TIER1_MULTI_CONNECT,
            OppoPodsAction.ACTION_TIER1_PREFERRED_DEVICE_SET, OppoPodsAction.ACTION_EQ_PRESET_DELETE,
            OppoPodsAction.ACTION_EQ_PRESET_SAVE, OppoPodsAction.ACTION_HI_RES_SET)) {
            assertFalse(OppoPodsAction.acceptsControl(action, null, app))
            assertFalse(OppoPodsAction.acceptsControl(action, "unrelated.app", app))
            assertTrue(OppoPodsAction.acceptsControl(action, app, app))
            assertEquals(action == find, OppoPodsAction.acceptsControl(action, miLink, app))
        }
    }

    @Test fun callGestureUsesTheSameWireEntryForWritingAndReading() {
        val capability = ControlActionCapability(action = 29, isCallControl = true, showEar = 0)
        val expected = KeyFunctionEntry(4, 6, 2, 19)
        assertEquals(listOf(expected), Tier1GestureWireMapper.callKeyFunctions(capability, 1, 19))
        assertEquals(listOf(expected), Tier1GestureWireMapper.callKeyFunctions(capability, 2, 19))
        val stalePerEar = expected.copy(deviceType = 1, function = 0)
        assertEquals(expected, Tier1GestureWireMapper.findKeyFunctionEntry(listOf(stalePerEar, expected), capability, 1))
    }

    @Test fun legacyCallGesturePreservesTheExplicitMiddleButton() {
        val capability = ControlActionCapability(action = 4, button = 5, isCallControl = true, showEar = 1)
        val left = KeyFunctionEntry(1, 5, 4, 18)
        val right = KeyFunctionEntry(2, 5, 4, 18)
        assertEquals(listOf(left, right), Tier1GestureWireMapper.callKeyFunctions(capability, 1, 18))
        assertEquals(right, Tier1GestureWireMapper.findKeyFunctionEntry(listOf(left, right), capability, 2))
    }

    @Test fun truncatedEqReplyDoesNotReplaceThePresetList() {
        val good = byteArrayOf(1, -6, 6, 8, 1, 65, 1, 62, 0, -2)
        val command = Cmd.QUERY_EQ_ALL or OpoPacket.RESPONSE_MASK
        assertEquals("A", EqDetailsParser.parseAll(OppoPackets.buildPacket(command, payload = byteArrayOf(0, 1) + good))!!.single().name)
        assertNull(EqDetailsParser.parseAll(OppoPackets.buildPacket(command, payload = byteArrayOf(0, 2) + good)))
        assertNull(EqDetailsParser.parseAll(OppoPackets.buildPacket(command, payload = byteArrayOf(0, 1) + good.copyOf(9))))
    }

    @Test fun reusedEqSlotCannotBeEditedOrDeletedFromAnOldDialog() {
        val original = EqDevicePreset(8, "QA", frequencies = listOf(62), gains = listOf(-2))
        assertTrue(EqDetailsParser.matchesOriginal(original.copy(selected = true), original))
        assertFalse(EqDetailsParser.matchesOriginal(original.copy(name = "user"), original))
        assertFalse(EqDetailsParser.matchesOriginal(original.copy(gains = listOf(2)), original))
        assertFalse(EqDetailsParser.matchesOriginal(original, null))
        assertFalse(EqDetailsParser.matchesOriginal(null, original))
    }

    @Test fun customEqCreateEditAndDeleteUseDistinctVerbsAndKeepSignedBands() {
        val bands = listOf(62, 1000, 16000)
        val gains = listOf(-6, 0, 6)
        val preset = EqDevicePreset(9, "测试", frequencies = bands, gains = gains)
        val create = OppoPackets.buildSaveEqualizer(0, preset.name, bands, gains)
        val edit = OppoPackets.buildSaveEqualizer(9, preset.name, bands, gains)
        val delete = OppoPackets.buildDeleteEqualizer(preset)
        for ((index, packet) in listOf(create, edit, delete).withIndex()) {
            val payload = CalibrationProtocol.payloadOf(packet)!!
            assertEquals(index + 1, payload[0].toInt())
            val id = if (index == 0) 0 else 9
            assertEquals(id, payload[3].toInt())
            val response = OppoPackets.buildPacket(Cmd.QUERY_EQ_ALL or OpoPacket.RESPONSE_MASK,
                payload = byteArrayOf(0, 1, 0) + payload.copyOfRange(1, payload.size))
            assertEquals(preset.copy(id = id), EqDetailsParser.parseAll(response)!!.single())
        }
    }

    @Test fun rejectedEqPresetQueryCannotConfirmASelection() {
        val reply = OppoPackets.buildPacket(Cmd.EQ_PRESET_RESPONSE, payload = byteArrayOf(1, 7))
        assertNull(EqPresetParser.parse(reply))
        val accepted = OppoPackets.buildPacket(Cmd.EQ_PRESET_RESPONSE, payload = byteArrayOf(0, 7))
        assertEquals(7, EqPresetParser.parse(accepted))
    }

    @Test fun eqNameDoesNotEndInAPartialUtf8Character() {
        val name = "x".repeat(254) + "调"
        val packet = OppoPackets.buildSaveEqualizer(0, name, listOf(62), listOf(0))
        val payload = CalibrationProtocol.payloadOf(packet)!!
        val wireLength = payload[4].toInt() and 0xFF
        assertEquals(254, wireLength)
        assertEquals("x".repeat(254), payload.copyOfRange(5, 5 + wireLength).toString(Charsets.UTF_8))
    }

    @Test fun stoppingFindDeviceDoesNotWaitForStartOrAcceptItsLateAck() = runBlocking {
        val transactions = ControlTransactions(this)
        val cmd = Tier1Cmd.FIND_DEVICE_SET
        val start = OpoPacket(cmd, 7, byteArrayOf(1))
        val stop = OpoPacket(cmd, 8, byteArrayOf(0))
        val sent = Channel<OpoPacket>(Channel.UNLIMITED)
        val startResult = CompletableDeferred<ControlTransactions.Reply>()
        val stopResult = CompletableDeferred<ControlTransactions.Reply>()
        withTimeout(2000) {
            transactions.submit(cmd, start, null, 0, { sent.trySend(it) }) { startResult.complete(it) }
            assertEquals(start, sent.receive())
            transactions.submit(cmd, stop, null, 0, { sent.trySend(it) }) { stopResult.complete(it) }
            assertEquals(stop, sent.receive())
            assertTrue(transactions.receive(OpoPacket(Tier1Cmd.FIND_DEVICE_RESPONSE, 7, byteArrayOf(0))))
            assertFalse(stopResult.isCompleted)
            assertTrue(transactions.receive(OpoPacket(Tier1Cmd.FIND_DEVICE_RESPONSE, 8)))
            val ack = stopResult.await()
            assertTrue(ack.acknowledged)
            assertNull(ack.status)
            assertFalse(startResult.isCompleted)
        }
    }
}

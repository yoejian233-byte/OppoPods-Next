package moe.chenxy.oppopods.pods

import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import moe.chenxy.melody.core.protocol.OpoCmd
import moe.chenxy.melody.core.protocol.OpoPacket
import moe.chenxy.melody.core.protocol.OpoProtocolCodec
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ControlTransactionsTest {
    private val id = Tier1FeatureId.WEAR_DETECTION
    private val write = OpoProtocolCodec.buildFeatureSet(id, true, 7)
    private val read = OpoProtocolCodec.buildFeatureQuery(listOf(id), 8)
    private fun OpoPacket.answer(vararg bytes: Int) =
        OpoPacket(cmd or OpoPacket.RESPONSE_MASK, seq, bytes.map { it.toByte() }.toByteArray())

    private fun roundTrip(status: Int?, actual: Int?): ControlTransactions.Reply = runBlocking {
        val tracker = ControlTransactions(this, 15, 30)
        val result = CompletableDeferred<ControlTransactions.Reply>()
        val sent = mutableListOf<OpoPacket>()
        tracker.submit(id, write, { read }, 0, { packet ->
            sent += packet
            if (packet == write && status != null) assertTrue(tracker.receive(write.answer(status)))
            if (packet == read && actual != null) assertTrue(tracker.receive(read.answer(0, 1, id, actual)))
        }) { result.complete(it) }
        val reply = withTimeout(2000) { result.await() }
        assertEquals(listOf(write, read), sent)
        assertFalse(tracker.pending(id))
        reply
    }

    @Test fun successRequiresReadback() {
        val reply = roundTrip(0, 1)
        assertEquals(0, reply.status)
        assertEquals(true, DeviceControlPolicy.readFeature(reply.readback!!, id))
        assertNull(roundTrip(0, null).readback)
        assertEquals(true, DeviceControlPolicy.readFeature(read.answer(0, id, 1), id))
    }

    @Test fun missingAckStillUsesReadback() {
        val reply = roundTrip(null, 0)
        assertNull(reply.status)
        assertEquals(false, DeviceControlPolicy.readFeature(reply.readback!!, id))
    }

    @Test fun rejectionRefreshesActualState() {
        val reply = roundTrip(2, 0)
        assertTrue(reply.rejected)
        assertEquals(false, DeviceControlPolicy.readFeature(reply.readback!!, id))
    }

    @Test fun silentDeviceDoesNotProduceSuccessOrDuplicateWrites() {
        val reply = roundTrip(null, null)
        assertNull(reply.status)
        assertNull(reply.readback)
    }

    @Test fun invalidOrUnrelatedReadbacksAreNotConfirmation() {
        for (packet in listOf(read.answer(2, 1, id, 1), read.answer(0, 1, id, 2),
            read.answer(0, 1, 13, 1), read.answer(0, 2, id, 1), write.answer(0, 1, id, 1))) {
            assertNull(DeviceControlPolicy.readFeature(packet, id))
        }
    }

    @Test fun rapidReverseClickRetiresFirstQueryAndLateAcknowledgement() = runBlocking {
        val tracker = ControlTransactions(this)
        val sent = Channel<OpoPacket>(Channel.UNLIMITED)
        val results = mutableListOf<ControlTransactions.Reply>()
        val send: (OpoPacket) -> Unit = { sent.trySend(it) }
        val reverse = OpoProtocolCodec.buildFeatureSet(id, false, 9)
        val secondRead = read.copy(seq = 10)
        val done = CompletableDeferred<Unit>()
        withTimeout(2000) {
            tracker.submit(id, write, { read }, 0, send) { results += it }
            assertEquals(write, sent.receive())
            tracker.receive(write.answer(0))
            assertEquals(read, sent.receive())
            tracker.submit(id, reverse, { secondRead }, 0, send) { results += it; done.complete(Unit) }
            assertEquals(reverse, sent.receive())
            assertTrue(tracker.receive(write.answer(2)))
            assertTrue(tracker.receive(read.answer(0, 1, id, 1)))
            assertFalse(tracker.receive(read.copy(seq = 9).answer(0)))
            tracker.receive(reverse.answer(0))
            assertEquals(secondRead, sent.receive())
            tracker.receive(secondRead.answer(0, 1, id, 0))
            done.await()
        }
        assertEquals(1, results.size)
        assertEquals(false, DeviceControlPolicy.readFeature(results.single().readback!!, id))
        assertTrue(tracker.receive(read.answer(0, 1, id, 1)))
        tracker.onOtherRequest(read)
        assertFalse(tracker.receive(read.answer(0, 1, id, 1)))
    }

    @Test fun disconnectCancelsOnlyThatEarbudAndAllowsNewSession() = runBlocking {
        val first = ControlTransactions(this)
        val second = ControlTransactions(this)
        val sent = Channel<Int>(Channel.UNLIMITED)
        var completed = 0
        withTimeout(2000) {
            first.submit(id, write, null, 0, { sent.trySend(1) }) { fail("disconnected") }
            second.submit(id, write, null, 0, { sent.trySend(2) }) { completed++ }
            assertEquals(setOf(1, 2), setOf(sent.receive(), sent.receive()))
            assertTrue(first.reset())
            assertFalse(first.reset())
            assertFalse(first.pending(id))
            assertTrue(second.pending(id))
            assertTrue(second.receive(write.answer(0)))
            first.submit(id, write, null, 0, { sent.trySend(3) }) { completed++ }
            assertEquals(3, sent.receive())
            assertTrue(first.receive(write.answer(0)))
        }
        coroutineContext[Job]!!.children.toList().forEach { it.join() }
        assertEquals(2, completed)
    }

    @Test fun hostOnlyCommandsNeverInferAcceptanceFromSilence() = runBlocking {
        val tracker = ControlTransactions(this, 15, 20)
        val host = OpoPacket(OpoCmd.SET_HOST_STATE, 21)
        val result = CompletableDeferred<ControlTransactions.Reply>()
        tracker.submit(DeviceControlPolicy.HOST, host, null, 0, {
            assertFalse(tracker.receive(host.copy(seq = 22).answer(0)))
        }) { result.complete(it) }
        val reply = withTimeout(2000) { result.await() }
        assertNull(reply.status)
        assertNull(reply.readback)
    }

    @Test fun actualModelCatalogSeparatesListManagementPriorityAndHostSwitch() {
        val rows = JSONObject(File("src/main/assets/device_models.json").readText()).getJSONArray("whiteList")
        val entries = List(rows.length()) { rows.getJSONObject(it) }
        val profiles = entries.associate { it.getString("name") to DeviceModelRegistry.parse(it).tier1 }
        val x3 = profiles.getValue("OPPO Enco X3")
        val clip = profiles.getValue("OPPO Enco Clip2")
        val air = profiles.getValue("OPPO Enco Air4i")
        assertTrue(x3.multiDeviceListSupported)
        assertFalse(DeviceControlPolicy.canManage(x3, true))
        assertFalse(DeviceControlPolicy.canPrioritize(x3, true))
        assertTrue(DeviceControlPolicy.canPrioritize(clip, null))
        val timedOut = Tier1FeatureState(priorityUnavailable = true)
        assertFalse(DeviceControlPolicy.canPrioritize(clip, timedOut))
        assertTrue(DeviceControlPolicy.canManage(clip, timedOut.multiDeviceControlSupported))
        assertTrue(clip.unpairDeviceSupported)
        assertFalse(DeviceControlPolicy.canManage(clip, false))
        assertNull(DeviceControlPolicy.hostSetting(air, true))
        assertNull(DeviceControlPolicy.hostSetting(clip, null))
        assertEquals(true, DeviceControlPolicy.hostSetting(clip, true))
        assertEquals(false, DeviceControlPolicy.hostSetting(clip, false))
        val limited = profiles.values.filter { it.multiDeviceControlSupported && !it.priorityDeviceSupported }
        assertTrue(limited.isNotEmpty())
        limited.forEach {
            assertTrue(DeviceControlPolicy.canManage(it, null))
            assertFalse(DeviceControlPolicy.canPrioritize(it, true))
        }
    }

    @Test fun switchWritesRequireTheRelevantCapability() {
        val device = DeviceCapabilities(false, false, false, AncImplementation.STANDARD,
            tier1 = Tier1Capabilities(wearDetectionSupported = true))
        assertTrue(DeviceControlPolicy.supportsSwitch(device, id))
        assertFalse(DeviceControlPolicy.supportsSwitch(device, Tier1FeatureId.DEVICE_LOST_REMIND))
        assertFalse(DeviceControlPolicy.supportsSwitch(device, GameModeFeature.HI_RES))
        assertFalse(DeviceControlPolicy.supportsSwitch(device, Tier1FeatureId.CAMERA_SHUTTER))
        assertFalse(DeviceControlPolicy.supportsSwitch(device, 0xFF))
    }

    @Test fun managementMustMatchTargetAndOperation() {
        val mac = "AB:CD:01:02:03:04"
        val device = SourceDevice(mac.lowercase(), "tablet", true)
        assertTrue(DeviceControlPolicy.matchesOperation(1, mac, listOf(device)))
        assertFalse(DeviceControlPolicy.matchesOperation(2, mac, listOf(device)))
        assertTrue(DeviceControlPolicy.matchesOperation(2, mac, listOf(device.copy(connected = false))))
        assertFalse(DeviceControlPolicy.matchesOperation(3, mac, listOf(device)))
        assertTrue(DeviceControlPolicy.matchesOperation(3, mac, emptyList()))
        assertFalse(DeviceControlPolicy.matchesOperation(1, mac, emptyList()))
    }
}

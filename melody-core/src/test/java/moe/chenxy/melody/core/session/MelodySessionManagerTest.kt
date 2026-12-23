package moe.chenxy.melody.core.session

import moe.chenxy.melody.core.catalog.WhitelistCatalog
import moe.chenxy.melody.core.protocol.OpoCmd
import moe.chenxy.melody.core.protocol.OpoFeatureId
import moe.chenxy.melody.core.protocol.OpoPacket
import moe.chenxy.melody.core.protocol.OpoV1FrameDecoder
import moe.chenxy.melody.core.protocol.OpoV1Framer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.BlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class MelodySessionManagerTest {

    /** 内存双向 Fake 传输通道，模拟真实 RFCOMM 阻塞读取与发包回放。 */
    private class FakeMelodyTransport : MelodyTransport {
        private val rxQueue: BlockingQueue<ByteArray> = LinkedBlockingQueue()
        val sentFrames: BlockingQueue<ByteArray> = LinkedBlockingQueue()
        private val open = AtomicBoolean(false)
        private val closed = AtomicBoolean(false)

        private var currentChunk: ByteArray = ByteArray(0)
        private var currentOffset = 0

        override val isOpen: Boolean
            get() = open.get() && !closed.get()

        override fun connect() {
            open.set(true)
        }

        fun pushIncomingPacket(packet: OpoPacket, mtu: Int = 512) {
            for (frame in OpoV1Framer.encode(packet, mtu)) {
                rxQueue.put(frame)
            }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            while (!closed.get()) {
                if (currentOffset < currentChunk.size) {
                    val toCopy = minOf(length, currentChunk.size - currentOffset)
                    currentChunk.copyInto(buffer, offset, currentOffset, currentOffset + toCopy)
                    currentOffset += toCopy
                    return toCopy
                }
                val next = rxQueue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                if (next.isEmpty()) return -1 // EOF sentinel
                currentChunk = next
                currentOffset = 0
            }
            return -1
        }

        override fun write(bytes: ByteArray) {
            if (!isOpen) throw IOException("Fake transport closed")
            sentFrames.put(bytes.copyOf())
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) {
                open.set(false)
                rxQueue.offer(ByteArray(0))
            }
        }
    }

    private fun loadCatalog(): WhitelistCatalog? {
        val candidates = listOf(
            File("src/main/assets/heymelody_app_whitelist.json"),
            File("melody-core/src/main/assets/heymelody_app_whitelist.json"),
        )
        val file = candidates.firstOrNull { it.isFile } ?: return null
        return file.inputStream().use { WhitelistCatalog.fromStream(it) }
    }

    @Test
    fun `concurrent dual MAC sessions remain strictly isolated across connect, rx, tx, and disconnect`() {
        val macX3 = "40:72:18:D1:66:7D"
        val macClip2 = "A8:E6:E8:D2:82:14"

        val transportX3 = FakeMelodyTransport()
        val transportClip2 = FakeMelodyTransport()

        val manager = MelodySessionManager(
            catalog = loadCatalog(),
            transportFactory = { addr ->
                when (addr) {
                    macX3 -> transportX3
                    macClip2 -> transportClip2
                    else -> error("未知测试地址: $addr")
                }
            },
            requestTimeoutMs = 300L,
        )

        val x3Ready = CountDownLatch(1)
        val clip2Ready = CountDownLatch(1)
        val clip2Disconnected = CountDownLatch(1)

        manager.addListener(object : MelodySessionListener {
            override fun onStateChanged(address: String, state: MelodyDeviceState) {
                if (address == macX3 && state.productId == "067410" && state.hiResEnabled == true) {
                    x3Ready.countDown()
                }
                if (address == macClip2 && state.productId == "06E010" && state.lowLatencyEnabled == true) {
                    clip2Ready.countDown()
                }
            }

            override fun onDisconnected(address: String, reason: Throwable?) {
                if (address == macClip2) {
                    clip2Disconnected.countDown()
                }
            }
        })

        try {
            val sessionX3 = manager.connect(macX3, autoHandshake = false)
            val sessionClip2 = manager.connect(macClip2, autoHandshake = false)

            // 分别下发命令，验证各自 seq 独立递增
            val x3PidReq = sessionX3.sendCommand(OpoCmd.QUERY_PRODUCT_ID)
            val clip2PidReq = sessionClip2.sendCommand(OpoCmd.QUERY_PRODUCT_ID)
            assertEquals(0, x3PidReq.seq)
            assertEquals(0, clip2PidReq.seq)

            val x3FeatReq = sessionX3.sendCommand(
                OpoCmd.QUERY_FEATURE_SWITCH,
                byteArrayOf(0x01, OpoFeatureId.HI_RES.toByte()),
            )
            val clip2FeatReq = sessionClip2.sendCommand(
                OpoCmd.QUERY_FEATURE_SWITCH,
                byteArrayOf(0x01, OpoFeatureId.LOW_LATENCY.toByte()),
            )
            assertEquals(1, x3FeatReq.seq)
            assertEquals(1, clip2FeatReq.seq)

            // 验证各自发送队列真的写入了正确的帧，不串通道
            val x3Decoder = OpoV1FrameDecoder()
            val clip2Decoder = OpoV1FrameDecoder()
            val x3Sent1 = x3Decoder.feed(transportX3.sentFrames.poll(2, TimeUnit.SECONDS)!!).single()
            val clip2Sent1 = clip2Decoder.feed(transportClip2.sentFrames.poll(2, TimeUnit.SECONDS)!!).single()
            assertEquals(OpoCmd.QUERY_PRODUCT_ID, x3Sent1.cmd)
            assertEquals(OpoCmd.QUERY_PRODUCT_ID, clip2Sent1.cmd)

            // 向两台设备的独立 RX 通道注入各自固件回包
            transportX3.pushIncomingPacket(
                OpoPacket(
                    cmd = OpoCmd.QUERY_PRODUCT_ID or OpoPacket.RESPONSE_MASK,
                    seq = x3PidReq.seq,
                    payload = byteArrayOf(0x00, 0x10, 0x74, 0x06), // 067410
                ),
            )
            transportX3.pushIncomingPacket(
                OpoPacket(
                    cmd = OpoCmd.QUERY_FEATURE_SWITCH or OpoPacket.RESPONSE_MASK,
                    seq = x3FeatReq.seq,
                    payload = byteArrayOf(0x00, 0x01, OpoFeatureId.HI_RES.toByte(), 0x01),
                ),
            )

            transportClip2.pushIncomingPacket(
                OpoPacket(
                    cmd = OpoCmd.QUERY_PRODUCT_ID or OpoPacket.RESPONSE_MASK,
                    seq = clip2PidReq.seq,
                    payload = byteArrayOf(0x00, 0x10, 0xE0.toByte(), 0x06), // 06E010
                ),
            )
            transportClip2.pushIncomingPacket(
                OpoPacket(
                    cmd = OpoCmd.QUERY_FEATURE_SWITCH or OpoPacket.RESPONSE_MASK,
                    seq = clip2FeatReq.seq,
                    payload = byteArrayOf(0x00, 0x01, OpoFeatureId.LOW_LATENCY.toByte(), 0x01),
                ),
            )

            assertTrue("X3 状态未按预期就绪", x3Ready.await(3, TimeUnit.SECONDS))
            assertTrue("Clip2 状态未按预期就绪", clip2Ready.await(3, TimeUnit.SECONDS))

            val stateX3 = manager.getDeviceState(macX3)!!
            val stateClip2 = manager.getDeviceState(macClip2)!!
            assertEquals("067410", stateX3.productId)
            assertEquals(true, stateX3.hiResEnabled)
            assertNull(stateX3.lowLatencyEnabled)

            assertEquals("06E010", stateClip2.productId)
            assertEquals(true, stateClip2.lowLatencyEnabled)
            assertNull(stateClip2.hiResEnabled)

            // 断开 Clip2，验证 X3 完全不受影响
            manager.disconnect(macClip2)
            assertTrue("Clip2 断开回调超时", clip2Disconnected.await(3, TimeUnit.SECONDS))
            assertNull(manager.getSession(macClip2))
            assertNotNull(manager.getSession(macX3))
            assertTrue(sessionX3.isConnected)

            // X3 继续正常收发
            val colorLatch = CountDownLatch(1)
            val colorReply = AtomicReference<OpoPacket>()
            val colorReq = sessionX3.sendCommand(OpoCmd.QUERY_COLOR_ID) { rsp ->
                colorReply.set(rsp)
                colorLatch.countDown()
            }
            transportX3.pushIncomingPacket(
                OpoPacket(
                    cmd = OpoCmd.QUERY_COLOR_ID or OpoPacket.RESPONSE_MASK,
                    seq = colorReq.seq,
                    payload = byteArrayOf(0x00, 0x02),
                ),
            )
            assertTrue(colorLatch.await(3, TimeUnit.SECONDS))
            assertEquals(2, manager.getDeviceState(macX3)?.colorId)
            assertFalse(colorReply.get().payload.contentEquals(byteArrayOf(TimeoutTracker.STATUS_TIMEOUT)))
        } finally {
            manager.close()
        }
    }

    @Test
    fun `timeout tracker delivers synthetic 0x06 response without affecting other MAC`() {
        val macA = "11:22:33:44:55:66"
        val macB = "AA:BB:CC:DD:EE:FF"
        val tA = FakeMelodyTransport()
        val tB = FakeMelodyTransport()

        val manager = MelodySessionManager(
            transportFactory = { if (it == macA) tA else tB },
            requestTimeoutMs = 150L,
        )
        try {
            val sA = manager.connect(macA, autoHandshake = false)
            val sB = manager.connect(macB, autoHandshake = false)

            val timeoutLatch = CountDownLatch(1)
            val timeoutPacket = AtomicReference<OpoPacket>()
            val reqA = sA.sendCommand(OpoCmd.QUERY_PRIORITY_DEVICE, byteArrayOf(0x02)) { rsp ->
                timeoutPacket.set(rsp)
                timeoutLatch.countDown()
            }

            // macB 正常回包，不应超时
            val okLatch = CountDownLatch(1)
            val okPacket = AtomicReference<OpoPacket>()
            val reqB = sB.sendCommand(OpoCmd.QUERY_PRIORITY_DEVICE, byteArrayOf(0x02)) { rsp ->
                okPacket.set(rsp)
                okLatch.countDown()
            }
            tB.pushIncomingPacket(
                OpoPacket(
                    cmd = OpoCmd.QUERY_PRIORITY_DEVICE or OpoPacket.RESPONSE_MASK,
                    seq = reqB.seq,
                    payload = byteArrayOf(0x00, 0x02, 0x00),
                ),
            )

            assertTrue(okLatch.await(2, TimeUnit.SECONDS))
            assertEquals(0x00, okPacket.get().payload[0].toInt() and 0xFF)

            assertTrue(timeoutLatch.await(2, TimeUnit.SECONDS))
            val syn = timeoutPacket.get()
            assertEquals(OpoCmd.QUERY_PRIORITY_DEVICE or OpoPacket.RESPONSE_MASK, syn.cmd)
            assertEquals(reqA.seq, syn.seq)
            assertEquals(1, syn.payload.size)
            assertEquals(TimeoutTracker.STATUS_TIMEOUT, syn.payload[0])
        } finally {
            manager.close()
        }
    }
}

package moe.chenxy.oppopods.virtual

import moe.chenxy.melody.core.protocol.OpoPacket
import moe.chenxy.melody.core.protocol.OpoV1FrameDecoder
import moe.chenxy.melody.core.protocol.OpoV1Framer
import moe.chenxy.melody.core.session.*
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

internal data class RecordedFrame(val ms: Long, val pid: String, val tx: Boolean, val hex: String) {
    val bytes = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    val packet = OpoV1FrameDecoder().feed(bytes).single()

    init {
        require(hex.length % 2 == 0 && bytes.contentEquals(OpoV1Framer.encode(packet).single()))
        val notice = packet.cmd in setOf(0x0204, 0x0504, 0x0510)
        require(tx == (!packet.isResponse && !notice))
    }

    companion object {
        fun parse(line: String): RecordedFrame {
            val fields = line.split('\t')
            require(fields.size == 4 && fields[2] in listOf("TX", "RX"))
            return RecordedFrame(fields[0].toLong(), fields[1], fields[2] == "TX", fields[3])
        }
    }
}

/** The writer never reaches Bluetooth. Only captured RX bytes enter the session.
 * The receive callback is a barrier, so accelerated replay needs no timing sleeps. */
internal class RecordedLink(
    private val manager: MelodySessionManager,
    val address: String,
    private val fragment: Int,
) : MelodyTransport, MelodySessionListener {
    private val inbound = LinkedBlockingQueue<ByteArray>()
    private val outbound = LinkedBlockingQueue<ByteArray>()
    private val received = LinkedBlockingQueue<OpoPacket>()
    private val replies = LinkedBlockingQueue<OpoPacket>()
    private val pending = mutableMapOf<Int, RecordedFrame>()
    var subscriptions = 0
        private set
    @Volatile override var isOpen = false
        private set

    override fun connect() { isOpen = true }
    override fun close() {
        isOpen = false
        inbound.offer(byteArrayOf())
    }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val chunk = inbound.take()
        if (chunk.isEmpty()) return -1
        check(chunk.size <= length)
        chunk.copyInto(buffer, offset)
        return chunk.size
    }
    override fun write(bytes: ByteArray) { outbound.add(bytes.copyOf()) }

    override fun onPacketReceived(address: String, packet: OpoPacket) {
        if (address == this.address) received.add(packet)
    }

    val session: MelodySession
    init {
        manager.addListener(this)
        session = manager.connect(address, customTransportFactory = { this }, autoHandshake = false)
    }

    private fun <T> LinkedBlockingQueue<T>.next() = checkNotNull(poll(3, TimeUnit.SECONDS)) {
        "回放队列超时 $address"
    }

    /** Returns the corresponding request for a response, null for TX or asynchronous events. */
    fun apply(frame: RecordedFrame): RecordedFrame? {
        val p = frame.packet
        check(session.isConnected)
        if (frame.tx) {
            check(pending.put(p.requestKey, frame) == null) { "同一会话重复序号" }
            session.sendRawPacket(p, timeoutMs = 15000, onResponse = { replies.add(it) })
            check(outbound.next().contentEquals(frame.bytes)) { "发送帧与样本不一致" }
            return null
        }
        val request = if (p.isResponse) checkNotNull(pending.remove(p.requestKey)) { "响应没有对应的命令及序号" } else null
        var i = 0
        while (i < frame.bytes.size) {
            val end = minOf(frame.bytes.size, i + fragment)
            inbound.add(frame.bytes.copyOfRange(i, end))
            i = end
        }
        check(received.next() == p) { "解码后的 RX 与原始帧不一致" }
        if (p.isResponse) check(replies.next() == p) { "会话回调与真实应答不符" }
        if (p.cmd == 0x8200) {
            // MelodySession also generates its own registration. It isn't a captured TX.
            // Keep it isolated from the captured registration and never fabricate an ACK.
            val auto = OpoV1FrameDecoder().feed(outbound.next()).single()
            check(auto.cmd == 0x0205 && auto.payload.contentEquals(p.payload.drop(1).toByteArray()))
            subscriptions++
        }
        return request
    }

    fun finish() {
        check(pending.isEmpty() && outbound.isEmpty() && replies.isEmpty() && received.isEmpty())
        manager.disconnect(address)
        manager.removeListener(this)
        check(!isOpen && !session.isConnected && manager.timeoutTracker.pendingCount(address) == 0)
        check(manager.getSession(address) == null)
    }
}

package moe.chenxy.oppopods.virtual

import moe.chenxy.melody.core.protocol.OpoPacket

/** A write, its optional pushes (on either side of ACK), then the dedicated read. */
internal data class SampleAction(
    val source: String, val write: OpoPacket, val ack: OpoPacket,
    val before: List<OpoPacket>, val after: List<OpoPacket>,
    val query: OpoPacket, val reply: OpoPacket,
) {
    val refused get() = ack.payload.single().toInt() != 0
}

/** Load once. Never mutate packet buffers, or reuse captured request/notification sequences. */
internal object ProtocolSamples {
    const val X3 = "067410"
    const val CLIP = "06E010"

    private fun read(file: String) = checkNotNull(javaClass.getResourceAsStream("/virtual/$file"))
        .bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() && !it.startsWith('#') }
                .map(RecordedFrame::parse).toList().groupBy { it.pid }
        }

    private val handshake = read("x3-clip2.tsv")
    fun source(model: LabModel): String = when {
        model.id in handshake -> model.id
        model.card.tracking -> X3
        model.caps.spatialSoundSwitchSupported -> CLIP
        model.card.anc -> X3
        else -> CLIP
    }

    fun response(pid: String, cmd: Int) = handshake.getValue(pid)
        .first { it.packet.cmd == (cmd or 0x8000) }.packet.payload.copyOf()

    fun event(pid: String, cmd: Int, body: String): OpoPacket {
        val frame = handshake.getValue(pid).first {
            it.packet.cmd == cmd && it.packet.payload.size * 2 == body.length && it.hex.endsWith(body)
        }
        return frame.packet
    }

    val actions = read("x3-clip2-controls.tsv").flatMap { (pid, frames) ->
        val writes = frames.indices.filter { frames[it].packet.cmd in 0x0400..0x04ff }
        writes.mapIndexed { i, start ->
            val window = frames.subList(start, writes.getOrNull(i+1) ?: frames.size).map { it.packet }
            val write = window.first()
            val ack = window.indexOfFirst { it.isResponse && it.requestKey == write.requestKey }
            check(ack > 0)
            val query = window.indexOfFirstAfter(ack) {
                when (write.cmd) {
                    0x0403 -> it.cmd == 0x010D && it.payload.contentEquals(byteArrayOf(1, write.payload[0]))
                    0x0404 -> it.cmd == 0x010C && it.payload.contentEquals(byteArrayOf(1, 1))
                    0x0406 -> it.cmd == 0x010F
                    0x0422 -> it.cmd == 0x012A
                    else -> error("未审核的控制写入")
                }
            }
            val reply = window.indexOfFirstAfter(query) {
                it.isResponse && it.requestKey == window[query].requestKey
            }
            fun pushes(from: Int, to: Int) = window.subList(from, to).filter {
                it.cmd == 0x0504 || it.cmd == 0x0510 ||
                    (it.cmd == 0x0204 && it.payload.first().toInt() == 3)
            }
            SampleAction(pid, write, window[ack], pushes(1, ack), pushes(ack+1, reply), window[query], window[reply])
        }
    }

    private fun List<OpoPacket>.indexOfFirstAfter(start: Int, match: (OpoPacket) -> Boolean): Int =
        (start + 1 until size).first { match(this[it]) }

    /** Select by command and datagram, never by preset name. Other models may use different IDs. */
    fun find(source: String, request: OpoPacket, refused: Boolean = false): SampleAction? {
        val candidates = actions.filter { it.write.cmd == request.cmd && it.refused == refused }
        fun pick(items: List<SampleAction>) = items.firstOrNull { it.source == source } ?: items.firstOrNull()
        return pick(candidates.filter { it.write.payload.contentEquals(request.payload) })
            ?: when (request.cmd) {
                0x0406 -> pick(candidates)
                0x0403 -> pick(candidates.filter { it.write.payload[0] == request.payload[0] })
                else -> null
            }
    }
}

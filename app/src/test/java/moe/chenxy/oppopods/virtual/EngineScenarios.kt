package moe.chenxy.oppopods.virtual

import moe.chenxy.melody.core.protocol.OpoPacket
import moe.chenxy.melody.core.session.MelodySession
import moe.chenxy.melody.core.session.MelodySessionListener
import moe.chenxy.melody.core.session.MelodySessionManager
import moe.chenxy.oppopods.pods.*
import java.util.concurrent.LinkedBlockingQueue

/** Modelled negative cases, not physical writes. Check actual decoded events after a FIFO barrier. */
internal fun LabModel.checkEngine(manager: MelodySessionManager, session: MelodySession, bud: VirtualEarbud) {
    val events = LinkedBlockingQueue<OpoPacket>()
    val listener = object : MelodySessionListener {
        override fun onPacketReceived(address: String, packet: OpoPacket) {
            if (address == session.address && !packet.isResponse) events.add(packet)
        }
    }
    fun write(cmd: Int, p: ByteArray, status: Int) {
        val ack = session.exchange(cmd, p).payload.single().toInt() and 255
        check(ack == status) { "0x%04X 预期状态 $status，实际 $ack".format(cmd) }
    }
    fun barrier() { session.exchange(0x0103) }
    fun event(cmd: Int): ByteArray {
        val packet = checkNotNull(events.poll()) { "缺失推送 0x%04X".format(cmd) }
        check(packet.cmd == cmd)
        return packet.toCompatFrameBytes()
    }
    manager.addListener(listener)
    try {
        write(0x0406, byteArrayOf(-1), 1)
        write(0x0403, byteArrayOf(0x11,2), 1)
        write(0x0404, byteArrayOf(1,1,0), 1)
        write(0x0422, byteArrayOf(if (card.tracking) 3 else 2), 1)
        write(0x04ff, byteArrayOf(1), 1)
        if (!card.anc) write(0x0404, byteArrayOf(1,1,2), 1)
        if (!caps.dualDeviceSupported) write(0x0403, byteArrayOf(0x11,1), 1)
        barrier()
        check(events.isEmpty()) { "被拒绝的命令产生了推送" }
        if (caps.eqPresets.isNotEmpty()) {
            bud.setVersion("999", "999", "001")
            val id = caps.eqPresets.last().id
            write(0x0406, byteArrayOf(id.toByte()), 0)
            val read = session.exchange(0x010F)
            check(EqPresetParser.parse(event(0x0504)) == id && EqPresetParser.parse(read.toCompatFrameBytes()) == id)
        }
        if (card.spatial) {
            fun spatial(on: Boolean, status: Int) {
                val value: Byte = if (on) 1 else 0
                if (card.tracking) write(0x0422, byteArrayOf(value), status)
                else write(0x0403, byteArrayOf(0x1b, value), status)
                barrier()
                if (status == 0) check(SpatialAudioParser.parseModeNotify(event(0x0510)) == value.toInt())
                else check(events.isEmpty())
            }
            val mutex = caps.hiResSupported && caps.spatialHiResMutex
            if (mutex) {
                write(0x0403, byteArrayOf(0x18,1), 0)
                spatial(true, 1)
                write(0x0403, byteArrayOf(0x18,0), 0)
            }
            spatial(true, 0)
            if (mutex) write(0x0403, byteArrayOf(0x18,1), 1)
            spatial(false, 0)
        }
        if (card.anc) {
            fun state(data: ByteArray) = AncModeParser.parse(data, caps.ancImplementation, caps.control.noise)
            val off = checkNotNull(caps.control.noise.payload(1))
            write(0x0404, off, 0)
            barrier()
            check(state(event(0x0204)) == NoiseControlMode.OFF)
            if (hasCase) {
                bud.docked = true
                try {
                    write(0x0404, checkNotNull(caps.control.noise.payload(3)), 14)
                    val read = session.exchange(0x010C, byteArrayOf(1,1))
                    check(state(read.toCompatFrameBytes()) == NoiseControlMode.OFF)
                } finally { bud.docked = false }
            }
        }
        if (hasCase) {
            val partial = ProtocolSamples.event(ProtocolSamples.CLIP, 0x0204, "01010264")
            bud.notify(partial.payload)
            barrier()
            val onlyRight = checkNotNull(BatteryParser.parseActiveReport(event(0x0204)))
            check(onlyRight.left == null && onlyRight.case == null && onlyRight.right?.level == 100)
        }
        check(events.isEmpty()) { "出现多余或滞留推送" }
    } finally {
        manager.removeListener(listener)
    }
}

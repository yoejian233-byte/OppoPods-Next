package moe.chenxy.oppopods.virtual

import moe.chenxy.melody.core.catalog.WhitelistCatalog
import moe.chenxy.melody.core.protocol.OpoPacket
import moe.chenxy.melody.core.session.MelodySessionListener
import moe.chenxy.melody.core.session.MelodySessionManager
import org.junit.Test
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class SampleEngineTest {
    private val catalog by lazy {
        WhitelistCatalog.fromJson(File("../melody-core/src/main/assets/heymelody_app_whitelist.json").readText())
    }

    @Test fun generatedControlsMatchRecordedActions() {
        val actions = ProtocolSamples.actions
        check(actions.size == 32 && actions.count { it.refused } == 2)
        MelodySessionManager(catalog = catalog).use { manager ->
            for ((pid, script) in actions.groupBy { it.source }) {
                val model = recordedModel(pid, catalog)
                val bud = model.transport()
                val session = manager.connect(model.address, model.name, { bud }, autoHandshake = false)
                bud.setVersion(if (pid == ProtocolSamples.X3) "143" else "134",
                    if (pid == ProtocolSamples.X3) "143" else "134", "001")
                val incoming = LinkedBlockingQueue<OpoPacket>()
                val listener = object : MelodySessionListener {
                    override fun onPacketReceived(address: String, packet: OpoPacket) {
                        if (address == model.address) incoming.add(packet)
                    }
                }
                manager.addListener(listener)
                try {
                    for ((i, op) in script.withIndex()) {
                        // First X3 pair was attempted in the case, before the user wore the buds.
                        bud.docked = pid == ProtocolSamples.X3 && i < 2
                        session.exchange(op.write.cmd, op.write.payload)
                        session.exchange(op.query.cmd, op.query.payload)
                        for (expected in op.before + op.ack + op.after + op.reply) {
                            val actual = checkNotNull(incoming.poll(2, TimeUnit.SECONDS))
                            check(expected.cmd == actual.cmd && expected.payload.contentEquals(actual.payload)) {
                                "$pid 操作 ${i + 1} 期望 $expected 实际 $actual"
                            }
                        }
                    }
                    check(incoming.isEmpty())
                } finally {
                    manager.removeListener(listener)
                    manager.disconnect(model.address)
                }
            }
        }
    }

    @Test fun modelsRemainIndependentAndRejectForeignCommands() {
        val x = recordedModel(ProtocolSamples.X3, catalog)
        val c = recordedModel(ProtocolSamples.CLIP, catalog)
        MelodySessionManager(catalog = catalog).use { manager ->
            val bx = x.transport()
            val bc = c.transport()
            val sx = manager.connect(x.address, x.name, { bx }, autoHandshake = false)
            val sc = manager.connect(c.address, c.name, { bc }, autoHandshake = false)
            x.identity(sx)
            c.identity(sc)
            bx.setVersion("143", "143", "039")
            bc.setVersion("134", "134", "018")
            check(sx.exchange(0x0406, byteArrayOf(7)).payload.single().toInt() == 0)
            check(sc.exchange(0x0406, byteArrayOf(4)).payload.single().toInt() == 0)
            check(sc.exchange(0x0406, byteArrayOf(7)).payload.single().toInt() != 0)
            check(sc.exchange(0x0404, byteArrayOf(1,1,2)).payload.single().toInt() != 0)
            check(sc.exchange(0x0422, byteArrayOf(2)).payload.single().toInt() != 0)
            check(sx.exchange(0x0403, byteArrayOf(0x1b,1)).payload.single().toInt() != 0)
            check(sx.exchange(0x010F).payload.contentEquals(byteArrayOf(0,7)))
            check(sc.exchange(0x010F).payload.contentEquals(byteArrayOf(0,4)))
            manager.disconnect(x.address)
            check(sc.exchange(0x010F).payload.contentEquals(byteArrayOf(0,4)))
            manager.disconnect(c.address)
        }
    }
}

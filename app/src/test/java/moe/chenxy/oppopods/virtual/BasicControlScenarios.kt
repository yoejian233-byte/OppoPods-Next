package moe.chenxy.oppopods.virtual

import moe.chenxy.melody.core.session.MelodySession
import moe.chenxy.oppopods.pods.*

/** These controls have no captured write templates. Exercise the existing App codec offline. */
internal fun LabModel.basicControls(session: MelodySession, bud: VirtualEarbud) {
    fun exchange(frame: ByteArray): ByteArray {
        val packet = checkNotNull(decodeLegacyFrameToOpoPacket(frame))
        return session.exchange(packet.cmd, packet.payload).toCompatFrameBytes()
    }
    fun find(start: Boolean) = Tier1Protocol.parseFindDeviceAck(exchange(Tier1Protocol.buildFindDevice(start)))
    check(card.find == caps.tier1.findDeviceSupported)
    check(find(true) == if (card.find) 0 else 1)
    check(bud.finding == card.find)
    if (card.find) {
        // A stop must still work after the simulated buds are put away.
        bud.docked = true
        try {
            check(find(false) == 0 && !bud.finding)
            check(find(true) == 1 && !bud.finding)
        } finally { bud.docked = false }
    }

    // Test the toggle only. Never inject a remote-shutter request.
    check((Tier1FeatureId.CAMERA_SHUTTER in switches) == caps.tier1.cameraShutterSupported)
    if (!caps.tier1.cameraShutterSupported) {
        check(session.exchange(0x0403, byteArrayOf(13,1)).payload.single().toInt() == 1)
    }

    fun assign(vararg entries: KeyFunctionEntry): Boolean {
        val result = exchange(Tier1Protocol.buildSetKeyFunctions(entries.toList()))
        return checkNotNull(decodeLegacyFrameToOpoPacket(result)).payload.single().toInt() == 0
    }
    fun read() = Tier1Protocol.parseKeyFunctions(exchange(Tier1Protocol.buildQueryKeyFunctions(caps.control)))
    val invalid = KeyFunctionEntry(2,1,2,255)
    check(!assign(invalid))
    if (doubleTap.isEmpty()) {
        check(read() == null)
        return
    }
    check(read()?.isEmpty() == true)
    if (linkKeys.isNotEmpty()) {
        fun save(id: Int, name: String, gain: Int, bands: List<Int> = EqDefaults.FREQUENCIES) =
            exchange(OppoPackets.buildSaveEqualizer(id, name, bands, List(6) { gain }))
        fun presets() = checkNotNull(EqDetailsParser.parseAll(exchange(OppoPackets.buildQueryAllEqualizers())))
        fun status(frame: ByteArray) = checkNotNull(decodeLegacyFrameToOpoPacket(frame)).payload.single().toInt()
        if (caps.customEqSupported) {
            check(presets().isEmpty() && status(save(0, "临时", 1)) == 0)
            val slot = presets().single()
            check(slot.name == "临时" && slot.frequencies == EqDefaults.FREQUENCIES && slot.gains == List(6) { 1 })
            check(status(save(slot.id, "已修改", -2)) == 0)
            val updated = presets().single()
            check(updated == slot.copy(name = "已修改", gains = List(6) { -2 }))
            check(status(save(slot.id, "错误频段", 1, listOf(80, 250, 1000, 4000, 8000, 16000))) == 1)
            check(presets().single() == updated)
            check(status(save(0, "二", 0)) == 0 && status(save(0, "三", 0)) == 0)
            val full = presets()
            check(full.size == 3 && status(save(0, "四", 0)) == 1 && presets() == full)
            for (item in full) check(status(exchange(OppoPackets.buildDeleteEqualizer(item))) == 0)
            check(presets().isEmpty() && status(save(slot.id, "过期", 1)) == 1)
        } else check(status(save(0, "不可用", 0)) == 1)
        check(!assign(KeyFunctionEntry(1, 1, 2, 4)))

        val assigned = linkedMapOf<Pair<Int, Int>, KeyFunctionEntry>()
        for (key in linkKeys) {
            val ears = if (key.realmeTarget == 0) 1..2 else 1..1
            for (ear in ears) for (bit in GestureFunctionCodec.extractSupportedBits(key.supportMask)) {
                val target = key.targets(ear, hasCase).single()
                val entry = KeyFunctionEntry(target, 1, key.action, GestureFunctionCodec.bitmaskToWire(bit))
                check(RealmeLinkProfiles.permits(caps.control, listOf(entry)))
                check(assign(entry))
                assigned[target to key.action] = entry
                val current = checkNotNull(read())
                check(Tier1GestureWireMapper.findKeyFunctionEntry(current, key, ear) == entry)
                check(current == assigned.values.toList())
            }
        }
        val invalidTarget = KeyFunctionEntry(if (hasCase) 4 else 2, 1, 2, 1)
        val first = assigned.values.first().copy(function = 1)
        check(!assign(first, invalidTarget) && !assign(invalidTarget))
        check(!assign(first, first))
        check(read() == assigned.values.toList())
        return
    }
    val saved = mutableMapOf<Int, KeyFunctionEntry>()
    for (ear in 1..2) for ((bit, wire) in doubleTap) {
        check(GestureFunctionCodec.wireToBitmask(wire, legacyTracks) == bit)
        val entry = KeyFunctionEntry(ear, Tier1GestureWireMapper.toProtocolDeviceButton(2),
            Tier1GestureWireMapper.toProtocolButtonAction(2), wire)
        check(assign(entry))
        saved[ear] = entry
        check(read() == saved.values.toList()) { "双击写入未正确回读，耳侧 $ear，功能 $wire" }
    }
    val left = saved.getValue(1)
    val alternate = doubleTap.values.firstOrNull { it != left.function } ?: left.function
    check(!assign(left.copy(function = alternate), invalid))
    check(!assign(left.copy(deviceType = 3)) && !assign(left.copy(buttonAction = 9)))
    check(read() == saved.values.toList()) { "无效批次不应部分写入" }
}

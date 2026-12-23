package moe.chenxy.oppopods.virtual

import moe.chenxy.melody.core.protocol.*
import moe.chenxy.melody.core.session.MelodySession
import moe.chenxy.oppopods.bluetooth.QuickLeAudio
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.hook.milink.MiLinkCardOptions
import moe.chenxy.oppopods.hook.popup.BleCoverTransitionTracker
import moe.chenxy.oppopods.hook.popup.BleCoverTransitionTracker.Event
import moe.chenxy.oppopods.hook.popup.NativePopupTickets
import moe.chenxy.oppopods.hook.popup.OppoBleFastConnectParser
import moe.chenxy.oppopods.pods.*
import org.json.JSONObject

internal class LabModel(val raw: JSONObject, val caps: DeviceCapabilities, val matched: Boolean) {
    val id = raw.getString("id")
    val name = raw.getString("name")
    val spp = raw.optBoolean("supportSpp")
    val address = "02:00:00:" + id.chunked(2).joinToString(":")
    val hasCase = raw.getString("type") in setOf("T1", "T2", "O1")
    val color = DeviceModelRegistry.defaultColorForModel(id)
    val colors = (listOf(color) + DeviceModelRegistry.availableColorsForModel(id)).distinct()
    val card = MiLinkCardOptions.from(caps, setOf(ConfigManager.MILINK_CARD_GAME_MODE, ConfigManager.MILINK_CARD_SPATIAL_AUDIO))

    // Compare to a checked-in, frozen snapshot, never regenerated on test runs.
    fun columns(): List<String> {
        val t = caps.tier1
        val depths = mapOf(5 to "智能", 6 to "轻度", 7 to "中度", 8 to "深度")
        return listOf(
            "0x$id", name, if (matched) "欢律及本地" else if (linkKeys.isNotEmpty()) "realme Link 参考及本地" else "仅本地", spp, card.anc,
            card.depths.joinToString("、") { depths.getValue(it) }, card.voicePassthrough, caps.adaptiveSupported,
            when { card.tracking -> "含头部追踪"; card.spatial -> "开关"; else -> "—" },
            card.game, card.find, caps.hiResSupported, caps.eqPresets.size, caps.customEqSupported,
            t.wearDetectionSupported, t.promptVolumeSupported, t.bassEngineSupported, t.cameraShutterSupported,
            caps.dualDeviceSupported, t.multiDeviceListSupported, t.multiDeviceControlSupported,
            t.priorityDeviceSupported, t.unpairDeviceSupported, t.deviceLostRemindSupported,
            t.controlAutoVolumeSupported, t.personalNoiseSupported, t.personalNoiseMinFirmVersion.takeIf { it > 0 },
            t.multiDeviceMinVersions.values.filter { it > 0 }.distinct().joinToString("|"),
            caps.eqPresets.filter { it.minFirmware > 0 }.joinToString("|") { "${it.id}>=${it.minFirmware}" },
        ).map { when (it) { true -> "支持"; false, null, "" -> "—"; else -> it.toString() } }
    }

    fun checkControls() {
        val hidden = MiLinkCardOptions.from(caps, emptySet())
        check(!hidden.game && !hidden.spatial && !hidden.tracking && hidden.find == card.find)
        check(card.anc == caps.ancSupported && card.game == caps.gameModeSupported)
        check(card.spatial == caps.allowsSpatial(1) && card.tracking == caps.allowsSpatial(2))
        check(!caps.allowsSpatial(3))
        for (mode in 1..8) {
            val allowed = when (mode) {
                in 1..3 -> card.anc
                4 -> caps.adaptiveSupported
                else -> mode in card.depths
            }
            check((caps.control.noise.payload(mode) != null) == allowed) { "降噪档位 $mode" }
        }
        val feature = Tier1FeatureId.CONTROL_AUTO_VOLUME
        for (declared in listOf(false, true)) for (reply in listOf(null, false, true)) {
            val state = Tier1FeatureState(controlAutoVolumeDeclared = declared, controlAutoVolumeEnabled = reply)
            check(DeviceControlPolicy.canWriteSwitch(caps, state, feature) ==
                (caps.tier1.controlAutoVolumeSupported && declared && reply != null)) { "智能音量能力与回读" }
        }
        if (caps.dualDeviceSupported) {
            check(QuickLeAudio.blocksLe(true, true, false))
            check(!QuickLeAudio.canToggleDual(false, QuickLeAudio.blocksDual(true, false, true)))
            check(QuickLeAudio.canToggleDual(true, true))
        }
    }

    fun advertisements() {
        for (c in colors) for (open in listOf(true, false)) {
            check(c in 0..255)
            val bytes = pidBytes(id) + byteArrayOf(63, 0, 1, 0x98.toByte(), 2, 2, 0, 0) +
                pidBytes(id).reversedArray() + byteArrayOf(if (open) 5 else 4, 0xDF.toByte(), 90, 80, c.toByte())
            val frame = checkNotNull(OppoBleFastConnectParser.parseManufacturerData(0x079A, bytes))
            check(frame.productId == id && frame.colorId == c && address in frame.candidateMacAddresses())
            val b = checkNotNull(frame.decodeBatteryOrNull())
            check(b.left == BatteryParser.BatteryInfo(95, true) && b.right?.level == 90 && b.case?.level == 80)
            if (hasCase) {
                check(frame.isBoxOpen == open)
                check(frame.isBoxClose(name) == (!open && !name.contains("OnePlus", true)))
            }
        }
    }

    fun lid() {
        val tracker = BleCoverTransitionTracker()
        val windows = NativePopupTickets()
        check(tracker.onFrame(address, true, 1000) == Event.BOX_OPENED)
        val old = windows.start(address)
        check(tracker.onFrame(address, true, 1010) == Event.NONE)
        check(tracker.onFrame(address, false, 1017) == Event.BOX_CLOSED)
        windows.retire(old)
        check(tracker.onFrame(address, true, 1012) == Event.NONE)
        check(tracker.onFrame(address, true, 1450) == Event.NONE)
        check(tracker.onFrame(address, true, 1800) == Event.BOX_OPENED)
        val next = windows.start(address)
        check(windows.event(old, true) == NativePopupTickets.Event.CLOSE_STALE)
        check(windows.forClose(address) == next && windows.isCurrent(next))
    }

    val switches = buildSet {
        if (caps.gameModeSupported) add(caps.gameModeFeatureId)
        if (caps.dualDeviceSupported) add(0x11)
        if (caps.hiResSupported) add(0x18)
        if (caps.spatialSoundSwitchSupported) add(0x1b)
        if (caps.tier1.wearDetectionSupported) add(0x04)
        if (caps.tier1.cameraShutterSupported) add(Tier1FeatureId.CAMERA_SHUTTER)
        addAll(caps.tier1.linkAudio?.switches.orEmpty())
    }

    val legacyTracks = GestureFunctionCodec.legacyTrackSelectors(id, name)
    // The legacy profiles expose per-ear double tap. Do not infer functions for guide-only actions.
    val doubleTap = caps.control.actions.filter {
        it.action == 2 && !it.isCallControl && (it.showEar == 0 || it.realmeTarget == 1) && it.supportMask != 0
    }.flatMap { GestureFunctionCodec.extractSupportedBits(it.supportMask) }
        .filter { it in GestureFunctionCodec.ORDERED_BITS }.distinct()
        .associateWith { GestureFunctionCodec.bitmaskToWire(it, legacyTracks) }

    val linkKeys = caps.control.actions.filter { it.realmeTarget != null }
    val keyQuery = RealmeLinkProfiles.keyQuery(caps.control)
    fun transport() = VirtualEarbud(this)

    fun identity(session: MelodySession) {
        val mtu = OpoProtocolCodec.buildMtuRequest()
        session.exchange(mtu.cmd, mtu.payload)
        session.exchange(0x0100)
        RealmeLinkProfiles.vendorQuery(caps.control)?.let {
            check(session.exchange(0x0102, it).payload.first().toInt() == 0)
        }
        session.exchange(0x0103)
        session.exchange(0x010B)
        val state = session.state
        check(state.mtu == 4600 && state.connected && state.address == address)
        check(state.productId == id && state.colorId == color) { "身份回读 ${state.productId} / ${state.colorId}" }
        val categories = checkNotNull(OpoProtocolCodec.parseNotifyCapabilityResponse(session.exchange(0x0200)))
        check(categories == listOfNotNull(1, 2.takeIf { hasCase }, 3.takeIf { card.anc }))
        // MelodySession automatically sends 0x0205 upon receiving 0x8200.
        val firmware = session.exchange(0x0105)
        val entries = checkNotNull(Tier1Protocol.parseFirmware(firmware.toCompatFrameBytes()))
        check(entries.size >= 2 && session.state.firmwareVersions.map { it.version } == entries.map { it.version })
        val cmds = state.supportedCommands
        check(0x0105 in cmds && (0x0403 in cmds) == switches.isNotEmpty())
        check((0x0404 in cmds) == card.anc && (0x010C in cmds) == card.anc)
        check((0x0406 in cmds) == caps.eqPresets.isNotEmpty())
        // Clip2 declares this group but uses the 0x1B switch. Configuration still gates writes.
        check((0x0422 in cmds) == (card.tracking || id == ProtocolSamples.CLIP) && 0x001C !in cmds)
        val battery = checkNotNull(BatteryParser.parse(session.exchange(0x0106).toCompatFrameBytes()))
        check(battery.left?.level == 100 && battery.right?.level == 100 && (battery.case != null) == hasCase)
        if (matched) check(session.resolveWhitelistConfig()?.id?.uppercase() == id)
    }

    fun controls(session: MelodySession) {
        for (id in switches + 0xfe) {
            val supported = id in switches
            for (on in listOf(true, false)) {
                val set = OpoProtocolCodec.buildFeatureSet(id, on)
                val ack = OpoProtocolCodec.parseFeatureSetAck(session.exchange(set.cmd, set.payload))
                check(ack == if (supported) 0 else 1) { "开关 $id 回执 $ack" }
                val query = OpoProtocolCodec.buildFeatureQuery(listOf(id))
                session.exchange(query.cmd, query.payload)
                check(session.state.featureSwitches[id] == (if (supported) on else null)) { "开关 $id 回读" }
            }
        }
        check(session.state.featureSwitches.keys == switches)
        if (card.tracking) for (mode in listOf(1, 2, 0)) {
            val set = checkNotNull(decodeLegacyFrameToOpoPacket(Enums.spatialAudioPacket(mode)))
            check(session.exchange(set.cmd, set.payload).payload.contentEquals(byteArrayOf(0)))
            check(SpatialAudioParser.parseQuery(session.exchange(0x012A).payload) == mode)
        }
        val modes = listOf(null, NoiseControlMode.OFF, NoiseControlMode.NOISE_CANCELLATION,
            NoiseControlMode.TRANSPARENCY, NoiseControlMode.ADAPTIVE, NoiseControlMode.NOISE_CANCELLATION_SMART,
            NoiseControlMode.NOISE_CANCELLATION_LIGHT, NoiseControlMode.NOISE_CANCELLATION_MEDIUM,
            NoiseControlMode.NOISE_CANCELLATION_DEEP)
        val noise = caps.control.noise
        for (mode in 1..8) {
            val request = noise.payload(mode) ?: continue
            check(session.exchange(0x0404, request).payload.contentEquals(byteArrayOf(0)))
            val read = session.exchange(0x010C, byteArrayOf(1, 1)).toCompatFrameBytes()
            val actual = AncModeParser.parse(read, caps.ancImplementation, noise)
            // Flat profiles can alias "ANC" to one particular depth.
            check(if (mode == 2) actual?.isNoiseCancellation() == true else actual == modes[mode]) {
                "降噪 $mode 回读 $actual"
            }
        }
    }

    fun telemetry(session: MelodySession, bud: VirtualEarbud) {
        val link = PodLinkState()
        val battery = byteArrayOf(1, 3, 1, 0xDF.toByte(), 2, 90, 3, 80)
        bud.notify(battery)
        // The query reply is a FIFO barrier after the unsolicited notification.
        session.exchange(0x0103)
        check(session.state.batteryEntries.map { it.level } == listOf(95, 90, 80))
        check(session.state.batteryEntries.map { it.charging } == listOf(true, false, false))
        val parsed = BatteryParser.parseActiveReport(OpoPacket(0x0204, 0, battery).toCompatFrameBytes())
        check(parsed?.left == BatteryParser.BatteryInfo(95, true))
        if (!hasCase) return
        for ((left, lid) in listOf(4 to 4, 7 to 0, 5 to 0, 4 to 0, 4 to 4)) {
            val payload = byteArrayOf(2, 3, 1, left.toByte(), 2, 4, 3, lid.toByte())
            bud.notify(payload)
            session.exchange(0x0103)
            val entries = session.state.wearEntries
            check(entries.map { it.rawState } == listOf(left, 4, lid))
            val status = checkNotNull(WearStatusParser.parse(OpoPacket(0x0204, 0, payload).toCompatFrameBytes()))
            check(status.left == WearState.fromValue(left) && status.boxCoverClosed == (lid == 0))
            link.update(status, confirmedCover = true)
            check(link.parked == (left == 4 && lid == 0)) { "合盖状态 left=$left lid=$lid" }
        }
    }
}

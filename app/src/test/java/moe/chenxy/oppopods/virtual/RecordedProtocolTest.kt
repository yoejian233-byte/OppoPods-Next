package moe.chenxy.oppopods.virtual

import moe.chenxy.melody.core.catalog.WhitelistCatalog
import moe.chenxy.melody.core.protocol.*
import moe.chenxy.melody.core.session.MelodySessionManager
import moe.chenxy.oppopods.pods.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.File

class RecordedProtocolTest {
    private val x3 = "067410"
    private val clip = "06E010"
    private fun resource(name: String) =
        checkNotNull(javaClass.getResourceAsStream("/virtual/$name")).bufferedReader().use { it.readText() }

    private val frames by lazy {
        resource("x3-clip2.tsv").lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }
            .map(RecordedFrame::parse).toList().also { rows ->
                check(rows.first().ms == 0L && rows.zipWithNext().all { (a,b) -> b.ms >= a.ms })
                check(rows.groupingBy { it.pid }.eachCount() == mapOf(x3 to 118, clip to 51))
            }
    }
    private val catalog by lazy {
        WhitelistCatalog.fromJson(File("../melody-core/src/main/assets/heymelody_app_whitelist.json").readText())
    }
    private fun model(pid: String) = recordedModel(pid, catalog)

    private class Replay(val model: LabModel) {
        val x = model.id == "067410"
        val firmware = if (x) listOf("143","143","039") else listOf("134","134","018")
        val color = if (x) 2 else 3
        val timeline = JSONArray()
        var responses = 0
        var notices = 0
        var registrations = 0
        var partial = 0
        var closed = 0
        var singleOut = false
        var leftOfflineWhileOut = false
        var backIn = false
        var chargingAfterReturn = false
        var emptyVolume = false
        var anc = false
        var spatial = false
        val link = PodLinkState()

        fun checkPacket(trace: RecordedLink, frame: RecordedFrame, request: RecordedFrame?): String {
            val p = frame.packet
            val state = trace.session.state
            check(frame.pid == model.id && state.address == model.address)
            if (frame.tx) return when (p.cmd) {
                0x0101 -> "协商 MTU"
                0x0100 -> "查询协议位图"
                0x0106 -> "查询电量"
                0x0103 -> "查询产品编号"
                0x0105 -> "查询固件"
                0x010b -> "查询配色"
                0x010c -> if (p.payload[0].toInt() == 2) "查询长按循环" else "查询降噪模式"
                0x010d -> "查询功能开关"
                0x010f -> "查询 EQ"
                0x0114 -> "查询当前编码"
                0x0123 -> "查询编码列表"
                0x012a -> "查询空间音频"
                0x0200 -> "查询通知能力"
                0x0205 -> {
                    check(p.payload.contentEquals(byteArrayOf(6,1,2,3,4,8,11)))
                    registrations++
                    "App 注册 6 类通知"
                }
                else -> error("未审核的请求")
            }
            if (request != null) {
                check(request.ms <= frame.ms && request.pid == frame.pid)
                responses++
            } else notices++
            val raw = frame.bytes
            return when (p.cmd) {
                0x8101 -> { check(state.mtu == 4600); "MTU ${state.mtu}" }
                0x8100 -> {
                    check(state.supportedCommands == ProtocolBitmap.decodeResponsePayload(p.payload))
                    // Both advertise the command group. Only X3 has head tracking in the model profile.
                    check(0x012A in state.supportedCommands)
                    check(model.caps.allowsSpatial(2) == x)
                    check(0x1C !in state.supportedCommands)
                    "位图 ${p.payload.size-1} 字节 · 含 0x012A，未声明 0x001C"
                }
                0x8103 -> {
                    check(state.productId == model.id && trace.session.resolveWhitelistConfig()?.id == model.id)
                    "产品编号 ${state.productId}"
                }
                0x810b -> { check(state.colorId == color && color in model.colors); "配色 $color" }
                0x8105 -> {
                    val entries = checkNotNull(Tier1Protocol.parseFirmware(raw))
                    val t = Tier1FeatureState(firmwareEntries = entries)
                    check((1..3).map(t::firmwareVersion) == firmware)
                    check(entries.map { it.version } == state.firmwareVersions.map { it.version })
                    val limited = model.caps.forFirmware(t)
                    if (!x) check(limited.eqPresets.any { it.modeType == 41 })
                    "固件 " + firmware.joinToString(" / ")
                }
                0x8106 -> {
                    val b = checkNotNull(BatteryParser.parse(raw))
                    check(b.left?.level == 100 && b.right?.level == 100 && b.case?.level == if (x) 90 else 80)
                    "电量 100 / 100 / ${b.case?.level}"
                }
                0x810c -> {
                    check(x)
                    val mode = AncModeParser.parse(raw, model.caps.ancImplementation, model.caps.control.noise)
                    if (request!!.packet.payload.first().toInt() == 2) {
                        check(mode == null)
                        "长按循环，未覆盖当前降噪"
                    } else {
                        check(mode == NoiseControlMode.OFF)
                        anc = true
                        "降噪关闭"
                    }
                }
                0x810d -> {
                    val flags = checkNotNull(OpoProtocolCodec.parseFeatureQueryResponse(p))
                    check(flags.all { (key, value) -> state.featureSwitches[key] == value })
                    if (request!!.packet.payload.contentEquals(byteArrayOf(1, 28))) {
                        check(flags.isEmpty() && 28 !in state.featureSwitches)
                        emptyVolume = true
                        "0x1C 空回读 · 保持未知"
                    } else "回读 ${flags.size} 个开关"
                }
                0x810f -> { check(EqPresetParser.parse(raw) == 0); "EQ 预设 0" }
                0x8114 -> { check(state.highAudioCodec == 8); "设备编码编号 8" }
                0x8123 -> {
                    check(state.supportedCodecMask == if (x) 0x186 else 0x146)
                    "编码掩码 0x%X".format(state.supportedCodecMask)
                }
                0x812a -> {
                    check(x && SpatialAudioParser.parseQuery(p.payload) == 0)
                    spatial = true
                    "空间音频关闭"
                }
                0x8200 -> {
                    check(OpoProtocolCodec.parseNotifyCapabilityResponse(p) == listOf(1,2,3,4,8,11,241,242,243))
                    "声明 9 类通知"
                }
                0x8205 -> {
                    check(p.payload.contentEquals(byteArrayOf(0,6,1,0,2,0,3,0,4,2,8,2,11,2)))
                    "通知注册回执 · 3 项为 00，3 项为 02"
                }
                0x0204 -> when (val evt = OpoProtocolCodec.parseAsyncNotification(p)) {
                    is AsyncNotificationEvent.WearChanged -> {
                        val wear = checkNotNull(WearStatusParser.parse(raw))
                        check(evt.entries == state.wearEntries)
                        check(evt.entries.first { it.component == 3 }.boxCoverClosed == wear.boxCoverClosed)
                        link.update(wear, confirmedCover = true)
                        if (link.parked) closed++
                        if (!x) {
                            // This recording never reported a closed lid, including when the left bud slept.
                            check(wear.boxCoverClosed == false && !link.parked)
                            if (wear.right == WearState.REMOVED) {
                                check(!backIn)
                                singleOut = true
                                if (wear.left == WearState.DISCONNECTED) leftOfflineWhileOut = true
                            }
                            if (singleOut && wear.right == WearState.IN_CASE) {
                                check(partial == 1 && wear.left == WearState.IN_CASE)
                                backIn = true
                            }
                        }
                        fun label(s: WearState?) = when (s) {
                            WearState.REMOVED -> "在外"
                            WearState.IN_CASE -> "在盒"
                            WearState.DISCONNECTED -> "离线"
                            WearState.WEARING -> "佩戴"
                            null -> "未知"
                        }
                        "左${label(wear.left)} · 右${label(wear.right)} · 盒盖位${if (wear.boxCoverClosed == true) "关" else "开"}"
                    }
                    is AsyncNotificationEvent.BatteryChanged -> {
                        val b = checkNotNull(BatteryParser.parseActiveReport(raw))
                        check(evt.entries == state.batteryEntries && b.right?.level == 100)
                        if (backIn && b.right?.isCharging == true) chargingAfterReturn = true
                        if (evt.entries.size == 1) {
                            check(leftOfflineWhileOut && !backIn)
                            check(b.left == null && b.case == null && b.right?.isCharging == false)
                            partial++
                            "仅右耳 100% · 未充电"
                        } else "电量推送 · 右耳${if (b.right?.isCharging == true) "充电中" else "未充电"}"
                    }
                    else -> error("未审核的通知")
                }
                else -> error("未审核的回包")
            }
        }

        fun report(trace: RecordedLink): JSONObject {
            check(responses == if (x) 57 else 20)
            check(notices == if (x) 4 else 11)
            check(registrations == 1 && trace.subscriptions == 1)
            check(anc == x && spatial == x && emptyVolume)
            check(if (x) closed == 2 && link.parked else chargingAfterReturn && partial == 1 && !link.parked)
            val state = trace.session.state
            check(state.dualDeviceEnabled == true && state.hiResEnabled == true)
            if (!x) check(state.spatialSoundSwitchEnabled == false)
            return JSONObject().put("pid", model.id).put("name", model.name).put("color", color)
                .put("firmware", firmware.joinToString(".")).put("responses", responses)
                .put("notices", notices).put("events", timeline)
        }
    }

    private fun replay(fragment: Int, interleave: Boolean): JSONArray {
        val groups = frames.groupBy { it.pid }
        val order = if (!interleave) frames else (0 until groups.values.maxOf { it.size }).flatMap { i ->
            groups.values.mapNotNull { it.getOrNull(i) }
        }
        val reports = JSONArray()
        val checks = groups.keys.associateWith { Replay(model(it)) }
        MelodySessionManager(catalog = catalog).use { manager ->
            val links = mutableMapOf<String, RecordedLink>()
            for (frame in order) {
                val c = checks.getValue(frame.pid)
                if (frame.packet.cmd == 0x0101) links.remove(frame.pid)?.finish()
                val trace = links.getOrPut(frame.pid) { RecordedLink(manager, c.model.address, fragment) }
                try {
                    val request = trace.apply(frame)
                    val summary = c.checkPacket(trace, frame, request)
                    c.timeline.put(JSONObject().put("ms", frame.ms).put("dir", if (frame.tx) "TX" else "RX")
                        .put("cmd", "%04X".format(frame.packet.cmd)).put("seq", frame.packet.seq)
                        .put("hex", frame.hex).put("summary", summary))
                } catch (e: Exception) {
                    throw IllegalStateException("${frame.pid} +${frame.ms} ms ${frame.packet}", e)
                }
            }
            for ((id, trace) in links) {
                reports.put(checks.getValue(id).report(trace))
                trace.finish()
            }
            check(manager.allDeviceStates().isEmpty())
        }
        return reports
    }

    @Test fun recordedRoundTrip() {
        val data = replay(2048, false)
        val out = File("build/reports/virtual-earbuds").apply { mkdirs() }
        File(out, "replay.json").writeText(data.toString(2))
        File(out, "replay.html").writeText(resource("replay.html")
            .replace("{{REPLAY}}", data.toString().replace("<", "\\u003c")))
    }

    @Test fun interleavedDevicesWithByteAtATimeReads() {
        replay(1, true)
    }

    @Test fun brokenFrameAndMismatchedReplyAreRejected() {
        val first = frames.first()
        check(runCatching { first.copy(hex = first.hex.dropLast(2)) }.isFailure)
        val reply = frames.first { !it.tx && it.packet.requestKey == first.packet.requestKey }
        MelodySessionManager().use { manager ->
            val trace = RecordedLink(manager, model(x3).address, 3)
            trace.apply(first)
            val bad = reply.copy(hex = reply.hex.replaceRange(12,14,"FF"))
            check(runCatching { trace.apply(bad) }.exceptionOrNull()?.message?.contains("对应") == true)
            check(trace.apply(reply) == first)
            trace.finish()
        }
    }
}

internal fun recordedModel(pid: String, catalog: WhitelistCatalog): LabModel {
    val items = JSONObject(File("src/main/assets/device_models.json").readText()).getJSONArray("whiteList")
    val raw = (0 until items.length()).map { items.getJSONObject(it) }.single { it.getString("id") == pid }
    val official = checkNotNull(catalog.findByProductId(pid))
    return LabModel(raw, capabilitiesOf(DeviceModelRegistry.mergeCapabilities(
        DeviceModelRegistry.parse(raw), DeviceModelRegistry.parseWhitelistConfig(official))), true)
}

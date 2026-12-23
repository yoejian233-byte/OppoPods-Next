package moe.chenxy.oppopods.virtual

import moe.chenxy.melody.core.catalog.WhitelistCatalog
import moe.chenxy.melody.core.protocol.*
import moe.chenxy.melody.core.session.MelodySessionManager
import moe.chenxy.oppopods.pods.*
import moe.chenxy.oppopods.pods.NoiseControlMode.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.File

/** The expected writes come from App builders and the observed UI actions, not decoded TX. */
class RecordedControlTest {
    private val catalog by lazy {
        WhitelistCatalog.fromJson(File("../melody-core/src/main/assets/heymelody_app_whitelist.json").readText())
    }
    private fun text(name: String) =
        checkNotNull(javaClass.getResourceAsStream("/virtual/$name")).bufferedReader().use { it.readText() }

    private val frames by lazy {
        text("x3-clip2-controls.tsv").lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }
            .map(RecordedFrame::parse).toList().also { rows ->
                check(rows.first().ms == 0L && rows.zipWithNext().all { (a,b) -> a.ms <= b.ms })
                check(rows.groupingBy { it.pid }.eachCount() == mapOf("067410" to 346, "06E010" to 220))
            }
    }

    private data class Step(
        val title: String, val write: OpoPacket, val query: OpoPacket, val expected: Any,
        val rejected: Boolean = false, val expectPush: Boolean = true,
    ) {
        var sent: RecordedFrame? = null
        var ack = false
        var pushed = false
        var read: RecordedFrame? = null

        fun confirm(value: Any?) {
            check(ack && read != null && pushed == expectPush && value == expected) {
                "$title 回读不符，期望 $expected 实际 $value，回执 $ack 推送 $pushed"
            }
        }
    }

    private fun script(model: LabModel) = buildList {
        val x = model.id == "067410"
        val caps = model.caps
        check(model.card.anc == x && model.card.tracking == x && caps.spatialSoundSwitchSupported == !x)
        check(caps.dualDeviceSupported && caps.hiResSupported)
        fun legacy(bytes: ByteArray) = checkNotNull(decodeLegacyFrameToOpoPacket(bytes))
        fun noise(name: String, id: Int, mode: NoiseControlMode, rejected: Boolean = false) {
            val payload = checkNotNull(caps.control.noise.payload(id))
            add(Step(name, OpoPacket(0x0404, 0, payload), legacy(Enums.QUERY_ANC), mode, rejected, !rejected))
        }
        fun feature(name: String, id: Int, on: Boolean) {
            add(Step(name, OpoProtocolCodec.buildFeatureSet(id, on),
                OpoProtocolCodec.buildFeatureQuery(listOf(id)), on, expectPush = id == 0x1B))
        }
        if (x) {
            noise("在盒 · 降噪", 2, OFF, true)
            noise("在盒 · 通透", 3, OFF, true)
        }
        val eq = if (x) listOf(1 to "高清解析", 2 to "纯享人声", 3 to "澎湃低音", 7 to "丹拿特调")
            else listOf(1 to "播客人声", 2 to "纯享人声", 3 to "活力动感", 4 to "丹拿特调")
        for ((id, name) in eq + (0 to "至臻原音")) {
            check(caps.eqPresets.any { it.id == id })
            add(Step("EQ · $name", legacy(Enums.eqPresetPacket(id)), legacy(Enums.QUERY_EQ), id))
        }
        feature("双设备关闭", 0x11, false)
        feature("双设备开启", 0x11, true)
        feature("Hi-Res 关闭", 0x18, false)
        if (x) {
            for ((id, name) in listOf(1 to "固定", 2 to "头部跟踪", 0 to "关闭")) {
                check(caps.allowsSpatial(id))
                add(Step("空间音频 · $name", legacy(Enums.spatialAudioPacket(id)), OpoPacket(0x012A, 0), id))
            }
        } else {
            feature("空间音效开启", 0x1B, true)
            feature("空间音效关闭", 0x1B, false)
        }
        feature("Hi-Res 恢复", 0x18, true)
        if (x) {
            // X3 responds to the general ANC command with its remembered depth.
            noise("佩戴 · 开启降噪", 2, NOISE_CANCELLATION_DEEP)
            noise("轻度降噪", 6, NOISE_CANCELLATION_LIGHT)
            noise("中度降噪", 7, NOISE_CANCELLATION_MEDIUM)
            noise("智能降噪", 5, NOISE_CANCELLATION_SMART)
            noise("深度降噪", 8, NOISE_CANCELLATION_DEEP)
            noise("佩戴 · 通透", 3, TRANSPARENCY)
            noise("关闭降噪", 1, OFF)
        }
    }

    private fun OpoPacket.matches(other: OpoPacket) =
        cmd == other.cmd && payload.contentEquals(other.payload)

    private fun runDevice(rows: List<RecordedFrame>, fragment: Int): JSONObject {
        val model = recordedModel(rows.first().pid, catalog)
        val x = model.id == "067410"
        val fw = if (x) "143.143.039" else "134.134.018"
        val steps = script(model)
        val events = JSONArray()
        var index = 0
        var active: Step? = null
        var reconnects = 0
        var smart = 0
        var replies = 0
        var notices = 0
        var wear: WearStatus? = null
        var hiRes: Boolean? = null
        var dual: Boolean? = null
        var eq: Int? = null
        var spatial: Int? = null
        var mode: NoiseControlMode? = null
        var identity = false
        var firmware = false
        MelodySessionManager(catalog = catalog).use { manager ->
            var link: RecordedLink? = null
            for (f in rows) {
                val p = f.packet
                try {
                    check(f.pid == model.id)
                    if (p.cmd == 0x0101) {
                        check(active == null)
                        link?.finish()
                        link = null
                        reconnects++
                        identity = false
                        firmware = false
                    }
                    val trace = link ?: RecordedLink(manager, model.address, fragment).also { link = it }
                    val req = trace.apply(f)
                    val state = trace.session.state
                    if (req != null) replies++ else if (!f.tx) notices++
                    val e = JSONObject().put("ms", f.ms).put("dir", if (f.tx) "TX" else "RX")
                        .put("cmd", "%04X".format(p.cmd)).put("seq", p.seq).put("hex", f.hex)
                    val action = active
                    fun mark(s: Step, label: String) {
                        e.put("step", s.title).put("summary", "$label · ${s.title}")
                    }
                    fun notify(value: Any?) {
                        val s = checkNotNull(action)
                        check(s.expectPush && !s.pushed && s.expected == value)
                        s.pushed = true
                        mark(s, "推送")
                    }
                    fun anc() = checkNotNull(AncModeParser.parse(f.bytes, model.caps.ancImplementation, model.caps.control.noise))
                    when {
                        f.tx && p.cmd in 0x0400..0x04ff -> {
                            val s = steps[index]
                            check(action == null && s.write.matches(p)) { "写入不匹配 ${s.title}" }
                            if (p.cmd == 0x0404 && !s.rejected) {
                                check(wear?.left == WearState.WEARING && wear?.right == WearState.WEARING)
                            }
                            if (p.cmd == 0x0422 || (p.cmd == 0x0403 && p.payload.first().toInt() == 0x1b)) {
                                check(hiRes == false)
                            }
                            s.sent = f
                            active = s
                            mark(s, "写入")
                        }
                        p.cmd in 0x8400..0x84ff -> {
                            val s = checkNotNull(action)
                            check(!s.ack && req === s.sent)
                            val status = when (p.cmd) {
                                0x8403 -> OpoProtocolCodec.parseFeatureSetAck(p)
                                0x8422 -> SpatialAudioParser.parseSetResponseStatus(f.bytes)
                                else -> p.payload.single().toInt()
                            }
                            check(status == if (s.rejected) 14 else 0)
                            s.ack = true
                            mark(s, if (s.rejected) "拒绝 0x0E" else "应答 0x00")
                        }
                        f.tx && action != null && action.ack && p.matches(action.query) -> {
                            check(action.read == null)
                            action.read = f
                            mark(action, "查询")
                        }
                        p.cmd == 0x0504 -> notify(EqPresetParser.parse(f.bytes))
                        p.cmd == 0x0510 -> {
                            val value = checkNotNull(SpatialAudioParser.parseModeNotify(f.bytes))
                            notify(if (x) value else value == 1)
                        }
                        p.cmd == 0x0204 -> when (p.payload.first().toInt()) {
                            1 -> { checkNotNull(BatteryParser.parseActiveReport(f.bytes)); e.put("summary", "电量推送") }
                            2 -> { wear = checkNotNull(WearStatusParser.parse(f.bytes)); e.put("summary", "佩戴状态推送") }
                            3 -> if (p.payload[1].toInt() == 4) {
                                check(action?.expected == NOISE_CANCELLATION_SMART)
                                check(SmartAncLevelParser.parse(f.bytes) == NOISE_CANCELLATION_LIGHT)
                                smart++
                                mark(checkNotNull(action), "实际强度为轻度")
                            } else {
                                mode = anc()
                                if (action != null) notify(mode) else e.put("summary", "耳机主动更新降噪 · $mode")
                            }
                            else -> error("未知推送")
                        }
                        p.cmd == 0x8103 -> { check(state.productId == model.id); identity = true }
                        p.cmd == 0x8105 -> {
                            val t = Tier1FeatureState(firmwareEntries = checkNotNull(Tier1Protocol.parseFirmware(f.bytes)))
                            check((1..3).map(t::firmwareVersion).joinToString(".") == fw)
                            firmware = true
                        }
                        p.cmd == 0x810D -> {
                            val flags = checkNotNull(OpoProtocolCodec.parseFeatureQueryResponse(p))
                            check(flags.all { (id, v) -> state.featureSwitches[id] == v })
                            flags[0x18]?.let { hiRes = it }
                            flags[0x11]?.let { dual = it }
                            flags[0x1B]?.let { if (!x) spatial = if (it) 1 else 0 }
                        }
                        p.cmd == 0x810C && req!!.packet.payload.first().toInt() == 1 -> mode = anc()
                        p.cmd == 0x810F -> eq = checkNotNull(EqPresetParser.parse(f.bytes))
                        p.cmd == 0x812A -> spatial = checkNotNull(SpatialAudioParser.parseQuery(p.payload))
                    }
                    if (action != null && req != null && req === action.read) {
                        val actual = when (p.cmd) {
                            0x810D -> {
                                val id = action.write.payload.first().toInt()
                                checkNotNull(OpoProtocolCodec.parseFeatureQueryResponse(p)).getValue(id)
                            }
                            0x810F -> eq
                            0x810C -> mode
                            0x812A -> spatial
                            else -> error("意外回读")
                        }
                        action.confirm(actual)
                        mark(action, if (action.rejected) "回读仍关闭" else "回读确认")
                        active = null
                        index++
                    }
                    if (!e.has("summary")) {
                        val item = when (p.baseCmd) {
                            0x0100 -> "协议位图"
                            0x0101 -> "协商 MTU"
                            0x0103 -> "产品编号"
                            0x0105 -> "固件版本"
                            0x0106 -> "电量"
                            0x010b -> "配色"
                            0x010c -> "降噪及长按设置"
                            0x010d -> "功能开关"
                            0x010f -> "EQ 预设"
                            0x0114 -> "当前编码"
                            0x0123 -> "编码列表"
                            0x012a -> "空间音频"
                            0x0200 -> "通知能力"
                            0x0205 -> "注册通知"
                            else -> error("未审核的帧")
                        }
                        e.put("summary", (if (f.tx) "请求" else "应答") + " · " + item)
                    }
                    events.put(e)
                } catch (ex: Exception) {
                    throw IllegalStateException("${model.id} +${f.ms} ms $p 第 ${index+1} 项", ex)
                }
            }
            checkNotNull(link).finish()
            check(manager.allDeviceStates().isEmpty())
        }
        check(identity && firmware && active == null && index == steps.size)
        check(reconnects == if (x) 2 else 3)
        check(dual == true && hiRes == true && eq == 0 && spatial == 0)
        check(if (x) mode == OFF && smart == 1 else mode == null && smart == 0)
        return JSONObject().put("pid", model.id).put("name", model.name).put("firmware", fw)
            .put("responses", replies).put("notices", notices).put("writes", index)
            .put("rejected", steps.count { it.rejected }).put("events", events)
    }

    @Test fun recordedControlsAndRestoration() {
        val result = JSONArray()
        frames.groupBy { it.pid }.values.forEach { result.put(runDevice(it, 2048)) }
        val out = File("build/reports/virtual-earbuds").apply { mkdirs() }
        File(out, "controls.json").writeText(result.toString(2))
        File(out, "controls.html").writeText(text("replay.html")
            .replace("{{REPLAY}}", result.toString().replace("<", "\\u003c")))
    }

    @Test fun bytewiseControls() {
        frames.groupBy { it.pid }.values.forEach { runDevice(it, 1) }
    }

    @Test fun successfulAckCannotOverrideWrongEqReadback() {
        val rows = frames.filter { it.pid == "06E010" }.toMutableList()
        val at = rows.indexOfFirst { it.packet.cmd == 0x810F && EqPresetParser.parse(it.bytes) == 1 }
        rows[at] = rows[at].copy(hex = rows[at].hex.dropLast(2) + "00")
        val failure = runCatching { runDevice(rows, 3) }.exceptionOrNull()
        check(failure?.cause?.message?.contains("回读不符") == true) { failure.toString() }
    }
}

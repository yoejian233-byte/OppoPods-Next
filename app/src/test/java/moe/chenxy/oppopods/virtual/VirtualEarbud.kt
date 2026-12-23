package moe.chenxy.oppopods.virtual

import moe.chenxy.melody.core.protocol.*
import moe.chenxy.melody.core.session.MelodySession
import moe.chenxy.melody.core.session.MelodyTransport
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

import moe.chenxy.oppopods.pods.GestureFunctionCodec
import org.json.JSONArray
import org.json.JSONObject

/** Per-session state machine over the real codec. No Android sockets or radio access. */
internal class VirtualEarbud(private val model: LabModel) : MelodyTransport {
    init { require(model.spp) { "未声明 SPP，不能创建控制会话" } }
    private val source = ProtocolSamples.source(model)
    private val caps = model.caps
    private val options = caps.control.noise
    private val presetMin = caps.eqPresets.associate { it.id to it.minFirmware }
    private val switches = model.switches.associateWith { false }.toMutableMap()
    private val x3Selectors = options.wireBit(1) == 0 && options.wireBit(2) == 1 && options.wireBit(3) == 2
    private var noise = when {
        !model.card.anc -> null
        x3Selectors -> ProtocolSamples.response(ProtocolSamples.X3, 0x010C)
        else -> byteArrayOf(0) + checkNotNull(options.payload(1)).copyOf(4)
    }
    private var depth: ByteArray? = null
    private var eq: Int? = null
    private val link = caps.tier1.linkAudio
    private var boost: Byte = 0
    private var cycle: Byte = 11
    private val bands = ByteArray(link?.bands ?: 0)
    private val hasCycle = link != null && caps.control.supportsCycle
    private val linkEq = model.linkKeys.isNotEmpty() && caps.customEqSupported
    private val slots = linkedMapOf<Int, ByteArray>()
    private var spatial = 0
    private val assignments = linkedMapOf<Pair<Int, Int>, Int>()
    var finding = false
        private set
    private var nextEvent = 0
    // Only retain notification categories exercised here, with their observed per-item statuses.
    private val notifyIds = ProtocolSamples.response(source, 0x0200).drop(2).filter {
        when (it.toInt()) {
            1 -> true
            2 -> model.hasCase
            3 -> model.card.anc
            else -> false
        }
    }
    @Volatile var registered = false
        private set
    var docked = false
    private val routes = linkedSetOf<String>()
    private var fromCapture = 0
    private var generated = 0
    private var refused = 0
    private var pushCount = 0
    private val incoming = LinkedBlockingQueue<ByteArray>()
    private val decoder = OpoV1FrameDecoder()

    // Preserve the two recorded bitmaps. For every other PID, project only modelled groups.
    private val bitmap = ProtocolSamples.response(source, 0x0100).also { body ->
        if (model.id == source) return@also
        body.fill(0)
        fun enable(bit: Int) {
            val n = 1 + bit / 8
            body[n] = (body[n].toInt() or (1 shl (bit % 8))).toByte()
        }
        enable(0) // firmware
        enable(1) // battery
        enable(22) // register notifications
        if (model.doubleTap.isNotEmpty()) enable(3)
        if (model.card.find) enable(5)
        if (switches.isNotEmpty()) enable(7)
        if (model.card.anc) enable(8)
        if (presetMin.isNotEmpty()) enable(10)
        if (linkEq) enable(34)
        if (link != null) enable(11)
        if (bands.isNotEmpty()) enable(38)
        if (model.card.tracking) enable(47)
    }

    fun report() = JSONObject().put("handshake", source)
        .put("realmeLink", caps.realmeLinkSupported)
        .put("doubleTap", JSONArray(model.doubleTap.values.toList()))
        .put("linkProfile", model.linkKeys.isNotEmpty())
        .put("recorded", model.id in setOf(ProtocolSamples.X3, ProtocolSamples.CLIP))
        .put("noiseBits", JSONArray((1..8).map { options.wireBit(it) ?: -1 }))
        .put("bitmap", bitmap.drop(1).joinToString("") { "%02X".format(it) })
        .put("routes", JSONArray(routes.toList())).put("sampleWrites", fromCapture)
        .put("generatedWrites", generated).put("denied", refused).put("pushes", pushCount)

    @Volatile private var firmware = if (model.id == source) ProtocolSamples.response(source, 0x0105)
        else byteArrayOf(0, 2) + "1,2,001,2,2,001".toByteArray()
    @Volatile private var earbudVersion = checkNotNull(
        OpoProtocolCodec.parseFirmwareResponse(OpoPacket(0x8105, 0, firmware))
    ).filter { it.component in 1..2 && it.versionType == 2 }.minOf { it.version.toInt() }
    @Volatile override var isOpen = false
        private set
    @Volatile var requests = 0
        private set

    override fun connect() { check(!isOpen); isOpen = true }

    override fun close() {
        isOpen = false
        incoming.offer(byteArrayOf())
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (!isOpen) return -1
        val data = incoming.take()
        if (data.isEmpty()) return -1
        check(data.size <= length)
        data.copyInto(buffer, offset)
        return data.size
    }

    // Split across the frame header, so passing a decoded object directly cannot pass this test.
    private fun deliver(packet: OpoPacket) {
        for (frame in OpoV1Framer.encode(packet, 128)) {
            incoming.add(frame.copyOfRange(0, 2))
            incoming.add(frame.copyOfRange(2, frame.size))
        }
    }

    private fun push(cmd: Int, payload: ByteArray) {
        pushCount++
        deliver(OpoPacket(cmd, nextEvent++ and 255, payload))
    }

    override fun write(bytes: ByteArray) {
        check(isOpen)
        for (request in decoder.feed(bytes)) {
            requests++
            if (request.cmd in 0x0400..0x04ff) control(request)
            else deliver(OpoPacket(request.cmd or 0x8000, request.seq, query(request)))
        }
    }

    fun setVersion(left: String?, right: String?, box: String) {
        earbudVersion = minOf(left?.toIntOrNull() ?: 0, right?.toIntOrNull() ?: 0)
        eq = null
        val entries = listOf(left, right, box).mapIndexedNotNull { i, version ->
            version?.let { "${i + 1},2,$it" }
        }
        firmware = byteArrayOf(0, entries.size.toByte()) + entries.joinToString(",").toByteArray()
    }

    fun notify(payload: ByteArray) {
        check(isOpen)
        push(0x0204, payload)
    }

    private fun query(request: OpoPacket): ByteArray {
        val p = request.payload
        val denied = byteArrayOf(1)
        fun template() = ProtocolSamples.response(source, request.cmd)
        return when (request.cmd) {
            0x0100 -> bitmap.copyOf()
            0x0101 -> template()
            0x0102 -> if (model.linkKeys.isNotEmpty() && p.contentEquals(byteArrayOf(-102, 7))) byteArrayOf(0) else denied
            0x0103 -> template().take(1).toByteArray() + pidBytes(model.id)
            0x010B -> template().also { it[1] = model.color.toByte() }
            0x0105 -> firmware
            0x0108 -> {
                if (model.doubleTap.isEmpty() || !p.contentEquals(model.keyQuery)) return denied
                byteArrayOf(0, assignments.size.toByte()) + assignments.flatMap { (key, fn) ->
                    listOf(key.first.toByte(), 1.toByte(), key.second.toByte(), fn.toByte())
                }.toByteArray()
            }
            0x0200 -> byteArrayOf(0, notifyIds.size.toByte()) + notifyIds.toByteArray()
            0x0205 -> {
                if (!p.contentEquals(byteArrayOf(notifyIds.size.toByte()) + notifyIds.toByteArray())) return denied
                val statuses = template().drop(2).chunked(2).associate { it[0] to it[1] }
                val reply = byteArrayOf(0, notifyIds.size.toByte()) +
                    notifyIds.flatMap { listOf(it, statuses.getValue(it)) }.toByteArray()
                registered = true
                reply
            }
            0x0106 -> template().let {
                if (model.hasCase) it else it.copyOf(6).also { b -> b[1] = 2 }
            }
            0x010D -> {
                if (p.isEmpty() || (p[0].toInt() and 255) != p.size - 1) return denied
                val ids = p.drop(1).map { it.toInt() and 255 }.filter { it in switches }
                template().copyOf(2 + ids.size * 2).also { result ->
                    result[1] = ids.size.toByte()
                    ids.forEachIndexed { i, id ->
                        result[2+i*2] = id.toByte()
                        result[3+i*2] = if (switches.getValue(id)) 1 else 0
                    }
                }
            }
            0x0122 -> {
                if (!linkEq || !p.contentEquals(byteArrayOf(1, 5))) return denied
                byteArrayOf(0, slots.size.toByte()) + slots.values.fold(byteArrayOf()) { a, b -> a + b }
            }
            0x010F -> eq?.let { id -> template().also { it[1] = id.toByte() } } ?: denied
            0x012A -> if (model.card.tracking) template().also { it[1] = spatial.toByte() } else denied
            0x0110 -> if (link != null && p.isEmpty()) byteArrayOf(0, boost) else denied
            0x0124 -> if (bands.size == 1 && p.isEmpty()) byteArrayOf(0, -5, 5, bands[0]) else denied
            // Deliberately out of order and with different signed ranges per band.
            0x012C -> if (bands.size == 3 && p.isEmpty()) byteArrayOf(
                0, 3, -7, 7, bands[2], 3, -5, 5, bands[0], 1, -6, 6, bands[1], 2,
            ) else denied
            0x010C -> when {
                p.contentEquals(byteArrayOf(1,1)) -> noise ?: denied
                hasCycle && p.contentEquals(byteArrayOf(2,1)) -> byteArrayOf(0,2,1,cycle)
                else -> denied
            }
            else -> denied
        }
    }

    // Simulated slot numbers start at 16. Do not infer firmware IDs from them.
    private fun changeSlot(p: ByteArray): Boolean {
        if (!linkEq || p.size < 6) return false
        val action = p[0].toInt()
        val id = p[3].toInt() and 255
        val start = 6 + (p[4].toInt() and 255)
        val bands = caps.customEqFrequencies
        if (start == 6 || p.size != start + bands.size * 3 || p[start-1].toInt() != bands.size) return false
        for ((i, hz) in bands.withIndex()) {
            val at = start + 3*i
            val actual = (p[at].toInt() and 255) or ((p[at+1].toInt() and 255) shl 8)
            if (actual != hz || p[at+2] !in p[1]..p[2]) return false
        }
        val slot = when (action) {
            1 -> if (id == 0) (16 until 16 + caps.customEqMaxPresets).firstOrNull { it !in slots } ?: return false
                else return false
            2 -> if (id in slots) id else return false
            3 -> return slots.remove(id) != null
            else -> return false
        }
        slots[slot] = p.copyOf().also { it[0] = 0; it[3] = slot.toByte() }
        return true
    }

    private fun control(r: OpoPacket) {
        val p = r.payload
        fun ack(payload: ByteArray) = deliver(OpoPacket(r.cmd or 0x8000, r.seq, payload))
        fun deny() {
            refused++
            ack(byteArrayOf(1)) // synthetic unsupported or invalid input
        }
        val id = p.firstOrNull()?.toInt()?.and(255) ?: return deny()
        val sample: SampleAction?
        var extraNoise = false
        when (r.cmd) {
            0x0407 -> {
                if (link == null || p.size != 1 || id !in 0..1) return deny()
                boost = p[0]
                sample = null
            }
            0x041B -> {
                val band = when {
                    bands.size == 3 && p.size == 4 -> p[3].toInt()
                    bands.size == 1 && p.size == 3 -> 1
                    else -> return deny()
                }
                if (band !in 1..bands.size) return deny()
                val limit = 4 + band
                if (p[0].toInt() != -limit || p[1].toInt() != limit || p[2].toInt() !in -limit..limit)
                    return deny()
                bands[band-1] = p[2]
                sample = null
            }
            0x0400 -> {
                // In-memory flag only. This transport cannot ring a real device.
                if (p.size != 1 || id !in 0..1 || !model.card.find || id == 1 && docked) return deny()
                finding = id == 1
                sample = null
            }
            0x0401 -> {
                if (id !in 1..2 || p.size != 1 + 4 * id) return deny()
                val updates = linkedMapOf<Pair<Int, Int>, Int>()
                for (offset in 1 until p.size step 4) {
                    val ear = p[offset].toInt()
                    val action = p[offset+2].toInt()
                    val fn = p[offset+3].toInt() and 255
                    val key = ear to action
                    if (key in updates || p[offset+1].toInt() != 1) return deny()
                    if (model.linkKeys.isEmpty()) {
                        if (ear !in 1..2 || action != 2 || fn !in model.doubleTap.values) return deny()
                    } else {
                        val rule = model.linkKeys.singleOrNull {
                            it.action == action && (if (it.realmeTarget == 0) ear in 1..2 else it.realmeTarget == ear)
                        } ?: return deny()
                        val bit = GestureFunctionCodec.wireToBitmask(fn)
                        if (bit and rule.supportMask == 0 || GestureFunctionCodec.bitmaskToWire(bit) != fn) return deny()
                    }
                    updates[key] = fn
                }
                assignments.putAll(updates)
                sample = null
            }
            0x0403 -> {
                if (p.size != 2 || p[1].toInt() !in 0..1 || id !in switches) return deny()
                val enabled = p[1].toInt() == 1
                if (enabled && caps.spatialHiResMutex &&
                    ((id == 0x18 && (spatial != 0 || switches[0x1B] == true)) ||
                        (id == 0x1B && switches[0x18] == true))) return deny()
                switches[id] = enabled
                sample = ProtocolSamples.find(source, r)
            }
            0x0418 -> {
                if (!changeSlot(p)) return deny()
                sample = null
            }
            0x0406 -> {
                if (p.size != 1 || (presetMin[id] ?: return deny()) > earbudVersion) return deny()
                eq = id
                sample = ProtocolSamples.find(source, r)
            }
            0x0422 -> {
                if (p.size != 1 || !model.card.tracking || id !in 0..2) return deny()
                if (id != 0 && caps.spatialHiResMutex && switches[0x18] == true) return deny()
                spatial = id
                sample = ProtocolSamples.find(source, r)
            }
            0x0404 -> if (id == 2) {
                if (!hasCycle || p.size != 3 || p[1].toInt() != 1 || p[2].toInt() !in listOf(3,9,10,11))
                    return deny()
                cycle = p[2]
                sample = null
            } else {
                // A flat profile can alias general ANC to a depth. Its explicit depth takes precedence.
                val mode = (options.depths + (1..4)).firstOrNull {
                    options.payload(it)?.contentEquals(p) == true
                } ?: return deny()
                val canonicalBit = mapOf(1 to 0, 2 to 1, 3 to 2, 5 to 7, 6 to 6, 7 to 5, 8 to 4)[mode]
                val canonical = canonicalBit?.let { r.copy(payload = byteArrayOf(1, 1, (1 shl it).toByte())) }
                if (docked && mode in 2..3) {
                    val rejection = ProtocolSamples.find(source, checkNotNull(canonical), refused = true) ?: return deny()
                    routes.add("X3 · 在盒拒绝")
                    refused++
                    return ack(rejection.ack.payload)
                }
                sample = canonical?.let { ProtocolSamples.find(source, it) }
                // A mode selector is not necessarily the status bit returned by the earbud.
                val fallback = byteArrayOf(0) + p.copyOf(4)
                val captured = sample?.reply?.payload?.takeIf { x3Selectors }
                noise = when {
                    mode == 2 && depth != null -> depth
                    mode == 2 && 8 !in options.depths -> fallback
                    mode in 5..8 && options.wireBit(mode) != canonicalBit -> fallback
                    else -> captured ?: fallback
                }
                if (mode in 5..8) depth = noise
                extraNoise = mode == 5 && 6 in options.depths
            }
            else -> return deny()
        }
        val donor = if (sample?.source == ProtocolSamples.X3) "X3" else "Clip2"
        val route = when (r.cmd) {
            0x0403 -> "0403/%02X".format(id)
            0x0404 -> if (id == 2) "0404/02" else "0404"
            0x041B -> if (bands.size == 3) "041B/0" + p[3].toInt() else "041B"
            else -> "%04X".format(r.cmd)
        }
        routes.add((if (sample == null) "配置" else if (r.cmd == 0x0404 && !x3Selectors) "X3 格式＋机型位" else donor) + " · " + route)
        if (sample == null) generated++ else fromCapture++
        fun emit(event: OpoPacket) {
            when (event.cmd) {
                0x0504 -> push(event.cmd, event.payload.copyOf().also { it[0] = checkNotNull(eq).toByte() })
                0x0510 -> push(event.cmd, event.payload)
                0x0204 -> if (event.payload[1].toInt() == 4) {
                    if (extraNoise) push(event.cmd, event.payload)
                } else push(event.cmd, byteArrayOf(3) + checkNotNull(noise).drop(1).toByteArray())
                else -> error("未审核的推送")
            }
        }
        if (sample == null && r.cmd == 0x0404 && id == 1) push(0x0204, byteArrayOf(3) + checkNotNull(noise).drop(1).toByteArray())
        sample?.before?.forEach(::emit)
        ack(sample?.ack?.payload ?: byteArrayOf(0))
        sample?.after?.forEach(::emit)
    }
}

internal fun pidBytes(id: String): ByteArray {
    val n = id.toInt(16)
    return byteArrayOf(n.toByte(), (n ushr 8).toByte(), (n ushr 16).toByte())
}

internal fun MelodySession.exchange(cmd: Int, payload: ByteArray = byteArrayOf()): OpoPacket {
    val response = sendCommandAsync(cmd, payload, timeoutMs = 2500).get(4, TimeUnit.SECONDS)
    check(response.cmd == (cmd or 0x8000) && !response.payload.contentEquals(byteArrayOf(6))) {
        "$address 命令 0x%04X 超时或回包不匹配".format(cmd)
    }
    return response
}

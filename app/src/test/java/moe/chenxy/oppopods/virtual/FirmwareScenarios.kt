package moe.chenxy.oppopods.virtual

import moe.chenxy.melody.core.session.MelodySession
import moe.chenxy.oppopods.pods.*
import org.json.JSONArray
import org.json.JSONObject

private data class Version(val left: Int?, val right: Int?, val box: Int)

/** Sweep boundaries from the unfiltered profile, independently of the actual filter output. */
internal fun LabModel.firmwareCases(bud: VirtualEarbud?, session: MelodySession?, results: JSONArray) {
    val t = caps.tier1
    val thresholds = (caps.eqPresets.map { it.minFirmware } + t.multiDeviceMinVersions.values +
        t.personalNoiseMinFirmVersion).filter { it > 0 }.toSortedSet()
    val versions = linkedSetOf(
        Version(null, null, 999), Version(1, 1, 999), Version(999, 999, 1),
    )
    for (minimum in thresholds) {
        versions += Version(minimum - 1, minimum - 1, 999)
        versions += Version(minimum, minimum, 1)
        versions += Version(minimum + 1, minimum + 1, 1)
        versions += Version(minimum - 1, minimum + 1, 999)
        versions += Version(minimum + 1, minimum - 1, 999)
    }
    if (id == "067410") versions += Version(143, 143, 39)
    if (id == "06E010") versions += Version(134, 134, 18)
    fun digits(n: Int) = n.toString().padStart(3, '0')
    for ((left, right, box) in versions) {
        val entries = listOf(left, right, box).mapIndexedNotNull { index, v ->
            v?.let { FirmwareVersionEntry(index + 1, 2, digits(it)) }
        }
        val state = if (bud != null && session != null) {
            bud.setVersion(left?.let(::digits), right?.let(::digits), digits(box))
            val reply = session.exchange(0x0105)
            val parsed = Tier1Protocol.parseFirmware(reply.toCompatFrameBytes())
            val core = session.state.firmwareVersions.map { FirmwareVersionEntry(it.component, it.versionType, it.version) }
            check(parsed == entries && core == entries) { "固件帧 $left/$right/$box 解析不一致" }
            Tier1FeatureState(firmwareEntries = core)
        } else Tier1FeatureState(firmwareEntries = entries)

        val filtered = caps.forFirmware(state)
        val actual = filtered.tier1
        val version = minOf(left ?: 0, right ?: 0)
        fun ready(name: String) = version >= (t.multiDeviceMinVersions[name] ?: 0)
        val list = t.multiDeviceListSupported && ready("displayPairedDevice")
        val manage = list && t.multiDeviceControlSupported && ready("connectDisconnectDevice")
        val presets = filtered.eqPresets.map { it.id }
        val label = "${left ?: "?"} / ${right ?: "?"} / $box"
        check(presets == caps.eqPresets.filter { it.minFirmware <= version }.map { it.id }) { "$label EQ 门槛" }
        check(actual.personalNoiseSupported == (t.personalNoiseSupported && version >= t.personalNoiseMinFirmVersion)) {
            "$label 个性化降噪门槛"
        }
        check(actual.multiDeviceListSupported == list && actual.multiDeviceControlSupported == manage &&
            actual.priorityDeviceSupported == (manage && t.priorityDeviceSupported && ready("setPriorityDevice")) &&
            actual.unpairDeviceSupported == (manage && t.unpairDeviceSupported && ready("unpairDevice"))) {
            "$label 双设备管理门槛"
        }
        if (session != null) for (preset in caps.eqPresets) {
            val set = checkNotNull(decodeLegacyFrameToOpoPacket(Enums.eqPresetPacket(preset.id)))
            val ack = session.exchange(set.cmd, set.payload).payload.single().toInt()
            val allowed = preset.id in presets
            check(ack == if (allowed) 0 else 1) { "$label EQ ${preset.id} 写入权限" }
            if (allowed) {
                val selected = EqPresetParser.parse(session.exchange(0x010F).toCompatFrameBytes())
                check(selected == preset.id) { "$label EQ ${preset.id} 回读 $selected" }
            }
        }
        results.put(JSONObject().put("version", label).put("eq", JSONArray(presets))
            .put("personal", actual.personalNoiseSupported).put("list", actual.multiDeviceListSupported)
            .put("manage", actual.multiDeviceControlSupported).put("priority", actual.priorityDeviceSupported)
            .put("unpair", actual.unpairDeviceSupported))
    }
}

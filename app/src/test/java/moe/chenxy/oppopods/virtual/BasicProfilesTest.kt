package moe.chenxy.oppopods.virtual

import moe.chenxy.melody.core.catalog.WhitelistCatalog
import moe.chenxy.oppopods.pods.*
import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.util.UUID

class BasicProfilesTest {
    private val catalog by lazy {
        WhitelistCatalog.fromJson(File("../melody-core/src/main/assets/heymelody_app_whitelist.json").readText())
    }
    private val entries by lazy {
        val array = JSONObject(File("src/main/assets/device_models.json").readText()).getJSONArray("whiteList")
        (0 until array.length()).map(array::getJSONObject)
    }
    private val primary = UUID.fromString("00001107-D102-11E1-9B23-00025B00A5A5")
    private val serial = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val serialIds = setOf("065052", "065852", "050C12", "051412", "052052")
    private val standard = UUID.fromString("0000079A-D102-11E1-9B23-00025B00A5A5")

    @Test fun reviewedProfilesRetainOnlyDeclaredControls() {
        val rows = checkNotNull(javaClass.getResourceAsStream("/virtual/basic-29.tsv"))
            .bufferedReader().useLines { lines ->
                lines.filterNot { it.startsWith('#') }.map { it.split('\t') }.toList()
            }
        check(rows.size == 29 && rows.distinctBy { it.first() }.size == 29)
        for (fields in rows) {
            val (id, name, service, matched, find) = fields
            val raw = entries.single { it.getString("id") == id }
            val local = DeviceModelRegistry.parse(raw)
            val official = catalog.findByProductId(id)?.let { DeviceModelRegistry.parseWhitelistConfig(it) }
            val caps = capabilitiesOf(DeviceModelRegistry.mergeCapabilities(local, official))
            val model = LabModel(raw, caps, official != null)
            check(model.spp && model.name == name && model.matched == (matched == "1")) { id }
            check(caps.rfcommService() == when (service) { "1107" -> primary; "1101" -> serial; else -> standard }) { id }
            check(model.card.find == (find == "1") && caps.tier1.cameraShutterSupported == (fields[5] == "1")) { id }
            check(model.doubleTap.keys.fold(0, Int::or) == fields[6].toInt()) { id }
            check(caps.realmeLinkSupported == (fields[7] == "1")) { id }
            if (id !in serialIds && id !in setOf("062812", "064412")) {
                check(!model.card.anc && !model.card.spatial && caps.eqPresets.isEmpty() && !caps.dualDeviceSupported)
            }
            if (fields[6] == "101") {
                check(GestureFunctionCodec.legacyTrackSelectors(id, "renamed"))
                check(model.doubleTap == mapOf(1 to 3, 4 to 1, 32 to 4, 64 to 5))
            }
        }
    }

    @Test fun serviceBeforeProductIdAndOnRetry() {
        for (raw in entries.filter { it.optBoolean("supportSpp") }) {
            val name = raw.getString("name")
            val byName = checkNotNull(DeviceModelRegistry.findByName(entries, name))
            val official = catalog.findByName(name)?.let { DeviceModelRegistry.parseWhitelistConfig(it) }
            val caps = capabilitiesOf(DeviceModelRegistry.mergeCapabilities(DeviceModelRegistry.parse(byName), official))
            val expected = if (raw.getString("id") in serialIds) serial else UUID.fromString(raw.getString("uuid"))
            check(caps.rfcommService() == expected) { name }
            check(caps.rfcommService(expected) == standard)
            check(caps.rfcommService(standard) == expected)
            check(caps.copy(rfcommUuid = "invalid").rfcommService() == standard)
        }
        check(capabilitiesOf(null).rfcommService() == standard)
    }

    @Test fun legacyTrackAndAssistantDoNotCollide() {
        check(GestureFunctionCodec.legacyTrackSelectors(null, "OnePlus Buds Z"))
        check(!GestureFunctionCodec.legacyTrackSelectors("067410", "OnePlus Buds Z"))
        for (legacy in listOf(false, true)) {
            val expected = if (legacy) listOf(3, 4, 5) else listOf(3, 5, 6)
            val bits = listOf(1, 32, 64)
            check(bits.map { GestureFunctionCodec.bitmaskToWire(it, legacy) } == expected)
            check(expected.map { GestureFunctionCodec.wireToBitmask(it, legacy) } == bits)
        }
    }

    @Test fun moreFunctionsDoNotImplicitlyGrantControls() {
        val raw = JSONObject("""{"id":"000001","name":"test","brand":"realme","supportSpp":true,"function":{"rlmMoreFunction":1}}""")
        val caps = capabilitiesOf(DeviceModelRegistry.parse(raw))
        check(caps.realmeLinkSupported && !caps.tier1.cameraShutterSupported && !caps.tier1.findDeviceSupported)
        check(!DeviceModelRegistry.parse(raw.put("brand","oppo")).realmeLinkSupported)
        check(!DeviceModelRegistry.parse(raw.put("brand","realme").put("supportSpp",false)).realmeLinkSupported)
    }
}

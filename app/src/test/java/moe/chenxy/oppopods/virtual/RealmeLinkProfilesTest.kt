package moe.chenxy.oppopods.virtual

import moe.chenxy.oppopods.pods.*
import org.json.JSONObject
import org.junit.Test
import java.io.File

class RealmeLinkProfilesTest {
    private val profiles = run {
        val list = JSONObject(File("src/main/assets/device_models.json").readText()).getJSONArray("whiteList")
        (0 until list.length()).map { DeviceModelRegistry.parse(list.getJSONObject(it)) }.associateBy { it.modelId }
    }
    private val compact = setOf("062812", "064412")
    private val tws = compact + setOf("065052", "065852")
    private val neck = setOf("050C12", "051412", "052052")
    private val all = tws + neck
    private val levels = setOf("051412", "052052")

    @Test fun onlyReviewedProductsGetLinkCommands() {
        for ((id, profile) in profiles) {
            val control = profile.control
            val query = checkNotNull(decodeLegacyFrameToOpoPacket(Tier1Protocol.buildQueryKeyFunctions(control)))
            check(query.cmd == 0x0108)
            if (id !in all) {
                check(query.payload.isEmpty() && RealmeLinkProfiles.vendorQuery(control) == null)
                continue
            }
            check(profile.realmeLinkSupported)
            check(RealmeLinkProfiles.vendorQuery(control)!!.contentEquals(byteArrayOf(-102, 7)))
            check(query.payload.contentEquals(byteArrayOf(14,1,3,4,5,6,11,12,8,13,17,31,26,27,0)))
            check(profile.gameModeSupported && profile.gameModeFeatureId == 6)
            check(profile.dualDeviceSupported == (id !in compact))
            check(profile.spatialSoundSwitchSupported == (id in levels) && !profile.spatialAudioSupported)
            check(profile.eqPresets.map { it.id } == if (id in compact) listOf(0,1,2) else listOf(0,1,2,3))
            check(profile.customEqSupported == (id !in compact))
            if (id !in compact) {
                check(profile.customEqMaxPresets == 3)
                check(profile.customEqFrequencies == listOf(62,250,1000,4000,8000,16000))
            }
        }
        check(profiles.keys.containsAll(all))
    }

    @Test fun noiseWireValuesAndDepthAliases() {
        for (id in all) {
            val noise = profiles.getValue(id).control.noise
            val expected = when (id) {
                in levels -> listOf(1,8,2,null,32,4,16,8)
                "065852" -> listOf(1,8,2,null,null,null,null,null)
                else -> List(8) { null }
            }
            for (mode in 1..8) {
                val value = expected[mode-1]
                val bytes = noise.payload(mode)
                if (value == null) check(bytes == null)
                else check(bytes!!.contentEquals(byteArrayOf(1,1,value.toByte())))
            }
        }
    }

    @Test fun wholeNeckbandAndBothHeldHaveDistinctTargets() {
        for (id in all) {
            val ctrl = profiles.getValue(id).control
            fun allowed(device: Int, action: Int) = (0..32).filter {
                RealmeLinkProfiles.permits(ctrl, listOf(KeyFunctionEntry(device, 1, action, it)))
            }
            if (id in neck) {
                for (action in 1..4) {
                    check(allowed(1, action) == listOf(0,1,3,5,6,17))
                    check(allowed(2, action).isEmpty() && allowed(4, action).isEmpty())
                }
            } else {
                val ordinary = listOf(0,1,3,5,6,11,12)
                for (side in 1..2) {
                    check(allowed(side, 1).isEmpty() && allowed(side, 2) == ordinary)
                    check(allowed(side, 3) == if (id == "065852") ordinary + 17 else ordinary)
                    check(allowed(side, 4) == if (id == "065852") listOf(0,3,8,11,12,17) else ordinary)
                    val leftOrRight = ctrl.actions.single { it.action == 4 && it.showEar == 0 }
                    check(Tier1GestureWireMapper.findKeyFunctionEntry(
                        listOf(KeyFunctionEntry(4,1,4,17)), leftOrRight, side) == null)
                }
                check(allowed(4, 4) == listOf(0,17))
                check(allowed(4, 2).isEmpty() && allowed(4, 3).isEmpty())
            }
            val key = KeyFunctionEntry(1,1,2,1)
            check(!RealmeLinkProfiles.permits(ctrl, listOf(key, key)))
            check(!RealmeLinkProfiles.permits(ctrl, listOf(key.copy(deviceButton = 6))))
        }
    }
}

package moe.chenxy.oppopods.virtual

import kotlinx.serialization.json.Json
import moe.chenxy.melody.core.protocol.OpoPacket
import moe.chenxy.oppopods.pods.*
import moe.chenxy.oppopods.utils.miuiStrongToast.data.OppoPodsAction
import org.json.JSONObject
import org.junit.Test
import java.io.File

class LinkAudioTest {
    private val profiles = run {
        val list = JSONObject(File("src/main/assets/device_models.json").readText()).getJSONArray("whiteList")
        (0 until list.length()).map { DeviceModelRegistry.parse(list.getJSONObject(it)) }
            .associate { it.modelId to capabilitiesOf(it) }
    }

    @Test fun modelMatrixIsLimitedToReviewedIds() {
        val enhanced = profiles.filterValues { it.tier1.linkAudio != null }
        check(enhanced.keys == setOf("062812","064412","065052","065852","050C12","051412","052052"))
        for ((id, caps) in enhanced) {
            val ancNeck = id in setOf("051412","052052")
            val neck = ancNeck || id == "050C12"
            val profile = checkNotNull(caps.tier1.linkAudio)
            check(profile.bands == if (ancNeck) 3 else if (neck) 1 else 0)
            check(profile.bassQuery == if (ancNeck) 0x012C else if (neck) 0x0124 else null)
            check(profile.switches == if (ancNeck) listOf(8,9,26,38) else if (neck) listOf(8,38) else emptyList<Int>())
            check(caps.tier1.bassEngineSupported == neck && !caps.tier1.findDeviceSupported)
            check(caps.control.supportsCycle == (ancNeck || id == "065852"))
            check(!caps.forFirmware(Tier1FeatureState()).calibration.fitDetection)
            check(caps.forFirmware(Tier1FeatureState(linkFitDeclared = true)).calibration.fitDetection == ancNeck)
            for (fid in listOf(8,9,26,38)) {
                check(!DeviceControlPolicy.canWriteSwitch(caps, Tier1FeatureState(), fid))
                val read = Tier1FeatureState(linkAudio = LinkAudioState(switches = mapOf(fid to false)))
                check(DeviceControlPolicy.canWriteSwitch(caps, read, fid) == (fid in profile.switches))
            }
        }
    }

    @Test fun noImplicitVolumeOrBassWrites() {
        val empty = LinkAudioState()
        val profile = LinkAudio.NECK
        check(profile.write(empty,0,1) == null && profile.write(empty,1,1) == null)
        val on = checkNotNull(profile.decode(OpoPacket(0x8110,1,byteArrayOf(0,1)),empty))
        val off = checkNotNull(profile.write(on,0,0))
        check(off.cmd == 0x0407 && off.query == 0x0110 && off.payload.contentEquals(byteArrayOf(0)))
        for (bad in listOf(byteArrayOf(),byteArrayOf(0),byteArrayOf(1,1),byteArrayOf(0,2),byteArrayOf(0,1,0))) {
            check(profile.decode(OpoPacket(0x8110,1,bad),on) == null)
        }
        val single = checkNotNull(profile.decode(OpoPacket(0x8124,1,byteArrayOf(0,-8,6,-3)),on))
        check(single.enhanced == true && single.value(1) == -3)
        check(profile.write(single,1,-8)!!.payload.contentEquals(byteArrayOf(-8,6,-8)))
        check(profile.write(single,1,7) == null && profile.write(single,2,0) == null)
        check(LinkAudio.TWS.write(single,1,0) == null)
    }

    @Test fun bandIdsAreNotArrayPositions() {
        val profile = LinkAudio.ANC_NECK
        val response = byteArrayOf(0,3, -3,5,-2,2, -5,4,3,1, -8,8,4,3)
        fun parse(bytes: ByteArray) = profile.decode(OpoPacket(0x812C,1,bytes), LinkAudioState())
        val state = checkNotNull(parse(response))
        check(state.value(1) == 3 && state.value(2) == -2 && state.value(3) == 4)
        val write = profile.write(state,2,5)!!
        check(write.cmd == 0x041B && write.query == 0x012C && write.payload.contentEquals(byteArrayOf(-3,5,5,2)))
        check(profile.write(state,2,6) == null)
        for (length in 0 until response.size) check(parse(response.copyOf(length)) == null)
        for ((offset, bad) in listOf(0 to 1,1 to 4,5 to 3,9 to 0,13 to 4,2 to 5,4 to 7)) {
            check(parse(response.copyOf().apply { this[offset] = bad.toByte() }) == null)
        }
        val json = Json.encodeToString(LinkAudioState.serializer(),state)
        check(Json.decodeFromString(LinkAudioState.serializer(),json) == state)
    }

    @Test fun malformedSwitchFramesDoNotGrantCapabilities() {
        fun read(vararg values: Byte) = LinkAudio.ANC_NECK.features(OpoPacket(0x810D,0,values))
        check(read(0,2,26,1,8,0) == mapOf(26 to true, 8 to false))
        check(read(0,26,0) == mapOf(26 to false))
        check(read(0,2,26,1).isEmpty() && read(0,1,26,2).isEmpty())
        check(read(0,2,26,1,26,0).isEmpty() && read(1,1,26,1).isEmpty())
        check(read(0,1,6,1).isEmpty())
        for (type in listOf(1,3,4)) for (mask in 0..255)
            check(LinkAudio.validCycle(type,mask) == (type == 1 && mask in listOf(3,9,10,11)))
    }

    @Test fun miLinkCanOnlyRequestTheDedicatedWindActionForLinkAudio() {
        val app = "moe.chenxy.oppopods"
        val actions = listOf(OppoPodsAction.ACTION_LINK_WIND_SET, OppoPodsAction.ACTION_LINK_SOUND_SET,
            OppoPodsAction.ACTION_TIER1_FEATURE_SWITCH_SET, OppoPodsAction.ACTION_TIER1_BASS_ENGINE_SET)
        for (action in actions) {
            check(OppoPodsAction.acceptsControl(action,app,app))
            check(!OppoPodsAction.acceptsControl(action,null,app))
            check(!OppoPodsAction.acceptsControl(action,"other",app))
            check(OppoPodsAction.acceptsControl(action,"com.milink.service",app) ==
                (action == OppoPodsAction.ACTION_LINK_WIND_SET))
        }
    }
}

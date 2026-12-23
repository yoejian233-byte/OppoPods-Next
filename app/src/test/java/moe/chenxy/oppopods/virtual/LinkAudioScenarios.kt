package moe.chenxy.oppopods.virtual

import moe.chenxy.melody.core.session.MelodySession
import moe.chenxy.oppopods.pods.*

internal fun LabModel.linkAudioChecks(session: MelodySession) {
    val profile = checkNotNull(caps.tier1.linkAudio)
    fun send(cmd: Int, p: ByteArray, expected: Int = 0) {
        check(session.exchange(cmd, p).payload.single().toInt() == expected)
    }
    var sound = LinkAudioState()
    fun read(query: Int) {
        sound = checkNotNull(profile.decode(session.exchange(query), sound))
    }
    fun change(band: Int, value: Int) {
        val op = checkNotNull(profile.write(sound, band, value))
        send(op.cmd, op.payload)
        read(op.query)
        check(sound.value(band) == value)
    }
    check(profile.write(sound, 0, 1) == null)
    read(0x0110)
    check(sound.enhanced == false)
    change(0, 1)
    send(0x0407, byteArrayOf(2), 1)
    read(0x0110)
    check(sound.enhanced == true)
    change(0, 0)
    val query = profile.bassQuery
    if (query == null) {
        send(0x041B, byteArrayOf(-5,5,0), 1)
    } else {
        read(query)
        for (band in 1..profile.bands) {
            val level = sound.levels.getValue(band)
            check(level.minValue == -4-band && level.maxValue == 4+band)
            val other = sound.levels - band
            change(band, level.minValue)
            change(band, level.maxValue)
            check(profile.write(sound, band, level.maxValue + 1) == null)
            check(sound.levels - band == other)
        }
        val before = sound
        send(0x041B, byteArrayOf(-5,5,6), 1)
        send(0x041B, byteArrayOf(-5,5,1,4), 1)
        read(query)
        check(sound == before)
        for (band in 1..profile.bands) change(band, 0)
    }
    for (id in listOf(8,9,26,38)) {
        if (id !in profile.switches) send(0x0403, byteArrayOf(id.toByte(),1), 1)
        else {
            val read = session.exchange(0x010D, byteArrayOf(1,id.toByte()))
            check(DeviceControlPolicy.readFeature(read, id) == false)
            check(Tier1Protocol.parseFeatureStatusMap(read.toCompatFrameBytes()) == mapOf(id to false))
        }
    }
    fun cycle(): Int? {
        val reply = session.exchange(0x010C, byteArrayOf(2,1))
        return Tier1Protocol.parseAncCycle(reply.toCompatFrameBytes())?.mask
    }
    if (caps.ancSupported) {
        val original = session.exchange(0x010C, byteArrayOf(1,1)).payload
        for (mask in listOf(3,9,10,11)) {
            val packet = checkNotNull(decodeLegacyFrameToOpoPacket(Tier1Protocol.buildSetAncCycle(1,mask)))
            send(packet.cmd,packet.payload)
            check(cycle() == mask)
        }
        send(0x0404, byteArrayOf(2,1,8), 1)
        send(0x0404, byteArrayOf(2,3,11), 1)
        check(cycle() == 11 && original.contentEquals(session.exchange(0x010C, byteArrayOf(1,1)).payload))
    } else {
        check(cycle() == null)
        send(0x0404, byteArrayOf(2,1,11), 1)
    }
}

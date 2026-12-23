package moe.chenxy.oppopods.pods

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WearStatusCoverParserTest {
    @Test
    fun `case bit 2 distinguishes cover open from cover closed`() {
        val openPacket = OppoPackets.buildPacket(
            cmd = Cmd.ANC_MODE_NOTIFY,
            payload = byteArrayOf(
                0x02, // active wear report
                0x03, // 3 components
                WearComponent.LEFT.toByte(), WearState.IN_CASE.value.toByte(),
                WearComponent.RIGHT.toByte(), WearState.IN_CASE.value.toByte(),
                WearComponent.CASE.toByte(), 0x04, // bit 2 == 1 -> lid open
            ),
        )
        val openStatus = WearStatusParser.parse(openPacket)!!
        assertEquals(WearState.IN_CASE, openStatus.left)
        assertEquals(WearState.IN_CASE, openStatus.right)
        assertEquals(WearState.IN_CASE, openStatus.case)
        assertEquals(false, openStatus.boxCoverClosed)

        val closedPacket = OppoPackets.buildPacket(
            cmd = Cmd.ANC_MODE_NOTIFY,
            payload = byteArrayOf(
                0x02,
                0x03,
                WearComponent.LEFT.toByte(), WearState.IN_CASE.value.toByte(),
                WearComponent.RIGHT.toByte(), WearState.IN_CASE.value.toByte(),
                WearComponent.CASE.toByte(), 0x00, // bit 2 == 0 -> lid closed
            ),
        )
        val closedStatus = WearStatusParser.parse(closedPacket)!!
        assertEquals(WearState.IN_CASE, closedStatus.left)
        assertEquals(WearState.IN_CASE, closedStatus.right)
        assertEquals(WearState.DISCONNECTED, closedStatus.case)
        assertEquals(true, closedStatus.boxCoverClosed)
    }

    @Test
    fun `non-enum case byte still surfaces boxCoverClosed bit 2`() {
        val packet = OppoPackets.buildPacket(
            cmd = Cmd.ANC_MODE_NOTIFY,
            payload = byteArrayOf(
                0x02,
                0x01,
                WearComponent.CASE.toByte(), 0x02, // bit 2 == 0, not in WearState enum
            ),
        )
        val status = WearStatusParser.parse(packet)!!
        assertNull(status.case)
        assertEquals(true, status.boxCoverClosed)
    }

    @Test
    fun `single bud disconnect without case entry does not mark cover closed`() {
        val packet = OppoPackets.buildPacket(
            cmd = Cmd.ANC_MODE_NOTIFY,
            payload = byteArrayOf(
                0x02,
                0x02,
                WearComponent.LEFT.toByte(), WearState.WEARING.value.toByte(),
                WearComponent.RIGHT.toByte(), WearState.DISCONNECTED.value.toByte(),
            ),
        )
        val status = WearStatusParser.parse(packet)!!
        assertEquals(WearState.WEARING, status.left)
        assertEquals(WearState.DISCONNECTED, status.right)
        assertNull(status.boxCoverClosed)
    }
}

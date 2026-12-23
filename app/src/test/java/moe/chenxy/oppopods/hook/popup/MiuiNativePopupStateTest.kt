package moe.chenxy.oppopods.hook.popup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiuiNativePopupStateTest {
    @Test
    fun `airpods state array formats connected and charging fields accurately`() {
        val state = MiuiNativePopupHook.NativePopupState(
            address = "40:72:18:D1:66:7D",
            deviceName = "OPPO Enco X3",
            leftBattery = 95,
            leftCharging = true,
            rightBattery = 90,
            rightCharging = false,
            caseBattery = 80,
            caseCharging = false,
        )

        assertTrue(state.hasAnyBattery)
        assertTrue(state.hasCase)
        assertEquals(1, state.chargingMask)
        assertArrayEquals(
            arrayOf(
                "95", "90", "80",
                "false", "false",
                "true", "false", "false",
                "40:72:18:D1:66:7D", "2", "OPPO Enco X3",
            ),
            state.toAirPodsStateArray(),
        )
    }

    @Test
    fun `missing component batteries map to dash and hide case`() {
        val state = MiuiNativePopupHook.NativePopupState(
            address = "40:72:18:D1:66:7D",
            deviceName = "OPPO Enco X3",
            leftBattery = 75,
            leftCharging = false,
            rightBattery = -1,
            rightCharging = true,
            caseBattery = -1,
            caseCharging = true,
        )

        assertTrue(state.hasAnyBattery)
        assertFalse(state.hasCase)
        assertEquals(6, state.chargingMask)
        assertArrayEquals(
            arrayOf(
                "75", "-", "-",
                "false", "false",
                "false", "true", "true",
                "40:72:18:D1:66:7D", "2", "OPPO Enco X3",
            ),
            state.toAirPodsStateArray(),
        )
    }
}

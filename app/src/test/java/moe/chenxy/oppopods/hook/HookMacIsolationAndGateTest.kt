package moe.chenxy.oppopods.hook

import java.io.File
import moe.chenxy.oppopods.artwork.EarphonePref
import moe.chenxy.oppopods.hook.popup.MiuiNativePopupHook
import moe.chenxy.oppopods.utils.miuiStrongToast.data.BatteryParams
import moe.chenxy.oppopods.utils.miuiStrongToast.data.PodParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HookMacIsolationAndGateTest {
    @Test
    fun `toast hook normalizeMac and batteryShape track island shape per MAC`() {
        assertEquals("AA:BB:CC:DD:EE:FF", MiBluetoothToastHook.normalizeMac(" aa:bb:cc:dd:ee:ff "))
        assertNull(MiBluetoothToastHook.normalizeMac("   "))

        val singleEar = BatteryParams(
            left = PodParams(80, false, true, 0),
            right = PodParams(0, false, false, 0),
            case = PodParams(90, false, true, 0),
        )
        val dualEar = BatteryParams(
            left = PodParams(80, false, true, 0),
            right = PodParams(85, false, true, 0),
            case = PodParams(90, false, true, 0),
        )
        assertNotEquals(
            MiBluetoothToastHook.batteryShape(singleEar),
            MiBluetoothToastHook.batteryShape(dualEar),
        )
    }

    @Test
    fun `upstream refreshPayload masks ANC level and capability bit for non-ANC earbuds`() {
        val battery = BatteryParams(
            left = PodParams(80, false, true, 0),
            right = PodParams(85, false, true, 0),
            case = PodParams(90, false, true, 0),
        )

        val ancPayload = BluetoothUpstreamHeadsetHook.buildRefreshPayload(
            battery = battery,
            anc = 8,
            transparencyVocalEnhancement = true,
            ancSupported = true,
        )
        val nonAncPayload = BluetoothUpstreamHeadsetHook.buildRefreshPayload(
            battery = battery,
            anc = 8,
            transparencyVocalEnhancement = true,
            ancSupported = false,
        )

        val ancFields = ancPayload.split(",")
        val nonAncFields = nonAncPayload.split(",")

        assertEquals("0102", ancFields[7])
        assertEquals("true", ancFields[8])

        assertEquals("80", nonAncFields[0])
        assertEquals("85", nonAncFields[1])
        assertEquals("90", nonAncFields[2])
        assertEquals("0000", nonAncFields[7])
        assertEquals("false", nonAncFields[8])
    }

    @Test
    fun `native popup only inherits deviceName and productId when MAC matches`() {
        val sameMac = MiuiNativePopupHook.NativePopupState.resolveIdentity(
            incomingAddress = "11:22:33:44:55:66",
            incomingDeviceName = null,
            incomingProductId = null,
            fallbackAddress = "11:22:33:44:55:66",
            fallbackName = "OPPO Enco Clip2",
            fallbackProductId = "06E010",
        )
        assertEquals(Triple("11:22:33:44:55:66", "OPPO Enco Clip2", "06E010"), sameMac)

        val switchedMac = MiuiNativePopupHook.NativePopupState.resolveIdentity(
            incomingAddress = "AA:BB:CC:DD:EE:FF",
            incomingDeviceName = null,
            incomingProductId = null,
            fallbackAddress = "11:22:33:44:55:66",
            fallbackName = "OPPO Enco Clip2",
            fallbackProductId = "06E010",
        )
        assertEquals("AA:BB:CC:DD:EE:FF", switchedMac?.first)
        assertEquals("AA:BB:CC:DD:EE:FF", switchedMac?.second)
        assertNull(switchedMac?.third)
    }

    @Test
    fun `native popup artwork stamp changes when image file updates`() {
        val tempBox = File.createTempFile("popup_box", ".img")
        try {
            tempBox.writeBytes(byteArrayOf(10, 20, 30))
            val pref1 = EarphonePref(
                address = "11:22:33:44:55:66",
                name = "OPPO Enco Clip2",
                boxImagePath = tempBox.absolutePath,
            )
            val stamp1 = MiuiNativePopupHook.buildArtworkCacheStamp("11:22:33:44:55:66", pref1)

            tempBox.writeBytes(byteArrayOf(10, 20, 30, 40, 50))
            tempBox.setLastModified(tempBox.lastModified() + 3_000L)
            val stamp2 = MiuiNativePopupHook.buildArtworkCacheStamp("11:22:33:44:55:66", pref1)

            assertNotEquals(stamp1, stamp2)
        } finally {
            tempBox.delete()
        }
    }
}

package moe.chenxy.oppopods.artwork

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PodImageProviderTest {
    @Test
    fun appUidCanReadItsOwnImagesWithoutCallingPackage() {
        assertTrue(canReadPodImages(10123, 10123, null) { error("Unexpected host lookup") })
    }

    @Test
    fun onlyInstalledSystemArtworkHostsCanReadAcrossProcesses() {
        for (host in listOf("com.xiaomi.bluetooth", "com.milink.service")) {
            assertTrue(canReadPodImages(10124, 10123, host) { it == host })
            assertFalse(canReadPodImages(10124, 10123, host) { false })
        }
    }

    @Test
    fun unidentifiedAndUnrelatedCallersAreDeniedEvenIfPrivileged() {
        for (caller in listOf(null, "android", "com.android.bluetooth", "com.android.settings",
            "com.xiaomi.bluetooth.clone", "moe.chenxy.oppopods")) {
            assertFalse(canReadPodImages(1000, 10123, caller) { error("Unexpected host lookup") })
        }
    }
}

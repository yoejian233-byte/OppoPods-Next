package moe.chenxy.melody.core.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WhitelistCatalogTest {

    private fun loadBundledCatalog(): WhitelistCatalog {
        val candidates = listOf(
            File("src/main/assets/heymelody_app_whitelist.json"),
            File("melody-core/src/main/assets/heymelody_app_whitelist.json"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("找不到白名单资产文件，当前目录: ${File(".").absolutePath}")
        return file.inputStream().use { WhitelistCatalog.fromStream(it) }
    }

    @Test
    fun `load decrypted whitelist and verify Enco Clip2 06E010 and Enco X3 067410`() {
        val catalog = loadBundledCatalog()
        assertTrue("白名单设备总数应大于 50", catalog.devices.size > 50)

        // 验证 Enco Clip2 (06E010 / 别名 OPPO Enco Nobel)
        val clip2 = catalog.findByProductId("06E010")
        assertNotNull(clip2)
        assertEquals("OPPO Enco Clip2", clip2!!.name)
        assertEquals("O1", clip2.type)
        assertFalse("开放式耳夹 Clip2 不支持降噪模式", clip2.supportsNoiseControl)
        assertEquals(listOf(0, 1), clip2.function.spatialTypes)
        assertEquals(1, clip2.function.spatialHiResMutex)
        assertEquals(4, clip2.function.equalizer)
        assertEquals(0, clip2.function.customEqualizer)
        assertEquals(2, clip2.function.multiDevicesConnect)
        assertEquals(4, clip2.function.multiConnectFunctions.size)
        assertEquals(1, clip2.function.gameMode)
        assertEquals(1, clip2.function.deviceLostRemind)

        // 别名匹配
        val clip2ByAlias = catalog.findByName("oppo enco nobel")
        assertNotNull(clip2ByAlias)
        assertEquals("06E010", clip2ByAlias!!.id)

        // 验证 Enco X3 (067410)
        val x3 = catalog.findByProductId("0x067410")
        assertNotNull(x3)
        assertEquals("OPPO Enco X3", x3!!.name)
        assertTrue("Enco X3 必须支持降噪模式", x3.supportsNoiseControl)
        assertEquals(listOf(0, 1, 2), x3.function.spatialTypes)
        assertEquals(1, x3.function.customEqualizer)
        assertEquals(1, x3.function.highToneQuality)
        assertEquals(1, x3.function.support3DModel)
    }
}

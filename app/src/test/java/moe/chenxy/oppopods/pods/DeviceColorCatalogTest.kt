package moe.chenxy.oppopods.pods

import moe.chenxy.oppopods.artwork.PodArtworkDownload
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DeviceColorCatalogTest {
    private val catalogFile by lazy {
        listOf(
            File("src/main/assets/official_color_catalog.json"),
            File("app/src/main/assets/official_color_catalog.json"),
        ).firstOrNull { it.isFile }
            ?: error("找不到 official_color_catalog.json: ${File(".").absolutePath}")
    }

    @Test
    fun `official color catalog covers all 84 models and overrides`() {
        val root = JSONObject(catalogFile.readText(Charsets.UTF_8))
        val models = root.getJSONArray("models")
        assertEquals(84, models.length())

        val entries = DeviceModelRegistry.colorCatalogEntries()
        assertEquals(84, entries.size)

        val overrides = mapOf(
            "067410" to 3,
            "06C010" to 3,
            "06E010" to 3,
        )
        for (i in 0 until models.length()) {
            val obj = models.getJSONObject(i)
            val id = obj.getString("productId").uppercase()
            val expectedDefault = overrides[id] ?: obj.getInt("defaultColor")
            assertEquals("defaultColor mismatch for $id", expectedDefault, DeviceModelRegistry.defaultColorForModel(id))
            assertTrue("availableColors should not be empty for $id", DeviceModelRegistry.availableColorsForModel(id).isNotEmpty())
        }
    }

    @Test
    fun `key models return expected default, available, and fetch14 colors`() {
        // 06EC10: OPPO Enco X4
        assertEquals(1, DeviceModelRegistry.defaultColorForModel("06EC10"))
        assertEquals(listOf(1, 2, 3), DeviceModelRegistry.availableColorsForModel("06EC10"))
        assertEquals(listOf(1, 2, 3), DeviceModelRegistry.fetch14ColorsForModel("06EC10"))

        // 06E010: OPPO Enco Clip2（保留默认色 3 覆盖）
        assertEquals(3, DeviceModelRegistry.defaultColorForModel("06E010"))
        assertEquals(listOf(1, 2, 3, 4), DeviceModelRegistry.availableColorsForModel("06E010"))
        assertEquals(listOf(1, 2, 3, 4), DeviceModelRegistry.fetch14ColorsForModel("06E010"))

        // 067410: OPPO Enco X3（保留默认色 3 覆盖）
        assertEquals(3, DeviceModelRegistry.defaultColorForModel("067410"))
        assertEquals(listOf(2, 3), DeviceModelRegistry.availableColorsForModel("067410"))
        assertEquals(listOf(2, 3), DeviceModelRegistry.fetch14ColorsForModel("067410"))

        // 06B810: OPPO Enco Clip
        assertEquals(1, DeviceModelRegistry.defaultColorForModel("06B810"))
        assertEquals(listOf(1, 2), DeviceModelRegistry.availableColorsForModel("06B810"))
        assertEquals(listOf(1, 2), DeviceModelRegistry.fetch14ColorsForModel("06B810"))

        // 065414: OnePlus Buds 4
        assertEquals(2, DeviceModelRegistry.defaultColorForModel("065414"))
        assertEquals(listOf(2, 5), DeviceModelRegistry.availableColorsForModel("065414"))
        assertEquals(listOf(2, 5), DeviceModelRegistry.fetch14ColorsForModel("065414"))

        // 060410: 老款默认色 0
        assertEquals(0, DeviceModelRegistry.defaultColorForModel("060410"))
        assertEquals(listOf(0), DeviceModelRegistry.availableColorsForModel("060410"))
        assertTrue(DeviceModelRegistry.fetch14ColorsForModel("060410").isEmpty())
    }

    @Test
    fun `local animation color ordering prioritizes reported, default, and catalog colors`() {
        // 3D 模型拉取：reportedColor=null 时回退到 defaultColor + fetch14Colors
        assertEquals(
            listOf(2, 5),
            PodArtworkDownload.modelColorCandidates("065414", reportedColor = null),
        )
        // 若固件报了冷门颜色 4，仍保留 fetch14Colors=[2, 5] 作为后续回退
        assertEquals(
            listOf(4, 2, 5),
            PodArtworkDownload.modelColorCandidates("065414", reportedColor = 4),
        )
    }
}

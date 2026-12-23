package moe.chenxy.oppopods.artwork

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PodModelAnimationArchiveTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `parseFrameArchive sorts frames chronologically and clamps interval`() {
        val archive = buildZipArchive(
            manifest = """{"version":$BAKED_ANIM_FORMAT_VERSION,"frameCount":3,"intervalMs":5,"width":420,"height":420}""",
            frames = mapOf(
                "frame_002.webp" to byteArrayOf(3, 4),
                "frame_000.webp" to byteArrayOf(1, 2),
                "frame_001.webp" to byteArrayOf(2, 3),
                "unrelated.txt" to byteArrayOf(9, 9),
            ),
        )

        val parsed = PodImageLoader.parseFrameArchive(archive)
        assertNotNull(parsed)
        assertEquals(16, parsed!!.intervalMs)
        assertEquals(3, parsed.encodedFrames.size)
        assertArrayEquals(byteArrayOf(1, 2), parsed.encodedFrames[0])
        assertArrayEquals(byteArrayOf(2, 3), parsed.encodedFrames[1])
        assertArrayEquals(byteArrayOf(3, 4), parsed.encodedFrames[2])
    }

    @Test
    fun `parseFrameArchive rejects unsupported version or insufficient frames`() {
        val staleVersionV1 = buildZipArchive(
            manifest = """{"version":1,"intervalMs":33}""",
            frames = mapOf(
                "frame_000.webp" to byteArrayOf(1),
                "frame_001.webp" to byteArrayOf(2),
            ),
        )
        assertNull(PodImageLoader.parseFrameArchive(staleVersionV1))

        val staleVersionV2 = buildZipArchive(
            manifest = """{"version":2,"intervalMs":33}""",
            frames = mapOf(
                "frame_000.webp" to byteArrayOf(1),
                "frame_001.webp" to byteArrayOf(2),
            ),
        )
        assertNull(PodImageLoader.parseFrameArchive(staleVersionV2))

        val singleFrame = buildZipArchive(
            manifest = """{"version":$BAKED_ANIM_FORMAT_VERSION,"intervalMs":33}""",
            frames = mapOf("frame_000.webp" to byteArrayOf(1)),
        )
        assertNull(PodImageLoader.parseFrameArchive(singleFrame))
    }

    @Test
    fun `EarphonePref decodes legacy json without anim fields and validates anim file`() {
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
        val legacy = """[{"address":"40:72:18:D1:66:7D","name":"OPPO Enco X3","modelArtwork":{"path":"/tmp/model.bin","productId":"067410","color":3}}]"""
        val decoded = json.decodeFromString(ListSerializer(EarphonePref.serializer()), legacy)
        assertEquals(1, decoded.size)
        assertFalse(decoded[0].hasAnimation())
        assertNull(decoded[0].animFile("067410", 3))

        val animFile = tempFolder.newFile("40_72_18_D1_66_7D_frames_1.zip")
        animFile.writeBytes(byteArrayOf(1, 2, 3))
        val withAnim = decoded[0].copy(
            modelArtwork = decoded[0].modelArtwork!!.copy(
                animPath = animFile.absolutePath,
                animVersion = BAKED_ANIM_FORMAT_VERSION,
            ),
        )
        assertTrue(withAnim.hasAnimation())
        assertEquals(animFile, withAnim.animFile("067410", 3))
        assertNull(withAnim.animFile("067410", 1))
        assertNull(withAnim.copy(modelArtwork = withAnim.modelArtwork!!.copy(animVersion = 99)).animFile("067410", 3))
    }

    private fun buildZipArchive(manifest: String?, frames: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            if (manifest != null) {
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(manifest.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            frames.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}

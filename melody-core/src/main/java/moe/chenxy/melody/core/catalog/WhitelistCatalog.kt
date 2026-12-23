package moe.chenxy.melody.core.catalog

import android.app.Application
import android.content.Context
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPInputStream

/**
 * 从内置目录或应用本地缓存读取机型，并按产品编号和型号名建立索引。
 */
class WhitelistCatalog private constructor(
    initialDocument: WhitelistDocument,
) {
    private val snapshotRef = AtomicReference(IndexedCatalog.from(initialDocument))

    /** 当前内存中的白名单文档版本号。 */
    val versionCode: Long
        get() = snapshotRef.get().document.versionCode

    /** 当前白名单包含的所有设备型号配置。 */
    val devices: List<WhitelistDeviceConfig>
        get() = snapshotRef.get().devices

    /** 当前白名单原始文档。 */
    val document: WhitelistDocument
        get() = snapshotRef.get().document

    /**
     * 按 6 位十六进制 `productId` 查找配置（自动忽略大小写与 `0x` 前缀）。
     */
    fun findByProductId(productId: String?): WhitelistDeviceConfig? {
        val key = normalizeProductId(productId) ?: return null
        return snapshotRef.get().byProductId[key]
    }

    /**
     * 按设备名称查找配置（支持精确匹配与 `children` 别名匹配，忽略大小写与首尾空白）。
     */
    fun findByName(deviceName: String?): WhitelistDeviceConfig? {
        val key = normalizeName(deviceName) ?: return null
        return snapshotRef.get().byName[key]
    }

    /**
     * 综合匹配：优先使用 `productId`，未命中时再按 `deviceName`（含别名）查找。
     */
    fun resolve(productId: String?, deviceName: String? = null): WhitelistDeviceConfig? =
        findByProductId(productId) ?: findByName(deviceName)

    /**
     * 使用外部 JSON 字符串替换内存白名单索引。
     */
    fun updateFromJson(jsonText: String): WhitelistDocument {
        val parsed = jsonParser.decodeFromString(WhitelistDocument.serializer(), jsonText)
        snapshotRef.set(IndexedCatalog.from(parsed))
        return parsed
    }

    private class IndexedCatalog(
        val document: WhitelistDocument,
        val devices: List<WhitelistDeviceConfig>,
        val byProductId: Map<String, WhitelistDeviceConfig>,
        val byName: Map<String, WhitelistDeviceConfig>,
    ) {
        companion object {
            fun from(document: WhitelistDocument): IndexedCatalog {
                val all = document.allDevices()
                val pidMap = LinkedHashMap<String, WhitelistDeviceConfig>(all.size)
                val nameMap = LinkedHashMap<String, WhitelistDeviceConfig>(all.size * 2)
                for (device in all) {
                    normalizeProductId(device.id)?.let { pid ->
                        pidMap.putIfAbsent(pid, device)
                    }
                    for (alias in device.allNames()) {
                        normalizeName(alias)?.let { key ->
                            nameMap.putIfAbsent(key, device)
                        }
                    }
                }
                return IndexedCatalog(
                    document = document,
                    devices = all,
                    byProductId = pidMap,
                    byName = nameMap,
                )
            }
        }
    }

    companion object {
        const val MODULE_PACKAGE = "moe.chenxy.oppopods"
        const val ASSET_FILE_NAME = "heymelody_app_whitelist.json"
        const val CACHE_SUBDIR = "melody-model-whitelist"
        const val CACHE_FILE_NAME = "whitelist_cache.json"
        val jsonParser: Json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            isLenient = true
        }

        /**
         * 从 Android [Context] 加载白名单：
         * 仅在模块自身进程上下文中优先读取 `filesDir/melody-model-whitelist/whitelist_cache.json`，
         * 宿主进程（含通过 `createPackageContext` 构造的模块 Context）直接读内置 `assets/heymelody_app_whitelist.json`，
         * 避免触发 `ContextImpl: Failed to ensure .../files` 目录创建警告。
         */
        fun fromContext(context: Context): WhitelistCatalog {
            if (canUseLocalFilesCache(context)) {
                val cacheFile = cacheFileIn(context.filesDir)
                if (cacheFile.isFile) {
                    runCatching {
                        return fromStream(cacheFile.inputStream())
                    }
                }
            }
            return context.assets.open(ASSET_FILE_NAME).use { input ->
                fromStream(input)
            }
        }

        internal fun canUseLocalFilesCache(context: Context): Boolean {
            val pkg = runCatching { context.packageName }.getOrNull() ?: return false
            if (pkg != MODULE_PACKAGE) return false
            val processName = runCatching { Application.getProcessName() }.getOrNull() ?: return false
            return processName == MODULE_PACKAGE || processName.startsWith("$MODULE_PACKAGE:")
        }

        /**
         * 从任意 [InputStream] 解析白名单（自动关闭流，支持 JVM 单元测试直接传入本地资源）。
         */
        fun fromStream(inputStream: InputStream): WhitelistCatalog {
            val raw = inputStream.use { it.readBytes() }
            val text = decodeMaybeGzipUtf8(raw)
            return fromJson(text)
        }

        /**
         * 从 JSON 字符串构建白名单目录。
         */
        fun fromJson(jsonText: String): WhitelistCatalog {
            val doc = jsonParser.decodeFromString(WhitelistDocument.serializer(), jsonText)
            return WhitelistCatalog(doc)
        }

        /**
         * 构建空目录（仅作兜底）。
         */
        fun empty(): WhitelistCatalog = WhitelistCatalog(WhitelistDocument())

        /** 计算缓存文件路径。 */
        fun cacheFileIn(filesDir: File): File =
            File(File(filesDir, CACHE_SUBDIR), CACHE_FILE_NAME)

        /** 若字节流以 GZIP 魔数 `1F 8B` 开头则自动解压，否则按 UTF-8 明文解码。 */
        fun decodeMaybeGzipUtf8(bytes: ByteArray): String {
            val isGzip = bytes.size >= 2 &&
                (bytes[0].toInt() and 0xFF) == 0x1F &&
                (bytes[1].toInt() and 0xFF) == 0x8B
            return if (isGzip) {
                GZIPInputStream(ByteArrayInputStream(bytes)).use { gz ->
                    gz.readBytes().toString(Charsets.UTF_8)
                }
            } else {
                bytes.toString(Charsets.UTF_8)
            }
        }

        internal fun normalizeProductId(productId: String?): String? {
            val raw = productId?.trim()?.removePrefix("0x")?.removePrefix("0X") ?: return null
            if (raw.isEmpty()) return null
            return raw.uppercase()
        }

        internal fun normalizeName(name: String?): String? {
            val trimmed = name?.trim()?.lowercase() ?: return null
            return trimmed.ifEmpty { null }
        }

    }
}

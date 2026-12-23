package moe.chenxy.oppopods.runtime

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

private val buildToken = Regex("[A-Za-z0-9][A-Za-z0-9._+~-]{0,79}")
private val modelLabel = Regex("""[\p{L}\p{N}][\p{L}\p{N} ._()+~-]{0,79}""")
private val macLike = Regex("(?i)(?:[0-9a-f]{2}[-.]){5}[0-9a-f]{2}|\\b[0-9a-f]{12}\\b")
private val revisionPattern = Regex("[a-f0-9]{32}")
private const val MAX_VERSION_CODE = 9_007_199_254_740_991L

private fun String?.safeToken() = this?.trim()?.takeIf { buildToken.matches(it) && !macLike.containsMatchIn(it) }
private fun String?.safeLabel() = this?.trim()?.takeIf { modelLabel.matches(it) && !macLike.containsMatchIn(it) }
private fun Long?.safeVersionCode() = this?.takeIf { it in 0..MAX_VERSION_CODE }

internal object CompatibilityReport {
    private val hookGroups = mapOf(
        "诊断" to "diagnostics", "连接" to "connection", "LE Audio" to "leAudio",
        "电量" to "battery", "状态栏" to "statusBar", "A2DP" to "a2dp", "LHDC" to "lhdc",
        "MiLink" to "miLink", "提示" to "toast", "原生弹窗" to "nativePopup",
    )
    private val notes = mapOf(
        "弹窗接口 · 已解析" to "popupApiResolved",
        "弹窗接口 · 缺少系统接口，使用模块弹窗" to "popupFallback",
        "弹窗接口 · 等待插件或接口未匹配" to "popupApiPending",
        "弹窗窗口 · 接口未匹配或仍在加载" to "popupUiPending",
        "弹窗窗口 · 已注册" to "popupUiRegistered",
        "详情布局 · MaterialUtils" to "miLinkMaterialUtils",
        "详情布局 · HeadSetsDetail" to "miLinkHeadSetsDetail",
        "详情布局 · BluetoothCardView 精简卡片，仅图片与更多设置" to "miLinkLiteCard",
    )

    fun receipt(
        process: String,
        version: String?,
        versionCode: Long?,
        revision: String?,
        expectedRevision: String?,
        hooks: String,
    ): JsonObject = buildJsonObject {
        val validRevision = revision?.takeIf(revisionPattern::matches)
        put("process", process)
        put("runtimeState", when {
            validRevision == null -> "unknown"
            validRevision == expectedRevision -> "current"
            else -> "reload_required"
        })
        put("moduleVersion", version.safeToken())
        put("moduleVersionCode", versionCode.safeVersionCode())
        put("revision", validRevision)
        put("hookCounts", buildJsonObject {
            for (line in hooks.lineSequence()) {
                val group = hookGroups[line.substringBefore(" ×")] ?: continue
                val count = line.substringAfter(" ×", "").toIntOrNull()?.takeIf { it in 0..9999 } ?: continue
                put(group, count)
            }
        })
        put("observations", buildJsonArray {
            hooks.lineSequence().mapNotNull(notes::get).distinct().forEach { add(it) }
        })
    }

    fun component(
        pkg: String,
        version: String?,
        versionCode: Long?,
        inScope: Boolean?,
        queryState: String,
        receipts: Collection<JsonObject>,
    ): JsonObject = buildJsonObject {
        put("packageName", pkg)
        put("version", version.safeToken())
        put("versionCode", versionCode.safeVersionCode())
        put("inScope", inScope)
        put("queryState", queryState)
        put("receipts", buildJsonArray { receipts.forEach { add(it) } })
    }

    private val formatter = Json { prettyPrint = true }
    private const val MAX_BYTES = 16 * 1024

    fun preview(report: String): String = formatter.encodeToString(JsonObject.serializer(),
        Json.decodeFromString<JsonObject>(report))

    fun encode(
        appVersion: String,
        appVersionCode: Long,
        manufacturer: String,
        model: String,
        rom: String,
        androidSdk: Int,
        hyperOsMajor: Int?,
        frameworkVersion: String?,
        frameworkApi: Int?,
        bluetoothResponsive: Boolean,
        components: Collection<JsonObject>,
        diagnostics: Collection<FeedbackDiagnostic> = emptyList(),
    ): String {
        val base = buildJsonObject {
            put("schemaVersion", 2)
            put("appVersion", appVersion.safeToken())
            put("appVersionCode", appVersionCode.safeVersionCode())
            put("manufacturer", manufacturer.safeLabel())
            put("model", model.safeLabel())
            put("rom", rom.safeToken())
            put("androidSdk", androidSdk)
            put("hyperOsMajor", hyperOsMajor)
            put("frameworkVersion", frameworkVersion.safeToken())
            put("frameworkApi", frameworkApi?.takeIf { it in 1..9999 })
            put("bluetoothResponsive", bluetoothResponsive)
            put("components", buildJsonArray { components.forEach { add(it) } })
        }
        val now = System.currentTimeMillis()
        val recent = diagnostics.distinct().filter { FeedbackFault.usable(it.event, now) }
            .sortedByDescending { it.event.at }
        val priority = listOfNotNull(recent.firstOrNull { it.event.kind in setOf("app_crash", "app_anr", "app_native_crash") },
            recent.firstOrNull { it.event.kind == "hook_error" }, recent.firstOrNull { it.event.kind == "control_error" })
        val kept = mutableListOf<FeedbackDiagnostic>()
        var encoded = JsonObject(base + ("diagnostics" to Json.encodeToJsonElement(kept))).toString()
        for (event in (priority + recent).distinct().take(8)) {
            val next = JsonObject(base + ("diagnostics" to Json.encodeToJsonElement(kept + event))).toString()
            if (next.encodeToByteArray().size <= MAX_BYTES) {
                kept.add(event)
                encoded = next
            }
        }
        return encoded
    }
}

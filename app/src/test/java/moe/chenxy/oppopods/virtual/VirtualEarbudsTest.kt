package moe.chenxy.oppopods.virtual

import moe.chenxy.melody.core.catalog.WhitelistCatalog
import moe.chenxy.melody.core.session.MelodySessionManager
import moe.chenxy.oppopods.pods.DeviceModelRegistry
import moe.chenxy.oppopods.pods.capabilitiesOf
import moe.chenxy.oppopods.pods.rfcommService
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.File

/** One batch, including failed models. Publish diagnostics before failing the Gradle task. */
class VirtualEarbudsTest {
    private fun resource(name: String) = checkNotNull(javaClass.getResourceAsStream("/virtual/$name")) {
        "Missing test resource $name"
    }.bufferedReader().use { it.readText() }

    private val steps = listOf("配置基线", "App 与卡片", "广播与配色", "开合盖与弹窗", "会话与身份", "指令与回读", "状态推送", "固件门槛", "断开清理", "推送与拒绝", "控制通道隔离", "查找、手势与快门", "realme Link 音效与降噪循环")

    private class Result(val id: String, val name: String) {
        val checks = JSONObject()
        val versions = JSONArray()
        val data = JSONObject().put("id", id).put("name", name).put("checks", checks).put("versions", versions)
        val failures = mutableListOf<String>()

        fun run(step: String, block: () -> Unit) {
            try {
                block()
                checks.put(step, "通过")
            } catch (e: Throwable) {
                if (e is VirtualMachineError || e is ThreadDeath || e is InterruptedException) throw e
                val src = e.stackTrace.firstOrNull { it.className.startsWith("moe.chenxy.") }
                val reason = "${e.message ?: e.javaClass.simpleName} (${src?.fileName}:${src?.lineNumber})"
                checks.put(step, reason)
                failures.add("$id $step · $reason")
            }
        }
    }

    @Test fun catalogSweep() {
        val out = File("build/reports/virtual-earbuds").apply { mkdirs() }
        val reference = resource("baseline.tsv").lineSequence().filter { it.isNotBlank() }.map { it.split('\t') }.toList()
        val reviewed = resource("basic-29.tsv").lineSequence()
            .filter { it.isNotBlank() && !it.startsWith('#') }.map { it.substringBefore('\t') }.toSet()
        val labels = reference.first()
        val baseline = reference.drop(1).associateBy { it.first().removePrefix("0x") }
        require(labels.size == 29 && baseline.size == reference.size - 1 && baseline.size >= 141)
        val catalog = WhitelistCatalog.fromJson(File("../melody-core/src/main/assets/heymelody_app_whitelist.json").readText())
        val entries = JSONObject(File("src/main/assets/device_models.json").readText()).getJSONArray("whiteList")
        val results = mutableListOf<Result>()
        val seen = mutableSetOf<String>()
        MelodySessionManager(catalog = catalog).use { manager ->
            for (i in 0 until entries.length()) {
                val raw = entries.getJSONObject(i)
                val id = raw.optString("id").uppercase()
                val row = Result(id, raw.optString("name"))
                results += row
                var profile: LabModel? = null
                row.run(steps[0]) {
                    check(id.matches(Regex("[0-9A-F]{6}")) && seen.add(id)) { "编号无效或重复" }
                    val local = DeviceModelRegistry.parse(raw)
                    val official = catalog.findByProductId(id)?.let { DeviceModelRegistry.parseWhitelistConfig(it) }
                    val caps = capabilitiesOf(DeviceModelRegistry.mergeCapabilities(local, official))
                    val model = LabModel(raw, caps, official != null)
                    profile = model
                    val columns = model.columns()
                    row.data.put("reviewed29", id in reviewed)
                    if (model.spp) row.data.put("service", caps.rfcommService().toString().substring(4, 8).uppercase())
                    row.data.put("columns", JSONArray(columns)).put("spp", model.spp)
                        .put("official", model.matched).put("colors", JSONArray(model.colors))
                        .put("type", raw.getString("type")).put("case", model.hasCase)
                        .put("brand", raw.optString("brand")).put("switches", JSONArray(model.switches.toList()))
                    val expected = checkNotNull(baseline[id]) { "新产品，尚未审核基线" }
                    check(columns.size == labels.size && expected.size == labels.size)
                    val diff = labels.indices.filter { expected[it] != columns[it] }
                    check(diff.isEmpty()) { diff.joinToString("，") { "${labels[it]} ${expected[it]} → ${columns[it]}" } }
                }
                val model = profile ?: continue
                row.run(steps[1]) { model.checkControls() }
                row.run(steps[2]) { model.advertisements() }
                if (model.hasCase) row.run(steps[3]) { model.lid() }
                if (!model.spp) {
                    row.run(steps[7]) { model.firmwareCases(null, null, row.versions) }
                    row.run(steps[10]) {
                        check(manager.getSession(model.address) == null)
                        check(runCatching { model.transport() }.exceptionOrNull() is IllegalArgumentException)
                    }
                    continue
                }
                val bud = model.transport()
                try {
                    row.run(steps[4]) {
                        val session = manager.connect(model.address, model.name, { bud }, autoHandshake = false)
                        model.identity(session)
                        check(bud.registered)
                    }
                    val session = manager.getSession(model.address) ?: continue
                    row.run(steps[5]) { model.controls(session) }
                    if (model.caps.tier1.linkAudio != null) {
                        row.run(steps[12]) { model.linkAudioChecks(session) }
                    }
                    row.run(steps[6]) { model.telemetry(session, bud) }
                    row.run(steps[11]) { model.basicControls(session, bud) }
                    row.run(steps[9]) { model.checkEngine(manager, session, bud) }
                    row.run(steps[7]) { model.firmwareCases(bud, session, row.versions) }
                } finally {
                    row.run(steps[8]) {
                        manager.disconnect(model.address)
                        check(!bud.isOpen && manager.getSession(model.address) == null)
                    }
                    row.data.put("requests", bud.requests).put("engine", bud.report())
                }
            }
        }
        for (id in baseline.keys - seen) {
            val missing = Result(id, baseline.getValue(id)[1])
            missing.run(steps[0]) { error("目录中缺少基线产品") }
            results += missing
        }
        results.forEach { it.data.put("ok", it.failures.isEmpty()) }
        val report = JSONObject().put("labels", JSONArray(labels)).put("steps", JSONArray(steps))
            .put("models", JSONArray(results.map { it.data }))
        File(out, "results.json").writeText(report.toString(2))
        val escaped = report.toString().replace("<", "\\u003c")
        val page = resource("report.html")
        check(page.contains("{{RESULTS}}"))
        File(out, "index.html").writeText(page.replace("{{RESULTS}}", escaped))
        File(out, "results.csv").bufferedWriter().use { writer ->
            fun line(items: List<Any>) {
                writer.appendLine(items.joinToString(",") { "\"" + it.toString().replace("\"", "\"\"") + "\"" })
            }
            writer.write("\uFEFF")
            line(labels + listOf("模拟结果", "固件场景数", "虚拟请求数", "RFCOMM 服务", "原29项复核", "该型号有实录", "握手模板编号", "实录或模拟位图", "控制模板及命令", "模板写入", "配置写入", "拒绝次数", "推送次数", "双击功能码", "realme Link 入口") + steps)
            for (r in results) {
                val fields = r.data.optJSONArray("columns")
                val prefix = labels.indices.map { fields?.getString(it) ?: listOf("0x${r.id}", r.name).getOrNull(it).orEmpty() }
                line(prefix + listOf(if (r.failures.isEmpty()) "通过" else "失败", r.versions.length(), r.data.optInt("requests"),
                    r.data.optString("service", "—"), if (r.data.optBoolean("reviewed29")) "是" else "—") +
                    r.data.optJSONObject("engine")?.let { e ->
                        listOf(if (e.getBoolean("recorded")) "是" else "否", e.getString("handshake"),
                            e.getString("bitmap"), e.getJSONArray("routes").join(" | ").replace("\"", ""),
                            e.getInt("sampleWrites"), e.getInt("generatedWrites"), e.getInt("denied"), e.getInt("pushes"),
                            e.getJSONArray("doubleTap").join(" | ").ifEmpty { "—" },
                            if (e.getBoolean("realmeLink")) "支持" else "—")
                    }.orEmpty().ifEmpty { List(10) { "不适用" } } +
                    steps.map { r.checks.optString(it, if (r.failures.isEmpty()) "不适用" else "未执行或不适用") })
            }
        }
        val failures = results.flatMap { it.failures }
        check(failures.isEmpty()) { "虚拟耳机检查失败，见 $out\n" + failures.joinToString("\n") }
    }
}

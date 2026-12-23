package moe.chenxy.oppopods.runtime

import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import moe.chenxy.oppopods.hook.HookHealth
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URI

class CompatibilityReportTest {
    private val requestId = "123456781234423482341234567890ab"
    private val feedbackId = "OP-${requestId.uppercase()}"

    @Test fun onlyKnownFieldsAndObservationsLeaveTheApp() {
        val privateData = "AA:BB:CC:DD:EE:FF"
        val revision = "1".repeat(32)
        val receipt = CompatibilityReport.receipt("ui", "2.4.1", 28, revision, "2".repeat(32), """
            A2DP ×2
            LE Audio ×4
            弹窗接口 · 缺少系统接口，使用模块弹窗
            Unrecognized ×3
            error · $privateData
            详情布局 · arbitrary text
        """.trimIndent())
        val component = CompatibilityReport.component("com.android.bluetooth", "com.example@example.com", 31,
            true, "replied", listOf(receipt))
        val snapshot = CompatibilityReport.encode("2.4.2", 29, "Xiaomi", "Xiaomi 15", privateData,
            37, 4, "1.10.2", 101, true, listOf(component))
        val parsed = Json.parseToJsonElement(snapshot).jsonObject
        assertEquals("2", parsed.getValue("schemaVersion").jsonPrimitive.content)
        assertTrue(parsed.getValue("diagnostics").jsonArray.isEmpty())
        assertEquals(JsonNull, parsed["rom"])
        assertEquals(JsonNull, component["version"])
        assertEquals("reload_required", receipt.getValue("runtimeState").jsonPrimitive.content)
        assertEquals(setOf("a2dp", "leAudio"), receipt.getValue("hookCounts").jsonObject.keys)
        assertEquals("popupFallback", receipt.getValue("observations").jsonArray.single().jsonPrimitive.content)
        assertFalse(snapshot.contains(privateData))
        assertFalse(snapshot.contains("arbitrary text"))
    }

    @Test fun capturesExceptionTypeAndFramesWithoutMessageOrFilename() {
        val cause = IOException("secret path /data/user/0/fixture and 192.0.2.123")
        cause.stackTrace = arrayOf(StackTraceElement("synthetic.Bluetooth", "send", "private-address.kt", 42),
            StackTraceElement("synthetic.AABBCCDDEEFF", "unsafe", "sample.kt", 7))
        val crash = FeedbackFault.create("app_crash", "process", IllegalStateException("private email", cause))
        val ack = FeedbackFault.create("control_error", "control_rejected", command = 0x0403, status = 14)
        val diagnostics = listOf(FeedbackDiagnostic(FeedbackFaults.APP, "main", crash),
            FeedbackDiagnostic("com.android.bluetooth", "main", ack))
        val encoded = CompatibilityReport.encode("2.4.3", 30, "Synthetic", "Diagnostics", "TestRom",
            36, 4, null, null, true, emptyList(), diagnostics)
        for (secret in listOf("secret path", "192.0.2.123", "private-address.kt", "AABBCCDDEEFF", "private email")) {
            assertFalse(encoded.contains(secret))
        }
        assertEquals("java.lang.IllegalStateException", crash.exception)
        assertEquals("java.io.IOException", crash.cause)
        assertEquals(FeedbackFrame("synthetic.Bluetooth", "send", 42), crash.frames.first())
        assertEquals(diagnostics.toSet(), Json.decodeFromString<List<FeedbackDiagnostic>>(
            Json.parseToJsonElement(encoded).jsonObject.getValue("diagnostics").toString()).toSet())
        assertEquals(Json.parseToJsonElement(encoded), Json.parseToJsonElement(CompatibilityReport.preview(encoded)))
    }

    @Test fun boundsDiagnosticsSizeAndKeepsLatestCrash() {
        val frame = FeedbackFrame("a".repeat(128), "m".repeat(128), 100)
        val crash = FeedbackFault.create("app_crash", "process", IllegalStateException()).copy(at = System.currentTimeMillis() - 2_000)
        val control = FeedbackFault.create("control_error", "control_rejected", command = 0x0403, status = 14)
        val diagnostics = (0..15).map {
            FeedbackDiagnostic("com.android.bluetooth", "main", control.copy(at = control.at - it, frames = List(8) { frame }))
        } + FeedbackDiagnostic(FeedbackFaults.APP, "main", crash)
        val report = CompatibilityReport.encode("2.4.3", 30, "Synthetic", "Diagnostics", "TestRom",
            36, 4, null, null, true, emptyList(), diagnostics)
        assertTrue(report.encodeToByteArray().size <= 16 * 1024)
        assertTrue(report.contains("app_crash"))
        assertTrue(Json.parseToJsonElement(report).jsonObject.getValue("diagnostics").jsonArray.size < 8)
    }

    @Test fun syntheticFaultsTraverseHookCaptureAndTheAppUploadClient() {
        val guard = HookHealth.guard("SyntheticFeedbackProbe")
        assertEquals(-1, guard.run(-1) { throw IOException("synthetic private message") })
        val hook = FeedbackFaults.decode(FeedbackFaults.snapshot()).last { it.kind == "hook_error" }
        val crash = FeedbackFault.create("app_crash", "process", IllegalStateException("synthetic private detail").apply {
            stackTrace = arrayOf(StackTraceElement("synthetic.FeedbackProbe", "crash", "Private.kt", 42))
        })
        val ack = FeedbackFault.create("control_error", "control_rejected", command = 0x0403, status = 14)
        val components = HostContract.revisions.keys.map { pkg ->
            CompatibilityReport.component(pkg, null, null, null, "no_reply", emptyList())
        }
        val diagnostics = listOf(FeedbackDiagnostic(FeedbackFaults.APP, "main", crash),
            FeedbackDiagnostic("com.milink.service", "ui", hook), FeedbackDiagnostic(HostContract.BT, "main", ack))
        val encoded = CompatibilityReport.encode("2.4.3", 30, "Synthetic", "JVM feedback probe", "TestRom",
            36, 4, null, null, true, components, diagnostics)
        assertFalse(encoded.contains("synthetic private"))
        assertFalse(encoded.contains("Private.kt"))
        withServer(201, """{"feedbackId":"$feedbackId"}""") { endpoint, requests ->
            assertEquals(feedbackId, FeedbackUpload.submit(endpoint, requestId, encoded))
            assertEquals(encoded to requestId, requests.single())
        }
        println("OPPOPODS_SYNTHETIC_FEEDBACK=$encoded")
    }

    @Test fun legacyReceiptPreservesUnknownWithoutCopyingUnexpectedValues() {
        val receipt = CompatibilityReport.receipt("other", "aa-bb-cc-dd-ee-ff", -1,
            "invalid revision", "1".repeat(32), "A2DP ×99999")
        assertEquals(JsonNull, receipt["moduleVersion"])
        assertEquals(JsonNull, receipt["moduleVersionCode"])
        assertEquals(JsonNull, receipt["revision"])
        assertEquals("unknown", receipt.getValue("runtimeState").jsonPrimitive.content)
        assertTrue(receipt.getValue("hookCounts").jsonObject.isEmpty())
    }

    @Test fun uploadSendsThePreviewAndChecksTheReturnedNumber() {
        val report = """{"schemaVersion":1}"""
        var seen = ""
        var seenId = ""
        withServer(201, """{"feedbackId":"$feedbackId"}""") { endpoint, requests ->
            assertEquals(feedbackId, FeedbackUpload.submit(endpoint, requestId, report))
            seen = requests.single().first
            seenId = requests.single().second
        }
        assertEquals(report, seen)
        assertEquals(requestId, seenId)
    }

    @Test fun uploadRejectsRateLimitAndIncorrectConfirmation() {
        withServer(429, "{}") { endpoint, _ ->
            val rejected = assertThrows(FeedbackUpload.Rejected::class.java) {
                FeedbackUpload.submit(endpoint, requestId, "{}")
            }
            assertEquals(429, rejected.status)
        }
        withServer(201, """{"feedbackId":"OP-different"}""") { endpoint, _ ->
            assertThrows(IOException::class.java) { FeedbackUpload.submit(endpoint, requestId, "{}") }
        }
    }

    private fun withServer(
        status: Int,
        response: String,
        run: (java.net.URL, List<Pair<String, String>>) -> Unit,
    ) {
        val requests = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/reports") { exchange ->
            exchange.use {
                val body = it.requestBody.use { input -> input.readAllBytes().toString(Charsets.UTF_8) }
                requests.add(body to it.requestHeaders.getFirst("X-Report-Id"))
                val bytes = response.toByteArray()
                it.sendResponseHeaders(status, bytes.size.toLong())
                it.responseBody.use { output -> output.write(bytes) }
            }
        }
        server.start()
        try {
            run(URI("http://127.0.0.1:${server.address.port}/v1/reports").toURL(), requests)
        } finally {
            server.stop(0)
        }
    }
}

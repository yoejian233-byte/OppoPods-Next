package moe.chenxy.oppopods.runtime

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal object FeedbackUpload {
    class Rejected(val status: Int) : IOException("Feedback HTTP $status")

    fun submit(endpoint: URL, requestId: String, report: String): String {
        val connection = endpoint.openConnection() as HttpURLConnection
        return try {
            val payload = report.toByteArray(Charsets.UTF_8)
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 8_000
            connection.readTimeout = 12_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", "OppoPods-Feedback/1.0")
            connection.setRequestProperty("X-Report-Id", requestId)
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { it.write(payload) }
            val status = connection.responseCode
            if (status != 200 && status != 201) throw Rejected(status)
            val bytes = connection.inputStream.use { it.readNBytes(513) }
            if (bytes.size > 512) throw IOException("Feedback receipt too large")
            val id = Json.parseToJsonElement(bytes.toString(Charsets.UTF_8))
                .jsonObject["feedbackId"]?.jsonPrimitive?.content
            if (id != "OP-${requestId.uppercase()}") throw IOException("Unrecognized feedback receipt")
            id
        } finally {
            connection.disconnect()
        }
    }
}

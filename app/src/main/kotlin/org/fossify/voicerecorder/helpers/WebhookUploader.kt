package org.fossify.voicerecorder.helpers

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.extensions.config
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/** The CRM answered with an error status. [status] is the HTTP code. */
class WebhookHttpException(val status: Int, message: String) : IOException(message)

/** What the CRM answered after it accepted a recording. [queued] false means saved but not queued. */
data class WebhookOutcome(val callId: String, val queued: Boolean)

/** What is known about the customer of a call. Empty values are not sent. */
data class CallMeta(val customerPhone: String = "", val customerName: String = "")

/**
 * Sends a call recording to the Conversa IQ CRM webhook (POST /api/integration/crm/webhook/{orgId}) as a
 * multipart upload with the agent's Unique ID (from the login details, else CRM connect), the agent's name and
 * the customer's number and name. The Integration Token is sent only in the Authorization header.
 */
@Suppress("TooManyFunctions")
object WebhookUploader {
    const val DEFAULT_ORIGIN = "https://conversa-iq.thevertical.ai"
    const val MAX_FILE_BYTES = 50L * 1024 * 1024
    private const val CONNECT_TIMEOUT_MS = 15000
    private const val READ_TIMEOUT_MS = 180000
    private const val BUFFER_SIZE = 8192
    private const val HTTP_OK_MIN = 200
    private const val HTTP_OK_MAX = 299
    private const val HTTP_UNAUTHORIZED = 401
    private const val HTTP_FORBIDDEN = 403
    private const val HTTP_NOT_FOUND = 404
    private const val HTTP_TOO_LARGE = 413
    private const val BOUNDARY = "FossifyVoiceRecorderWebhookBoundary"
    private const val FIELD_UNIQUE_ID = "uniqueId"
    private const val FIELD_AGENT_NAME = "agentName"
    private const val FIELD_CUSTOMER_NAME = "customerName"
    private const val FIELD_CUSTOMER_PHONE = "customerPhone"
    private const val MAX_NAME_LENGTH = 200
    private const val MAX_PHONE_LENGTH = 32
    private const val FIELD_FILE = "file"
    private const val WEBHOOK_PATH_PREFIX = "/api/integration/crm/webhook/"
    private val BEARER_PREFIX = Regex("^(authorization\\s*:\\s*)?bearer\\s+", RegexOption.IGNORE_CASE)
    private val MIME_TYPES = mapOf(
        "mp3" to "audio/mpeg",
        "mpeg" to "audio/mpeg",
        "wav" to "audio/wav",
        "m4a" to "audio/mp4",
        "mp4" to "audio/mp4",
        "ogg" to "audio/ogg",
        "aac" to "audio/aac"
    )

    /** Accepts "POST https://host/api/...", a full URL, or just "/api/..." and returns an https URL, or null. */
    fun normalizeUrl(input: String): String? {
        var text = input.trim().removePrefix("POST ").removePrefix("post ").trim()
        if (text.startsWith("/")) {
            text = DEFAULT_ORIGIN + text
        }

        val isValid = text.startsWith("https://", ignoreCase = true) &&
            text.contains(WEBHOOK_PATH_PREFIX) &&
            !text.substringAfter(WEBHOOK_PATH_PREFIX).let { it.isEmpty() || it.contains('{') }
        return text.takeIf { isValid }
    }

    /** Accepts the bare token or the whole "Authorization: Bearer <token>" line. */
    fun normalizeToken(input: String) = input.trim().replace(BEARER_PREFIX, "").trim()

    /** Returns a message for the user if the CRM would refuse this file, or null if it looks acceptable. */
    fun validateFile(context: Context, name: String, size: Long): String? {
        val extension = name.substringAfterLast('.', "").lowercase()
        return when {
            extension !in MIME_TYPES -> context.getString(R.string.webhook_file_type, name)
            size > MAX_FILE_BYTES -> context.getString(R.string.webhook_file_too_large, name)
            else -> null
        }
    }

    /** Uploads [uri] on a background thread and reports on the main thread. */
    @Suppress("TooGenericExceptionCaught")
    fun send(
        context: Context,
        uri: Uri,
        fileName: String,
        meta: CallMeta? = null,
        callback: (Result<WebhookOutcome>) -> Unit
    ) {
        val appContext = context.applicationContext
        ensureBackgroundThread {
            val result = try {
                Result.success(post(appContext, uri, fileName, meta))
            } catch (e: Exception) {
                Result.failure(e)
            }
            Handler(Looper.getMainLooper()).post { callback(result) }
        }
    }

    /** Uploads [uri] on the calling thread, which must not be the main thread. */
    fun sendNow(context: Context, uri: Uri, fileName: String, meta: CallMeta? = null): WebhookOutcome =
        post(context, uri, fileName, meta)

    private fun post(context: Context, uri: Uri, fileName: String, meta: CallMeta?): WebhookOutcome {
        val config = context.config
        if (!config.isWebhookConfigured) {
            throw IOException(context.getString(R.string.crm_not_connected))
        }

        if (config.loginUniqueId.isEmpty()) {
            throw IOException(context.getString(R.string.webhook_no_unique_id))
        }

        val connection = URL(config.webhookUrl).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            // stream the file instead of holding up to 50 MiB in memory
            connection.setChunkedStreamingMode(BUFFER_SIZE)
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$BOUNDARY")
            connection.setRequestProperty("Authorization", "Bearer ${config.webhookToken}")
            connection.setRequestProperty("Accept", "application/json")
            val customer = meta ?: CallRecordingInfo.metaFromFileName(fileName)
            val agentName = ConversaUser.fromJson(config.conversaUser)?.name.orEmpty()
            val fields = linkedMapOf(
                FIELD_UNIQUE_ID to config.loginUniqueId,
                FIELD_AGENT_NAME to agentName.take(MAX_NAME_LENGTH),
                FIELD_CUSTOMER_NAME to customer.customerName.take(MAX_NAME_LENGTH),
                FIELD_CUSTOMER_PHONE to customer.customerPhone.take(MAX_PHONE_LENGTH)
            )
            connection.outputStream.use { writeBody(context, it, uri, fileName, fields) }
            return readResponse(context, connection)
        } finally {
            connection.disconnect()
        }
    }

    private fun writeBody(
        context: Context,
        output: OutputStream,
        uri: Uri,
        fileName: String,
        fields: Map<String, String>
    ) {
        for ((name, value) in fields) {
            if (value.isBlank()) {
                continue
            }

            output.write("--$BOUNDARY\r\n".toByteArray())
            output.write("Content-Disposition: form-data; name=\"$name\"\r\n".toByteArray())
            output.write("Content-Type: text/plain; charset=UTF-8\r\n\r\n".toByteArray())
            output.write(value.trim().toByteArray(Charsets.UTF_8))
            output.write("\r\n".toByteArray())
        }

        val safeName = fileName.replace(Regex("[\"\\r\\n]"), "_")
        val mimeType = MIME_TYPES[safeName.substringAfterLast('.', "").lowercase()] ?: "application/octet-stream"
        output.write("--$BOUNDARY\r\n".toByteArray())
        output.write(
            "Content-Disposition: form-data; name=\"$FIELD_FILE\"; filename=\"$safeName\"\r\n".toByteArray()
        )
        output.write("Content-Type: $mimeType\r\n\r\n".toByteArray())
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open $fileName")
        input.use { it.copyTo(output, BUFFER_SIZE) }
        output.write("\r\n--$BOUNDARY--\r\n".toByteArray())
    }

    private fun readResponse(context: Context, connection: HttpURLConnection): WebhookOutcome {
        val code = connection.responseCode
        val ok = code in HTTP_OK_MIN..HTTP_OK_MAX
        val body = (if (ok) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (!ok) {
            throw WebhookHttpException(code, errorMessage(context, code, body))
        }

        val data = parse(body)?.optJSONObject("data")
        return WebhookOutcome(data?.opt("callId")?.toString().orEmpty(), data?.optBoolean("queued", false) ?: false)
    }

    private fun errorMessage(context: Context, code: Int, body: String): String {
        val json = parse(body)
        val detail = listOfNotNull(json?.optString("message")?.takeIf { it.isNotEmpty() }, fieldErrors(json))
            .joinToString(": ")
        val reason = when (code) {
            HTTP_UNAUTHORIZED -> context.getString(R.string.webhook_error_401)
            HTTP_FORBIDDEN -> context.getString(R.string.webhook_error_403)
            HTTP_NOT_FOUND -> context.getString(R.string.webhook_error_404)
            HTTP_TOO_LARGE -> context.getString(R.string.webhook_error_413)
            else -> context.getString(R.string.webhook_error_other, code)
        }
        return if (detail.isEmpty()) reason else "$reason ($detail)"
    }

    private fun fieldErrors(json: JSONObject?): String? {
        val errors: JSONArray = json?.optJSONArray("errors") ?: return null
        return (0 until errors.length()).mapNotNull { index ->
            val item = errors.optJSONObject(index) ?: return@mapNotNull null
            "${item.optString("path")} ${item.optString("message")}".trim()
        }.joinToString(", ").ifEmpty { null }
    }

    @Suppress("SwallowedException")
    private fun parse(body: String): JSONObject? = try {
        JSONObject(body)
    } catch (e: JSONException) {
        null
    }
}

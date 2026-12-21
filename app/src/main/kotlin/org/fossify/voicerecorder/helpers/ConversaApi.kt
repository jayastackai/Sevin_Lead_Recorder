package org.fossify.voicerecorder.helpers

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.extensions.config
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Reads a text field. A missing or null value gives "", where JSONObject.optString would give the text "null". */
fun JSONObject.stringOrEmpty(key: String): String = if (isNull(key)) "" else optString(key)

/** An error from the Audit AI platform. [message] is safe to show to the user. */
class ConversaException(val status: Int, val code: String, override val message: String) : Exception(message)

/** The signed-in user, as returned by the platform at login. */
data class ConversaUser(
    val id: Long,
    val name: String,
    val email: String,
    val role: String,
    val organization: String,
    val verticals: List<String> = emptyList(),
    val teamVertical: String = "",
    /** The agent's Unique ID in Conversa IQ, which the CRM webhook uses to match recordings to the agent. */
    val uniqueId: String = ""
) {
    /** The call type of the user's own team, or else the organisation's first one. */
    val callType get() = teamVertical.ifEmpty { verticals.firstOrNull().orEmpty() }

    val canSeeManagerDashboard get() = role.uppercase() in MANAGER_ROLES

    /** Agents see only their own dashboard and their own calls. */
    val isAgent get() = role.uppercase() == "AGENT"

    /** Admins and above see the whole organisation. They use the admin dashboard, which needs a call type. */
    val isOrganizationWide get() = role.uppercase() in ORGANIZATION_ROLES

    fun toJson(): String = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("email", email)
        .put("role", role)
        .put("organization", organization)
        .put("verticals", JSONArray(verticals))
        .put("teamVertical", teamVertical)
        .put("uniqueId", uniqueId)
        .toString()

    companion object {
        private val MANAGER_ROLES = setOf("MANAGER", "TEAM_LEADER", "ADMIN", "HEAD", "KAM", "SUPER_ADMIN")
        private val ORGANIZATION_ROLES = setOf("ADMIN", "HEAD", "KAM", "SUPER_ADMIN")

        fun parseVerticals(array: JSONArray?): List<String> =
            (0 until (array?.length() ?: 0)).mapNotNull { array?.optString(it)?.takeIf { value -> value.isNotEmpty() } }

        @Suppress("SwallowedException")
        fun fromJson(text: String): ConversaUser? = try {
            val json = JSONObject(text)
            ConversaUser(
                json.optLong("id"),
                json.optString("name"),
                json.optString("email"),
                json.optString("role"),
                json.optString("organization"),
                parseVerticals(json.optJSONArray("verticals")),
                json.optString("teamVertical"),
                json.optString("uniqueId")
            )
        } catch (e: JSONException) {
            null
        }
    }
}

/**
 * Client for the Audit AI platform API. The platform keeps the session in HttpOnly cookies and checks a
 * CSRF token on every non-GET request, so this keeps the cookies (encrypted) and echoes the CSRF cookie in the
 * X-CSRF-Token header. Passwords, cookies and tokens are never logged.
 */
@Suppress("TooManyFunctions")
object ConversaApi {
    /** The Audit AI server the app signs in to unless another address is saved in the login screen. */
    const val DEFAULT_ORIGIN = "https://food-number-renewal.ngrok-free.dev"
    private const val NGROK_HEADER = "ngrok-skip-browser-warning"
    private const val ACCESS_COOKIE = "accessToken"
    private const val REFRESH_COOKIE = "refreshToken"
    private const val CSRF_COOKIE = "csrfToken"
    private const val CONNECT_TIMEOUT_MS = 15000
    private const val READ_TIMEOUT_MS = 30000
    private const val HTTP_OK_MIN = 200
    private const val HTTP_OK_MAX = 299
    private const val HTTP_UNAUTHORIZED = 401
    private const val HTTP_TOO_MANY = 429
    private const val HTTP_SERVER_ERROR = 500
    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())

    private class Raw(val status: Int, val json: JSONObject?)

    /** The server address, without a trailing slash. */
    fun origin(context: Context): String = context.config.conversaOrigin.trimEnd('/')

    fun forgotPasswordUrl(context: Context) = origin(context) + "/forgot-password"

    fun audioUrl(context: Context, path: String) = origin(context) + path

    /**
     * Cleans a server address typed by the user: https only, no path. Returns null when it is not usable. A trailing
     * "/api" is accepted because that is how the API address is often written.
     */
    @Suppress("SwallowedException")
    fun normalizeOrigin(input: String): String? {
        val text = input.trim().trimEnd('/').removeSuffix("/api").trimEnd('/')
        val uri = try {
            java.net.URI(text)
        } catch (e: java.net.URISyntaxException) {
            return null
        }

        val valid = uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrEmpty() &&
            uri.rawPath.isNullOrEmpty() && uri.rawQuery == null
        return text.takeIf { valid }
    }

    /** Signs in and stores the session. The callback runs on the main thread. */
    fun login(
        context: Context,
        email: String,
        password: String,
        rememberMe: Boolean,
        callback: (Result<ConversaUser>) -> Unit
    ) {
        val appContext = context.applicationContext
        runAsync(callback) {
            appContext.config.clearSession()
            val body = JSONObject().put("email", email).put("password", password).put("rememberMe", rememberMe)
            val data = execute(appContext, "POST", "/auth/login", body, canRefresh = false)
                .optJSONObject("data")
            val json = data?.optJSONObject("user")
                ?: throw ConversaException(0, "BAD_RESPONSE", appContext.getString(R.string.conversa_error_generic))
            if (json.optBoolean("mustResetPassword")) {
                appContext.config.clearSession()
                throw ConversaException(0, "PASSWORD_RESET", appContext.getString(R.string.conversa_error_reset))
            }

            val user = ConversaUser(
                id = json.optLong("id"),
                name = json.optString("name"),
                email = json.optString("email"),
                role = json.optString("role"),
                organization = json.optJSONObject("client")?.optString("name").orEmpty(),
                verticals = ConversaUser.parseVerticals(json.optJSONObject("client")?.optJSONArray("verticals")),
                teamVertical = json.optJSONObject("team")?.stringOrEmpty("vertical").orEmpty(),
                uniqueId = json.stringOrEmpty("uniqueId").trim()
            )
            appContext.config.conversaUser = user.toJson()
            user
        }
    }

    /** Reads [path] with the stored session. Returns the `data` object. The callback runs on the main thread. */
    fun get(context: Context, path: String, query: Map<String, String>, callback: (Result<JSONObject>) -> Unit) {
        val appContext = context.applicationContext
        runAsync(callback) {
            val queryText = query.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
            val url = if (queryText.isEmpty()) path else "$path?$queryText"
            execute(appContext, "GET", url, null).optJSONObject("data") ?: JSONObject()
        }
    }

    /** Reloads the profile, which carries the organisation's call types, and saves it. */
    fun refreshProfile(context: Context, user: ConversaUser, callback: (Result<ConversaUser>) -> Unit) {
        get(context, "/auth/me", emptyMap()) { result ->
            callback(
                result.map { data ->
                    val verticals = ConversaUser.parseVerticals(data.optJSONObject("client")?.optJSONArray("verticals"))
                    val teamVertical = data.optJSONObject("team")?.stringOrEmpty("vertical").orEmpty()
                    val uniqueId = data.stringOrEmpty("uniqueId").trim().ifEmpty { user.uniqueId }
                    user.copy(verticals = verticals, teamVertical = teamVertical, uniqueId = uniqueId)
                        .also { context.config.conversaUser = it.toJson() }
                }
            )
        }
    }

    /** Older saved sign-ins do not have the agent's Unique ID yet, so it is fetched from the profile. */
    fun ensureUniqueId(context: Context) {
        val user = ConversaUser.fromJson(context.config.conversaUser) ?: return
        if (user.uniqueId.isEmpty()) {
            refreshProfile(context, user) { }
        }
    }

    /** Ends the session on the platform, best effort, and forgets it on this phone. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    fun logout(context: Context, done: () -> Unit) {
        val appContext = context.applicationContext
        ensureBackgroundThread {
            try {
                execute(appContext, "POST", "/auth/logout", null, canRefresh = false)
            } catch (e: Exception) {
                // the phone forgets the session either way
            }

            appContext.config.clearSession()
            mainHandler.post(done)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun <T> runAsync(callback: (Result<T>) -> Unit, work: () -> T) {
        ensureBackgroundThread {
            val result = try {
                Result.success(work())
            } catch (e: ConversaException) {
                Result.failure(e)
            } catch (e: Exception) {
                Result.failure(e)
            }
            mainHandler.post { callback(result) }
        }
    }

    /** Sends the request and, on an expired session, refreshes it once and tries again. */
    private fun execute(
        context: Context,
        method: String,
        path: String,
        body: JSONObject?,
        canRefresh: Boolean = true
    ): JSONObject {
        val sentAccess = cookie(context, ACCESS_COOKIE)
        val raw = sendOrFail(context, method, path, body)

        if (raw.status == HTTP_UNAUTHORIZED && canRefresh) {
            if (cookie(context, REFRESH_COOKIE) != null && refreshSession(context, sentAccess)) {
                return execute(context, method, path, body, canRefresh = false)
            }

            context.config.clearSession()
            throw ConversaException(
                HTTP_UNAUTHORIZED, "SESSION_EXPIRED", context.getString(R.string.conversa_error_session_expired)
            )
        }

        if (raw.status !in HTTP_OK_MIN..HTTP_OK_MAX) {
            throw errorFor(context, raw)
        }

        return raw.json ?: JSONObject()
    }

    private fun sendOrFail(context: Context, method: String, path: String, body: JSONObject?): Raw = try {
        send(context, method, path, body)
    } catch (e: IOException) {
        throw ConversaException(0, "NETWORK", context.getString(R.string.conversa_error_network)).apply {
            addSuppressed(e)
        }
    }

    /** Only one refresh runs at a time: the platform treats a replayed refresh token as theft. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun refreshSession(context: Context, sentAccess: String?): Boolean = synchronized(lock) {
        if (cookie(context, ACCESS_COOKIE) != sentAccess) {
            return true
        }

        try {
            send(context, "POST", "/auth/refresh", null).status in HTTP_OK_MIN..HTTP_OK_MAX
        } catch (e: Exception) {
            false
        }
    }

    private fun send(context: Context, method: String, path: String, body: JSONObject?): Raw {
        val isRead = method == "GET"
        if (!isRead && cookie(context, CSRF_COOKIE) == null) {
            fetchCsrf(context)
        }

        val connection = URL(origin(context) + "/api" + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/json")
            // an ngrok tunnel answers a browser warning page unless this header is present
            connection.setRequestProperty(NGROK_HEADER, "true")
            cookieHeader(context)?.let { connection.setRequestProperty("Cookie", it) }
            if (!isRead) {
                cookie(context, CSRF_COOKIE)?.let { connection.setRequestProperty("X-CSRF-Token", it) }
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                connection.outputStream.use { it.write((body ?: JSONObject()).toString().toByteArray()) }
            }

            val status = connection.responseCode
            storeCookies(context, connection)
            val stream = if (status in HTTP_OK_MIN..HTTP_OK_MAX) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            return Raw(status, parse(text))
        } finally {
            connection.disconnect()
        }
    }

    private fun fetchCsrf(context: Context) {
        val raw = send(context, "GET", "/auth/csrf-token", null)
        val token = raw.json?.optString("csrfToken").orEmpty()
        if (cookie(context, CSRF_COOKIE) == null && token.isNotEmpty()) {
            setCookie(context, CSRF_COOKIE, token)
        }
    }

    private fun errorFor(context: Context, raw: Raw): ConversaException {
        val code = raw.json?.optString("code").orEmpty()
        val serverMessage = raw.json?.optString("message").orEmpty()
        // status and error code only: never the body, cookies or tokens
        android.util.Log.w("ConversaApi", "Request failed: HTTP ${raw.status} ${code.ifEmpty { "-" }}")
        val message = when {
            raw.status == HTTP_TOO_MANY -> context.getString(R.string.conversa_error_rate_limited)
            raw.status >= HTTP_SERVER_ERROR || serverMessage.isEmpty() ->
                context.getString(R.string.conversa_error_generic)

            else -> serverMessage
        }
        return ConversaException(raw.status, code, message)
    }

    private fun cookie(context: Context, name: String): String? = synchronized(lock) { loadCookies(context)[name] }

    private fun cookieHeader(context: Context): String? = synchronized(lock) {
        loadCookies(context).entries.joinToString("; ") { "${it.key}=${it.value}" }.ifEmpty { null }
    }

    private fun setCookie(context: Context, name: String, value: String) = synchronized(lock) {
        val cookies = loadCookies(context)
        cookies[name] = value
        saveCookies(context, cookies)
    }

    /** Applies the Set-Cookie headers of a response. An empty value or a zero Max-Age removes the cookie. */
    private fun storeCookies(context: Context, connection: HttpURLConnection) {
        val headers = connection.headerFields.filterKeys { it.equals("Set-Cookie", ignoreCase = true) }.values.flatten()
        if (headers.isEmpty()) {
            return
        }

        synchronized(lock) {
            val cookies = loadCookies(context)
            for (header in headers) {
                val parts = header.split(";").map { it.trim() }
                val name = parts.first().substringBefore('=')
                val value = parts.first().substringAfter('=', "")
                val maxAge = parts.firstOrNull { it.startsWith("Max-Age=", ignoreCase = true) }
                    ?.substringAfter('=')?.toLongOrNull()
                if (value.isEmpty() || (maxAge != null && maxAge <= 0)) {
                    cookies.remove(name)
                } else {
                    cookies[name] = value
                }
            }

            saveCookies(context, cookies)
        }
    }

    private fun loadCookies(context: Context): MutableMap<String, String> {
        val map = LinkedHashMap<String, String>()
        val json = parse(context.config.conversaCookies) ?: return map
        json.keys().forEach { map[it] = json.optString(it) }
        return map
    }

    private fun saveCookies(context: Context, cookies: Map<String, String>) {
        context.config.conversaCookies = JSONObject(cookies).toString()
    }

    @Suppress("SwallowedException")
    private fun parse(text: String): JSONObject? = try {
        JSONObject(text)
    } catch (e: JSONException) {
        null
    }
}

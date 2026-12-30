package com.ayesha.geopresence.sheets

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

sealed interface SheetsReply {
    data class Ok(val sheetName: String) : SheetsReply

    /** [retry] = a temporary problem. [setup] = every upload will fail until the teacher fixes it. */
    data class Failed(val message: String, val retry: Boolean, val setup: Boolean) : SheetsReply
}

/** Talks to the teacher's own Apps Script Web App. */
object SheetsClient {

    private val webAppUrl =
        Regex("^https://script\\.google\\.com/(macros|a/macros/[^/]+|a/[^/]+/macros)/s/[A-Za-z0-9_-]+/exec$")

    /** Returns a message for the teacher when the address is wrong, or null when it looks right. */
    fun urlProblem(url: String): String? = when {
        webAppUrl.matches(url) -> null
        url.endsWith("/dev") -> "This is the test address. Copy the Web app URL that ends in /exec."
        else -> "This is not a Web app URL. It starts with https://script.google.com/ and ends in /exec."
    }

    suspend fun ping(config: SheetsConfig): SheetsReply =
        send(config, JSONObject().put("action", "ping"))

    suspend fun upsert(config: SheetsConfig, tab: String, rows: List<AttendanceRow>): SheetsReply =
        send(
            config,
            JSONObject()
                .put("action", "upsert")
                .put("tab", tab)
                .put("rows", AttendanceExport.toJson(rows))
        )

    private suspend fun send(config: SheetsConfig, body: JSONObject): SheetsReply {
        urlProblem(config.url)?.let { return SheetsReply.Failed(it, retry = false, setup = true) }
        body.put("token", config.token)
        return withContext(Dispatchers.IO) {
            try {
                post(config.url, body.toString().toByteArray(Charsets.UTF_8))
            } catch (e: IOException) {
                SheetsReply.Failed(
                    "No connection to Google. It will be sent when the internet is back.",
                    retry = true, setup = false
                )
            }
        }
    }

    private fun post(address: String, body: ByteArray): SheetsReply {
        var url = URL(address)
        // Google runs the script on the POST, then redirects to a second address that holds
        // the answer. That second address must be opened with GET.
        repeat(MAX_HOPS) { hop ->
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 15_000
                connection.readTimeout = 60_000
                if (hop == 0) {
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    connection.setFixedLengthStreamingMode(body.size)
                    connection.outputStream.use { it.write(body) }
                }
                val code = connection.responseCode
                if (code !in 300..399) return read(connection, code)

                val next = URL(url, connection.getHeaderField("Location") ?: return unexpected())
                if (next.host == "accounts.google.com") return noAccess()
                val google = next.host.endsWith(".google.com") ||
                        next.host.endsWith(".googleusercontent.com")
                if (next.protocol != "https" || !google) return unexpected()
                url = next
            } finally {
                connection.disconnect()
            }
        }
        return unexpected()
    }

    private fun read(connection: HttpURLConnection, code: Int): SheetsReply {
        if (code == 401 || code == 403) return noAccess()
        if (code == 404) {
            return SheetsReply.Failed(
                "The Web app was not found. Copy the URL again from Deploy > Manage deployments.",
                retry = false, setup = true
            )
        }
        if (code != 200) {
            return SheetsReply.Failed("Google answered with error $code.", retry = true, setup = false)
        }
        val text = connection.inputStream.bufferedReader().use { it.readText() }
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return unexpected()
        if (json.optBoolean("ok")) return SheetsReply.Ok(json.optString("sheetName"))

        val message = json.optString("message").ifBlank { "The script reported an error." }
        return when (json.optString("code")) {
            "BUSY", "SERVER_ERROR" -> SheetsReply.Failed(message, retry = true, setup = false)
            "BAD_TOKEN", "NOT_SET_UP" -> SheetsReply.Failed(message, retry = false, setup = true)
            else -> SheetsReply.Failed(message, retry = false, setup = false)
        }
    }

    private fun noAccess() = SheetsReply.Failed(
        "Google refused access. In Deploy > Manage deployments set \"Who has access\" to Anyone.",
        retry = false, setup = true
    )

    private fun unexpected() = SheetsReply.Failed(
        "Google sent a web page instead of an answer. Check that the whole script was pasted, " +
                "then deploy a new version.",
        retry = false, setup = true
    )

    private const val MAX_HOPS = 5
}
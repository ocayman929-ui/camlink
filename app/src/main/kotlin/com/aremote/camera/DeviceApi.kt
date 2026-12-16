package com.aremote.camera

import org.json.JSONObject
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

data class DeviceCredentials(
    val deviceId: String,
    val deviceSecret: String,
    val serverUrl: String
)

data class CameraRequest(
    val id: String,
    val status: String,
    val displayName: String,
    val email: String,
    val createdAt: String,
    val expiresAt: String
)

data class CameraSignal(
    val id: String,
    val senderKind: String,
    val signalType: String,
    val payload: JSONObject
)

/**
 * Small HTTPS client for the A-REMOTE device API.
 * The device secret is sent only as a bearer token over TLS.
 */
class DeviceApi(
    serverUrl: String,
    private val deviceId: String? = null,
    private val deviceSecret: String? = null
) {
    private val baseUrl = serverUrl.trimEnd('/')

    init {
        require(baseUrl.startsWith("https://")) { "A secure HTTPS server URL is required." }
    }

    fun exchangeHandoff(handoffCode: String): DeviceCredentials {
        val response = request(
            path = "/_api/pairing/exchange",
            method = "POST",
            body = superJsonEnvelope(JSONObject().put("handoffCode", handoffCode)),
            includeDeviceAuth = false
        )
        val id = response.optString("deviceId")
        val secret = response.optString("deviceSecret")
        require(id.isNotBlank() && secret.length >= 32) { "The server returned incomplete device credentials." }
        return DeviceCredentials(id, secret, baseUrl)
    }

    fun getInbox(): List<CameraRequest> {
        val response = request(
            path = "/_api/device-sessions/inbox",
            method = "GET",
            includeDeviceAuth = true
        )
        val sessions = response.optJSONArray("sessions") ?: return emptyList()
        return buildList {
            for (index in 0 until sessions.length()) {
                val item = sessions.optJSONObject(index) ?: continue
                add(
                    CameraRequest(
                        id = item.optString("id"),
                        status = item.optString("status"),
                        displayName = item.optString("displayName", "Account owner"),
                        email = item.optString("email"),
                        createdAt = item.optString("createdAt"),
                        expiresAt = item.optString("expiresAt")
                    )
                )
            }
        }
    }

    fun respondToRequest(sessionId: String, decision: String) {
        require(decision == "accept" || decision == "reject")
        request(
            path = "/_api/device-sessions/respond",
            method = "POST",
            body = superJsonEnvelope(JSONObject().put("sessionId", sessionId).put("decision", decision)),
            includeDeviceAuth = true
        )
    }

    fun activateSession(sessionId: String) {
        request(
            path = "/_api/device-sessions/activate",
            method = "POST",
            body = superJsonEnvelope(JSONObject().put("sessionId", sessionId).put("localStartConfirmed", true)),
            includeDeviceAuth = true
        )
    }

    fun endSession(sessionId: String) {
        request(
            path = "/_api/device-sessions/finish",
            method = "POST",
            body = superJsonEnvelope(JSONObject().put("sessionId", sessionId)),
            includeDeviceAuth = true
        )
    }

    fun getSignals(sessionId: String): List<CameraSignal> {
        val response = request(
            path = "/_api/camera-sessions/signals?sessionId=" + java.net.URLEncoder.encode(sessionId, "UTF-8"),
            method = "GET",
            includeDeviceAuth = true
        )
        val signals = response.optJSONArray("signals") ?: return emptyList()
        return buildList {
            for (index in 0 until signals.length()) {
                val item = signals.optJSONObject(index) ?: continue
                add(
                    CameraSignal(
                        id = item.optString("id"),
                        senderKind = item.optString("senderKind"),
                        signalType = item.optString("signalType"),
                        payload = item.optJSONObject("payload") ?: JSONObject()
                    )
                )
            }
        }
    }

    fun sendSignal(sessionId: String, signalType: String, payload: JSONObject) {
        request(
            path = "/_api/camera-sessions/signal",
            method = "POST",
            body = superJsonEnvelope(
                JSONObject()
                    .put("sessionId", sessionId)
                    .put("signalType", signalType)
                    .put("payload", payload)
            ),
            includeDeviceAuth = true
        )
    }

    private fun request(
        path: String,
        method: String,
        body: String? = null,
        includeDeviceAuth: Boolean
    ): JSONObject {
        val connection = (URL(baseUrl + path).openConnection() as? HttpsURLConnection)
            ?: throw IOException("The server URL must use HTTPS.")
        try {
            connection.requestMethod = method
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Cache-Control", "no-store")
            if (includeDeviceAuth) {
                val id = deviceId ?: throw IOException("Device is not paired.")
                val secret = deviceSecret ?: throw IOException("Device is not paired.")
                connection.setRequestProperty("x-device-id", id)
                connection.setRequestProperty("Authorization", "Bearer $secret")
            }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { stream ->
                    stream.write(body.toByteArray(Charsets.UTF_8))
                }
            }

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val root = try { JSONObject(responseText) } catch (_: Exception) {
                throw IOException("The server returned an unreadable response (HTTP $status).")
            }
            val payload = root.optJSONObject("json") ?: root
            if (status !in 200..299) {
                throw IOException(payload.optString("error").ifBlank { "Server request failed (HTTP $status)." })
            }
            return payload
        } finally {
            connection.disconnect()
        }
    }

    private fun superJsonEnvelope(json: JSONObject): String =
        JSONObject().put("json", json).toString()
}

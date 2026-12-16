package com.aremote.camera

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class CameraRequest(
    val sessionId: String,
    val status: String,
    val ownerName: String,
    val ownerEmail: String
)

data class RemoteSignal(
    val id: String,
    val senderKind: String,
    val signalType: String,
    val payload: JSONObject
)

class DeviceApi {
    fun exchangeHandoff(serverUrl: String, handoffCode: String): DeviceCredentials {
        val base = normalizeServerUrl(serverUrl)
        val body = superJson(JSONObject().put("handoffCode", handoffCode.trim().lowercase()))
        val result = request("POST", base, "/_api/pairing/exchange", body)
        return DeviceCredentials(
            serverUrl = base,
            deviceId = result.getString("deviceId"),
            deviceSecret = result.getString("deviceSecret")
        )
    }

    fun getInbox(credentials: DeviceCredentials): List<CameraRequest> {
        val result = request("GET", credentials.serverUrl, "/_api/device-sessions/inbox", null, credentials)
        val array = result.optJSONArray("sessions") ?: JSONArray()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            CameraRequest(
                sessionId = item.optString("id"),
                status = item.optString("status"),
                ownerName = item.optString("displayName", "A-REMOTE owner"),
                ownerEmail = item.optString("email", "")
            )
        }.filter { it.sessionId.isNotBlank() }
    }

    fun respond(credentials: DeviceCredentials, sessionId: String, decision: String) {
        val body = superJson(JSONObject().put("sessionId", sessionId).put("decision", decision))
        request("POST", credentials.serverUrl, "/_api/device-sessions/respond", body, credentials)
    }

    fun activate(credentials: DeviceCredentials, sessionId: String) {
        val body = superJson(JSONObject().put("sessionId", sessionId).put("localStartConfirmed", true))
        request("POST", credentials.serverUrl, "/_api/device-sessions/activate", body, credentials)
    }

    fun finish(credentials: DeviceCredentials, sessionId: String) {
        val body = superJson(JSONObject().put("sessionId", sessionId))
        request("POST", credentials.serverUrl, "/_api/device-sessions/finish", body, credentials)
    }

    fun sendSignal(credentials: DeviceCredentials, sessionId: String, signalType: String, payload: JSONObject) {
        val body = superJson(
            JSONObject()
                .put("sessionId", sessionId)
                .put("signalType", signalType)
                .put("payload", payload)
        )
        request("POST", credentials.serverUrl, "/_api/camera-sessions/signal", body, credentials)
    }

    fun getSignals(credentials: DeviceCredentials, sessionId: String): List<RemoteSignal> {
        val encodedId = URLEncoder.encode(sessionId, "UTF-8")
        val result = request(
            "GET", credentials.serverUrl,
            "/_api/camera-sessions/signals?sessionId=$encodedId",
            null, credentials
        )
        val array = result.optJSONArray("signals") ?: JSONArray()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            RemoteSignal(
                id = item.optString("id"),
                senderKind = item.optString("senderKind"),
                signalType = item.optString("signalType"),
                payload = item.optJSONObject("payload") ?: JSONObject()
            )
        }
    }

    private fun superJson(value: JSONObject): JSONObject = JSONObject().put("json", value)

    private fun request(
        method: String,
        baseUrl: String,
        path: String,
        body: JSONObject? = null,
        credentials: DeviceCredentials? = null
    ): JSONObject {
        val connection = (URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-store")
            if (credentials != null) {
                setRequestProperty("X-Device-ID", credentials.deviceId)
                setRequestProperty("Authorization", "Bearer ${credentials.deviceSecret}")
            }
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }

        try {
            if (body != null) {
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val parsedRoot = if (responseText.isBlank()) JSONObject() else JSONObject(responseText)
            val parsed = parsedRoot.optJSONObject("json") ?: parsedRoot
            if (status !in 200..299) {
                throw IOException(parsed.optString("error", "A-REMOTE server returned HTTP $status"))
            }
            return parsed
        } finally {
            connection.disconnect()
        }
    }

    private fun normalizeServerUrl(value: String): String {
        val normalized = value.trim().trimEnd('/')
        val url = URL(normalized)
        require(url.protocol == "https") { "A-REMOTE server must use HTTPS" }
        require(url.host.isNotBlank()) { "Enter the published A-REMOTE server URL" }
        return "${url.protocol}://${url.authority}"
    }
}

package com.aremote.camera

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : Activity() {
    private lateinit var previewView: PreviewView
    private lateinit var serverUrlInput: EditText
    private lateinit var handoffCodeInput: EditText
    private lateinit var statusText: TextView
    private lateinit var requestList: LinearLayout
    private lateinit var securePreferences: SecurePreferences

    private var cameraService: CameraSessionService? = null
    private var isBound = false
    private var pendingStartSessionId: String? = null
    private var activeSessionId: String? = null

    private val networkExecutor = Executors.newSingleThreadExecutor()
    private val isPolling = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pollTask = object : Runnable {
        override fun run() {
            refreshInbox()
            mainHandler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val localBinder = binder as? CameraSessionService.LocalBinder ?: return
            cameraService = localBinder.service()
            cameraService?.setPreviewSurfaceProvider(previewView.surfaceProvider)
            if (cameraService?.isCameraRunning() == true) {
                statusText.text = "CAMERA ACTIVE · VISIBLE FOREGROUND SERVICE"
                statusText.setTextColor(Color.rgb(66, 201, 148))
            } else {
                statusText.text = "CAMERA OFF · LOCAL START REQUIRED"
                statusText.setTextColor(Color.rgb(145, 164, 187))
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            cameraService = null
            isBound = false
            statusText.text = "CAMERA SERVICE DISCONNECTED"
            statusText.setTextColor(Color.rgb(241, 109, 120))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        securePreferences = SecurePreferences(this)
        activeSessionId = securePreferences.readActiveSessionId()
        buildScreen()
    }

    override fun onResume() {
        super.onResume()
        mainHandler.removeCallbacks(pollTask)
        mainHandler.post(pollTask)
        // Binding alone never starts capture. It only reconnects the UI to an
        // already-running foreground service, if one exists.
        if (activeSessionId != null && !isBound) {
            isBound = bindService(
                Intent(this, CameraSessionService::class.java),
                serviceConnection,
                Context.BIND_AUTO_CREATE
            )
        }
    }

    override fun onPause() {
        mainHandler.removeCallbacks(pollTask)
        super.onPause()
    }

    private fun buildScreen() {
        window.statusBarColor = Color.rgb(9, 17, 31)
        window.navigationBarColor = Color.rgb(9, 17, 31)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.rgb(9, 17, 31))
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(24), dp(22), dp(32))
        }

        root.addView(text("A-REMOTE", 13, Color.rgb(72, 199, 219), true))
        root.addView(text("Camera device", 30, Color.WHITE, true).apply {
            setPadding(0, dp(8), 0, dp(5))
        })
        root.addView(text(
            "Your phone receives a viewing request, asks for your approval, and only starts the camera after you tap Start.",
            14,
            Color.rgb(145, 164, 187),
            false
        ))

        root.addView(sectionTitle("01  DEVICE PAIRING"))
        root.addView(text(
            "After approving the phone in the web dashboard, enter the server URL and one-time setup code shown there. The code expires after five minutes and can only be used once.",
            12,
            Color.rgb(145, 164, 187),
            false
        ).apply { setPadding(0, 0, 0, dp(10)) })

        serverUrlInput = input("https://your-aremote-server.example")
        root.addView(serverUrlInput, matchWidthWrap())

        handoffCodeInput = input("16-character one-time setup code").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        root.addView(handoffCodeInput, matchWidthWrap())
        root.addView(actionButton("Connect this phone securely") { exchangePairingCode() })

        root.addView(sectionTitle("02  CAMERA REQUESTS"))
        root.addView(text(
            "Requests are checked while this app is open. Accepting a request does not start the camera; you must press Start on this phone.",
            12,
            Color.rgb(145, 164, 187),
            false
        ).apply { setPadding(0, 0, 0, dp(10)) })
        requestList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Color.rgb(17, 29, 46), Color.rgb(40, 58, 80))
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        root.addView(requestList, matchWidthWrap())

        root.addView(sectionTitle("03  LOCAL CAMERA"))
        statusText = text("CAMERA OFF · NO CAPTURE", 11, Color.rgb(145, 164, 187), true).apply {
            setPadding(0, dp(4), 0, dp(12))
        }
        root.addView(statusText)

        previewView = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            background = rounded(Color.rgb(17, 29, 46), Color.rgb(40, 58, 80))
        }
        root.addView(previewView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(230)
        ))

        root.addView(actionButton("Stop active camera session", destructive = true) {
            activeSessionId?.let(::endLocalSession) ?: stopCameraLocally()
        })

        root.addView(sectionTitle("PRIVACY GUARANTEES"))
        root.addView(text(
            "• No camera auto-start on login, link opening or app launch\n" +
            "• Camera permission is requested before capture\n" +
            "• A visible Android foreground-service notification stays active\n" +
            "• Stop is available in the app and from the notification\n" +
            "• The camera does not start merely because a remote request arrives",
            12,
            Color.rgb(172, 190, 208),
            false
        ).apply {
            background = rounded(Color.rgb(17, 29, 46), Color.rgb(40, 58, 80))
            setPadding(dp(14), dp(14), dp(14), dp(14))
        })

        scroll.addView(root)
        setContentView(scroll)
        renderRequests(emptyList())
    }

    private fun exchangePairingCode() {
        val serverUrl = serverUrlInput.text?.toString()?.trim().orEmpty()
        val handoffCode = handoffCodeInput.text?.toString()?.trim()?.lowercase().orEmpty()
        if (!serverUrl.startsWith("https://") || !handoffCode.matches(Regex("^[a-f0-9]{16}$"))) {
            showStatus("Enter a valid HTTPS server URL and the 16-character code.", error = true)
            return
        }
        showStatus("Connecting device securely…")
        networkExecutor.execute {
            try {
                val credentials = DeviceApi(serverUrl).exchangeHandoff(handoffCode)
                val stored = JSONObject()
                    .put("deviceId", credentials.deviceId)
                    .put("deviceSecret", credentials.deviceSecret)
                    .put("serverUrl", credentials.serverUrl)
                securePreferences.saveCredentials(stored.toString())
                runOnUiThread {
                    handoffCodeInput.setText("")
                    showStatus("PHONE PAIRED · DEVICE SECRET STORED ENCRYPTED")
                    refreshInbox()
                }
            } catch (error: Exception) {
                runOnUiThread {
                    showStatus(error.message ?: "Unable to complete pairing.", error = true)
                }
            }
        }
    }

    private fun refreshInbox() {
        if (!isPolling.compareAndSet(false, true)) return
        val api = currentDeviceApi()
        if (api == null) {
            isPolling.set(false)
            renderRequests(emptyList())
            return
        }
        networkExecutor.execute {
            try {
                val sessions = api.getInbox()
                runOnUiThread { renderRequests(sessions) }
            } catch (error: Exception) {
                runOnUiThread {
                    requestList.removeAllViews()
                    requestList.addView(text(
                        error.message ?: "Unable to check camera requests",
                        11,
                        Color.rgb(241, 109, 120),
                        false
                    ))
                }
            } finally {
                isPolling.set(false)
            }
        }
    }

    private fun renderRequests(sessions: List<CameraRequest>) {
        requestList.removeAllViews()
        if (currentDeviceApi() == null) {
            requestList.addView(text("This phone is not paired yet.", 11, Color.rgb(145, 164, 187), false))
            return
        }
        if (sessions.isEmpty()) {
            requestList.addView(text("No pending camera requests.", 11, Color.rgb(145, 164, 187), false))
            return
        }

        sessions.forEach { session ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(Color.rgb(11, 24, 41), Color.rgb(40, 58, 80))
                setPadding(dp(12), dp(12), dp(12), dp(12))
            }
            val requester = session.displayName.ifBlank { session.email.ifBlank { "Your account controller" } }
            card.addView(text(requester, 13, Color.WHITE, true))
            card.addView(text("Request status: ${session.status}", 10, Color.rgb(145, 164, 187), false).apply {
                setPadding(0, dp(4), 0, dp(8))
            })

            when (session.status) {
                "requested" -> {
                    val buttons = horizontalButtons()
                    buttons.addView(actionButton("Accept") { respond(session.id, "accept") }, weightedButtonParams())
                    buttons.addView(actionButton("Decline", destructive = true) { respond(session.id, "reject") }, weightedButtonParams())
                    card.addView(buttons)
                }
                "accepted" -> {
                    card.addView(text("Accepted. Camera is still off.", 11, Color.rgb(233, 180, 93), false))
                    card.addView(actionButton("Start camera on this phone") { requestCameraAndStart(session.id) })
                }
                "active" -> {
                    val localRunning = cameraService?.isCameraRunning() == true && activeSessionId == session.id
                    card.addView(text(
                        if (localRunning) "Camera is running with a visible system notification."
                        else "The session is marked active. Camera capture will not auto-start after an app restart.",
                        11,
                        if (localRunning) Color.rgb(66, 201, 148) else Color.rgb(233, 180, 93),
                        false
                    ))
                    card.addView(actionButton("End this session", destructive = true) { endLocalSession(session.id) })
                }
            }
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            if (requestList.childCount > 0) params.topMargin = dp(9)
            requestList.addView(card, params)
        }
    }

    private fun respond(sessionId: String, decision: String) {
        val api = currentDeviceApi() ?: return showStatus("Pair this phone first.", error = true)
        showStatus(if (decision == "accept") "Accepting request…" else "Declining request…")
        networkExecutor.execute {
            try {
                api.respondToRequest(sessionId, decision)
                runOnUiThread {
                    showStatus(if (decision == "accept") "REQUEST ACCEPTED · CAMERA REMAINS OFF" else "REQUEST DECLINED")
                    refreshInbox()
                }
            } catch (error: Exception) {
                runOnUiThread { showStatus(error.message ?: "Unable to respond to request.", error = true) }
            }
        }
    }

    private fun requestCameraAndStart(sessionId: String) {
        pendingStartSessionId = sessionId
        val permissions = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), REQUEST_CAMERA)
            return
        }
        activateAndStartCamera(sessionId)
    }

    private fun activateAndStartCamera(sessionId: String) {
        val api = currentDeviceApi() ?: return showStatus("Pair this phone first.", error = true)
        showStatus("Starting approved session…")
        networkExecutor.execute {
            try {
                api.activateSession(sessionId)
                securePreferences.saveActiveSessionId(sessionId)
                runOnUiThread {
                    activeSessionId = sessionId
                    startCameraService(sessionId)
                    showStatus("CAMERA ACTIVE · VISIBLE FOREGROUND SERVICE")
                    refreshInbox()
                }
            } catch (error: Exception) {
                runOnUiThread {
                    showStatus(error.message ?: "Unable to start this camera session.", error = true)
                }
            }
        }
    }

    private fun endLocalSession(sessionId: String) {
        val intent = Intent(this, CameraSessionService::class.java)
            .setAction(CameraSessionService.ACTION_STOP)
            .putExtra(CameraSessionService.EXTRA_SESSION_ID, sessionId)
        startService(intent)
        securePreferences.saveActiveSessionId(null)
        activeSessionId = null
        showStatus("CAMERA STOPPED · ENDING SESSION")
        refreshInbox()
    }

    private fun stopCameraLocally() {
        startService(Intent(this, CameraSessionService::class.java).setAction(CameraSessionService.ACTION_STOP))
        statusText.text = "CAMERA OFF · NO CAPTURE"
        statusText.setTextColor(Color.rgb(145, 164, 187))
    }

    private fun startCameraService(sessionId: String) {
        val intent = Intent(this, CameraSessionService::class.java)
            .setAction(CameraSessionService.ACTION_START)
            .putExtra(CameraSessionService.EXTRA_SESSION_ID, sessionId)
        ContextCompat.startForegroundService(this, intent)
        if (!isBound) {
            isBound = bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        }
    }

    private fun currentDeviceApi(): DeviceApi? {
        val raw = securePreferences.readCredentials() ?: return null
        return try {
            val json = JSONObject(raw)
            DeviceApi(
                json.getString("serverUrl"),
                json.getString("deviceId"),
                json.getString("deviceSecret")
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun showStatus(message: String, error: Boolean = false) {
        statusText.text = message
        statusText.setTextColor(if (error) Color.rgb(241, 109, 120) else Color.rgb(145, 164, 187))
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CAMERA) {
            val cameraGranted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
            val notificationsGranted = Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            val sessionId = pendingStartSessionId
            pendingStartSessionId = null
            if (cameraGranted && notificationsGranted && sessionId != null) {
                activateAndStartCamera(sessionId)
            } else {
                showStatus("CAMERA REMAINS OFF · CAMERA AND NOTIFICATION PERMISSIONS ARE REQUIRED", error = true)
            }
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(pollTask)
        if (isBound) {
            unbindService(serviceConnection)
            isBound = false
        }
        networkExecutor.shutdown()
        super.onDestroy()
    }

    private fun sectionTitle(value: String) = text(value, 10, Color.rgb(72, 199, 219), true).apply {
        setPadding(0, dp(25), 0, dp(10))
    }

    private fun input(hintText: String) = EditText(this).apply {
        hint = hintText
        setHintTextColor(Color.rgb(115, 135, 156))
        setTextColor(Color.WHITE)
        textSize = 12f
        isSingleLine = true
        background = rounded(Color.rgb(17, 29, 46), Color.rgb(40, 58, 80))
        setPadding(dp(13), dp(12), dp(13), dp(12))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(48)
        ).apply { bottomMargin = dp(9) }
    }

    private fun horizontalButtons() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun weightedButtonParams() = LinearLayout.LayoutParams(0, dp(46), 1f).apply {
        marginEnd = dp(6)
    }

    private fun actionButton(
        label: String,
        destructive: Boolean = false,
        action: () -> Unit
    ): Button {
        return Button(this).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            setTextColor(if (destructive) Color.WHITE else Color.rgb(6, 21, 29))
            background = rounded(
                if (destructive) Color.rgb(116, 43, 54) else Color.rgb(72, 199, 219),
                if (destructive) Color.rgb(145, 65, 77) else Color.rgb(72, 199, 219)
            )
            setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48)
            ).apply { topMargin = dp(8) }
        }
    }

    private fun text(value: String, size: Int, color: Int, bold: Boolean) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setLineSpacing(dp(3).toFloat(), 1f)
    }

    private fun rounded(fillColor: Int, strokeColor: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(fillColor)
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), strokeColor)
        }

    private fun matchWidthWrap() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQUEST_CAMERA = 4102
        private const val POLL_INTERVAL_MS = 6_000L
    }
}

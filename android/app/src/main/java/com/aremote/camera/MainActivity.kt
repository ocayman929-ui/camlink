package com.aremote.camera

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {
    private val api = DeviceApi()
    private lateinit var serverInput: EditText
    private lateinit var codeInput: EditText
    private lateinit var statusText: TextView
    private lateinit var requestsContainer: LinearLayout
    private var pendingStartSessionId: String? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
            val sessionId = pendingStartSessionId
            pendingStartSessionId = null
            val cameraGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            val notificationsGranted = Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (sessionId != null && cameraGranted && notificationsGranted) {
                startCameraService(sessionId)
            } else if (sessionId != null) {
                showStatus("Camera and notification permissions are required before a session can start.")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        applyEnrollmentLink(intent)
        showPairedState()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyEnrollmentLink(intent)
    }

    private fun buildScreen() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.rgb(9, 17, 31))
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(32))
            setBackgroundColor(Color.rgb(9, 17, 31))
        }
        scroll.addView(root)
        setContentView(scroll)

        root.addView(label("A-REMOTE", 26f, Color.rgb(233, 241, 251), true))
        root.addView(label("CAMERA DEVICE · PRIVATE ENROLLMENT", 11f, Color.rgb(72, 199, 219), true), margin(top = 7, bottom = 18))
        root.addView(label(
            "This phone only opens its camera after you approve a viewing request and press Start Camera.",
            14f,
            Color.rgb(156, 176, 198)
        ), margin(bottom = 22))

        root.addView(label("A-REMOTE SERVER URL", 11f, Color.rgb(145, 164, 187), true))
        serverInput = field("https://your-a-remote-app.floot.app").also { root.addView(it, margin(top = 7, bottom = 16)) }

        root.addView(label("ONE-TIME SETUP CODE", 11f, Color.rgb(145, 164, 187), true))
        codeInput = field("Paste the 16-character code").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        root.addView(codeInput, margin(top = 7, bottom = 10))
        root.addView(actionButton("Finish secure pairing") { pairDevice() }, margin(bottom = 20))

        statusText = label("Camera is off. Pair this phone to continue.", 13f, Color.rgb(180, 204, 222))
        root.addView(statusText, margin(bottom = 22))

        root.addView(label("VIEWING REQUESTS", 11f, Color.rgb(72, 199, 219), true), margin(bottom = 8))
        root.addView(actionButton("Check for requests") { refreshRequests() }, margin(bottom = 12))
        requestsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(requestsContainer)

        root.addView(label(
            "Privacy: camera permission is requested by Android. While a session is active, Android shows its camera indicator and A-REMOTE keeps a persistent Stop notification.",
            11f,
            Color.rgb(119, 144, 168)
        ), margin(top = 28))
    }

    private fun applyEnrollmentLink(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme != "aremote" || uri.host != "enroll") return
        uri.getQueryParameter("server")?.let { serverInput.setText(it) }
        uri.getQueryParameter("code")?.let { codeInput.setText(it) }
        showStatus("Enrollment code received. Review the server address, then press Finish secure pairing.")
    }

    private fun showPairedState() {
        val credentials = SecureDeviceStore.load(this)
        if (credentials == null) {
            showStatus("Not paired. Open the A-REMOTE invitation link or enter the setup code above.")
        } else {
            serverInput.setText(credentials.serverUrl)
            codeInput.setText("")
            showStatus("Paired device ID: ${credentials.deviceId}\nCamera is OFF until a viewing request is accepted and started here.")
        }
    }

    private fun pairDevice() {
        val server = serverInput.text.toString().trim()
        val code = codeInput.text.toString().trim()
        if (server.isBlank() || code.length != 16) {
            showStatus("Enter the A-REMOTE HTTPS server URL and the 16-character one-time code.")
            return
        }
        setBusy(true, "Exchanging one-time enrollment code…")
        lifecycleScope.launch {
            try {
                val credentials = withContext(Dispatchers.IO) { api.exchangeHandoff(server, code) }
                SecureDeviceStore.save(this@MainActivity, credentials)
                codeInput.setText("")
                showStatus("This phone is paired. Its camera remains OFF.")
                refreshRequests()
            } catch (error: Exception) {
                showStatus(error.message ?: "Pairing failed. The code may have expired or already been used.")
            } finally {
                setBusy(false)
            }
        }
    }

    private fun refreshRequests() {
        val credentials = SecureDeviceStore.load(this)
        if (credentials == null) {
            showStatus("Pair this phone before checking requests.")
            return
        }
        setBusy(true, "Checking for camera requests…")
        lifecycleScope.launch {
            try {
                val requests = withContext(Dispatchers.IO) { api.getInbox(credentials) }
                renderRequests(credentials, requests)
                showStatus(if (requests.isEmpty()) {
                    "No pending camera requests. Camera is OFF."
                } else {
                    "Found ${requests.size} request(s). Choose Accept or Decline on this phone."
                })
            } catch (error: Exception) {
                showStatus(error.message ?: "Unable to load camera requests.")
            } finally {
                setBusy(false)
            }
        }
    }

    private fun renderRequests(credentials: DeviceCredentials, requests: List<CameraRequest>) {
        requestsContainer.removeAllViews()
        if (requests.isEmpty()) {
            requestsContainer.addView(label("No requests waiting.", 12f, Color.rgb(145, 164, 187)))
            return
        }
        requests.forEach { request ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(14), dp(14), dp(14))
                setBackgroundColor(Color.rgb(20, 34, 56))
            }
            card.addView(label("Request from ${request.ownerName}", 14f, Color.rgb(233, 241, 251), true))
            if (request.ownerEmail.isNotBlank()) {
                card.addView(label(request.ownerEmail, 11f, Color.rgb(145, 164, 187)), margin(top = 4))
            }
            card.addView(label("Status: ${request.status}", 11f, Color.rgb(72, 199, 219)), margin(top = 8, bottom = 8))
            when (request.status) {
                "requested" -> {
                    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    row.addView(actionButton("Accept") { respond(credentials, request, "accept") }, weighted())
                    row.addView(actionButton("Decline") { respond(credentials, request, "reject") }, weighted(start = 8))
                    card.addView(row)
                }
                "accepted" -> {
                    card.addView(actionButton("Start Camera") { requestCameraPermissionAndStart(request.sessionId) })
                }
                "active" -> {
                    card.addView(label("Camera is currently active. Stop it from the A-REMOTE notification.", 12f, Color.rgb(66, 201, 148)))
                }
            }
            requestsContainer.addView(card, margin(bottom = 10))
        }
    }

    private fun respond(credentials: DeviceCredentials, request: CameraRequest, decision: String) {
        setBusy(true, if (decision == "accept") "Accepting request…" else "Declining request…")
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { api.respond(credentials, request.sessionId, decision) }
                refreshRequests()
            } catch (error: Exception) {
                showStatus(error.message ?: "Could not update request.")
            } finally {
                setBusy(false)
            }
        }
    }

    private fun requestCameraPermissionAndStart(sessionId: String) {
        val required = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) required.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = required.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            pendingStartSessionId = sessionId
            permissionLauncher.launch(missing.toTypedArray())
        } else {
            startCameraService(sessionId)
        }
    }

    private fun startCameraService(sessionId: String) {
        val intent = Intent(this, CameraStreamingService::class.java).apply {
            action = CameraStreamingService.ACTION_START
            putExtra(CameraStreamingService.EXTRA_SESSION_ID, sessionId)
        }
        ContextCompat.startForegroundService(this, intent)
        showStatus("Starting camera session. Android will show a persistent Stop notification.")
    }

    private fun setBusy(busy: Boolean, message: String? = null) {
        if (message != null) showStatus(message)
    }

    private fun showStatus(message: String) {
        if (::statusText.isInitialized) statusText.text = message
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    private fun field(hintText: String): EditText = EditText(this).apply {
        hint = hintText
        textSize = 14f
        setTextColor(Color.rgb(233, 241, 251))
        setHintTextColor(Color.rgb(105, 126, 148))
        setSingleLine(true)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        setBackgroundColor(Color.rgb(20, 34, 56))
    }

    private fun actionButton(title: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = title
            isAllCaps = false
            textSize = 13f
            setTextColor(Color.rgb(7, 21, 29))
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(72, 199, 219))
            setOnClickListener { onClick() }
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun margin(top: Int = 0, bottom: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(top)
            bottomMargin = dp(bottom)
        }

    private fun weighted(start: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            if (start > 0) marginStart = dp(start)
        }
}

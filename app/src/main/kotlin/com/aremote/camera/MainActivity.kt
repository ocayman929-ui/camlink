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
import android.os.IBinder
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var previewView: PreviewView
    private lateinit var credentialInput: EditText
    private lateinit var statusText: TextView
    private lateinit var securePreferences: SecurePreferences
    private var cameraService: CameraSessionService? = null
    private var isBound = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val localBinder = binder as? CameraSessionService.LocalBinder ?: return
            cameraService = localBinder.service()
            cameraService?.setPreviewSurfaceProvider(previewView.surfaceProvider)
            statusText.text = "CAMERA ACTIVE · LOCAL PREVIEW"
            statusText.setTextColor(Color.rgb(66, 201, 148))
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            cameraService = null
            statusText.text = "CAMERA STOPPED"
            statusText.setTextColor(Color.rgb(145, 164, 187))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        securePreferences = SecurePreferences(this)
        buildScreen()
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
            "This phone only shares its camera after you approve and start a session here.",
            14,
            Color.rgb(145, 164, 187),
            false
        ))

        root.addView(sectionTitle("01  DEVICE PAIRING"))
        root.addView(text(
            "Paste the one-time setup credentials copied from the A-REMOTE pairing page. They are encrypted with Android Keystore before being stored.",
            12,
            Color.rgb(145, 164, 187),
            false
        ).apply { setPadding(0, 0, 0, dp(10)) })

        credentialInput = EditText(this).apply {
            hint = "Paste deviceId, deviceSecret and serverUrl JSON"
            setHintTextColor(Color.rgb(115, 135, 156))
            setTextColor(Color.WHITE)
            textSize = 12f
            gravity = Gravity.TOP
            minLines = 4
            maxLines = 7
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            background = rounded(Color.rgb(17, 29, 46), Color.rgb(40, 58, 80))
            setPadding(dp(13), dp(12), dp(13), dp(12))
        }
        root.addView(credentialInput, matchWidthWrap())
        root.addView(actionButton("Save encrypted pairing credentials") { saveCredentials() })

        root.addView(sectionTitle("02  CAMERA CONTROL"))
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

        root.addView(actionButton("Start camera (visible on this phone)") {
            requestCameraAndStart()
        })
        root.addView(actionButton("Stop camera", destructive = true) { stopCamera() })

        root.addView(sectionTitle("PRIVACY GUARANTEES"))
        root.addView(text(
            "• No camera auto-start on login or link opening\n" +
            "• Android camera permission is required\n" +
            "• Persistent system notification while active\n" +
            "• Stop action is available here and in the notification\n" +
            "• Remote streaming is not enabled in this build yet",
            12,
            Color.rgb(172, 190, 208),
            false
        ).apply {
            background = rounded(Color.rgb(17, 29, 46), Color.rgb(40, 58, 80))
            setPadding(dp(14), dp(14), dp(14), dp(14))
        })

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun saveCredentials() {
        val raw = credentialInput.text?.toString()?.trim().orEmpty()
        try {
            val json = JSONObject(raw)
            val deviceId = json.optString("deviceId")
            val deviceSecret = json.optString("deviceSecret")
            val serverUrl = json.optString("serverUrl")
            require(deviceId.isNotBlank() && deviceSecret.length >= 32 && serverUrl.startsWith("https://")) {
                "The pairing JSON is missing required fields."
            }
            securePreferences.saveCredentials(json.toString())
            credentialInput.setText("")
            statusText.text = "PAIRING CREDENTIALS SAVED ENCRYPTED"
            statusText.setTextColor(Color.rgb(66, 201, 148))
        } catch (error: Exception) {
            statusText.text = error.message ?: "Invalid pairing credential JSON"
            statusText.setTextColor(Color.rgb(241, 109, 120))
        }
    }

    private fun requestCameraAndStart() {
        val permissions = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), REQUEST_CAMERA)
            return
        }
        startCameraService()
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
            if (cameraGranted) startCameraService()
            else {
                statusText.text = "CAMERA PERMISSION DENIED · CAMERA REMAINS OFF"
                statusText.setTextColor(Color.rgb(241, 109, 120))
            }
        }
    }

    private fun startCameraService() {
        val intent = Intent(this, CameraSessionService::class.java)
            .setAction(CameraSessionService.ACTION_START)
        ContextCompat.startForegroundService(this, intent)
        if (!isBound) {
            isBound = bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        }
    }

    private fun stopCamera() {
        cameraService?.let { /* the service also exposes the notification Stop action */ }
        stopService(Intent(this, CameraSessionService::class.java).setAction(CameraSessionService.ACTION_STOP))
        if (isBound) {
            unbindService(serviceConnection)
            isBound = false
        }
        cameraService = null
        statusText.text = "CAMERA OFF · NO CAPTURE"
        statusText.setTextColor(Color.rgb(145, 164, 187))
    }

    override fun onDestroy() {
        if (isBound) {
            unbindService(serviceConnection)
            isBound = false
        }
        super.onDestroy()
    }

    private fun sectionTitle(value: String) = text(value, 10, Color.rgb(72, 199, 219), true).apply {
        setPadding(0, dp(25), 0, dp(10))
    }

    private fun actionButton(label: String, destructive: Boolean = false, action: () -> Unit): Button {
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
                dp(50)
            ).apply { topMargin = dp(10) }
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
    }
}

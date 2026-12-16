package com.aremote.camera

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import org.json.JSONObject

/**
 * Owns the camera only after the camera-phone owner has accepted a request and
 * tapped Start in MainActivity. The foreground notification always exposes Stop.
 */
class CameraSessionService : LifecycleService() {
    private val localBinder = LocalBinder()
    private var cameraProvider: ProcessCameraProvider? = null
    private var previewUseCase: Preview? = null
    private var requestedSurfaceProvider: Preview.SurfaceProvider? = null
    private var activeSessionId: String? = null
    @Volatile private var cameraRunning = false

    inner class LocalBinder : Binder() {
        fun service(): CameraSessionService = this@CameraSessionService
    }

    override fun onBind(intent: Intent): IBinder {
        super.onBind(intent)
        return localBinder
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> {
                intent.getStringExtra(EXTRA_SESSION_ID)?.let { activeSessionId = it }
                stopCamera()
                endRemoteSession()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                activeSessionId = intent.getStringExtra(EXTRA_SESSION_ID)
                startForegroundCompat()
                bindCameraUseCases()
            }
        }
        return START_NOT_STICKY
    }

    fun isCameraRunning(): Boolean = cameraRunning

    fun setPreviewSurfaceProvider(surfaceProvider: Preview.SurfaceProvider) {
        requestedSurfaceProvider = surfaceProvider
        previewUseCase?.setSurfaceProvider(surfaceProvider)
    }

    private fun startForegroundCompat() {
        createNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun bindCameraUseCases() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                cameraProvider = provider
                val preview = Preview.Builder().build().also { useCase ->
                    requestedSurfaceProvider?.let(useCase::setSurfaceProvider)
                }
                previewUseCase = preview
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview)
                cameraRunning = true
            } catch (_: Exception) {
                cameraRunning = false
                endRemoteSession()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun stopCamera() {
        cameraProvider?.unbindAll()
        previewUseCase = null
        cameraRunning = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun endRemoteSession() {
        val sessionId = activeSessionId ?: return
        activeSessionId = null
        SecurePreferences(this).saveActiveSessionId(null)
        Thread {
            try {
                val raw = SecurePreferences(this).readCredentials() ?: return@Thread
                val json = JSONObject(raw)
                DeviceApi(
                    json.getString("serverUrl"),
                    json.getString("deviceId"),
                    json.getString("deviceSecret")
                ).endSession(sessionId)
            } catch (_: Exception) {
                // The backend expires abandoned sessions; never keep camera capture running locally.
            }
        }.start()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "A-REMOTE camera session",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Visible notice while this phone's camera is active"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, CameraSessionService::class.java)
                .setAction(ACTION_STOP)
                .putExtra(EXTRA_SESSION_ID, activeSessionId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("A-REMOTE camera is active")
            .setContentText("Camera use is visible. Tap Stop to end it.")
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setContentIntent(openApp)
            .addAction(android.R.drawable.ic_media_pause, "Stop camera", stopIntent)
            .build()
    }

    override fun onDestroy() {
        cameraProvider?.unbindAll()
        cameraRunning = false
        endRemoteSession()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.aremote.camera.action.START"
        const val ACTION_STOP = "com.aremote.camera.action.STOP"
        const val EXTRA_SESSION_ID = "com.aremote.camera.extra.SESSION_ID"
        private const val CHANNEL_ID = "aremote_camera_session"
        private const val NOTIFICATION_ID = 4201
    }
}

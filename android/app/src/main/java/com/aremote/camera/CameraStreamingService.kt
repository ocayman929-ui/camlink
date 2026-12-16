package com.aremote.camera

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CameraStreamingService : LifecycleService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val api = DeviceApi()
    private var credentials: DeviceCredentials? = null
    private var currentSessionId: String? = null
    private var frameSource: CameraXFrameSource? = null
    private var webRtc: WebRtcSession? = null
    private var starting = false
    private var stopping = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_START -> beginSession(intent.getStringExtra(EXTRA_SESSION_ID).orEmpty())
            ACTION_STOP -> stopSession()
        }
        return START_NOT_STICKY
    }

    private fun beginSession(sessionId: String) {
        if (starting || currentSessionId != null || sessionId.isBlank()) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            stopSelf()
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            stopSelf()
            return
        }

        val stored = SecureDeviceStore.load(this)
        if (stored == null) {
            stopSelf()
            return
        }

        starting = true
        stopping = false
        credentials = stored
        currentSessionId = sessionId
        startVisibleForegroundNotification()

        val connection = WebRtcSession(this, api, stored, sessionId) {
            stopSession()
        }
        webRtc = connection

        val source = CameraXFrameSource(this, this, connection.capturerObserver)
        frameSource = source
        source.start { error ->
            if (error != null) {
                stopSession()
            } else {
                serviceScope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            api.activate(stored, sessionId)
                        }
                        connection.start()
                        starting = false
                    } catch (_: Exception) {
                        stopSession()
                    }
                }
            }
        }
    }

    private fun stopSession() {
        if (stopping) return
        stopping = true
        val stored = credentials
        val sessionId = currentSessionId
        serviceScope.launch {
            if (stored != null && !sessionId.isNullOrBlank()) {
                withContext(Dispatchers.IO) {
                    runCatching { api.finish(stored, sessionId) }
                }
            }
            releaseCameraAndPeer()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun releaseCameraAndPeer() {
        runCatching { frameSource?.stop() }
        frameSource = null
        runCatching { webRtc?.close() }
        webRtc = null
        credentials = null
        currentSessionId = null
        starting = false
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "A-REMOTE camera session",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Visible status while this phone's camera is active"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun startVisibleForegroundNotification() {
        val stopIntent = Intent(this, CameraStreamingService::class.java).apply { action = ACTION_STOP }
        val stopPendingIntent = PendingIntent.getService(
            this,
            NOTIFICATION_ID,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle("A-REMOTE camera is active")
            .setContentText("Live camera access is running. Tap Stop to end it.")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(android.R.drawable.ic_media_pause, "Stop camera", stopPendingIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        releaseCameraAndPeer()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.aremote.camera.action.START"
        const val ACTION_STOP = "com.aremote.camera.action.STOP"
        const val EXTRA_SESSION_ID = "session_id"
        private const val CHANNEL_ID = "a_remote_camera_active"
        private const val NOTIFICATION_ID = 7412
    }
}

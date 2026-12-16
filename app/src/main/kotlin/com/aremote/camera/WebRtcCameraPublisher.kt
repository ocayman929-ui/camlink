package com.aremote.camera

import android.content.Context
import androidx.camera.core.ImageProxy
import org.json.JSONObject
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.JavaI420Buffer
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SessionDescription
import org.webrtc.VideoFrame
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Publishes CameraX YUV frames into a WebRTC video track and polls the signed
 * device signal inbox for the controller's SDP offer and ICE candidates.
 */
class WebRtcCameraPublisher(
    context: Context,
    private val api: DeviceApi,
    private val sessionId: String,
    private val onControllerEndedSession: () -> Unit
) {
    private val appContext = context.applicationContext
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private val pendingCandidates = mutableListOf<IceCandidate>()
    private val closed = AtomicBoolean(false)
    private val eglBase: EglBase
    private val factory: PeerConnectionFactory
    private val videoSource: VideoSource
    private val videoTrack: VideoTrack
    @Volatile private var peerConnection: PeerConnection? = null
    @Volatile private var remoteDescriptionSet = false

    init {
        initializeWebRtc(appContext)
        eglBase = EglBase.create()
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .createPeerConnectionFactory()
        videoSource = factory.createVideoSource(false)
        videoSource.adaptOutputFormat(640, 480, 15)
        videoSource.capturerObserver.onCapturerStarted(true)
        videoTrack = factory.createVideoTrack("aremote-camera-video", videoSource)
        videoTrack.setEnabled(true)
    }

    fun start() {
        scheduler.scheduleWithFixedDelay(
            { pollSignalsSafely() },
            0,
            SIGNAL_POLL_INTERVAL_MS,
            TimeUnit.MILLISECONDS
        )
    }

    /** Called by CameraX ImageAnalysis. The image is copied before it is closed. */
    fun onImage(image: ImageProxy) {
        if (closed.get() || image.format != android.graphics.ImageFormat.YUV_420_888) return
        val width = image.width - (image.width % 2)
        val height = image.height - (image.height % 2)
        if (width <= 0 || height <= 0) return

        val buffer = try {
            JavaI420Buffer.allocate(width, height)
        } catch (_: Exception) {
            return
        }

        try {
            val planes = image.planes
            copyPlane(planes[0].buffer, planes[0].rowStride, planes[0].pixelStride, buffer.dataY, buffer.strideY, width, height)
            copyPlane(planes[1].buffer, planes[1].rowStride, planes[1].pixelStride, buffer.dataU, buffer.strideU, width / 2, height / 2)
            copyPlane(planes[2].buffer, planes[2].rowStride, planes[2].pixelStride, buffer.dataV, buffer.strideV, width / 2, height / 2)

            val frame = VideoFrame(buffer, image.imageInfo.rotationDegrees, image.imageInfo.timestamp)
            videoSource.capturerObserver.onFrameCaptured(frame)
            frame.release()
        } catch (_: Exception) {
            buffer.release()
        }
    }

    private fun copyPlane(
        source: ByteBuffer,
        sourceRowStride: Int,
        sourcePixelStride: Int,
        destination: ByteBuffer,
        destinationStride: Int,
        width: Int,
        height: Int
    ) {
        val src = source.duplicate()
        val base = src.position()
        for (row in 0 until height) {
            val sourceRow = base + row * sourceRowStride
            val destinationRow = row * destinationStride
            for (column in 0 until width) {
                destination.put(destinationRow + column, src.get(sourceRow + column * sourcePixelStride))
            }
        }
    }

    private var lastHeartbeatAt = System.currentTimeMillis()
    private var pollCount = 0

    private fun pollSignalsSafely() {
        if (closed.get()) return
        try {
            // Refresh the camera session lease periodically while the foreground
            // camera service is alive. Missing/ended sessions close the local camera.
            pollCount += 1
            if (pollCount % 4 == 0) {
                val stillActive = api.getInbox().any { it.id == sessionId && it.status == "active" }
                lastHeartbeatAt = System.currentTimeMillis()
                if (!stillActive) {
                    onControllerEndedSession()
                    stop()
                    return
                }
            }
            api.getSignals(sessionId).forEach(::processSignal)
        } catch (_: Exception) {
            // A temporary network failure is tolerated briefly, but capture fails
            // closed after 60 seconds without a successful session heartbeat.
            if (System.currentTimeMillis() - lastHeartbeatAt > MAX_HEARTBEAT_AGE_MS) {
                onControllerEndedSession()
                stop()
            }
        }
    }

    private fun processSignal(signal: CameraSignal) {
        when (signal.signalType) {
            "offer" -> {
                val sdp = signal.payload.optString("sdp")
                if (sdp.isNotBlank()) receiveOffer(sdp)
            }
            "ice-candidate" -> {
                val candidateJson = signal.payload.optJSONObject("candidate") ?: return
                val candidate = IceCandidate(
                    candidateJson.optString("sdpMid"),
                    candidateJson.optInt("sdpMLineIndex"),
                    candidateJson.optString("candidate")
                )
                synchronized(pendingCandidates) {
                    val pc = peerConnection
                    if (pc != null && remoteDescriptionSet) {
                        pc.addIceCandidate(candidate)
                    } else {
                        pendingCandidates.add(candidate)
                    }
                }
            }
            "close" -> {
                val reason = signal.payload.optString("reason")
                closePeerConnection()
                if (reason == "controller-ended") onControllerEndedSession()
            }
        }
    }

    private fun receiveOffer(sdp: String) {
        val pc = ensurePeerConnection()
        remoteDescriptionSet = false
        val offer = SessionDescription(SessionDescription.Type.OFFER, sdp)
        pc.setRemoteDescription(object : SdpObserverAdapter() {
            override fun onSetSuccess() {
                remoteDescriptionSet = true
                synchronized(pendingCandidates) {
                    pendingCandidates.toList().forEach { pc.addIceCandidate(it) }
                    pendingCandidates.clear()
                }
                pc.createAnswer(object : SdpObserverAdapter() {
                    override fun onCreateSuccess(answer: SessionDescription) {
                        pc.setLocalDescription(object : SdpObserverAdapter() {
                            override fun onSetSuccess() {
                                sendSignalSafely(
                                    "answer",
                                    JSONObject().put("type", "answer").put("sdp", answer.description)
                                )
                            }
                        }, answer)
                    }
                }, MediaConstraints())
            }
        }, offer)
    }

    private fun ensurePeerConnection(): PeerConnection {
        peerConnection?.let { return it }
        val iceServer = PeerConnection.IceServer.builder(STUN_SERVER).createIceServer()
        val config = PeerConnection.RTCConfiguration(listOf(iceServer)).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }
        val observer = object : PeerConnection.Observer {
            override fun onSignalingChange(newState: PeerConnection.SignalingState) = Unit
            override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState) = Unit
            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState) = Unit
            override fun onIceCandidate(candidate: IceCandidate) {
                val candidateJson = JSONObject()
                    .put("candidate", candidate.sdp)
                    .put("sdpMid", candidate.sdpMid)
                    .put("sdpMLineIndex", candidate.sdpMLineIndex)
                sendSignalSafely("ice-candidate", JSONObject().put("candidate", candidateJson))
            }
            override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) = Unit
            override fun onAddStream(stream: org.webrtc.MediaStream) = Unit
            override fun onRemoveStream(stream: org.webrtc.MediaStream) = Unit
            override fun onDataChannel(dataChannel: org.webrtc.DataChannel) = Unit
            override fun onRenegotiationNeeded() = Unit
            override fun onAddTrack(receiver: RtpReceiver, mediaStreams: Array<org.webrtc.MediaStream>) = Unit
        }
        val pc = factory.createPeerConnection(config, observer)
            ?: throw IllegalStateException("Could not create WebRTC peer connection")
        pc.addTrack(videoTrack, listOf("aremote-camera"))
        peerConnection = pc
        return pc
    }

    private fun sendSignalSafely(signalType: String, payload: JSONObject) {
        if (closed.get()) return
        scheduler.execute {
            try {
                api.sendSignal(sessionId, signalType, payload)
            } catch (_: Exception) {
                // The controller UI reports connection failure if signaling cannot complete.
            }
        }
    }

    private fun closePeerConnection() {
        val old = peerConnection
        peerConnection = null
        remoteDescriptionSet = false
        synchronized(pendingCandidates) { pendingCandidates.clear() }
        old?.close()
        old?.dispose()
    }

    fun stop() {
        if (!closed.compareAndSet(false, true)) return
        scheduler.shutdownNow()
        closePeerConnection()
        videoTrack.setEnabled(false)
        videoTrack.dispose()
        videoSource.capturerObserver.onCapturerStopped()
        videoSource.dispose()
        factory.dispose()
        eglBase.release()
    }

    private abstract class SdpObserverAdapter : org.webrtc.SdpObserver {
        override fun onCreateSuccess(description: SessionDescription) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String) = Unit
        override fun onSetFailure(error: String) = Unit
    }

    companion object {
        private const val STUN_SERVER = "stun:stun.l.google.com:19302"
        private const val SIGNAL_POLL_INTERVAL_MS = 1_500L
        private const val MAX_HEARTBEAT_AGE_MS = 60_000L
        private val initLock = Any()
        @Volatile private var isInitialized = false

        private fun initializeWebRtc(context: Context) {
            if (isInitialized) return
            synchronized(initLock) {
                if (isInitialized) return
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(context)
                        .createInitializationOptions()
                )
                isInitialized = true
            }
        }
    }
}

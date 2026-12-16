package com.aremote.camera

import android.content.Context
import org.json.JSONObject
import org.webrtc.CameraVideoCapturer
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class WebRtcSession(
    context: Context,
    private val api: DeviceApi,
    private val credentials: DeviceCredentials,
    private val sessionId: String,
    private val onRemoteClose: () -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val eglBase: EglBase = EglBase.create()
    private val factory: PeerConnectionFactory
    private val videoSource: VideoSource
    private val videoTrack: VideoTrack
    private val peer: PeerConnection?
    private val pendingIce = mutableListOf<IceCandidate>()
    private var remoteDescriptionReady = false
    private var polling = false

    val capturerObserver get() = videoSource.capturerObserver

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                .createInitializationOptions()
        )
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .createPeerConnectionFactory()
        videoSource = factory.createVideoSource(false)
        videoTrack = factory.createVideoTrack("a-remote-camera-track", videoSource)

        val iceServers = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer()
        )
        val configuration = PeerConnection.RTCConfiguration(iceServers)
        peer = factory.createPeerConnection(configuration, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
            override fun onIceCandidate(candidate: IceCandidate) {
                val payload = JSONObject()
                    .put("candidate", candidate.sdp)
                    .put("sdpMid", candidate.sdpMid)
                    .put("sdpMLineIndex", candidate.sdpMLineIndex)
                scope.launch { runCatching { api.sendSignal(credentials, sessionId, "ice-candidate", payload) } }
            }
            override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) = Unit
            override fun onAddStream(stream: org.webrtc.MediaStream) = Unit
            override fun onRemoveStream(stream: org.webrtc.MediaStream) = Unit
            override fun onDataChannel(channel: org.webrtc.DataChannel) = Unit
            override fun onRenegotiationNeeded() = Unit
            override fun onAddTrack(receiver: org.webrtc.RtpReceiver, streams: Array<org.webrtc.MediaStream>) = Unit
        })
        peer?.addTrack(videoTrack, listOf("a-remote-camera"))
    }

    fun start() {
        if (polling) return
        polling = true
        // floot-polling-ok: the native peer polls only during a user-approved active WebRTC session to exchange SDP/ICE; no idle polling runs.
        scope.launch {
            while (isActive && polling) {
                try {
                    val signals = withContext(Dispatchers.IO) {
                        api.getSignals(credentials, sessionId)
                    }
                    for (signal in signals) {
                        when (signal.signalType) {
                            "offer" -> handleOffer(signal.payload.optString("sdp"))
                            "ice-candidate" -> handleIceCandidate(signal.payload)
                            "close" -> {
                                onRemoteClose()
                                return@launch
                            }
                        }
                    }
                    delay(900)
                } catch (_: Exception) {
                    delay(1_800)
                }
            }
        }
    }

    private fun handleOffer(sdp: String) {
        val connection = peer ?: return
        if (sdp.isBlank()) return
        connection.setRemoteDescription(object : SdpObserver {
            override fun onCreateSuccess(description: SessionDescription) = Unit
            override fun onSetSuccess() {
                remoteDescriptionReady = true
                synchronized(pendingIce) {
                    pendingIce.forEach { connection.addIceCandidate(it) }
                    pendingIce.clear()
                }
                createAnswer(connection)
            }
            override fun onCreateFailure(error: String) = Unit
            override fun onSetFailure(error: String) = Unit
        }, SessionDescription(SessionDescription.Type.OFFER, sdp))
    }

    private fun createAnswer(connection: PeerConnection) {
        connection.createAnswer(object : SdpObserver {
            override fun onCreateSuccess(answer: SessionDescription) {
                connection.setLocalDescription(object : SdpObserver {
                    override fun onCreateSuccess(description: SessionDescription) = Unit
                    override fun onSetSuccess() {
                        scope.launch {
                            runCatching {
                                api.sendSignal(
                                    credentials,
                                    sessionId,
                                    "answer",
                                    JSONObject().put("type", answer.type.canonicalForm()).put("sdp", answer.description)
                                )
                            }
                        }
                    }
                    override fun onCreateFailure(error: String) = Unit
                    override fun onSetFailure(error: String) = Unit
                }, answer)
            }
            override fun onSetSuccess() = Unit
            override fun onCreateFailure(error: String) = Unit
            override fun onSetFailure(error: String) = Unit
        }, MediaConstraints())
    }

    private fun handleIceCandidate(payload: JSONObject) {
        val candidateText = payload.optString("candidate")
        if (candidateText.isBlank()) return
        val candidate = IceCandidate(
            payload.optString("sdpMid", "0"),
            payload.optInt("sdpMLineIndex", 0),
            candidateText
        )
        val connection = peer ?: return
        if (remoteDescriptionReady) {
            connection.addIceCandidate(candidate)
        } else {
            synchronized(pendingIce) { pendingIce.add(candidate) }
        }
    }

    fun close() {
        polling = false
        scope.cancel()
        runCatching { peer?.close() }
        runCatching { videoTrack.dispose() }
        runCatching { videoSource.dispose() }
        runCatching { factory.dispose() }
        runCatching { eglBase.release() }
    }
}

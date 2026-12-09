package com.setucare.app.webrtc

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.os.Build
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import com.setucare.app.config.AppConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.math.min
import kotlin.math.roundToInt

enum class SessionRole {
    HELPER,
    PARENT
}

sealed interface WebRtcSessionState {
    data object Idle : WebRtcSessionState
    data object Negotiating : WebRtcSessionState
    data object Connected : WebRtcSessionState
    data object Reconnecting : WebRtcSessionState
    data object Closed : WebRtcSessionState
    data class Failed(val reason: String) : WebRtcSessionState
}

data class RemoteTapEvent(
    val x: Float,
    val y: Float,
    val timestampMs: Long = System.currentTimeMillis()
)

data class RemoteSwipeEvent(
    val direction: SwipeDirection,
    val x: Float,
    val y: Float,
    val timestampMs: Long = System.currentTimeMillis()
)

interface WebRtcSignalingCallbacks {
    fun onLocalOfferCreated(sdp: String)
    fun onLocalAnswerCreated(sdp: String)
    fun onLocalIceCandidate(sdpMid: String?, sdpMLineIndex: Int, candidate: String)
    fun onIceRestartRequested() = Unit
}

/**
 * Merged WebRTC Engine for both Parent Mode (screen capture + 2-way voice + gesture receiver)
 * and Helper Mode (remote screen renderer + 2-way voice + gesture sender).
 */
class WebRtcManager(
    context: Context,
    private val role: SessionRole,
    private val callbacks: WebRtcSignalingCallbacks
) {
    private val appContext: Context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val iceMutex = Mutex()
    private val negotiationMutex = Mutex()
    private val pendingRemoteCandidates = mutableListOf<IceCandidate>()
    private val isDisposed = AtomicBoolean(false)
    private var iceRestartJob: Job? = null

    private val eglBase: EglBase = EglBase.create()
    val eglBaseContext: EglBase.Context
        get() = eglBase.eglBaseContext

    private val audioRoutingController = AudioRoutingController(appContext)
    private val peerConnectionFactory: PeerConnectionFactory
    private var peerConnection: PeerConnection? = null
    private var gestureDataChannel: DataChannel? = null

    private var localAudioSource: AudioSource? = null
    private var localAudioTrack: AudioTrack? = null

    private var screenCapturer: ScreenCapturerAndroid? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var localVideoSource: VideoSource? = null
    private var localVideoTrack: VideoTrack? = null

    private val _sessionState = MutableStateFlow<WebRtcSessionState>(WebRtcSessionState.Idle)
    val sessionState: StateFlow<WebRtcSessionState> = _sessionState.asStateFlow()

    private val _remoteVideoTrack = MutableStateFlow<VideoTrack?>(null)
    val remoteVideoTrack: StateFlow<VideoTrack?> = _remoteVideoTrack.asStateFlow()

    private val _isPrivacyPaused = MutableStateFlow(false)
    val isPrivacyPaused: StateFlow<Boolean> = _isPrivacyPaused.asStateFlow()

    private val _isMicMuted = MutableStateFlow(false)
    val isMicMuted: StateFlow<Boolean> = _isMicMuted.asStateFlow()

    private val _isSpeakerOn = MutableStateFlow(role == SessionRole.PARENT)
    val isSpeakerOn: StateFlow<Boolean> = _isSpeakerOn.asStateFlow()

    private val _remoteTapEvents = MutableSharedFlow<RemoteTapEvent>(
        replay = 0,
        extraBufferCapacity = 32
    )
    val remoteTapEvents: SharedFlow<RemoteTapEvent> = _remoteTapEvents.asSharedFlow()

    private val _remoteSwipeEvents = MutableSharedFlow<RemoteSwipeEvent>(
        replay = 0,
        extraBufferCapacity = 32
    )
    val remoteSwipeEvents: SharedFlow<RemoteSwipeEvent> = _remoteSwipeEvents.asSharedFlow()

    init {
        ensureFactoryInitialized(appContext)

        val audioDeviceModule = JavaAudioDeviceModule.builder(appContext)
            .setUseHardwareAcousticEchoCanceler(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            .setUseHardwareNoiseSuppressor(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            .createAudioDeviceModule()

        val encoderFactory = DefaultVideoEncoderFactory(
            eglBase.eglBaseContext,
            true,
            true
        )
        val decoderFactory = DefaultVideoDecoderFactory(eglBase.eglBaseContext)

        peerConnectionFactory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(audioDeviceModule)
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()

        audioDeviceModule.release()
    }

    /**
     * Initializes voice audio routing, PeerConnection, and local audio track.
     * For Helper role, also creates the ordered reliable DataChannel ("gestures")
     * and adds a receive-only video transceiver so the SDP offer negotiates incoming video.
     */
    fun initializePeerConnection() {
        if (isDisposed.get() || peerConnection != null) return

        val defaultSpeaker = role == SessionRole.PARENT
        audioRoutingController.start(defaultSpeakerOn = defaultSpeaker)
        _isSpeakerOn.value = defaultSpeaker

        val rtcConfig = PeerConnection.RTCConfiguration(AppConfig.ICE_SERVERS).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }

        val pc = peerConnectionFactory.createPeerConnection(rtcConfig, peerConnectionObserver)
        if (pc == null) {
            _sessionState.value = WebRtcSessionState.Failed("Failed to create WebRTC PeerConnection.")
            return
        }
        peerConnection = pc

        attachLocalAudioTrack(pc)

        if (role == SessionRole.HELPER) {
            pc.addTransceiver(
                MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,
                RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)
            )
            val init = DataChannel.Init().apply {
                ordered = true
            }
            val channel = pc.createDataChannel(AppConfig.GESTURE_DATA_CHANNEL_LABEL, init)
            bindDataChannel(channel)
        } else {
            // If Parent already started screen capture before PeerConnection existed, attach track now
            localVideoTrack?.let { videoTrack ->
                pc.addTrack(videoTrack, listOf(LOCAL_STREAM_ID))
            }
        }
    }

    /**
     * Starts Parent screen capture immediately inside the Android 14/15/16 foreground window.
     * Scales device dimensions to stay <= 720x1280 while preserving exact screen aspect ratio.
     */
    fun startParentScreenCapture(
        mediaProjectionResultData: Intent,
        mediaProjectionCallback: MediaProjection.Callback
    ) {
        if (isDisposed.get() || role != SessionRole.PARENT) return
        if (screenCapturer != null) return

        val (captureWidth, captureHeight) = computeScaledCaptureDimensions()
        val textureHelper = SurfaceTextureHelper.create("ScreenCaptureThread", eglBase.eglBaseContext)
        surfaceTextureHelper = textureHelper

        val videoSource = peerConnectionFactory.createVideoSource(true)
        localVideoSource = videoSource

        val capturer = ScreenCapturerAndroid(mediaProjectionResultData, mediaProjectionCallback)
        screenCapturer = capturer
        capturer.initialize(textureHelper, appContext, videoSource.capturerObserver)
        capturer.startCapture(captureWidth, captureHeight, AppConfig.CAPTURE_FPS)

        val videoTrack = peerConnectionFactory.createVideoTrack(LOCAL_VIDEO_TRACK_ID, videoSource)
        videoTrack.setEnabled(!_isPrivacyPaused.value)
        localVideoTrack = videoTrack

        peerConnection?.addTrack(videoTrack, listOf(LOCAL_STREAM_ID))
    }

    /**
     * Helper creates an SDP Offer and emits it to SignalingClient via [callbacks].
     */
    fun createAndSendOffer() {
        if (isDisposed.get()) return
        val pc = peerConnection ?: return
        _sessionState.value = WebRtcSessionState.Negotiating

        scope.launch {
            negotiationMutex.withLock {
                if (isDisposed.get()) return@withLock
                val constraints = MediaConstraints().apply {
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
                }
                val offer = pc.awaitCreateOffer(constraints)
                if (isDisposed.get()) return@withLock
                if (offer == null) {
                    _sessionState.value = WebRtcSessionState.Failed("Could not create WebRTC offer.")
                    return@withLock
                }
                val setOk = pc.awaitSetLocalDescription(offer)
                if (isDisposed.get()) return@withLock
                if (!setOk) {
                    _sessionState.value = WebRtcSessionState.Failed("Could not apply local offer.")
                    return@withLock
                }
                callbacks.onLocalOfferCreated(offer.description)
            }
        }
    }

    /**
     * Triggers an ICE restart offer from Helper when network switching breaks ICE.
     */
    fun restartIce() {
        if (isDisposed.get() || role != SessionRole.HELPER) return
        val pc = peerConnection ?: return

        scope.launch {
            negotiationMutex.withLock {
                if (isDisposed.get()) return@withLock
                if (pc.signalingState() != PeerConnection.SignalingState.STABLE) {
                    Log.w(TAG, "Skipping ICE restart; signalingState=${pc.signalingState()}")
                    return@withLock
                }
                _sessionState.value = WebRtcSessionState.Reconnecting
                val constraints = MediaConstraints().apply {
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
                }
                val offer = pc.awaitCreateOffer(constraints) ?: return@withLock
                if (isDisposed.get()) return@withLock
                if (!pc.awaitSetLocalDescription(offer)) return@withLock
                if (isDisposed.get()) return@withLock
                callbacks.onLocalOfferCreated(offer.description)
            }
        }
    }

    /**
     * Parent handles Helper's SDP Offer (initial or ICE-restart), flushes buffered ICE
     * candidates, creates and sends SDP Answer.
     */
    fun handleRemoteOffer(sdp: String) {
        if (isDisposed.get()) return
        val pc = peerConnection ?: return
        if (_sessionState.value !is WebRtcSessionState.Reconnecting) {
            _sessionState.value = WebRtcSessionState.Negotiating
        }

        scope.launch {
            negotiationMutex.withLock {
                if (isDisposed.get()) return@withLock
                val remoteDesc = SessionDescription(SessionDescription.Type.OFFER, sdp)
                val setRemoteOk = pc.awaitSetRemoteDescription(remoteDesc)
                if (isDisposed.get()) return@withLock
                if (!setRemoteOk) {
                    _sessionState.value = WebRtcSessionState.Failed("Could not accept incoming offer.")
                    return@withLock
                }
                flushBufferedIceCandidates(pc)

                val constraints = MediaConstraints().apply {
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
                }
                val answer = pc.awaitCreateAnswer(constraints)
                if (isDisposed.get()) return@withLock
                if (answer == null) {
                    _sessionState.value = WebRtcSessionState.Failed("Could not create WebRTC answer.")
                    return@withLock
                }
                val setLocalOk = pc.awaitSetLocalDescription(answer)
                if (isDisposed.get()) return@withLock
                if (!setLocalOk) {
                    _sessionState.value = WebRtcSessionState.Failed("Could not apply local answer.")
                    return@withLock
                }
                callbacks.onLocalAnswerCreated(answer.description)
            }
        }
    }

    /**
     * Helper handles Parent's SDP Answer and flushes buffered ICE candidates.
     */
    fun handleRemoteAnswer(sdp: String) {
        if (isDisposed.get()) return
        val pc = peerConnection ?: return

        scope.launch {
            negotiationMutex.withLock {
                if (isDisposed.get()) return@withLock
                val remoteDesc = SessionDescription(SessionDescription.Type.ANSWER, sdp)
                val ok = pc.awaitSetRemoteDescription(remoteDesc)
                if (isDisposed.get()) return@withLock
                if (!ok) {
                    _sessionState.value = WebRtcSessionState.Failed("Could not accept remote answer.")
                    return@withLock
                }
                flushBufferedIceCandidates(pc)
            }
        }
    }

    /**
     * Adds an incoming ICE candidate immediately if remoteDescription is ready,
     * otherwise buffers it safely under [iceMutex] until setRemoteDescription succeeds.
     */
    fun addRemoteIceCandidate(sdpMid: String?, sdpMLineIndex: Int, candidateStr: String) {
        if (isDisposed.get()) return
        val candidate = IceCandidate(sdpMid, sdpMLineIndex, candidateStr)
        scope.launch {
            iceMutex.withLock {
                if (isDisposed.get()) return@withLock
                val pc = peerConnection
                if (pc == null || pc.remoteDescription == null) {
                    pendingRemoteCandidates.add(candidate)
                } else {
                    pc.addIceCandidate(candidate)
                }
            }
        }
    }

    fun sendTapGesture(normalizedX: Float, normalizedY: Float): Boolean {
        return sendDataChannelJson(GestureProtocol.encodeTap(normalizedX, normalizedY))
    }

    fun sendSwipeGesture(
        direction: SwipeDirection,
        normalizedX: Float = 0.5f,
        normalizedY: Float = 0.5f
    ): Boolean {
        return sendDataChannelJson(GestureProtocol.encodeSwipe(direction, normalizedX, normalizedY))
    }

    fun setPrivacyPaused(paused: Boolean) {
        _isPrivacyPaused.value = paused
        localVideoTrack?.setEnabled(!paused)
        sendDataChannelJson(GestureProtocol.encodePrivacy(paused))
    }

    fun setMicMuted(muted: Boolean) {
        _isMicMuted.value = muted
        localAudioTrack?.setEnabled(!muted)
        audioRoutingController.setMicrophoneMuted(muted)
    }

    fun setSpeakerEnabled(enabled: Boolean) {
        _isSpeakerOn.value = enabled
        audioRoutingController.setSpeakerphoneEnabled(enabled)
    }

    fun stopScreenCaptureOnly() {
        val capturer = screenCapturer
        screenCapturer = null
        if (capturer != null) {
            try {
                capturer.stopCapture()
            } catch (e: Exception) {
                Log.w(TAG, "Error stopping ScreenCapturerAndroid", e)
            }
            try {
                capturer.dispose()
            } catch (e: Exception) {
                Log.w(TAG, "Error disposing ScreenCapturerAndroid", e)
            }
        }
    }

    fun dispose() {
        if (!isDisposed.compareAndSet(false, true)) return
        iceRestartJob?.cancel()
        iceRestartJob = null
        scope.cancel()
        _sessionState.value = WebRtcSessionState.Closed
        _remoteVideoTrack.value = null

        stopScreenCaptureOnly()

        try {
            surfaceTextureHelper?.dispose()
        } catch (e: Exception) {
            Log.w(TAG, "Error disposing SurfaceTextureHelper", e)
        } finally {
            surfaceTextureHelper = null
        }

        try {
            localVideoTrack?.dispose()
        } catch (_: Exception) {
        } finally {
            localVideoTrack = null
        }

        try {
            localVideoSource?.dispose()
        } catch (_: Exception) {
        } finally {
            localVideoSource = null
        }

        try {
            localAudioTrack?.dispose()
        } catch (_: Exception) {
        } finally {
            localAudioTrack = null
        }

        try {
            localAudioSource?.dispose()
        } catch (_: Exception) {
        } finally {
            localAudioSource = null
        }

        try {
            gestureDataChannel?.unregisterObserver()
            gestureDataChannel?.close()
            gestureDataChannel?.dispose()
        } catch (_: Exception) {
        } finally {
            gestureDataChannel = null
        }

        try {
            peerConnection?.close()
            peerConnection?.dispose()
        } catch (_: Exception) {
        } finally {
            peerConnection = null
        }

        audioRoutingController.release()

        try {
            peerConnectionFactory.dispose()
        } catch (_: Exception) {
        }

        try {
            eglBase.release()
        } catch (_: Exception) {
        }
    }

    private fun attachLocalAudioTrack(pc: PeerConnection) {
        val audioConstraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", "true"))
        }
        val source = peerConnectionFactory.createAudioSource(audioConstraints)
        localAudioSource = source

        val track = peerConnectionFactory.createAudioTrack(LOCAL_AUDIO_TRACK_ID, source)
        track.setEnabled(!_isMicMuted.value)
        localAudioTrack = track

        pc.addTrack(track, listOf(LOCAL_STREAM_ID))
    }

    private suspend fun flushBufferedIceCandidates(pc: PeerConnection) {
        iceMutex.withLock {
            if (pendingRemoteCandidates.isNotEmpty()) {
                for (candidate in pendingRemoteCandidates) {
                    pc.addIceCandidate(candidate)
                }
                pendingRemoteCandidates.clear()
            }
        }
    }

    private fun sendDataChannelJson(json: String): Boolean {
        val channel = gestureDataChannel ?: return false
        if (channel.state() != DataChannel.State.OPEN) return false
        return try {
            val buffer = DataChannel.Buffer(
                ByteBuffer.wrap(json.toByteArray(StandardCharsets.UTF_8)),
                false
            )
            channel.send(buffer)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to send DataChannel message", e)
            false
        }
    }

    private fun bindDataChannel(channel: DataChannel) {
        gestureDataChannel = channel
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) = Unit

            override fun onStateChange() {
                Log.d(TAG, "DataChannel state: ${channel.state()}")
                if (channel.state() == DataChannel.State.OPEN &&
                    role == SessionRole.PARENT &&
                    _isPrivacyPaused.value
                ) {
                    setPrivacyPaused(true)
                }
            }

            override fun onMessage(buffer: DataChannel.Buffer) {
                if (buffer.binary) return
                val bytes = ByteArray(buffer.data.remaining())
                buffer.data.get(bytes)
                val text = String(bytes, StandardCharsets.UTF_8)
                handleDataChannelJson(text)
            }
        })
    }

    private fun handleDataChannelJson(raw: String) {
        when (val event = GestureProtocol.decode(raw)) {
            is DataChannelControlEvent.Tap -> {
                _remoteTapEvents.tryEmit(RemoteTapEvent(x = event.x, y = event.y))
            }
            is DataChannelControlEvent.Swipe -> {
                _remoteSwipeEvents.tryEmit(
                    RemoteSwipeEvent(direction = event.direction, x = event.x, y = event.y)
                )
            }
            is DataChannelControlEvent.Privacy -> {
                _isPrivacyPaused.value = event.paused
            }
            null -> {
                Log.w(TAG, "Ignoring malformed DataChannel JSON: $raw")
            }
        }
    }

    private fun computeScaledCaptureDimensions(): Pair<Int, Int> {
        val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val (rawWidth, rawHeight) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels to metrics.heightPixels
        }

        val safeW = rawWidth.coerceAtLeast(360)
        val safeH = rawHeight.coerceAtLeast(640)

        val scaleW = AppConfig.MAX_CAPTURE_WIDTH.toFloat() / safeW.toFloat()
        val scaleH = AppConfig.MAX_CAPTURE_HEIGHT.toFloat() / safeH.toFloat()
        val scale = min(1f, min(scaleW, scaleH))

        // Hardware encoders require even dimensions
        val evenW = ((safeW * scale).roundToInt() and 0xFFFE).coerceAtLeast(240)
        val evenH = ((safeH * scale).roundToInt() and 0xFFFE).coerceAtLeast(240)
        return evenW to evenH
    }

    private val peerConnectionObserver = object : PeerConnection.Observer {
        override fun onSignalingChange(newState: PeerConnection.SignalingState) = Unit

        override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState) {
            when (newState) {
                PeerConnection.IceConnectionState.CONNECTED,
                PeerConnection.IceConnectionState.COMPLETED -> {
                    iceRestartJob?.cancel()
                    iceRestartJob = null
                    _sessionState.value = WebRtcSessionState.Connected
                }
                PeerConnection.IceConnectionState.DISCONNECTED -> {
                    _sessionState.value = WebRtcSessionState.Reconnecting
                    iceRestartJob?.cancel()
                    iceRestartJob = scope.launch {
                        delay(ICE_RESTART_DEBOUNCE_MS)
                        if (isDisposed.get() || _sessionState.value != WebRtcSessionState.Reconnecting) {
                            return@launch
                        }
                        if (role == SessionRole.HELPER) {
                            restartIce()
                        } else {
                            callbacks.onIceRestartRequested()
                        }
                    }
                }
                PeerConnection.IceConnectionState.FAILED -> {
                    iceRestartJob?.cancel()
                    iceRestartJob = null
                    _sessionState.value = WebRtcSessionState.Failed(
                        "Could not connect peer-to-peer. Please check internet connection or configure a TURN server."
                    )
                }
                PeerConnection.IceConnectionState.CLOSED -> {
                    iceRestartJob?.cancel()
                    iceRestartJob = null
                    _sessionState.value = WebRtcSessionState.Closed
                }
                else -> Unit
            }
        }

        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit

        override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState) = Unit

        override fun onIceCandidate(candidate: IceCandidate) {
            callbacks.onLocalIceCandidate(
                sdpMid = candidate.sdpMid,
                sdpMLineIndex = candidate.sdpMLineIndex,
                candidate = candidate.sdp
            )
        }

        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit

        override fun onAddStream(stream: MediaStream) {
            val video = stream.videoTracks?.firstOrNull()
            if (video != null) {
                _remoteVideoTrack.value = video
            }
        }

        override fun onRemoveStream(stream: MediaStream) = Unit

        override fun onDataChannel(dataChannel: DataChannel) {
            bindDataChannel(dataChannel)
        }

        override fun onRenegotiationNeeded() = Unit

        override fun onAddTrack(receiver: RtpReceiver, mediaStreams: Array<out MediaStream>) {
            val track = receiver.track()
            if (track is VideoTrack) {
                track.setEnabled(true)
                _remoteVideoTrack.value = track
            }
        }

        override fun onTrack(transceiver: RtpTransceiver) {
            val track = transceiver.receiver?.track()
            if (track is VideoTrack) {
                track.setEnabled(true)
                _remoteVideoTrack.value = track
            }
        }
    }

    private suspend fun PeerConnection.awaitCreateOffer(
        constraints: MediaConstraints
    ): SessionDescription? = suspendCancellableCoroutine { cont ->
        createOffer(object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription) {
                if (cont.isActive) cont.resume(desc)
            }
            override fun onSetSuccess() = Unit
            override fun onCreateFailure(error: String?) {
                Log.e(TAG, "createOffer failed: $error")
                if (cont.isActive) cont.resume(null)
            }
            override fun onSetFailure(error: String?) = Unit
        }, constraints)
    }

    private suspend fun PeerConnection.awaitCreateAnswer(
        constraints: MediaConstraints
    ): SessionDescription? = suspendCancellableCoroutine { cont ->
        createAnswer(object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription) {
                if (cont.isActive) cont.resume(desc)
            }
            override fun onSetSuccess() = Unit
            override fun onCreateFailure(error: String?) {
                Log.e(TAG, "createAnswer failed: $error")
                if (cont.isActive) cont.resume(null)
            }
            override fun onSetFailure(error: String?) = Unit
        }, constraints)
    }

    private suspend fun PeerConnection.awaitSetLocalDescription(
        desc: SessionDescription
    ): Boolean = suspendCancellableCoroutine { cont ->
        setLocalDescription(object : SdpObserver {
            override fun onCreateSuccess(p0: SessionDescription?) = Unit
            override fun onSetSuccess() {
                if (cont.isActive) cont.resume(true)
            }
            override fun onCreateFailure(error: String?) = Unit
            override fun onSetFailure(error: String?) {
                Log.e(TAG, "setLocalDescription failed: $error")
                if (cont.isActive) cont.resume(false)
            }
        }, desc)
    }

    private suspend fun PeerConnection.awaitSetRemoteDescription(
        desc: SessionDescription
    ): Boolean = suspendCancellableCoroutine { cont ->
        setRemoteDescription(object : SdpObserver {
            override fun onCreateSuccess(p0: SessionDescription?) = Unit
            override fun onSetSuccess() {
                if (cont.isActive) cont.resume(true)
            }
            override fun onCreateFailure(error: String?) = Unit
            override fun onSetFailure(error: String?) {
                Log.e(TAG, "setRemoteDescription failed: $error")
                if (cont.isActive) cont.resume(false)
            }
        }, desc)
    }

    companion object {
        private const val TAG = "WebRtcManager"
        private const val LOCAL_STREAM_ID = "setucare_stream"
        private const val LOCAL_AUDIO_TRACK_ID = "setucare_audio_track"
        private const val LOCAL_VIDEO_TRACK_ID = "setucare_screen_track"
        private const val ICE_RESTART_DEBOUNCE_MS = 4000L

        private val factoryInitialized = AtomicBoolean(false)

        private fun ensureFactoryInitialized(appContext: Context) {
            if (factoryInitialized.compareAndSet(false, true)) {
                val initOptions = PeerConnectionFactory.InitializationOptions.builder(appContext)
                    .setEnableInternalTracer(false)
                    .createInitializationOptions()
                PeerConnectionFactory.initialize(initOptions)
            }
        }
    }
}

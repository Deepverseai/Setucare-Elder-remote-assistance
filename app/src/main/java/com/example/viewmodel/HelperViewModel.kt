package com.example.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.signaling.SignalingClient
import com.example.signaling.SignalingMessage
import com.example.signaling.SignalingState
import com.example.webrtc.SessionRole
import com.example.webrtc.SwipeDirection
import com.example.webrtc.WebRtcManager
import com.example.webrtc.WebRtcSessionState
import com.example.webrtc.WebRtcSignalingCallbacks
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.webrtc.EglBase
import org.webrtc.VideoTrack

enum class HelperSessionPhase {
    CREATING_ROOM,
    WAITING_FOR_PARENT,
    CONNECTING_PEER,
    ACTIVE,
    PEER_ENDED,
    ERROR
}

data class LocalTapFeedback(
    val offsetX: Float,
    val offsetY: Float,
    val eventId: Long
)

data class LocalSwipeFeedback(
    val direction: SwipeDirection,
    val offsetX: Float?,
    val offsetY: Float?,
    val eventId: Long
)

data class HelperUiState(
    val phase: HelperSessionPhase = HelperSessionPhase.CREATING_ROOM,
    val roomCode: String = "",
    val isPrivacyPaused: Boolean = false,
    val isMicMuted: Boolean = false,
    val isSpeakerOn: Boolean = false,
    val remoteVideoTrack: VideoTrack? = null,
    val localTapFeedback: LocalTapFeedback? = null,
    val localSwipeFeedback: LocalSwipeFeedback? = null,
    val errorMessage: String? = null
) {
    val formattedRoomCode: String
        get() = if (roomCode.length == 6) {
            "${roomCode.substring(0, 3)} - ${roomCode.substring(3, 6)}"
        } else {
            roomCode
        }
}

class HelperViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(HelperUiState())
    val uiState: StateFlow<HelperUiState> = _uiState.asStateFlow()

    private var signalingClient: SignalingClient? = null
    private var webRtcManager: WebRtcManager? = null

    private var signalingJobs: MutableList<Job> = mutableListOf()
    private var webRtcJobs: MutableList<Job> = mutableListOf()
    private var tapCounter: Long = 0L
    private var hasInitializedRoom: Boolean = false

    val eglBaseContext: EglBase.Context?
        get() = webRtcManager?.eglBaseContext

    fun ensureRoomStarted() {
        if (!hasInitializedRoom) {
            startNewRoom()
        }
    }

    fun startNewRoom() {
        hasInitializedRoom = true
        cleanupSession()

        _uiState.value = HelperUiState(phase = HelperSessionPhase.CREATING_ROOM)

        val client = SignalingClient()
        signalingClient = client

        signalingJobs += viewModelScope.launch {
            client.state.collect { state ->
                when (state) {
                    is SignalingState.Error -> {
                        _uiState.update {
                            it.copy(
                                phase = HelperSessionPhase.ERROR,
                                errorMessage = state.message
                            )
                        }
                    }
                    else -> Unit
                }
            }
        }

        signalingJobs += viewModelScope.launch {
            client.messages.collect { message ->
                handleSignalingMessage(message)
            }
        }

        client.connect()
        client.createRoom()
    }

    private fun handleSignalingMessage(message: SignalingMessage) {
        when (message) {
            is SignalingMessage.RoomCreated -> {
                _uiState.update {
                    it.copy(
                        phase = HelperSessionPhase.WAITING_FOR_PARENT,
                        roomCode = message.roomCode,
                        errorMessage = null
                    )
                }
            }

            is SignalingMessage.PeerJoined -> {
                _uiState.update {
                    it.copy(
                        phase = HelperSessionPhase.CONNECTING_PEER,
                        errorMessage = null
                    )
                }
                startHelperWebRtcOffer()
            }

            is SignalingMessage.Answer -> {
                webRtcManager?.handleRemoteAnswer(message.sdp)
            }

            is SignalingMessage.IceCandidate -> {
                webRtcManager?.addRemoteIceCandidate(
                    sdpMid = message.sdpMid,
                    sdpMLineIndex = message.sdpMLineIndex,
                    candidateStr = message.candidate
                )
            }

            is SignalingMessage.PeerDisconnected -> {
                disposeWebRtcOnly()
                _uiState.update {
                    it.copy(
                        phase = HelperSessionPhase.PEER_ENDED,
                        remoteVideoTrack = null,
                        isPrivacyPaused = false
                    )
                }
            }

            is SignalingMessage.Error -> {
                _uiState.update {
                    it.copy(
                        phase = HelperSessionPhase.ERROR,
                        errorMessage = message.message
                    )
                }
            }

            else -> Unit
        }
    }

    private fun startHelperWebRtcOffer() {
        disposeWebRtcOnly()

        val manager = WebRtcManager(
            context = getApplication(),
            role = SessionRole.HELPER,
            callbacks = object : WebRtcSignalingCallbacks {
                override fun onLocalOfferCreated(sdp: String) {
                    signalingClient?.sendOffer(sdp)
                }

                override fun onLocalAnswerCreated(sdp: String) = Unit

                override fun onLocalIceCandidate(
                    sdpMid: String?,
                    sdpMLineIndex: Int,
                    candidate: String
                ) {
                    signalingClient?.sendIceCandidate(sdpMid, sdpMLineIndex, candidate)
                }
            }
        )
        webRtcManager = manager

        webRtcJobs += viewModelScope.launch {
            manager.sessionState.collect { state ->
                when (state) {
                    is WebRtcSessionState.Connected -> {
                        _uiState.update { it.copy(phase = HelperSessionPhase.ACTIVE, errorMessage = null) }
                    }
                    is WebRtcSessionState.Failed -> {
                        _uiState.update {
                            it.copy(
                                phase = HelperSessionPhase.ERROR,
                                errorMessage = state.reason
                            )
                        }
                    }
                    else -> Unit
                }
            }
        }

        webRtcJobs += viewModelScope.launch {
            manager.remoteVideoTrack.collect { track ->
                _uiState.update { current ->
                    current.copy(
                        remoteVideoTrack = track,
                        phase = if (track != null) HelperSessionPhase.ACTIVE else current.phase
                    )
                }
            }
        }

        webRtcJobs += viewModelScope.launch {
            manager.isPrivacyPaused.collect { paused ->
                _uiState.update { it.copy(isPrivacyPaused = paused) }
            }
        }

        webRtcJobs += viewModelScope.launch {
            manager.isMicMuted.collect { muted ->
                _uiState.update { it.copy(isMicMuted = muted) }
            }
        }

        webRtcJobs += viewModelScope.launch {
            manager.isSpeakerOn.collect { speakerOn ->
                _uiState.update { it.copy(isSpeakerOn = speakerOn) }
            }
        }

        manager.initializePeerConnection()
        manager.createAndSendOffer()
    }

    fun sendTapGesture(
        normalizedX: Float,
        normalizedY: Float,
        localOffsetX: Float,
        localOffsetY: Float
    ) {
        tapCounter += 1L
        _uiState.update {
            it.copy(
                localTapFeedback = LocalTapFeedback(
                    offsetX = localOffsetX,
                    offsetY = localOffsetY,
                    eventId = tapCounter
                ),
                localSwipeFeedback = null
            )
        }
        webRtcManager?.sendTapGesture(normalizedX, normalizedY)
    }

    fun clearLocalTapFeedback(eventId: Long) {
        _uiState.update { current ->
            if (current.localTapFeedback?.eventId == eventId) {
                current.copy(localTapFeedback = null)
            } else {
                current
            }
        }
    }

    fun sendSwipeGesture(
        direction: SwipeDirection,
        normalizedX: Float = 0.5f,
        normalizedY: Float = 0.5f,
        localOffsetX: Float? = null,
        localOffsetY: Float? = null
    ) {
        tapCounter += 1L
        _uiState.update {
            it.copy(
                localSwipeFeedback = LocalSwipeFeedback(
                    direction = direction,
                    offsetX = localOffsetX,
                    offsetY = localOffsetY,
                    eventId = tapCounter
                ),
                localTapFeedback = null
            )
        }
        webRtcManager?.sendSwipeGesture(direction, normalizedX, normalizedY)
    }

    fun clearLocalSwipeFeedback(eventId: Long) {
        _uiState.update { current ->
            if (current.localSwipeFeedback?.eventId == eventId) {
                current.copy(localSwipeFeedback = null)
            } else {
                current
            }
        }
    }

    fun toggleMic() {
        val manager = webRtcManager ?: return
        manager.setMicMuted(!manager.isMicMuted.value)
    }

    fun toggleSpeaker() {
        val manager = webRtcManager ?: return
        manager.setSpeakerEnabled(!manager.isSpeakerOn.value)
    }

    fun endSession() {
        cleanupSession()
    }

    private fun disposeWebRtcOnly() {
        webRtcJobs.forEach { it.cancel() }
        webRtcJobs.clear()
        webRtcManager?.dispose()
        webRtcManager = null
    }

    private fun cleanupSession() {
        disposeWebRtcOnly()
        signalingJobs.forEach { it.cancel() }
        signalingJobs.clear()
        signalingClient?.disconnect()
        signalingClient = null
    }

    override fun onCleared() {
        cleanupSession()
        super.onCleared()
    }
}

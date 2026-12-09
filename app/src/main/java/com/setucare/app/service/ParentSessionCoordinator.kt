package com.setucare.app.service

import com.setucare.app.signaling.SignalingClient
import com.setucare.app.signaling.SignalingMessage
import com.setucare.app.signaling.SignalingState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ParentSessionPhase {
    IDLE,
    JOINING_ROOM,
    AWAITING_CAPTURE_CONSENT,
    CONNECTING_WEBRTC,
    ACTIVE,
    ERROR
}

data class ParentSessionSnapshot(
    val phase: ParentSessionPhase = ParentSessionPhase.IDLE,
    val roomCode: String = "",
    val isPrivacyPaused: Boolean = false,
    val isMicMuted: Boolean = false,
    val isSpeakerOn: Boolean = true,
    val isReconnecting: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

/**
 * Process-scoped coordinator shared between [ParentViewModel] and [ScreenShareService].
 * Keeps the active [SignalingClient] alive across the ROOM_JOINED -> MediaProjection
 * consent transition and buffers early OFFER / ICE_CANDIDATE messages so nothing is lost
 * while the system screen-capture dialog is displayed.
 */
object ParentSessionCoordinator {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _snapshot = MutableStateFlow(ParentSessionSnapshot())
    val snapshot: StateFlow<ParentSessionSnapshot> = _snapshot.asStateFlow()

    private val lock = Any()
    private var signalingClient: SignalingClient? = null
    private var stateCollectorJob: Job? = null
    private var messageCollectorJob: Job? = null

    private var serviceMessageListener: ((SignalingMessage) -> Unit)? = null
    private val bufferedEarlyMessages = mutableListOf<SignalingMessage>()

    fun beginJoinRoom(roomCode: String, client: SignalingClient = SignalingClient()) {
        val cleaned = roomCode.filter { it.isDigit() }
        if (cleaned.length != 6) {
            _snapshot.update {
                it.copy(
                    phase = ParentSessionPhase.ERROR,
                    isReconnecting = false,
                    errorMessage = "Please enter all 6 digits of your family helper's code."
                )
            }
            return
        }

        resetSignalingOnly()

        _snapshot.value = ParentSessionSnapshot(
            phase = ParentSessionPhase.JOINING_ROOM,
            roomCode = cleaned,
            statusMessage = "Joining room $cleaned…"
        )

        synchronized(lock) {
            signalingClient = client
            bufferedEarlyMessages.clear()
        }

        var sawActiveSignaling = false
        stateCollectorJob = scope.launch {
            client.state.collect { state ->
                when (state) {
                    is SignalingState.Connecting,
                    is SignalingState.Connected,
                    is SignalingState.WaitingForPeer -> {
                        sawActiveSignaling = true
                        _snapshot.update { it.copy(isReconnecting = false) }
                    }
                    is SignalingState.Reconnecting -> {
                        sawActiveSignaling = true
                        _snapshot.update { it.copy(isReconnecting = true) }
                    }
                    is SignalingState.Error -> {
                        _snapshot.update {
                            it.copy(
                                phase = ParentSessionPhase.ERROR,
                                isReconnecting = false,
                                errorMessage = state.message
                            )
                        }
                    }
                    is SignalingState.Disconnected -> {
                        val phase = _snapshot.value.phase
                        val inSetupOrConsent = phase == ParentSessionPhase.JOINING_ROOM ||
                            phase == ParentSessionPhase.AWAITING_CAPTURE_CONSENT
                        if (sawActiveSignaling && inSetupOrConsent) {
                            _snapshot.update {
                                it.copy(
                                    phase = ParentSessionPhase.ERROR,
                                    isReconnecting = false,
                                    errorMessage = "Disconnected from signaling server. Please try again."
                                )
                            }
                        }
                    }
                }
            }
        }

        messageCollectorJob = scope.launch {
            client.messages.collect { message ->
                when (message) {
                    is SignalingMessage.RoomJoined -> {
                        _snapshot.update {
                            it.copy(
                                phase = ParentSessionPhase.AWAITING_CAPTURE_CONSENT,
                                roomCode = message.roomCode,
                                isReconnecting = false,
                                statusMessage = "Room joined! Please tap Start Now to share your screen.",
                                errorMessage = null
                            )
                        }
                    }
                    is SignalingMessage.RoomRejoined -> {
                        _snapshot.update { it.copy(isReconnecting = !message.peerConnected) }
                        forwardOrBufferForService(message)
                    }
                    is SignalingMessage.PeerReconnecting -> {
                        _snapshot.update { it.copy(isReconnecting = true) }
                        forwardOrBufferForService(message)
                    }
                    is SignalingMessage.PeerReconnected -> {
                        _snapshot.update { it.copy(isReconnecting = false) }
                        forwardOrBufferForService(message)
                    }
                    is SignalingMessage.Offer,
                    is SignalingMessage.IceCandidate,
                    is SignalingMessage.PeerDisconnected -> {
                        forwardOrBufferForService(message)
                    }
                    is SignalingMessage.Error -> {
                        _snapshot.update {
                            it.copy(
                                phase = ParentSessionPhase.ERROR,
                                isReconnecting = false,
                                errorMessage = message.message
                            )
                        }
                    }
                    else -> Unit
                }
            }
        }

        client.connect()
        client.joinRoom(cleaned)
    }

    private fun forwardOrBufferForService(message: SignalingMessage) {
        val listener = synchronized(lock) {
            val currentListener = serviceMessageListener
            if (currentListener == null) {
                bufferedEarlyMessages.add(message)
            }
            currentListener
        }
        listener?.invoke(message)
    }

    fun onScreenCaptureConsentDenied(message: String) {
        resetSignalingOnly()
        _snapshot.value = ParentSessionSnapshot(
            phase = ParentSessionPhase.ERROR,
            errorMessage = message
        )
    }

    fun attachServiceListener(listener: (SignalingMessage) -> Unit): SignalingClient? {
        val (client, pending) = synchronized(lock) {
            serviceMessageListener = listener
            val copy = bufferedEarlyMessages.toList()
            bufferedEarlyMessages.clear()
            signalingClient to copy
        }
        pending.forEach { listener(it) }
        return client
    }

    fun detachServiceListener() {
        synchronized(lock) {
            serviceMessageListener = null
            bufferedEarlyMessages.clear()
        }
    }

    fun updatePhase(
        phase: ParentSessionPhase,
        statusMessage: String? = null,
        errorMessage: String? = null
    ) {
        _snapshot.update {
            it.copy(
                phase = phase,
                statusMessage = statusMessage ?: it.statusMessage,
                errorMessage = errorMessage
            )
        }
    }

    fun updateControls(
        isPrivacyPaused: Boolean? = null,
        isMicMuted: Boolean? = null,
        isSpeakerOn: Boolean? = null,
        isReconnecting: Boolean? = null
    ) {
        _snapshot.update {
            it.copy(
                isPrivacyPaused = isPrivacyPaused ?: it.isPrivacyPaused,
                isMicMuted = isMicMuted ?: it.isMicMuted,
                isSpeakerOn = isSpeakerOn ?: it.isSpeakerOn,
                isReconnecting = isReconnecting ?: it.isReconnecting
            )
        }
    }

    fun clearError() {
        _snapshot.update {
            if (it.phase == ParentSessionPhase.ERROR) {
                ParentSessionSnapshot(roomCode = it.roomCode)
            } else {
                it.copy(errorMessage = null)
            }
        }
    }

    fun endSession(errorMessage: String? = null) {
        resetSignalingOnly()
        _snapshot.value = if (errorMessage != null) {
            ParentSessionSnapshot(
                phase = ParentSessionPhase.ERROR,
                errorMessage = errorMessage
            )
        } else {
            ParentSessionSnapshot(phase = ParentSessionPhase.IDLE)
        }
    }

    private fun resetSignalingOnly() {
        stateCollectorJob?.cancel()
        messageCollectorJob?.cancel()
        stateCollectorJob = null
        messageCollectorJob = null
        val oldClient = synchronized(lock) {
            serviceMessageListener = null
            bufferedEarlyMessages.clear()
            val prev = signalingClient
            signalingClient = null
            prev
        }
        oldClient?.disconnect()
    }
}

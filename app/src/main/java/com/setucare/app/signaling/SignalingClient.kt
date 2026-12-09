package com.setucare.app.signaling

import android.util.Log
import com.setucare.app.config.AppConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

sealed interface SignalingState {
    data object Disconnected : SignalingState
    data object Connecting : SignalingState
    data class WaitingForPeer(val roomCode: String) : SignalingState
    data class Connected(val roomCode: String) : SignalingState
    data class Reconnecting(val roomCode: String, val attempt: Int) : SignalingState
    data class Error(val message: String) : SignalingState
}

sealed interface SignalingMessage {
    data class RoomCreated(val roomCode: String) : SignalingMessage
    data class RoomJoined(val roomCode: String) : SignalingMessage
    data class RoomRejoined(val roomCode: String, val peerConnected: Boolean) : SignalingMessage
    data class PeerJoined(val roomCode: String) : SignalingMessage
    data object PeerReconnecting : SignalingMessage
    data class PeerReconnected(val roomCode: String) : SignalingMessage
    data object IceRestartRequested : SignalingMessage
    data class Offer(val sdp: String) : SignalingMessage
    data class Answer(val sdp: String) : SignalingMessage
    data class IceCandidate(
        val sdpMid: String?,
        val sdpMLineIndex: Int,
        val candidate: String
    ) : SignalingMessage
    data object PeerDisconnected : SignalingMessage
    data class Error(val message: String) : SignalingMessage
}

/**
 * WebSocket signaling client built on OkHttp with 20-second keepalive pings,
 * 40-second Render cold-start connect timeout, and exponential-backoff `REJOIN_ROOM`
 * recovery inside the signaling server's 15-second grace window.
 */
class SignalingClient(
    private val signalingUrl: String = AppConfig.SIGNALING_URL,
    private val clientFactory: () -> OkHttpClient = { defaultOkHttpClient() },
    private val reconnectDelaysMs: List<Long> = DEFAULT_RECONNECT_DELAYS_MS,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val client: OkHttpClient by lazy { clientFactory() }

    private val _state = MutableStateFlow<SignalingState>(SignalingState.Disconnected)
    val state: StateFlow<SignalingState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<SignalingMessage>(
        replay = 0,
        extraBufferCapacity = 64
    )
    val messages: SharedFlow<SignalingMessage> = _messages.asSharedFlow()

    private val pendingOutbound = ConcurrentLinkedQueue<String>()
    private val socketLock = Any()
    private val isOpen = AtomicBoolean(false)
    private val isManuallyClosed = AtomicBoolean(false)
    private val terminalServerError = AtomicBoolean(false)
    private val reconnectAttempt = AtomicInteger(0)

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var reconnectJob: Job? = null

    @Volatile
    private var currentRoomCode: String = ""

    @Volatile
    private var activeRole: String? = null

    @Volatile
    private var sessionClientId: String = ""

    @Volatile
    private var hasEnteredRoom: Boolean = false

    @Volatile
    private var pendingEntryPayload: String? = null

    @Volatile
    private var entrySentOnCurrentSocket: Boolean = false

    fun connect() {
        if (!AppConfig.isSignalingConfigured && signalingUrl == AppConfig.SIGNALING_URL) {
            _state.value = SignalingState.Error(
                "Signaling server URL is not configured yet. Please update SIGNALING_URL in AppConfig.kt."
            )
            return
        }

        disconnectInternal(resetState = false, sendLeaveRoom = false)
        isManuallyClosed.set(false)
        terminalServerError.set(false)
        reconnectAttempt.set(0)
        _state.value = SignalingState.Connecting

        openSocket()
    }

    fun createRoom() {
        val cid = UUID.randomUUID().toString()
        val payload = JSONObject().apply {
            put("type", "CREATE_ROOM")
            put("clientId", cid)
        }.toString()
        synchronized(socketLock) {
            sessionClientId = cid
            activeRole = ROLE_HELPER
            hasEnteredRoom = false
            currentRoomCode = ""
            pendingEntryPayload = payload
            val socket = webSocket
            if (isOpen.get() && socket != null) {
                entrySentOnCurrentSocket = true
                socket.send(payload)
            } else {
                entrySentOnCurrentSocket = false
            }
        }
    }

    fun joinRoom(roomCode: String) {
        val cleaned = roomCode.filter { it.isDigit() }
        val cid = UUID.randomUUID().toString()
        val payload = JSONObject().apply {
            put("type", "JOIN_ROOM")
            put("roomCode", cleaned)
            put("clientId", cid)
        }.toString()
        synchronized(socketLock) {
            sessionClientId = cid
            activeRole = ROLE_PARENT
            hasEnteredRoom = false
            currentRoomCode = cleaned
            pendingEntryPayload = payload
            val socket = webSocket
            if (isOpen.get() && socket != null) {
                entrySentOnCurrentSocket = true
                socket.send(payload)
            } else {
                entrySentOnCurrentSocket = false
            }
        }
    }

    fun sendOffer(sdp: String) {
        val payload = JSONObject().apply {
            put("type", "OFFER")
            put("sdp", sdp)
        }.toString()
        sendOrQueue(payload)
    }

    fun sendAnswer(sdp: String) {
        val payload = JSONObject().apply {
            put("type", "ANSWER")
            put("sdp", sdp)
        }.toString()
        sendOrQueue(payload)
    }

    fun sendIceCandidate(sdpMid: String?, sdpMLineIndex: Int, candidate: String) {
        val payload = JSONObject().apply {
            put("type", "ICE_CANDIDATE")
            put("sdpMid", sdpMid ?: "")
            put("sdpMLineIndex", sdpMLineIndex)
            put("candidate", candidate)
        }.toString()
        sendOrQueue(payload)
    }

    fun sendIceRestartRequest() {
        val payload = JSONObject().apply {
            put("type", "ICE_RESTART_REQUEST")
        }.toString()
        sendOrQueue(payload)
    }

    fun disconnect() {
        isManuallyClosed.set(true)
        disconnectInternal(resetState = true, sendLeaveRoom = true)
    }

    private fun openSocket() {
        if (isManuallyClosed.get()) return
        val request = try {
            Request.Builder().url(signalingUrl).build()
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "Invalid signaling URL: $signalingUrl", e)
            _state.value = SignalingState.Error("Invalid signaling server URL configured in AppConfig.kt.")
            return
        }

        synchronized(socketLock) {
            entrySentOnCurrentSocket = false
            webSocket = client.newWebSocket(request, socketListener)
        }
    }

    private fun disconnectInternal(resetState: Boolean, sendLeaveRoom: Boolean) {
        reconnectJob?.cancel()
        reconnectJob = null
        val socket: WebSocket?
        synchronized(socketLock) {
            socket = webSocket
            val wasOpen = isOpen.getAndSet(false)
            entrySentOnCurrentSocket = false
            pendingOutbound.clear()

            if (sendLeaveRoom) {
                if (wasOpen && socket != null && (hasEnteredRoom || activeRole != null)) {
                    try {
                        socket.send(JSONObject().apply { put("type", "LEAVE_ROOM") }.toString())
                    } catch (_: Exception) {
                    }
                }
                currentRoomCode = ""
                activeRole = null
                sessionClientId = ""
                hasEnteredRoom = false
                pendingEntryPayload = null
            }
            webSocket = null
        }

        try {
            socket?.close(1000, "Session ended")
        } catch (e: Exception) {
            Log.w(TAG, "Error closing websocket", e)
        }
        if (resetState) {
            _state.value = SignalingState.Disconnected
        }
    }

    private fun sendOrQueue(json: String) {
        synchronized(socketLock) {
            val socket = webSocket
            if (isOpen.get() && socket != null) {
                val sent = socket.send(json)
                if (!sent) {
                    Log.w(TAG, "WebSocket send returned false; queueing message")
                    pendingOutbound.offer(json)
                }
            } else {
                pendingOutbound.offer(json)
            }
        }
    }

    private fun flushPendingMessages(socket: WebSocket) {
        if (hasEnteredRoom) {
            val role = activeRole
            val code = currentRoomCode
            val cid = sessionClientId
            if (!role.isNullOrEmpty() && code.isNotEmpty() && cid.isNotEmpty()) {
                val rejoinPayload = JSONObject().apply {
                    put("type", "REJOIN_ROOM")
                    put("roomCode", code)
                    put("role", role)
                    put("clientId", cid)
                }.toString()
                socket.send(rejoinPayload)
            }
        } else if (!entrySentOnCurrentSocket) {
            pendingEntryPayload?.let { entryJson ->
                entrySentOnCurrentSocket = true
                socket.send(entryJson)
            }
        }

        while (true) {
            val next = pendingOutbound.poll() ?: break
            socket.send(next)
        }
    }

    private fun scheduleReconnectOrFail(failureDetail: String?) {
        if (isManuallyClosed.get() || terminalServerError.get()) return

        val canRecover = hasEnteredRoom || pendingEntryPayload != null
        val attemptIndex = reconnectAttempt.getAndIncrement()
        if (canRecover && attemptIndex < reconnectDelaysMs.size) {
            val waitMs = reconnectDelaysMs[attemptIndex]
            _state.value = SignalingState.Reconnecting(
                roomCode = currentRoomCode,
                attempt = attemptIndex + 1
            )
            reconnectJob?.cancel()
            reconnectJob = scope.launch {
                delay(waitMs)
                if (!isManuallyClosed.get() && !terminalServerError.get()) {
                    openSocket()
                }
            }
        } else {
            val message = if (!failureDetail.isNullOrBlank()) {
                "Connection failed: $failureDetail"
            } else {
                "Lost connection to help server. Please try again."
            }
            _state.value = SignalingState.Error(message)
        }
    }

    private val socketListener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            synchronized(socketLock) {
                if (webSocket !== this@SignalingClient.webSocket) return
                isOpen.set(true)
                flushPendingMessages(webSocket)
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (webSocket !== this@SignalingClient.webSocket) return
            handleIncomingJson(text)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            if (webSocket !== this@SignalingClient.webSocket) return
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            synchronized(socketLock) {
                if (webSocket !== this@SignalingClient.webSocket) return
                this@SignalingClient.webSocket = null
                isOpen.set(false)
                entrySentOnCurrentSocket = false
            }
            if (isManuallyClosed.get() || terminalServerError.get()) return
            if (hasEnteredRoom || pendingEntryPayload != null) {
                scheduleReconnectOrFail(failureDetail = null)
            } else if (_state.value !is SignalingState.Error) {
                _state.value = SignalingState.Disconnected
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            synchronized(socketLock) {
                if (webSocket !== this@SignalingClient.webSocket) return
                this@SignalingClient.webSocket = null
                isOpen.set(false)
                entrySentOnCurrentSocket = false
            }
            if (isManuallyClosed.get() || terminalServerError.get()) return
            Log.e(TAG, "Signaling socket failure", t)
            scheduleReconnectOrFail(t.localizedMessage ?: "Could not reach the help server.")
        }
    }

    private fun handleIncomingJson(raw: String) {
        try {
            val obj = JSONObject(raw)
            when (val type = obj.optString("type")) {
                "ROOM_CREATED" -> {
                    val code = obj.optString("roomCode")
                    currentRoomCode = code
                    hasEnteredRoom = true
                    pendingEntryPayload = null
                    reconnectAttempt.set(0)
                    _state.value = SignalingState.WaitingForPeer(code)
                    _messages.tryEmit(SignalingMessage.RoomCreated(code))
                }
                "ROOM_JOINED" -> {
                    val code = obj.optString("roomCode").ifEmpty { currentRoomCode }
                    currentRoomCode = code
                    hasEnteredRoom = true
                    pendingEntryPayload = null
                    reconnectAttempt.set(0)
                    _state.value = SignalingState.Connected(code)
                    _messages.tryEmit(SignalingMessage.RoomJoined(code))
                }
                "ROOM_REJOINED" -> {
                    val code = obj.optString("roomCode").ifEmpty { currentRoomCode }
                    val peerConnected = obj.optBoolean("peerConnected", false)
                    currentRoomCode = code
                    hasEnteredRoom = true
                    pendingEntryPayload = null
                    reconnectAttempt.set(0)
                    _state.value = if (activeRole == ROLE_HELPER && !peerConnected) {
                        SignalingState.WaitingForPeer(code)
                    } else {
                        SignalingState.Connected(code)
                    }
                    _messages.tryEmit(SignalingMessage.RoomRejoined(code, peerConnected))
                }
                "PEER_JOINED" -> {
                    val code = obj.optString("roomCode").ifEmpty { currentRoomCode }
                    currentRoomCode = code
                    _state.value = SignalingState.Connected(code)
                    _messages.tryEmit(SignalingMessage.PeerJoined(code))
                }
                "PEER_RECONNECTING" -> {
                    _messages.tryEmit(SignalingMessage.PeerReconnecting)
                }
                "PEER_RECONNECTED" -> {
                    val code = obj.optString("roomCode").ifEmpty { currentRoomCode }
                    currentRoomCode = code
                    _state.value = SignalingState.Connected(code)
                    _messages.tryEmit(SignalingMessage.PeerReconnected(code))
                }
                "ICE_RESTART_REQUEST" -> {
                    _messages.tryEmit(SignalingMessage.IceRestartRequested)
                }
                "OFFER" -> {
                    val sdp = obj.optString("sdp")
                    if (sdp.isNotEmpty()) {
                        _messages.tryEmit(SignalingMessage.Offer(sdp))
                    }
                }
                "ANSWER" -> {
                    val sdp = obj.optString("sdp")
                    if (sdp.isNotEmpty()) {
                        _messages.tryEmit(SignalingMessage.Answer(sdp))
                    }
                }
                "ICE_CANDIDATE" -> {
                    val candidate = obj.optString("candidate")
                    val sdpMid = obj.optString("sdpMid").ifEmpty { null }
                    val sdpMLineIndex = obj.optInt("sdpMLineIndex", 0)
                    if (candidate.isNotEmpty()) {
                        _messages.tryEmit(
                            SignalingMessage.IceCandidate(
                                sdpMid = sdpMid,
                                sdpMLineIndex = sdpMLineIndex,
                                candidate = candidate
                            )
                        )
                    }
                }
                "PEER_DISCONNECTED" -> {
                    terminalServerError.set(true)
                    hasEnteredRoom = false
                    pendingEntryPayload = null
                    _messages.tryEmit(SignalingMessage.PeerDisconnected)
                }
                "ERROR" -> {
                    val message = obj.optString("message").ifBlank { "Server reported an error." }
                    terminalServerError.set(true)
                    hasEnteredRoom = false
                    pendingEntryPayload = null
                    reconnectJob?.cancel()
                    _state.value = SignalingState.Error(message)
                    _messages.tryEmit(SignalingMessage.Error(message))
                }
                else -> {
                    Log.w(TAG, "Ignoring unknown signaling message type: $type")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Malformed signaling JSON: $raw", e)
        }
    }

    companion object {
        private const val TAG = "SignalingClient"
        private const val ROLE_HELPER = "helper"
        private const val ROLE_PARENT = "parent"

        val DEFAULT_RECONNECT_DELAYS_MS: List<Long> = listOf(500L, 1500L, 3000L, 4000L)

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .pingInterval(20, TimeUnit.SECONDS)
            .connectTimeout(AppConfig.SIGNALING_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}

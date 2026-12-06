package com.example.signaling

import android.util.Log
import com.setucare.app.config.AppConfig
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

sealed interface SignalingState {
    data object Disconnected : SignalingState
    data object Connecting : SignalingState
    data class WaitingForPeer(val roomCode: String) : SignalingState
    data class Connected(val roomCode: String) : SignalingState
    data class Error(val message: String) : SignalingState
}

sealed interface SignalingMessage {
    data class RoomCreated(val roomCode: String) : SignalingMessage
    data class RoomJoined(val roomCode: String) : SignalingMessage
    data class PeerJoined(val roomCode: String) : SignalingMessage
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
 * WebSocket signaling client built on OkHttp with 20-second keepalive pings
 * for Render / Koyeb / Railway free-tier Node.js `ws` servers.
 */
class SignalingClient(
    private val signalingUrl: String = AppConfig.SIGNALING_URL
) {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val _state = MutableStateFlow<SignalingState>(SignalingState.Disconnected)
    val state: StateFlow<SignalingState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<SignalingMessage>(
        replay = 0,
        extraBufferCapacity = 64
    )
    val messages: SharedFlow<SignalingMessage> = _messages.asSharedFlow()

    private val pendingOutbound = ConcurrentLinkedQueue<String>()
    private val isOpen = AtomicBoolean(false)
    private val isManuallyClosed = AtomicBoolean(false)

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var currentRoomCode: String = ""

    fun connect() {
        if (!AppConfig.isSignalingConfigured && signalingUrl == AppConfig.SIGNALING_URL) {
            _state.value = SignalingState.Error(
                "Signaling server URL is not configured yet. Please update SIGNALING_URL in AppConfig.kt."
            )
            return
        }

        disconnectInternal(resetState = false)
        isManuallyClosed.set(false)
        _state.value = SignalingState.Connecting

        val request = try {
            Request.Builder().url(signalingUrl).build()
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "Invalid signaling URL: $signalingUrl", e)
            _state.value = SignalingState.Error("Invalid signaling server URL configured in AppConfig.kt.")
            return
        }

        webSocket = client.newWebSocket(request, socketListener)
    }

    fun createRoom() {
        val payload = JSONObject().apply {
            put("type", "CREATE_ROOM")
        }.toString()
        sendOrQueue(payload)
    }

    fun joinRoom(roomCode: String) {
        val cleaned = roomCode.filter { it.isDigit() }
        currentRoomCode = cleaned
        val payload = JSONObject().apply {
            put("type", "JOIN_ROOM")
            put("roomCode", cleaned)
        }.toString()
        sendOrQueue(payload)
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

    fun disconnect() {
        isManuallyClosed.set(true)
        disconnectInternal(resetState = true)
    }

    private fun disconnectInternal(resetState: Boolean) {
        isOpen.set(false)
        pendingOutbound.clear()
        currentRoomCode = ""
        try {
            webSocket?.close(1000, "Session ended")
        } catch (e: Exception) {
            Log.w(TAG, "Error closing websocket", e)
        } finally {
            webSocket = null
        }
        if (resetState) {
            _state.value = SignalingState.Disconnected
        }
    }

    private fun sendOrQueue(json: String) {
        val socket = webSocket
        if (isOpen.get() && socket != null) {
            val sent = socket.send(json)
            if (!sent) {
                Log.w(TAG, "WebSocket send returned false")
            }
        } else {
            pendingOutbound.offer(json)
        }
    }

    private fun flushPendingMessages(socket: WebSocket) {
        while (true) {
            val next = pendingOutbound.poll() ?: break
            socket.send(next)
        }
    }

    private val socketListener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (webSocket !== this@SignalingClient.webSocket) return
            isOpen.set(true)
            flushPendingMessages(webSocket)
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
            if (webSocket !== this@SignalingClient.webSocket) return
            isOpen.set(false)
            if (!isManuallyClosed.get() && _state.value !is SignalingState.Error) {
                _state.value = SignalingState.Disconnected
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (webSocket !== this@SignalingClient.webSocket) return
            isOpen.set(false)
            if (isManuallyClosed.get()) return
            Log.e(TAG, "Signaling socket failure", t)
            val detail = t.localizedMessage ?: "Could not reach the help server."
            _state.value = SignalingState.Error("Connection failed: $detail")
        }
    }

    private fun handleIncomingJson(raw: String) {
        try {
            val obj = JSONObject(raw)
            when (val type = obj.optString("type")) {
                "ROOM_CREATED" -> {
                    val code = obj.optString("roomCode")
                    currentRoomCode = code
                    _state.value = SignalingState.WaitingForPeer(code)
                    _messages.tryEmit(SignalingMessage.RoomCreated(code))
                }
                "ROOM_JOINED" -> {
                    val code = obj.optString("roomCode").ifEmpty { currentRoomCode }
                    currentRoomCode = code
                    _state.value = SignalingState.Connected(code)
                    _messages.tryEmit(SignalingMessage.RoomJoined(code))
                }
                "PEER_JOINED" -> {
                    val code = obj.optString("roomCode").ifEmpty { currentRoomCode }
                    currentRoomCode = code
                    _state.value = SignalingState.Connected(code)
                    _messages.tryEmit(SignalingMessage.PeerJoined(code))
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
                    _messages.tryEmit(SignalingMessage.PeerDisconnected)
                }
                "ERROR" -> {
                    val message = obj.optString("message").ifBlank { "Server reported an error." }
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
    }
}

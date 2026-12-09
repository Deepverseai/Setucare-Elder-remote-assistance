package com.setucare.app.config

import org.webrtc.PeerConnection

/**
 * Application-wide endpoints, media capture limits, and ICE configuration.
 */
object AppConfig {

    const val APP_DISPLAY_NAME: String = "SetuCare"

    const val SIGNALING_URL: String = "wss://setucare-uivu.onrender.com"

    const val SIGNALING_CONNECT_TIMEOUT_SECONDS: Long = 40L

    val isSignalingConfigured: Boolean
        get() = isValidSignalingUrl(SIGNALING_URL)

    fun isValidSignalingUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.isNotEmpty() &&
            !trimmed.contains("REPLACE_WITH", ignoreCase = true) &&
            (trimmed.startsWith("wss://") || trimmed.startsWith("ws://"))
    }

    fun healthCheckUrl(signalingUrl: String = SIGNALING_URL): String? {
        if (!isValidSignalingUrl(signalingUrl)) return null
        val trimmed = signalingUrl.trim()
        val httpScheme = when {
            trimmed.startsWith("wss://") -> "https://"
            trimmed.startsWith("ws://") -> "http://"
            else -> return null
        }
        val authority = trimmed
            .substringAfter("://")
            .substringBefore('/')
            .substringBefore('?')
            .trim()
        if (authority.isEmpty()) return null
        return "$httpScheme$authority/health"
    }

    val ICE_SERVERS: List<PeerConnection.IceServer> = buildList {
        add(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
        add(PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer())
        add(PeerConnection.IceServer.builder("stun:stun2.l.google.com:19302").createIceServer())
    }

    const val MAX_CAPTURE_WIDTH: Int = 720
    const val MAX_CAPTURE_HEIGHT: Int = 1280
    const val CAPTURE_FPS: Int = 18

    const val GESTURE_DATA_CHANNEL_LABEL: String = "gestures"
    const val POINTER_DISPLAY_DURATION_MS: Long = 2500L
}

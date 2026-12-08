package com.setucare.app.config

import org.webrtc.PeerConnection

/**
 * Centralized configuration for SetuCare.
 *
 * Edit [SIGNALING_URL] (and optional TURN servers below) in this single file
 * before building or deploying your APK.
 */
object AppConfig {

    /**
     * Dynamic app display name used across in-app screens and share messages.
     * Launcher icon label is controlled by @string/app_name in res/values/strings.xml.
     */
    const val APP_DISPLAY_NAME: String = "SetuCare"

    /**
     * WebSocket URL for the Node.js `ws` signaling server (e.g. Render / Koyeb / Railway).
     * Replace this placeholder with your deployed `wss://` endpoint before connecting two phones.
     */
    const val SIGNALING_URL: String = "wss://setucare-uivu.onrender.com"

    const val SIGNALING_CONNECT_TIMEOUT_SECONDS: Long = 40L

    private const val SIGNALING_PLACEHOLDER: String = "REPLACE_WITH_YOUR_SIGNALING_SERVER_URL"

    /**
     * Returns true when [SIGNALING_URL] has been updated from the default placeholder
     * to a valid ws:// or wss:// URL.
     */
    val isSignalingConfigured: Boolean
        get() = isValidSignalingUrl(SIGNALING_URL)

    fun isValidSignalingUrl(url: String): Boolean {
        return url.isNotBlank() &&
            !url.contains(SIGNALING_PLACEHOLDER) &&
            (url.startsWith("wss://") || url.startsWith("ws://"))
    }

    /**
     * Derives the HTTP `/health` endpoint from a `ws://` or `wss://` [signalingUrl]
     * for non-blocking server warm-up pings.
     */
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

    /**
     * ICE servers for WebRTC NAT traversal.
     * Public Google STUN servers handle most Wi-Fi and 4G/5G connections.
     * Uncomment and fill in the TURN server block below if either phone is behind
     * a strict symmetric carrier NAT (e.g., certain mobile networks or enterprise Wi-Fi).
     */
    val ICE_SERVERS: List<PeerConnection.IceServer> = buildList {
        add(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
        add(PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer())
        add(PeerConnection.IceServer.builder("stun:stun2.l.google.com:19302").createIceServer())

        // Optional TURN server for restrictive carrier NAT traversal:
        // val turnUrl = "turn:your-turn-server.example.com:3478"
        // val turnUsername = "your-turn-username"
        // val turnCredential = "your-turn-credential"
        // add(
        //     PeerConnection.IceServer.builder(turnUrl)
        //         .setUsername(turnUsername)
        //         .setPassword(turnCredential)
        //         .createIceServer()
        // )
    }

    /**
     * Screen capture performance caps tuned for 4GB RAM smartphones and 4G/5G networks.
     */
    const val MAX_CAPTURE_WIDTH: Int = 720
    const val MAX_CAPTURE_HEIGHT: Int = 1280
    const val CAPTURE_FPS: Int = 18

    /**
     * Ordered reliable WebRTC DataChannel label used for tap guidance & privacy events.
     */
    const val GESTURE_DATA_CHANNEL_LABEL: String = "gestures"

    /**
     * Duration the glowing tap pointer remains visible on the Parent's screen overlay.
     */
    const val POINTER_DISPLAY_DURATION_MS: Long = 2500L
}

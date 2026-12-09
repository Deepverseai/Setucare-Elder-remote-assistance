package com.setucare.app.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.setucare.app.MainActivity
import com.setucare.app.R
import com.setucare.app.overlay.GestureOverlayController
import com.setucare.app.signaling.SignalingClient
import com.setucare.app.signaling.SignalingMessage
import com.setucare.app.webrtc.SessionRole
import com.setucare.app.webrtc.WebRtcManager
import com.setucare.app.webrtc.WebRtcSessionState
import com.setucare.app.webrtc.WebRtcSignalingCallbacks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android 14 / 15 / 16 compliant Foreground Service (`mediaProjection|microphone`)
 * that owns Parent Mode screen capture, two-way voice WebRTC, and native overlays.
 */
class ScreenShareService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isStopping = AtomicBoolean(false)

    private var webRtcManager: WebRtcManager? = null
    private var signalingClient: SignalingClient? = null
    private var overlayController: GestureOverlayController? = null

    private val mediaProjectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            mainHandler.post {
                if (!isStopping.get()) {
                    Log.i(TAG, "System stopped MediaProjection; tearing down session.")
                    stopSessionAndSelf()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_SESSION -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val projectionData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_PROJECTION_DATA)
                }

                // Step 1 (Android 14/15/16 Mandatory): Promote to foreground immediately
                // BEFORE acquiring MediaProjection or initializing ScreenCapturerAndroid.
                val notification = buildNotification(isPrivacyPaused = false)
                try {
                    val types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                        } else {
                            0
                        }
                    ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, types)
                } catch (e: SecurityException) {
                    Log.e(TAG, "Foreground service promotion blocked by SecurityException", e)
                    ParentSessionCoordinator.endSession(
                        "Unable to start screen sharing foreground service. Please grant Microphone & Notification permissions."
                    )
                    stopSelf()
                    return START_NOT_STICKY
                }

                if (resultCode != Activity.RESULT_OK || projectionData == null) {
                    ParentSessionCoordinator.endSession(getString(R.string.parent_projection_denied))
                    stopSessionAndSelf()
                    return START_NOT_STICKY
                }

                startParentWebRtcSession(projectionData)
            }

            ACTION_TOGGLE_PRIVACY -> {
                val manager = webRtcManager ?: return START_NOT_STICKY
                val nextPaused = !manager.isPrivacyPaused.value
                manager.setPrivacyPaused(nextPaused)
                overlayController?.setPrivacyPaused(nextPaused)
                ParentSessionCoordinator.updateControls(isPrivacyPaused = nextPaused)
                updateNotification(nextPaused)
            }

            ACTION_TOGGLE_MIC -> {
                val manager = webRtcManager ?: return START_NOT_STICKY
                val nextMuted = !manager.isMicMuted.value
                manager.setMicMuted(nextMuted)
                ParentSessionCoordinator.updateControls(isMicMuted = nextMuted)
            }

            ACTION_TOGGLE_SPEAKER -> {
                val manager = webRtcManager ?: return START_NOT_STICKY
                val nextSpeaker = !manager.isSpeakerOn.value
                manager.setSpeakerEnabled(nextSpeaker)
                ParentSessionCoordinator.updateControls(isSpeakerOn = nextSpeaker)
            }

            ACTION_STOP_SESSION -> {
                stopSessionAndSelf()
            }
        }

        // Never allow Android to restart this service with a stale MediaProjection token.
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) {
        Log.w(TAG, "Foreground service timeout triggered (API 34).")
        stopSessionAndSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground service timeout triggered for type=$fgsType (API 35+).")
        stopSessionAndSelf()
    }

    override fun onDestroy() {
        performTeardown(clearCoordinator = false)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startParentWebRtcSession(projectionData: Intent) {
        isStopping.set(false)
        ParentSessionCoordinator.updatePhase(
            phase = ParentSessionPhase.CONNECTING_WEBRTC,
            statusMessage = "Starting live screen & voice connection…"
        )

        val overlay = GestureOverlayController(
            context = this,
            onTogglePrivacy = {
                startService(Intent(this, ScreenShareService::class.java).setAction(ACTION_TOGGLE_PRIVACY))
            },
            onEndSession = {
                stopSessionAndSelf()
            }
        )
        overlayController = overlay

        val manager = WebRtcManager(
            context = this,
            role = SessionRole.PARENT,
            callbacks = object : WebRtcSignalingCallbacks {
                override fun onLocalOfferCreated(sdp: String) = Unit

                override fun onLocalAnswerCreated(sdp: String) {
                    signalingClient?.sendAnswer(sdp)
                }

                override fun onLocalIceCandidate(
                    sdpMid: String?,
                    sdpMLineIndex: Int,
                    candidate: String
                ) {
                    signalingClient?.sendIceCandidate(sdpMid, sdpMLineIndex, candidate)
                }

                override fun onIceRestartRequested() {
                    signalingClient?.sendIceRestartRequest()
                }
            }
        )
        webRtcManager = manager

        // Step 2: Initialize PeerConnection & promptly acquire MediaProjection via
        // ScreenCapturerAndroid within the active foreground transition window (< 1500ms).
        try {
            manager.initializePeerConnection()
            manager.startParentScreenCapture(
                mediaProjectionResultData = projectionData,
                mediaProjectionCallback = mediaProjectionCallback
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start ScreenCapturerAndroid", e)
            ParentSessionCoordinator.endSession("Could not start screen sharing: ${e.localizedMessage}")
            stopSessionAndSelf(preserveError = true)
            return
        }

        overlay.showOverlays()

        serviceScope.launch {
            manager.sessionState.collect { state ->
                if (isStopping.get()) return@collect
                when (state) {
                    is WebRtcSessionState.Connected -> {
                        ParentSessionCoordinator.updateControls(isReconnecting = false)
                        ParentSessionCoordinator.updatePhase(
                            phase = ParentSessionPhase.ACTIVE,
                            statusMessage = getString(R.string.parent_active_banner_body)
                        )
                    }
                    is WebRtcSessionState.Reconnecting -> {
                        ParentSessionCoordinator.updateControls(isReconnecting = true)
                        ParentSessionCoordinator.updatePhase(
                            phase = ParentSessionPhase.ACTIVE,
                            statusMessage = getString(R.string.status_reconnecting)
                        )
                    }
                    is WebRtcSessionState.Failed -> {
                        ParentSessionCoordinator.endSession(state.reason)
                        stopSessionAndSelf(preserveError = true)
                    }
                    else -> Unit
                }
            }
        }

        serviceScope.launch {
            manager.remoteTapEvents.collect { tap ->
                if (!isStopping.get()) {
                    overlayController?.showTapAt(tap.x, tap.y)
                }
            }
        }

        serviceScope.launch {
            manager.remoteSwipeEvents.collect { swipe ->
                if (!isStopping.get()) {
                    overlayController?.showSwipe(swipe.direction, swipe.x, swipe.y)
                }
            }
        }

        // Step 3: Attach to the active already-joined SignalingClient and replay any
        // buffered OFFER / ICE_CANDIDATE messages that arrived while user tapped Start Now.
        val attachedClient = ParentSessionCoordinator.attachServiceListener { message ->
            if (isStopping.get()) return@attachServiceListener
            when (message) {
                is SignalingMessage.Offer -> {
                    webRtcManager?.handleRemoteOffer(message.sdp)
                }
                is SignalingMessage.IceCandidate -> {
                    webRtcManager?.addRemoteIceCandidate(
                        sdpMid = message.sdpMid,
                        sdpMLineIndex = message.sdpMLineIndex,
                        candidateStr = message.candidate
                    )
                }
                is SignalingMessage.PeerDisconnected -> {
                    ParentSessionCoordinator.endSession("Your family helper ended the session.")
                    stopSessionAndSelf(preserveError = true)
                }
                else -> Unit
            }
        }

        signalingClient = attachedClient
        if (attachedClient == null) {
            ParentSessionCoordinator.endSession("Connection was interrupted. Please tap Connect again.")
            stopSessionAndSelf(preserveError = true)
        }
    }

    private fun stopSessionAndSelf(preserveError: Boolean = false) {
        performTeardown(clearCoordinator = !preserveError)
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (e: Exception) {
            Log.w(TAG, "stopForeground failed", e)
        }
        stopSelf()
    }

    /**
     * Deterministic teardown order:
     * 1. Fence callbacks
     * 2. Stop & dispose ScreenCapturerAndroid (releases VirtualDisplay & MediaProjection)
     * 3. Hide & detach overlays
     * 4. Dispose WebRtcManager & audio routing
     * 5. Detach / end signaling
     */
    private fun performTeardown(clearCoordinator: Boolean) {
        if (!isStopping.compareAndSet(false, true)) return

        ParentSessionCoordinator.detachServiceListener()

        val manager = webRtcManager
        webRtcManager = null
        try {
            manager?.stopScreenCaptureOnly()
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping screen capture", e)
        }

        val overlay = overlayController
        overlayController = null
        overlay?.hideAll()

        try {
            manager?.dispose()
        } catch (e: Exception) {
            Log.w(TAG, "Error disposing WebRtcManager", e)
        }

        signalingClient = null
        if (clearCoordinator) {
            ParentSessionCoordinator.endSession()
        }
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun updateNotification(isPrivacyPaused: Boolean) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(isPrivacyPaused))
    }

    private fun buildNotification(isPrivacyPaused: Boolean): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            100,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ScreenShareService::class.java).setAction(ACTION_STOP_SESSION)
        val stopPendingIntent = PendingIntent.getService(
            this,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val privacyIntent = Intent(this, ScreenShareService::class.java).setAction(ACTION_TOGGLE_PRIVACY)
        val privacyPendingIntent = PendingIntent.getService(
            this,
            102,
            privacyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val bodyText = if (isPrivacyPaused) {
            getString(R.string.notification_text_paused)
        } else {
            getString(R.string.notification_text_live)
        }

        val privacyLabel = if (isPrivacyPaused) {
            getString(R.string.notification_action_resume)
        } else {
            getString(R.string.notification_action_pause)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_setucare)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(bodyText)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentPendingIntent)
            .addAction(0, privacyLabel, privacyPendingIntent)
            .addAction(0, getString(R.string.notification_action_stop), stopPendingIntent)
            .build()
    }

    companion object {
        private const val TAG = "ScreenShareService"
        private const val CHANNEL_ID = "setucare_live_help_channel"
        private const val NOTIFICATION_ID = 4091

        const val ACTION_START_SESSION = "com.setucare.app.service.action.START_SESSION"
        const val ACTION_TOGGLE_PRIVACY = "com.setucare.app.service.action.TOGGLE_PRIVACY"
        const val ACTION_TOGGLE_MIC = "com.setucare.app.service.action.TOGGLE_MIC"
        const val ACTION_TOGGLE_SPEAKER = "com.setucare.app.service.action.TOGGLE_SPEAKER"
        const val ACTION_STOP_SESSION = "com.setucare.app.service.action.STOP_SESSION"

        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_PROJECTION_DATA = "extra_projection_data"

        fun startSession(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, ScreenShareService::class.java).apply {
                action = ACTION_START_SESSION
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_PROJECTION_DATA, data)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun togglePrivacy(context: Context) {
            val intent = Intent(context, ScreenShareService::class.java).setAction(ACTION_TOGGLE_PRIVACY)
            context.startService(intent)
        }

        fun toggleMic(context: Context) {
            val intent = Intent(context, ScreenShareService::class.java).setAction(ACTION_TOGGLE_MIC)
            context.startService(intent)
        }

        fun toggleSpeaker(context: Context) {
            val intent = Intent(context, ScreenShareService::class.java).setAction(ACTION_TOGGLE_SPEAKER)
            context.startService(intent)
        }

        fun stopSession(context: Context) {
            val intent = Intent(context, ScreenShareService::class.java).setAction(ACTION_STOP_SESSION)
            context.startService(intent)
        }
    }
}

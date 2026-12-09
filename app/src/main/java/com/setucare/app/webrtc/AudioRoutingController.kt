package com.setucare.app.webrtc

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log

/**
 * Manages voice-call audio routing, audio focus, speakerphone toggle (API 31+
 * `setCommunicationDevice` with legacy `isSpeakerphoneOn` fallback), microphone mute,
 * and clean restoration of prior device audio settings on session end.
 */
class AudioRoutingController(context: Context) {

    private val audioManager: AudioManager =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var previousAudioMode: Int = AudioManager.MODE_NORMAL
    private var previousSpeakerphoneOn: Boolean = false
    private var previousMicMute: Boolean = false
    private var audioFocusRequest: AudioFocusRequest? = null
    private var isActive: Boolean = false

    fun start(defaultSpeakerOn: Boolean) {
        if (isActive) {
            setSpeakerphoneEnabled(defaultSpeakerOn)
            return
        }

        previousAudioMode = audioManager.mode
        @Suppress("DEPRECATION")
        previousSpeakerphoneOn = audioManager.isSpeakerphoneOn
        previousMicMute = audioManager.isMicrophoneMute

        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val focusReq = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { /* Keep voice communication active */ }
            .build()

        audioFocusRequest = focusReq
        try {
            audioManager.requestAudioFocus(focusReq)
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            audioManager.isMicrophoneMute = false
            isActive = true
            setSpeakerphoneEnabled(defaultSpeakerOn)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to configure voice audio routing", e)
        }
    }

    fun setSpeakerphoneEnabled(enabled: Boolean) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = audioManager.availableCommunicationDevices
                val device = if (enabled) {
                    devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                } else {
                    selectPreferredNonSpeakerDevice(devices)
                }

                if (device != null) {
                    audioManager.setCommunicationDevice(device)
                } else if (!enabled) {
                    audioManager.clearCommunicationDevice()
                }
            } else {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = enabled
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to switch speakerphone state to $enabled", e)
        }
    }

    private fun selectPreferredNonSpeakerDevice(devices: List<AudioDeviceInfo>): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val priorityTypes = listOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
        )
        for (type in priorityTypes) {
            val match = devices.firstOrNull { it.type == type }
            if (match != null) return match
        }
        return null
    }

    fun setMicrophoneMuted(muted: Boolean) {
        try {
            audioManager.isMicrophoneMute = muted
        } catch (e: Exception) {
            Log.w(TAG, "Unable to toggle microphone mute to $muted", e)
        }
    }

    fun release() {
        if (!isActive) return
        isActive = false
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = previousSpeakerphoneOn
            }
            audioManager.isMicrophoneMute = previousMicMute
            audioManager.mode = previousAudioMode
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } catch (e: Exception) {
            Log.w(TAG, "Error restoring audio settings", e)
        } finally {
            audioFocusRequest = null
        }
    }

    companion object {
        private const val TAG = "AudioRoutingController"
    }
}

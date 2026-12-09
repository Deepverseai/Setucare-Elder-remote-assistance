package com.setucare.app.viewmodel

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.setucare.app.R
import com.setucare.app.service.ParentSessionCoordinator
import com.setucare.app.service.ParentSessionSnapshot
import com.setucare.app.service.ScreenShareService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ParentUiState(
    val roomCodeInput: String = "",
    val hasNotificationPermission: Boolean = true,
    val hasMicrophonePermission: Boolean = false,
    val hasOverlayPermission: Boolean = false,
    val session: ParentSessionSnapshot = ParentSessionSnapshot()
) {
    val allPermissionsGranted: Boolean
        get() = hasNotificationPermission && hasMicrophonePermission && hasOverlayPermission

    val canConnect: Boolean
        get() = allPermissionsGranted && roomCodeInput.length == 6
}

class ParentViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(ParentUiState())
    val uiState: StateFlow<ParentUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            ParentSessionCoordinator.snapshot.collect { snapshot ->
                _uiState.update { current ->
                    current.copy(
                        session = snapshot,
                        roomCodeInput = if (current.roomCodeInput.isEmpty() && snapshot.roomCode.isNotEmpty()) {
                            snapshot.roomCode
                        } else {
                            current.roomCodeInput
                        }
                    )
                }
            }
        }
    }

    fun refreshPermissions(context: Context) {
        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val micGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        val overlayGranted = Settings.canDrawOverlays(context)

        _uiState.update {
            it.copy(
                hasNotificationPermission = notifGranted,
                hasMicrophonePermission = micGranted,
                hasOverlayPermission = overlayGranted
            )
        }
    }

    fun updateRoomCode(rawInput: String) {
        val digitsOnly = rawInput.filter { it.isDigit() }.take(6)
        ParentSessionCoordinator.clearError()
        _uiState.update { it.copy(roomCodeInput = digitsOnly) }
    }

    fun clearRoomCode() {
        ParentSessionCoordinator.clearError()
        _uiState.update { it.copy(roomCodeInput = "") }
    }

    fun startConnecting() {
        val state = _uiState.value
        if (!state.allPermissionsGranted || state.roomCodeInput.length != 6) return
        ParentSessionCoordinator.beginJoinRoom(state.roomCodeInput)
    }

    fun onScreenCaptureConsentResult(context: Context, resultCode: Int, data: Intent?) {
        if (resultCode == Activity.RESULT_OK && data != null) {
            ScreenShareService.startSession(context, resultCode, data)
        } else {
            ParentSessionCoordinator.onScreenCaptureConsentDenied(
                context.getString(R.string.parent_projection_denied)
            )
        }
    }

    fun togglePrivacy(context: Context) {
        ScreenShareService.togglePrivacy(context)
    }

    fun toggleMic(context: Context) {
        ScreenShareService.toggleMic(context)
    }

    fun toggleSpeaker(context: Context) {
        ScreenShareService.toggleSpeaker(context)
    }

    fun endHelpSession(context: Context) {
        ScreenShareService.stopSession(context)
        ParentSessionCoordinator.endSession()
    }

    fun dismissError() {
        ParentSessionCoordinator.clearError()
    }
}

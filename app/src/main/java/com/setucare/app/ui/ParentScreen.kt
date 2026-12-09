package com.setucare.app.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.setucare.app.R
import com.setucare.app.service.ParentSessionPhase
import com.setucare.app.viewmodel.ParentUiState
import com.setucare.app.viewmodel.ParentViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParentScreen(
    onNavigateBack: () -> Unit,
    viewModel: ParentViewModel = viewModel()
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val colorScheme = MaterialTheme.colorScheme

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissions(context)
    }

    val microphonePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissions(context)
    }

    // Android 14/15/16 Rule: Request fresh MediaProjection consent every session.
    val screenCaptureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        viewModel.onScreenCaptureConsentResult(context, result.resultCode, result.data)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshPermissions(context)
    }

    LaunchedEffect(Unit) {
        viewModel.refreshPermissions(context)
    }

    var consentLaunchedForSession by rememberSaveable { mutableStateOf(false) }

    // Launch MediaProjection consent prompt immediately upon ROOM_JOINED (once per session)
    LaunchedEffect(uiState.session.phase) {
        if (uiState.session.phase == ParentSessionPhase.AWAITING_CAPTURE_CONSENT) {
            if (!consentLaunchedForSession) {
                consentLaunchedForSession = true
                val projectionManager =
                    context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                screenCaptureLauncher.launch(projectionManager.createScreenCaptureIntent())
            }
        } else {
            consentLaunchedForSession = false
        }
    }

    val isSessionLive = uiState.session.phase == ParentSessionPhase.ACTIVE ||
        uiState.session.phase == ParentSessionPhase.CONNECTING_WEBRTC
    val isConnectingPreCapture = uiState.session.phase == ParentSessionPhase.JOINING_ROOM ||
        uiState.session.phase == ParentSessionPhase.AWAITING_CAPTURE_CONSENT

    BackHandler {
        when {
            isSessionLive -> (context as? Activity)?.moveTaskToBack(true)
            isConnectingPreCapture -> {
                viewModel.endHelpSession(context)
                onNavigateBack()
            }
            else -> {
                viewModel.dismissError()
                onNavigateBack()
            }
        }
    }

    Scaffold(
        containerColor = colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.parent_screen_title),
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                navigationIcon = {
                    TextButton(
                        onClick = {
                            if (isSessionLive || isConnectingPreCapture) {
                                viewModel.endHelpSession(context)
                            } else {
                                viewModel.dismissError()
                            }
                            onNavigateBack()
                        },
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .testTag("parent_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.action_back),
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = colorScheme.background,
                    titleContentColor = colorScheme.onBackground
                )
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 600.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                if (isSessionLive) {
                    ParentActiveSessionSection(
                        uiState = uiState,
                        onTogglePrivacy = { viewModel.togglePrivacy(context) },
                        onToggleMic = { viewModel.toggleMic(context) },
                        onToggleSpeaker = { viewModel.toggleSpeaker(context) },
                        onEndHelp = { viewModel.endHelpSession(context) }
                    )
                } else {
                    // Error banner if present
                    uiState.session.errorMessage?.let { errorMsg ->
                        ParentErrorCard(
                            message = errorMsg,
                            onDismiss = { viewModel.dismissError() }
                        )
                    }

                    // Step 1: 3-Step Pre-Call Setup Checklist
                    ParentSetupChecklistCard(
                        uiState = uiState,
                        onRequestNotifications = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onRequestMicrophone = {
                            microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        onOpenOverlaySettings = {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            )
                            context.startActivity(intent)
                        }
                    )

                    // Step 2: 6-Digit Pairing Code Entry + Giant Connect Button
                    ParentCodeEntryCard(
                        uiState = uiState,
                        onCodeChange = viewModel::updateRoomCode,
                        onClearCode = viewModel::clearRoomCode,
                        onConnectClick = viewModel::startConnecting
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun ParentSetupChecklistCard(
    uiState: ParentUiState,
    onRequestNotifications: () -> Unit,
    onRequestMicrophone: () -> Unit,
    onOpenOverlaySettings: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.dp, colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.parent_checklist_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.parent_checklist_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colorScheme.onSurfaceVariant
                )
            }

            ChecklistPermissionRow(
                icon = Icons.Filled.NotificationsActive,
                title = stringResource(R.string.parent_perm_notifications_title),
                description = stringResource(R.string.parent_perm_notifications_desc),
                isGranted = uiState.hasNotificationPermission,
                actionLabel = stringResource(R.string.action_allow),
                testTag = "parent_perm_notifications_button",
                onActionClick = onRequestNotifications
            )

            ChecklistPermissionRow(
                icon = Icons.Filled.Mic,
                title = stringResource(R.string.parent_perm_mic_title),
                description = stringResource(R.string.parent_perm_mic_desc),
                isGranted = uiState.hasMicrophonePermission,
                actionLabel = stringResource(R.string.action_allow),
                testTag = "parent_perm_mic_button",
                onActionClick = onRequestMicrophone
            )

            ChecklistPermissionRow(
                icon = Icons.Filled.Layers,
                title = stringResource(R.string.parent_perm_overlay_title),
                description = stringResource(R.string.parent_perm_overlay_desc),
                isGranted = uiState.hasOverlayPermission,
                actionLabel = stringResource(R.string.action_open_settings),
                testTag = "parent_perm_overlay_button",
                onActionClick = onOpenOverlaySettings
            )
        }
    }
}

@Composable
private fun ChecklistPermissionRow(
    icon: ImageVector,
    title: String,
    description: String,
    isGranted: Boolean,
    actionLabel: String,
    testTag: String,
    onActionClick: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val containerBg = if (isGranted) {
        colorScheme.primaryContainer.copy(alpha = 0.45f)
    } else {
        colorScheme.surfaceVariant.copy(alpha = 0.55f)
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = containerBg,
        border = BorderStroke(
            width = 1.dp,
            color = if (isGranted) colorScheme.primary.copy(alpha = 0.35f) else colorScheme.outline
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            if (isGranted) colorScheme.primary else colorScheme.secondaryContainer
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isGranted) Icons.Filled.CheckCircle else icon,
                        contentDescription = null,
                        tint = if (isGranted) colorScheme.onPrimary else colorScheme.secondary,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = colorScheme.onSurface
                    )
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onSurfaceVariant
                    )
                }

                if (isGranted) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = colorScheme.primary
                    ) {
                        Text(
                            text = stringResource(R.string.status_ready),
                            style = MaterialTheme.typography.labelMedium,
                            color = colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            if (!isGranted) {
                Button(
                    onClick = onActionClick,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colorScheme.secondary,
                        contentColor = colorScheme.onSecondary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag(testTag)
                ) {
                    Text(
                        text = actionLabel,
                        style = MaterialTheme.typography.titleSmall
                    )
                }
            }
        }
    }
}

@Composable
private fun ParentCodeEntryCard(
    uiState: ParentUiState,
    onCodeChange: (String) -> Unit,
    onClearCode: () -> Unit,
    onConnectClick: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val focusRequester = remember { FocusRequester() }
    val isJoining = uiState.session.phase == ParentSessionPhase.JOINING_ROOM ||
        uiState.session.phase == ParentSessionPhase.AWAITING_CAPTURE_CONSENT

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.dp, colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.parent_code_section_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = colorScheme.onSurface
                )
                if (uiState.roomCodeInput.isNotEmpty() && !isJoining) {
                    TextButton(
                        onClick = onClearCode,
                        modifier = Modifier.testTag("parent_clear_code_button")
                    ) {
                        Text(
                            text = stringResource(R.string.parent_code_clear),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }

            Text(
                text = stringResource(R.string.parent_code_section_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = colorScheme.onSurfaceVariant
            )

            // 6-digit visual digit boxes (XXX - XXX) backed by BasicTextField for native numeric keyboard & easy paste
            BasicTextField(
                value = uiState.roomCodeInput,
                onValueChange = onCodeChange,
                enabled = !isJoining,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                cursorBrush = SolidColor(colorScheme.primary),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .testTag("parent_code_input"),
                decorationBox = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { focusRequester.requestFocus() },
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        for (index in 0 until 6) {
                            if (index == 3) {
                                Text(
                                    text = "–",
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 2.dp)
                                )
                            }
                            val char = uiState.roomCodeInput.getOrNull(index)?.toString() ?: ""
                            val isActive = uiState.roomCodeInput.length == index
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(64.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        if (char.isNotEmpty()) {
                                            colorScheme.primaryContainer.copy(alpha = 0.55f)
                                        } else {
                                            colorScheme.surfaceVariant.copy(alpha = 0.65f)
                                        }
                                    )
                                    .border(
                                        width = if (isActive) 2.5.dp else 1.5.dp,
                                        color = when {
                                            isActive -> colorScheme.primary
                                            char.isNotEmpty() -> colorScheme.primary.copy(alpha = 0.6f)
                                            else -> colorScheme.outline
                                        },
                                        shape = RoundedCornerShape(14.dp)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = char,
                                    style = MaterialTheme.typography.headlineLarge,
                                    color = colorScheme.onSurface,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            )

            if (!uiState.allPermissionsGranted) {
                Text(
                    text = stringResource(R.string.parent_setup_incomplete_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colorScheme.secondary
                )
            }

            Button(
                onClick = onConnectClick,
                enabled = uiState.canConnect && !isJoining,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colorScheme.primary,
                    contentColor = colorScheme.onPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .testTag("parent_connect_button")
            ) {
                if (isJoining) {
                    CircularProgressIndicator(
                        color = colorScheme.onPrimary,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.parent_connecting_button),
                        style = MaterialTheme.typography.labelLarge
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.ScreenShare,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.parent_connect_button),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

@Composable
private fun ParentActiveSessionSection(
    uiState: ParentUiState,
    onTogglePrivacy: () -> Unit,
    onToggleMic: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onEndHelp: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val isPaused = uiState.session.isPrivacyPaused
    val isConnecting = uiState.session.phase == ParentSessionPhase.CONNECTING_WEBRTC

    // Reassuring Status Hero Card
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isPaused) {
                colorScheme.secondaryContainer
            } else {
                colorScheme.primaryContainer
            }
        ),
        border = BorderStroke(
            width = 1.5.dp,
            color = if (isPaused) colorScheme.secondary else colorScheme.primary
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("parent_active_status_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(if (isPaused) colorScheme.secondary else colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    if (isConnecting) {
                        CircularProgressIndicator(
                            color = colorScheme.onPrimary,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(24.dp)
                        )
                    } else {
                        Icon(
                            imageVector = if (isPaused) Icons.Filled.Shield else Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = colorScheme.onPrimary,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                Column {
                    Text(
                        text = when {
                            isConnecting -> stringResource(R.string.parent_connecting_button)
                            isPaused -> stringResource(R.string.parent_active_paused_title)
                            else -> stringResource(R.string.parent_active_banner_title)
                        },
                        style = MaterialTheme.typography.titleLarge,
                        color = if (isPaused) colorScheme.onSecondaryContainer else colorScheme.onPrimaryContainer
                    )
                    if (uiState.session.roomCode.isNotEmpty()) {
                        Text(
                            text = "Code: ${uiState.session.roomCode}",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isPaused) {
                                colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                            } else {
                                colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                            }
                        )
                    }
                }
            }

            Text(
                text = when {
                    isPaused -> stringResource(R.string.parent_active_paused_body)
                    uiState.session.isReconnecting -> stringResource(R.string.status_reconnecting)
                    else -> stringResource(R.string.parent_active_banner_body)
                },
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = if (isPaused) colorScheme.onSecondaryContainer else colorScheme.onPrimaryContainer
            )
        }
    }

    // Voice Quick Controls Row (Always labeled for elderly accessibility)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedButton(
            onClick = onToggleMic,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.5.dp, colorScheme.outline),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = if (uiState.session.isMicMuted) {
                    colorScheme.errorContainer
                } else {
                    colorScheme.surface
                },
                contentColor = if (uiState.session.isMicMuted) {
                    colorScheme.onErrorContainer
                } else {
                    colorScheme.onSurface
                }
            ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
            modifier = Modifier
                .weight(1f)
                .height(60.dp)
                .testTag("parent_mic_toggle_button")
        ) {
            Icon(
                imageVector = if (uiState.session.isMicMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                contentDescription = null,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(
                    if (uiState.session.isMicMuted) R.string.parent_mic_unmute else R.string.parent_mic_mute
                ),
                style = MaterialTheme.typography.titleSmall
            )
        }

        OutlinedButton(
            onClick = onToggleSpeaker,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.5.dp, colorScheme.outline),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = if (uiState.session.isSpeakerOn) {
                    colorScheme.primaryContainer.copy(alpha = 0.6f)
                } else {
                    colorScheme.surface
                },
                contentColor = colorScheme.onSurface
            ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
            modifier = Modifier
                .weight(1f)
                .height(60.dp)
                .testTag("parent_speaker_toggle_button")
        ) {
            Icon(
                imageVector = if (uiState.session.isSpeakerOn) {
                    Icons.AutoMirrored.Filled.VolumeUp
                } else {
                    Icons.AutoMirrored.Filled.VolumeOff
                },
                contentDescription = null,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(
                    if (uiState.session.isSpeakerOn) R.string.parent_speaker_on else R.string.parent_speaker_off
                ),
                style = MaterialTheme.typography.titleSmall
            )
        }
    }

    // Giant Privacy Pause / Resume Button
    Button(
        onClick = onTogglePrivacy,
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (isPaused) colorScheme.primary else colorScheme.secondary,
            contentColor = colorScheme.onPrimary
        ),
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag("parent_privacy_pause_button")
    ) {
        Icon(
            imageVector = if (isPaused) Icons.Filled.PlayCircle else Icons.Filled.PauseCircle,
            contentDescription = null,
            modifier = Modifier.size(26.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = stringResource(
                if (isPaused) R.string.parent_resume_screen else R.string.parent_pause_privacy
            ),
            style = MaterialTheme.typography.labelLarge
        )
    }

    // Giant High-Contrast Crimson End Help Button
    Button(
        onClick = onEndHelp,
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = colorScheme.error,
            contentColor = colorScheme.onError
        ),
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag("parent_end_help_button")
    ) {
        Icon(
            imageVector = Icons.Filled.CallEnd,
            contentDescription = null,
            modifier = Modifier.size(26.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = stringResource(R.string.parent_end_help),
            style = MaterialTheme.typography.labelLarge
        )
    }
}

@Composable
private fun ParentErrorCard(
    message: String,
    onDismiss: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colorScheme.errorContainer,
        border = BorderStroke(1.dp, colorScheme.error.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("parent_error_banner")
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.ErrorOutline,
                contentDescription = null,
                tint = colorScheme.error,
                modifier = Modifier.size(24.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colorScheme.onErrorContainer
                )
                TextButton(
                    onClick = onDismiss,
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Text(
                        text = stringResource(R.string.action_retry),
                        color = colorScheme.error,
                        style = MaterialTheme.typography.titleSmall
                    )
                }
            }
        }
    }
}

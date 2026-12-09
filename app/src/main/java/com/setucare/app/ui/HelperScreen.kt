package com.setucare.app.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.setucare.app.R
import com.setucare.app.ui.theme.HighContrastCrimson
import com.setucare.app.ui.theme.WarmTerracotta
import com.setucare.app.viewmodel.HelperSessionPhase
import com.setucare.app.viewmodel.HelperUiState
import com.setucare.app.viewmodel.HelperViewModel
import com.setucare.app.viewmodel.LocalSwipeFeedback
import com.setucare.app.viewmodel.LocalTapFeedback
import com.setucare.app.webrtc.SwipeDirection
import com.setucare.app.config.AppConfig
import io.getstream.webrtc.android.ui.VideoTextureViewRenderer
import kotlinx.coroutines.delay
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.VideoTrack
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
fun HelperScreen(
    onNavigateBack: () -> Unit,
    viewModel: HelperViewModel = viewModel()
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }
    var requestedInitialMic by remember { mutableStateOf(false) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted || ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasMicPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    LaunchedEffect(hasMicPermission) {
        if (hasMicPermission) {
            viewModel.ensureRoomStarted()
        } else if (!requestedInitialMic) {
            requestedInitialMic = true
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val handleExit: () -> Unit = {
        viewModel.endSession()
        onNavigateBack()
    }

    BackHandler {
        handleExit()
    }

    val isLiveGuidance = uiState.phase == HelperSessionPhase.CONNECTING_PEER ||
        uiState.phase == HelperSessionPhase.ACTIVE

    if (!hasMicPermission) {
        HelperMicPermissionScreen(
            onNavigateBack = handleExit,
            onRequestMic = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }
        )
    } else if (isLiveGuidance) {
        HelperLiveGuidanceScreen(
            uiState = uiState,
            eglBaseContext = viewModel.eglBaseContext,
            onTapVideo = { normX, normY, localX, localY ->
                viewModel.sendTapGesture(normX, normY, localX, localY)
            },
            onTapFeedbackDone = viewModel::clearLocalTapFeedback,
            onSwipeVideo = { direction, normX, normY, localX, localY ->
                viewModel.sendSwipeGesture(direction, normX, normY, localX, localY)
            },
            onSwipeFeedbackDone = viewModel::clearLocalSwipeFeedback,
            onToggleMic = viewModel::toggleMic,
            onToggleSpeaker = viewModel::toggleSpeaker,
            onEndSession = handleExit
        )
    } else {
        HelperCodeGenerationScreen(
            uiState = uiState,
            onNavigateBack = handleExit,
            onRetry = viewModel::startNewRoom
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HelperMicPermissionScreen(
    onNavigateBack: () -> Unit,
    onRequestMic: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    Scaffold(
        containerColor = colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.helper_screen_title),
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                navigationIcon = {
                    TextButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.padding(start = 4.dp)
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
                .padding(innerPadding)
                .padding(20.dp),
            contentAlignment = Alignment.TopCenter
        ) {
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
                border = BorderStroke(1.dp, colorScheme.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Mic,
                        contentDescription = null,
                        tint = colorScheme.primary,
                        modifier = Modifier.size(48.dp)
                    )
                    Text(
                        text = stringResource(R.string.helper_mic_permission_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = stringResource(R.string.helper_mic_permission_body),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Button(
                        onClick = onRequestMic,
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colorScheme.primary,
                            contentColor = colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(60.dp)
                            .testTag("helper_allow_mic_button")
                    ) {
                        Text(
                            text = stringResource(R.string.action_allow),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HelperCodeGenerationScreen(
    uiState: HelperUiState,
    onNavigateBack: () -> Unit,
    onRetry: () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    var copiedRecently by remember { mutableStateOf(false) }

    LaunchedEffect(copiedRecently) {
        if (copiedRecently) {
            delay(2000L)
            copiedRecently = false
        }
    }

    Scaffold(
        containerColor = colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.helper_screen_title),
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                navigationIcon = {
                    TextButton(
                        onClick = onNavigateBack,
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .testTag("helper_back_button")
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
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                when (uiState.phase) {
                    HelperSessionPhase.CREATING_ROOM -> {
                        Card(
                            shape = RoundedCornerShape(22.dp),
                            colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
                            border = BorderStroke(1.dp, colorScheme.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(18.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = colorScheme.primary,
                                    strokeWidth = 4.dp,
                                    modifier = Modifier.size(48.dp)
                                )
                                Text(
                                    text = stringResource(R.string.helper_creating_room),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colorScheme.onSurface,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }

                    HelperSessionPhase.WAITING_FOR_PARENT -> {
                        // Oversized Pairing Code Card
                        Card(
                            shape = RoundedCornerShape(24.dp),
                            colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
                            border = BorderStroke(1.5.dp, colorScheme.outline),
                            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(18.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.helper_code_card_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colorScheme.onSurfaceVariant
                                )

                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = colorScheme.primaryContainer.copy(alpha = 0.65f),
                                    border = BorderStroke(1.5.dp, colorScheme.primary.copy(alpha = 0.35f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = uiState.formattedRoomCode,
                                        style = MaterialTheme.typography.displayLarge.copy(
                                            fontSize = 44.sp,
                                            letterSpacing = 4.sp
                                        ),
                                        color = colorScheme.onPrimaryContainer,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 22.dp)
                                            .testTag("helper_room_code_text")
                                    )
                                }

                                Button(
                                    onClick = {
                                        shareCodeViaWhatsApp(context, uiState.roomCode)
                                    },
                                    shape = RoundedCornerShape(16.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colorScheme.primary,
                                        contentColor = colorScheme.onPrimary
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(60.dp)
                                        .testTag("helper_share_whatsapp_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Share,
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = stringResource(R.string.helper_share_whatsapp),
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }

                                OutlinedButton(
                                    onClick = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        clipboard.setPrimaryClip(
                                            ClipData.newPlainText("SetuCare Code", uiState.roomCode)
                                        )
                                        copiedRecently = true
                                    },
                                    shape = RoundedCornerShape(16.dp),
                                    border = BorderStroke(1.5.dp, colorScheme.outline),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(58.dp)
                                        .testTag("helper_copy_code_button")
                                ) {
                                    Icon(
                                        imageVector = if (copiedRecently) Icons.Filled.Check else Icons.Filled.ContentCopy,
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = stringResource(
                                            if (copiedRecently) R.string.helper_code_copied else R.string.helper_copy_code
                                        ),
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }
                        }

                        // Animated Waiting Indicator Card
                        WaitingForParentPulseCard()

                        if (uiState.isSignalingReconnecting) {
                            ReconnectingStatusBanner(
                                text = stringResource(R.string.status_reconnecting),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    HelperSessionPhase.PEER_ENDED -> {
                        HelperStatusActionCard(
                            icon = Icons.Filled.Check,
                            title = stringResource(R.string.helper_peer_disconnected),
                            body = "Start a new code whenever your family member needs help again.",
                            isError = false,
                            onRetry = onRetry
                        )
                    }

                    HelperSessionPhase.ERROR -> {
                        HelperStatusActionCard(
                            icon = Icons.Filled.ErrorOutline,
                            title = "Could Not Connect",
                            body = uiState.errorMessage ?: "Please check your internet connection and signaling URL.",
                            isError = true,
                            onRetry = onRetry
                        )
                    }

                    else -> Unit
                }
            }
        }
    }
}

@Composable
private fun WaitingForParentPulseCard() {
    val colorScheme = MaterialTheme.colorScheme
    val transition = rememberInfiniteTransition(label = "waiting_pulse")
    val pulseAlpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colorScheme.secondaryContainer.copy(alpha = 0.65f),
        border = BorderStroke(1.dp, colorScheme.secondary.copy(alpha = 0.3f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(18.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(colorScheme.secondary.copy(alpha = pulseAlpha))
            )
            Text(
                text = stringResource(R.string.helper_waiting_message),
                style = MaterialTheme.typography.bodyLarge,
                color = colorScheme.onSecondaryContainer
            )
        }
    }
}

@Composable
private fun HelperStatusActionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    body: String,
    isError: Boolean,
    onRetry: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isError) colorScheme.errorContainer else colorScheme.surface
        ),
        border = BorderStroke(1.dp, if (isError) colorScheme.error.copy(alpha = 0.4f) else colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isError) colorScheme.error else colorScheme.primary,
                modifier = Modifier.size(44.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = if (isError) colorScheme.onErrorContainer else colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodyLarge,
                color = if (isError) colorScheme.onErrorContainer else colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = onRetry,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colorScheme.primary,
                    contentColor = colorScheme.onPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .testTag("helper_retry_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.action_retry),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

@Composable
private fun HelperLiveGuidanceScreen(
    uiState: HelperUiState,
    eglBaseContext: EglBase.Context?,
    onTapVideo: (normX: Float, normY: Float, localX: Float, localY: Float) -> Unit,
    onTapFeedbackDone: (Long) -> Unit,
    onSwipeVideo: (SwipeDirection, Float, Float, Float?, Float?) -> Unit,
    onSwipeFeedbackDone: (Long) -> Unit,
    onToggleMic: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onEndSession: () -> Unit
) {
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var frameWidth by remember { mutableIntStateOf(0) }
    var frameHeight by remember { mutableIntStateOf(0) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0E1110))
    ) {
        // Full-screen aspect-fitted video canvas with zero permanent chrome overlapping the frame
        HelperLiveVideoCanvas(
            uiState = uiState,
            eglBaseContext = eglBaseContext,
            containerSize = containerSize,
            frameWidth = frameWidth,
            frameHeight = frameHeight,
            onContainerSizeChanged = { containerSize = it },
            onFrameResolutionChanged = { w, h ->
                frameWidth = w
                frameHeight = h
            },
            onTapVideo = onTapVideo,
            onTapFeedbackDone = onTapFeedbackDone,
            onSwipeVideo = onSwipeVideo,
            onSwipeFeedbackDone = onSwipeFeedbackDone,
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        )

        HelperCollapsibleEdgeControlBar(
            isMicMuted = uiState.isMicMuted,
            isSpeakerOn = uiState.isSpeakerOn,
            onToggleMic = onToggleMic,
            onToggleSpeaker = onToggleSpeaker,
            onEndSession = onEndSession,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(bottom = 24.dp)
        )

        AnimatedVisibility(
            visible = uiState.isAnyReconnecting && !uiState.isPrivacyPaused,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 12.dp, start = 20.dp, end = 20.dp)
        ) {
            ReconnectingStatusBanner(
                text = stringResource(
                    if (uiState.isPeerReconnecting) {
                        R.string.status_peer_reconnecting
                    } else {
                        R.string.status_reconnecting
                    }
                )
            )
        }
    }
}

@Composable
private fun ReconnectingStatusBanner(
    text: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = Color(0xEB231D19),
        border = BorderStroke(1.dp, WarmTerracotta.copy(alpha = 0.7f)),
        shadowElevation = 6.dp,
        modifier = modifier.testTag("reconnecting_status_banner")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
        ) {
            CircularProgressIndicator(
                color = WarmTerracotta,
                strokeWidth = 2.dp,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = Color.White
            )
        }
    }
}

@Composable
private fun HelperCollapsibleEdgeControlBar(
    isMicMuted: Boolean,
    isSpeakerOn: Boolean,
    onToggleMic: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onEndSession: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(isExpanded, isMicMuted, isSpeakerOn) {
        if (isExpanded) {
            delay(4000L)
            isExpanded = false
        }
    }

    AnimatedContent(
        targetState = isExpanded,
        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
        label = "helper_edge_control_bar",
        modifier = modifier
    ) { expanded ->
        if (!expanded) {
            Surface(
                onClick = { isExpanded = true },
                shape = RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp),
                color = Color(0xD9141615),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .width(26.dp)
                    .height(64.dp)
                    .testTag("helper_edge_handle")
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (isMicMuted) WarmTerracotta else Color(0xFF4CAF50))
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = stringResource(R.string.overlay_pill_expand),
                        tint = Color.White.copy(alpha = 0.88f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp),
                color = Color(0xEB151816),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                shadowElevation = 10.dp,
                modifier = Modifier.testTag("helper_edge_controls")
            ) {
                Row(
                    modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = onToggleMic,
                        shape = CircleShape,
                        color = if (isMicMuted) WarmTerracotta else Color.White.copy(alpha = 0.12f),
                        modifier = Modifier
                            .size(42.dp)
                            .testTag("helper_mic_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isMicMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                                contentDescription = stringResource(
                                    if (isMicMuted) R.string.parent_mic_unmute else R.string.parent_mic_mute
                                ),
                                tint = Color.White,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }

                    Surface(
                        onClick = onToggleSpeaker,
                        shape = CircleShape,
                        color = if (isSpeakerOn) Color(0xFF2E6F40) else Color.White.copy(alpha = 0.12f),
                        modifier = Modifier
                            .size(42.dp)
                            .testTag("helper_speaker_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isSpeakerOn) {
                                    Icons.AutoMirrored.Filled.VolumeUp
                                } else {
                                    Icons.AutoMirrored.Filled.VolumeOff
                                },
                                contentDescription = stringResource(
                                    if (isSpeakerOn) R.string.parent_speaker_on else R.string.parent_speaker_off
                                ),
                                tint = Color.White,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }

                    Surface(
                        onClick = onEndSession,
                        shape = RoundedCornerShape(999.dp),
                        color = HighContrastCrimson,
                        modifier = Modifier
                            .height(42.dp)
                            .testTag("helper_end_session_button")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(horizontal = 13.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CallEnd,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.helper_end_session),
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1
                            )
                        }
                    }

                    IconButton(
                        onClick = { isExpanded = false },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = stringResource(R.string.overlay_pill_collapse),
                            tint = Color.White.copy(alpha = 0.72f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HelperLiveVideoCanvas(
    uiState: HelperUiState,
    eglBaseContext: EglBase.Context?,
    containerSize: IntSize,
    frameWidth: Int,
    frameHeight: Int,
    onContainerSizeChanged: (IntSize) -> Unit,
    onFrameResolutionChanged: (width: Int, height: Int) -> Unit,
    onTapVideo: (normX: Float, normY: Float, localX: Float, localY: Float) -> Unit,
    onTapFeedbackDone: (Long) -> Unit,
    onSwipeVideo: (SwipeDirection, Float, Float, Float?, Float?) -> Unit,
    onSwipeFeedbackDone: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .onSizeChanged(onContainerSizeChanged)
            .pointerInput(containerSize, frameWidth, frameHeight, uiState.isPrivacyPaused) {
                val swipeThresholdPx = 24.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (uiState.isPrivacyPaused) return@awaitEachGesture

                    val downPos = down.position
                    var lastPos = downPos
                    var completedNormally = false

                    while (true) {
                        val event = awaitPointerEvent()
                        val tracked = event.changes.firstOrNull { it.id == down.id }
                            ?: break
                        lastPos = tracked.position
                        if (tracked.changedToUp()) {
                            completedNormally = true
                            tracked.consume()
                            break
                        } else if (!tracked.pressed) {
                            break
                        }
                    }

                    if (!completedNormally || uiState.isPrivacyPaused) return@awaitEachGesture

                    when (val gesture = resolveVideoPointerGesture(downPos, lastPos, swipeThresholdPx)) {
                        is VideoPointerGesture.Tap -> {
                            val (normX, normY) = computeNormalizedVideoTap(
                                tapOffset = gesture.offset,
                                containerSize = containerSize,
                                videoWidth = frameWidth,
                                videoHeight = frameHeight
                            )
                            onTapVideo(normX, normY, gesture.offset.x, gesture.offset.y)
                        }
                        is VideoPointerGesture.Swipe -> {
                            val (normX, normY) = computeNormalizedVideoTap(
                                tapOffset = gesture.startOffset,
                                containerSize = containerSize,
                                videoWidth = frameWidth,
                                videoHeight = frameHeight
                            )
                            onSwipeVideo(
                                gesture.direction,
                                normX,
                                normY,
                                gesture.startOffset.x,
                                gesture.startOffset.y
                            )
                        }
                    }
                }
            }
            .testTag("helper_video_touch_surface"),
        contentAlignment = Alignment.Center
    ) {
        if (uiState.remoteVideoTrack != null && eglBaseContext != null) {
            val fittedBounds = remember(containerSize, frameWidth, frameHeight) {
                computeFittedVideoBounds(
                    containerSize = containerSize,
                    videoWidth = frameWidth,
                    videoHeight = frameHeight
                )
            }
            val videoModifier = if (fittedBounds.width > 0f && fittedBounds.height > 0f) {
                with(LocalDensity.current) {
                    Modifier.size(
                        width = fittedBounds.width.toDp(),
                        height = fittedBounds.height.toDp()
                    )
                }
            } else {
                Modifier.fillMaxSize()
            }

            RemoteScreenVideoView(
                videoTrack = uiState.remoteVideoTrack,
                eglBaseContext = eglBaseContext,
                onFrameResolutionChanged = onFrameResolutionChanged,
                modifier = videoModifier
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.padding(32.dp)
            ) {
                CircularProgressIndicator(
                    color = WarmTerracotta,
                    strokeWidth = 4.dp,
                    modifier = Modifier.size(48.dp)
                )
                Text(
                    text = stringResource(R.string.helper_connecting_video),
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
            }
        }

        // Local tap & swipe confirmation indicators on Helper's screen
        LocalTapConfirmationRipple(
            tapFeedback = uiState.localTapFeedback,
            onFinished = onTapFeedbackDone
        )

        LocalSwipeConfirmationIndicator(
            swipeFeedback = uiState.localSwipeFeedback,
            containerSize = containerSize,
            onFinished = onSwipeFeedbackDone
        )

        // Privacy Paused Overlay Banner
        AnimatedVisibility(
            visible = uiState.isPrivacyPaused,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(200))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xEB141715))
                    .padding(28.dp)
                    .testTag("helper_privacy_paused_overlay"),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Color(0xFF232925),
                    border = BorderStroke(1.5.dp, WarmTerracotta),
                    modifier = Modifier.widthIn(max = 420.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(WarmTerracotta.copy(alpha = 0.22f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Shield,
                                contentDescription = null,
                                tint = WarmTerracotta,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        Text(
                            text = stringResource(R.string.helper_privacy_paused_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = stringResource(R.string.helper_privacy_paused_body),
                            style = MaterialTheme.typography.bodyLarge,
                            color = Color(0xFFDDE3DE),
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteScreenVideoView(
    videoTrack: VideoTrack,
    eglBaseContext: EglBase.Context,
    onFrameResolutionChanged: (width: Int, height: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var activeRenderer by remember { mutableStateOf<VideoTextureViewRenderer?>(null) }

    DisposableEffect(activeRenderer, videoTrack) {
        val renderer = activeRenderer
        if (renderer != null) {
            videoTrack.addSink(renderer)
        }
        onDispose {
            if (renderer != null) {
                try {
                    videoTrack.removeSink(renderer)
                } catch (_: Exception) {
                }
            }
        }
    }

    AndroidView(
        factory = { viewContext ->
            VideoTextureViewRenderer(viewContext).apply {
                init(
                    eglBaseContext,
                    object : RendererCommon.RendererEvents {
                        override fun onFirstFrameRendered() = Unit

                        override fun onFrameResolutionChanged(
                            videoWidth: Int,
                            videoHeight: Int,
                            rotation: Int
                        ) {
                            val effectiveW = if (rotation == 90 || rotation == 270) videoHeight else videoWidth
                            val effectiveH = if (rotation == 90 || rotation == 270) videoWidth else videoHeight
                            post {
                                onFrameResolutionChanged(effectiveW, effectiveH)
                            }
                        }
                    }
                )
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                setMirror(false)
            }.also { created ->
                activeRenderer = created
            }
        },
        onRelease = { view ->
            try {
                videoTrack.removeSink(view)
            } catch (_: Exception) {
            }
            if (activeRenderer === view) {
                activeRenderer = null
            }
        },
        modifier = modifier
    )
}

@Composable
private fun LocalTapConfirmationRipple(
    tapFeedback: LocalTapFeedback?,
    onFinished: (Long) -> Unit
) {
    var visible by remember { mutableStateOf(false) }
    val pulseProgress = remember(tapFeedback?.eventId) { Animatable(0f) }

    LaunchedEffect(tapFeedback?.eventId) {
        if (tapFeedback == null) {
            visible = false
        } else {
            visible = true
            pulseProgress.snapTo(0f)
            pulseProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 620, easing = FastOutSlowInEasing)
            )
            delay(120L)
            visible = false
            delay(160L)
            onFinished(tapFeedback.eventId)
        }
    }

    val tap = tapFeedback ?: return
    val sizeDp = 52.dp
    val halfPx = with(LocalDensity.current) { (sizeDp / 2).toPx() }
    val progress = pulseProgress.value

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(100)),
        exit = fadeOut(tween(160)),
        modifier = Modifier
            .fillMaxSize()
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Canvas(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = (tap.offsetX - halfPx).roundToInt(),
                            y = (tap.offsetY - halfPx).roundToInt()
                        )
                    }
                    .size(sizeDp)
            ) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val ringRadius = 6.dp.toPx() + (size.minDimension * 0.34f * progress)
                val ringAlpha = (0.85f * (1f - progress * 0.55f)).coerceIn(0f, 1f)
                drawCircle(
                    color = WarmTerracotta.copy(alpha = ringAlpha * 0.14f),
                    radius = ringRadius,
                    center = center
                )
                drawCircle(
                    color = WarmTerracotta.copy(alpha = ringAlpha),
                    radius = ringRadius,
                    center = center,
                    style = Stroke(width = 1.5.dp.toPx())
                )
                drawCircle(
                    color = WarmTerracotta,
                    radius = 4.dp.toPx(),
                    center = center
                )
                drawCircle(
                    color = Color.White,
                    radius = 1.5.dp.toPx(),
                    center = center
                )
            }
        }
    }
}

@Composable
private fun LocalSwipeConfirmationIndicator(
    swipeFeedback: LocalSwipeFeedback?,
    containerSize: IntSize,
    onFinished: (Long) -> Unit
) {
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(swipeFeedback?.eventId) {
        if (swipeFeedback == null) {
            visible = false
        } else {
            visible = true
            delay(850L)
            visible = false
            delay(160L)
            onFinished(swipeFeedback.eventId)
        }
    }

    val swipe = swipeFeedback ?: return
    val isVertical = swipe.direction == SwipeDirection.UP || swipe.direction == SwipeDirection.DOWN
    val widthDp = if (isVertical) 42.dp else 80.dp
    val heightDp = if (isVertical) 80.dp else 42.dp
    val density = LocalDensity.current
    val widthPx = with(density) { widthDp.toPx() }
    val heightPx = with(density) { heightDp.toPx() }
    val posX = swipe.offsetX ?: (containerSize.width / 2f)
    val posY = swipe.offsetY ?: (containerSize.height / 2f)
    val maxX = (containerSize.width - widthPx).roundToInt().coerceAtLeast(0)
    val maxY = (containerSize.height - heightPx).roundToInt().coerceAtLeast(0)

    val chevronIcon = when (swipe.direction) {
        SwipeDirection.UP -> Icons.Filled.KeyboardArrowUp
        SwipeDirection.DOWN -> Icons.Filled.KeyboardArrowDown
        SwipeDirection.LEFT -> Icons.AutoMirrored.Filled.KeyboardArrowLeft
        SwipeDirection.RIGHT -> Icons.AutoMirrored.Filled.KeyboardArrowRight
    }
    val leadFirst = swipe.direction == SwipeDirection.UP || swipe.direction == SwipeDirection.LEFT
    val firstAlpha = if (leadFirst) 0.96f else 0.36f
    val secondAlpha = if (leadFirst) 0.36f else 0.96f

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(110)),
        exit = fadeOut(tween(160)),
        modifier = Modifier.fillMaxSize()
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color(0xD9141615),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = (posX - widthPx / 2f).roundToInt().coerceIn(0, maxX),
                            y = (posY - heightPx / 2f).roundToInt().coerceIn(0, maxY)
                        )
                    }
                    .size(width = widthDp, height = heightDp)
            ) {
                if (isVertical) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = chevronIcon,
                            contentDescription = null,
                            tint = WarmTerracotta.copy(alpha = firstAlpha),
                            modifier = Modifier.size(22.dp)
                        )
                        Icon(
                            imageVector = chevronIcon,
                            contentDescription = null,
                            tint = WarmTerracotta.copy(alpha = secondAlpha),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = chevronIcon,
                            contentDescription = null,
                            tint = WarmTerracotta.copy(alpha = firstAlpha),
                            modifier = Modifier.size(22.dp)
                        )
                        Icon(
                            imageVector = chevronIcon,
                            contentDescription = null,
                            tint = WarmTerracotta.copy(alpha = secondAlpha),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }
}

internal sealed interface VideoPointerGesture {
    data class Tap(val offset: Offset) : VideoPointerGesture
    data class Swipe(val direction: SwipeDirection, val startOffset: Offset) : VideoPointerGesture
}

/**
 * Classifies a completed pointer gesture without a dead zone: movements strictly below
 * [swipeThresholdPx] resolve to a tap at [downOffset], while movements at or above
 * [swipeThresholdPx] resolve to the dominant 4-way swipe direction anchored at [downOffset].
 */
internal fun resolveVideoPointerGesture(
    downOffset: Offset,
    endOffset: Offset,
    swipeThresholdPx: Float
): VideoPointerGesture {
    val dx = endOffset.x - downOffset.x
    val dy = endOffset.y - downOffset.y
    val absX = abs(dx)
    val absY = abs(dy)
    return if (max(absX, absY) >= swipeThresholdPx) {
        val direction = if (absX > absY) {
            if (dx < 0f) SwipeDirection.LEFT else SwipeDirection.RIGHT
        } else {
            if (dy < 0f) SwipeDirection.UP else SwipeDirection.DOWN
        }
        VideoPointerGesture.Swipe(direction = direction, startOffset = downOffset)
    } else {
        VideoPointerGesture.Tap(offset = downOffset)
    }
}

internal data class FittedVideoBounds(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
)

/**
 * Computes the exact aspect-fit rectangle inside [containerSize] for a video frame
 * of [videoWidth] x [videoHeight] so `VideoTextureViewRenderer` never center-crops edges.
 */
internal fun computeFittedVideoBounds(
    containerSize: IntSize,
    videoWidth: Int,
    videoHeight: Int
): FittedVideoBounds {
    if (containerSize.width <= 0 || containerSize.height <= 0) {
        return FittedVideoBounds(left = 0f, top = 0f, width = 0f, height = 0f)
    }

    val containerW = containerSize.width.toFloat()
    val containerH = containerSize.height.toFloat()

    if (videoWidth <= 0 || videoHeight <= 0) {
        return FittedVideoBounds(left = 0f, top = 0f, width = containerW, height = containerH)
    }

    val containerAspect = containerW / containerH
    val videoAspect = videoWidth.toFloat() / videoHeight.toFloat()

    val renderedW: Float
    val renderedH: Float
    val videoLeft: Float
    val videoTop: Float

    if (videoAspect > containerAspect) {
        // Letterboxed (black bars top & bottom)
        renderedW = containerW
        renderedH = containerW / videoAspect
        videoLeft = 0f
        videoTop = (containerH - renderedH) / 2f
    } else {
        // Pillarboxed (black bars left & right)
        renderedH = containerH
        renderedW = containerH * videoAspect
        videoLeft = (containerW - renderedW) / 2f
        videoTop = 0f
    }

    return FittedVideoBounds(
        left = videoLeft,
        top = videoTop,
        width = renderedW,
        height = renderedH
    )
}

/**
 * Computes exact normalized [0f..1f] coordinates inside the rendered video frame
 * when displayed with `SCALE_ASPECT_FIT` letterboxing/pillarboxing.
 */
internal fun computeNormalizedVideoTap(
    tapOffset: Offset,
    containerSize: IntSize,
    videoWidth: Int,
    videoHeight: Int
): Pair<Float, Float> {
    if (containerSize.width <= 0 || containerSize.height <= 0) return 0.5f to 0.5f
    val bounds = computeFittedVideoBounds(containerSize, videoWidth, videoHeight)
    if (bounds.width <= 0f || bounds.height <= 0f) return 0.5f to 0.5f

    val normX = ((tapOffset.x - bounds.left) / bounds.width).coerceIn(0f, 1f)
    val normY = ((tapOffset.y - bounds.top) / bounds.height).coerceIn(0f, 1f)
    return normX to normY
}

private fun shareCodeViaWhatsApp(context: Context, roomCode: String) {
    val shareBody = context.getString(
        R.string.helper_share_message,
        AppConfig.APP_DISPLAY_NAME,
        roomCode
    )

    val whatsappIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        setPackage("com.whatsapp")
        putExtra(Intent.EXTRA_TEXT, shareBody)
    }

    try {
        context.startActivity(whatsappIntent)
    } catch (_: Exception) {
        val fallbackIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, shareBody)
        }
        context.startActivity(Intent.createChooser(fallbackIntent, context.getString(R.string.helper_share_whatsapp)))
    }
}

package com.example.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.annotation.RawRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.LottieConstants
import com.airbnb.lottie.compose.animateLottieCompositionAsState
import com.airbnb.lottie.compose.rememberLottieComposition
import com.example.R
import com.example.ui.theme.DeepSageGreen
import com.example.ui.theme.HighContrastCrimson
import com.example.ui.theme.SetuCareTheme
import com.example.ui.theme.WarmTerracotta
import com.example.webrtc.SwipeDirection
import com.setucare.app.config.AppConfig
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.roundToInt

private data class ActiveTapPointer(
    val normX: Float,
    val normY: Float,
    val eventId: Long
)

private data class ActiveSwipePointer(
    val direction: SwipeDirection,
    val normX: Float,
    val normY: Float,
    val eventId: Long
)

/**
 * Manages the two native system overlay windows for Parent Mode on the Main thread:
 * 1. Full-screen transparent, 100% pass-through (`FLAG_NOT_TOUCHABLE`) tap guidance layer.
 * 2. Compact, touchable floating mini control pill (`Pause`/`Resume` + `End`) at top-end.
 */
class GestureOverlayController(
    context: Context,
    private val onTogglePrivacy: () -> Unit,
    private val onEndSession: () -> Unit,
    @RawRes private val pointerLottieResId: Int? = null
) {
    private val appContext: Context = context.applicationContext
    private val windowManager: WindowManager =
        appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var pointerView: ComposeView? = null
    private var pointerLifecycleOwner: OverlayLifecycleOwner? = null

    private var pillView: ComposeView? = null
    private var pillLifecycleOwner: OverlayLifecycleOwner? = null
    private var pillLayoutParams: WindowManager.LayoutParams? = null

    private val activeTapFlow = MutableStateFlow<ActiveTapPointer?>(null)
    private val activeSwipeFlow = MutableStateFlow<ActiveSwipePointer?>(null)
    private val privacyPausedFlow = MutableStateFlow(false)
    private var tapSequence = 0L

    fun showOverlays() {
        runOnMain {
            if (!Settings.canDrawOverlays(appContext)) {
                Log.w(TAG, "SYSTEM_ALERT_WINDOW permission not granted; skipping overlays.")
                return@runOnMain
            }
            attachPointerWindow()
            attachControlPillWindow()
        }
    }

    fun showTapAt(normalizedX: Float, normalizedY: Float) {
        runOnMain {
            if (!Settings.canDrawOverlays(appContext)) return@runOnMain
            if (pointerView == null) {
                attachPointerWindow()
            }
            tapSequence += 1L
            activeSwipeFlow.value = null
            activeTapFlow.value = ActiveTapPointer(
                normX = normalizedX.coerceIn(0f, 1f),
                normY = normalizedY.coerceIn(0f, 1f),
                eventId = tapSequence
            )
        }
    }

    fun showSwipe(direction: SwipeDirection, normalizedX: Float = 0.5f, normalizedY: Float = 0.5f) {
        runOnMain {
            if (!Settings.canDrawOverlays(appContext)) return@runOnMain
            if (pointerView == null) {
                attachPointerWindow()
            }
            tapSequence += 1L
            activeTapFlow.value = null
            activeSwipeFlow.value = ActiveSwipePointer(
                direction = direction,
                normX = normalizedX.coerceIn(0.15f, 0.85f),
                normY = normalizedY.coerceIn(0.25f, 0.75f),
                eventId = tapSequence
            )
        }
    }

    fun setPrivacyPaused(paused: Boolean) {
        privacyPausedFlow.value = paused
    }

    fun hideAll() {
        runOnMain {
            activeTapFlow.value = null
            activeSwipeFlow.value = null
            detachWindow(pointerView, pointerLifecycleOwner)
            pointerView = null
            pointerLifecycleOwner = null

            detachWindow(pillView, pillLifecycleOwner)
            pillView = null
            pillLifecycleOwner = null
            pillLayoutParams = null
        }
    }

    private fun attachPointerWindow() {
        if (pointerView != null) return

        val owner = OverlayLifecycleOwner()
        val composeView = ComposeView(appContext).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setViewTreeLifecycleOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                SetuCareTheme {
                    val activeTap by activeTapFlow.collectAsState()
                    val activeSwipe by activeSwipeFlow.collectAsState()
                    TapPointerOverlayLayer(
                        activeTap = activeTap,
                        activeSwipe = activeSwipe,
                        lottieResId = pointerLottieResId,
                        onTapExpired = { expiredId ->
                            if (activeTapFlow.value?.eventId == expiredId) {
                                activeTapFlow.value = null
                            }
                        },
                        onSwipeExpired = { expiredId ->
                            if (activeSwipeFlow.value?.eventId == expiredId) {
                                activeSwipeFlow.value = null
                            }
                        }
                    )
                }
            }
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        try {
            owner.onAttach()
            windowManager.addView(composeView, params)
            pointerView = composeView
            pointerLifecycleOwner = owner
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach tap pointer overlay window", e)
            owner.onDetach()
        }
    }

    private fun attachControlPillWindow() {
        if (pillView != null) return

        val owner = OverlayLifecycleOwner()
        val composeView = ComposeView(appContext).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setViewTreeLifecycleOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                SetuCareTheme {
                    val isPaused by privacyPausedFlow.collectAsState()
                    FloatingMiniControlPill(
                        isPrivacyPaused = isPaused,
                        onTogglePrivacy = onTogglePrivacy,
                        onEndSession = onEndSession,
                        onDrag = { dx, dy -> dragControlPill(dx, dy) }
                    )
                }
            }
        }

        val density = appContext.resources.displayMetrics.density
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = (12 * density).roundToInt()
            y = (44 * density).roundToInt()
        }

        try {
            owner.onAttach()
            windowManager.addView(composeView, params)
            pillView = composeView
            pillLifecycleOwner = owner
            pillLayoutParams = params
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach control pill overlay window", e)
            owner.onDetach()
        }
    }

    private fun dragControlPill(deltaX: Float, deltaY: Float) {
        val view = pillView ?: return
        val params = pillLayoutParams ?: return
        val (screenW, screenH) = getRealScreenSizePx()
        val maxX = (screenW - view.width).coerceAtLeast(0)
        val maxY = (screenH - view.height).coerceAtLeast(0)
        params.x = (params.x - deltaX.roundToInt()).coerceIn(0, maxX)
        params.y = (params.y + deltaY.roundToInt()).coerceIn(0, maxY)
        try {
            if (view.isAttachedToWindow) {
                windowManager.updateViewLayout(view, params)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to update control pill overlay position", e)
        }
    }

    private fun detachWindow(view: ComposeView?, owner: OverlayLifecycleOwner?) {
        if (view != null) {
            try {
                if (view.isAttachedToWindow) {
                    windowManager.removeViewImmediate(view)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error removing overlay view", e)
            }
        }
        try {
            owner?.onDetach()
        } catch (e: Exception) {
            Log.w(TAG, "Error detaching overlay lifecycle owner", e)
        }
    }

    private fun getRealScreenSizePx(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels to metrics.heightPixels
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    companion object {
        private const val TAG = "GestureOverlay"
    }
}

@Composable
private fun TapPointerOverlayLayer(
    activeTap: ActiveTapPointer?,
    activeSwipe: ActiveSwipePointer?,
    @RawRes lottieResId: Int?,
    onTapExpired: (Long) -> Unit,
    onSwipeExpired: (Long) -> Unit
) {
    var tapVisible by remember { mutableStateOf(false) }
    var swipeVisible by remember { mutableStateOf(false) }
    var overlaySize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(activeTap?.eventId) {
        if (activeTap == null) {
            tapVisible = false
        } else {
            tapVisible = true
            delay(AppConfig.POINTER_DISPLAY_DURATION_MS)
            tapVisible = false
            delay(220L)
            onTapExpired(activeTap.eventId)
        }
    }

    LaunchedEffect(activeSwipe?.eventId) {
        if (activeSwipe == null) {
            swipeVisible = false
        } else {
            swipeVisible = true
            delay(AppConfig.POINTER_DISPLAY_DURATION_MS)
            swipeVisible = false
            delay(220L)
            onSwipeExpired(activeSwipe.eventId)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { overlaySize = it }
    ) {
        val tap = activeTap
        if (tap != null && overlaySize.width > 0 && overlaySize.height > 0) {
            val pointerBoxSize = 136.dp
            val halfSizePx = with(LocalDensity.current) { (pointerBoxSize / 2).toPx() }
            val pixelX = tap.normX * overlaySize.width.toFloat()
            val pixelY = tap.normY * overlaySize.height.toFloat()

            AnimatedVisibility(
                visible = tapVisible,
                enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.65f, animationSpec = tween(180)),
                exit = fadeOut(tween(220)) + scaleOut(targetScale = 0.85f, animationSpec = tween(220)),
                modifier = Modifier.offset {
                    IntOffset(
                        x = (pixelX - halfSizePx).roundToInt(),
                        y = (pixelY - halfSizePx).roundToInt()
                    )
                }
            ) {
                Box(
                    modifier = Modifier.size(pointerBoxSize),
                    contentAlignment = Alignment.Center
                ) {
                    if (lottieResId != null) {
                        val composition by rememberLottieComposition(
                            LottieCompositionSpec.RawRes(lottieResId)
                        )
                        val progress by animateLottieCompositionAsState(
                            composition = composition,
                            iterations = LottieConstants.IterateForever
                        )
                        LottieAnimation(
                            composition = composition,
                            progress = { progress },
                            safeMode = true,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        PureComposeTapRipplePointer()
                    }
                }
            }
        }

        val swipe = activeSwipe
        if (swipe != null && overlaySize.width > 0 && overlaySize.height > 0) {
            val swipeWidth = 176.dp
            val swipeHeight = 200.dp
            val density = LocalDensity.current
            val halfW = with(density) { (swipeWidth / 2).toPx() }
            val halfH = with(density) { (swipeHeight / 2).toPx() }
            val pixelX = (swipe.normX * overlaySize.width.toFloat())
                .coerceIn(halfW, (overlaySize.width.toFloat() - halfW).coerceAtLeast(halfW))
            val pixelY = (swipe.normY * overlaySize.height.toFloat())
                .coerceIn(halfH, (overlaySize.height.toFloat() - halfH).coerceAtLeast(halfH))

            AnimatedVisibility(
                visible = swipeVisible,
                enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.8f, animationSpec = tween(180)),
                exit = fadeOut(tween(220)) + scaleOut(targetScale = 0.9f, animationSpec = tween(220)),
                modifier = Modifier.offset {
                    IntOffset(
                        x = (pixelX - halfW).roundToInt(),
                        y = (pixelY - halfH).roundToInt()
                    )
                }
            ) {
                SwipeGuideOverlayCard(
                    direction = swipe.direction,
                    modifier = Modifier.size(width = swipeWidth, height = swipeHeight)
                )
            }
        }
    }
}

@Composable
private fun SwipeGuideOverlayCard(
    direction: SwipeDirection,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "swipe_guide")
    val progress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "swipe_glide"
    )

    val travelDp = 42f
    val glideOffsetDp = if (direction == SwipeDirection.UP) {
        travelDp * (0.5f - progress)
    } else {
        travelDp * (progress - 0.5f)
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = Color(0xEC1C1B1F),
            border = BorderStroke(2.5.dp, WarmTerracotta),
            shadowElevation = 10.dp
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 58.dp, height = 96.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(WarmTerracotta.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.offset(y = glideOffsetDp.dp)
                    ) {
                        Icon(
                            imageVector = if (direction == SwipeDirection.UP) {
                                Icons.Filled.ArrowUpward
                            } else {
                                Icons.Filled.ArrowDownward
                            },
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(26.dp)
                        )
                        Icon(
                            imageVector = Icons.Filled.TouchApp,
                            contentDescription = null,
                            tint = WarmTerracotta,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = WarmTerracotta,
                    border = BorderStroke(1.5.dp, Color.White)
                ) {
                    Text(
                        text = stringResource(
                            if (direction == SwipeDirection.UP) {
                                R.string.overlay_swipe_up
                            } else {
                                R.string.overlay_swipe_down
                            }
                        ),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PureComposeTapRipplePointer() {
    val infiniteTransition = rememberInfiniteTransition(label = "tap_pointer_ripple")
    val ring1Progress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring1"
    )
    val ring2Progress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = 1050,
                delayMillis = 360,
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring2"
    )
    val bounceOffsetY by infiniteTransition.animateFloat(
        initialValue = -4f,
        targetValue = 5f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 480, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "bounce"
    )

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxRadius = size.minDimension * 0.46f

            // Outer expanding terracotta halo
            val r1 = maxRadius * (0.28f + 0.72f * ring1Progress)
            drawCircle(
                color = WarmTerracotta.copy(alpha = (1f - ring1Progress) * 0.75f),
                radius = r1,
                center = center,
                style = Stroke(width = 7.dp.toPx())
            )

            // Secondary warm amber-white inner wave
            val r2 = maxRadius * (0.22f + 0.68f * ring2Progress)
            drawCircle(
                color = Color(0xFFFFB74D).copy(alpha = (1f - ring2Progress) * 0.75f),
                radius = r2,
                center = center,
                style = Stroke(width = 5.dp.toPx())
            )

            // Soft glowing core halo
            drawCircle(
                color = WarmTerracotta.copy(alpha = 0.28f),
                radius = 24.dp.toPx(),
                center = center
            )

            // Crisp bright white + terracotta center target bullseye
            drawCircle(
                color = Color.White,
                radius = 15.dp.toPx(),
                center = center
            )
            drawCircle(
                color = WarmTerracotta,
                radius = 10.dp.toPx(),
                center = center
            )
        }

        // Bouncing touch-finger indicator just below center bullseye
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.offset(y = (34 + bounceOffsetY).dp)
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = WarmTerracotta,
                border = BorderStroke(2.dp, Color.White),
                shadowElevation = 6.dp
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.TouchApp,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.overlay_tap_here),
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun FloatingMiniControlPill(
    isPrivacyPaused: Boolean,
    onTogglePrivacy: () -> Unit,
    onEndSession: () -> Unit,
    onDrag: (Float, Float) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = Color(0xF51C1B1F),
        border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.22f)),
        modifier = Modifier
            .shadow(10.dp, RoundedCornerShape(999.dp))
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    onDrag(dragAmount.x, dragAmount.y)
                }
            }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .background(
                        color = if (isPrivacyPaused) WarmTerracotta else Color(0xFF4CAF50),
                        shape = CircleShape
                    )
            )

            Button(
                onClick = onTogglePrivacy,
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isPrivacyPaused) DeepSageGreen else WarmTerracotta,
                    contentColor = Color.White
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier
                    .height(40.dp)
                    .testTag("overlay_pill_privacy_button")
            ) {
                Icon(
                    imageVector = if (isPrivacyPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = stringResource(
                        if (isPrivacyPaused) R.string.overlay_pill_resume else R.string.overlay_pill_pause
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White
                )
            }

            Button(
                onClick = onEndSession,
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = HighContrastCrimson,
                    contentColor = Color.White
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier
                    .height(40.dp)
                    .testTag("overlay_pill_end_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.CallEnd,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.overlay_pill_end),
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White
                )
            }
        }
    }
}

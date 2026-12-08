package com.example.overlay

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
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
import androidx.compose.animation.AnimatedContent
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
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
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
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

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
 * 1. Full-screen transparent, 100% pass-through (`FLAG_NOT_TOUCHABLE`) cursor & swipe guidance layer.
 * 2. Minimal, auto-collapsing edge side-tab (`Pause`/`Resume` + `End`) docked along the screen edge.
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
    private var pointerLayoutParams: WindowManager.LayoutParams? = null

    private var pillView: ComposeView? = null
    private var pillLifecycleOwner: OverlayLifecycleOwner? = null
    private var pillLayoutParams: WindowManager.LayoutParams? = null
    private var configCallbacksRegistered: Boolean = false

    private val configurationCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            runOnMain {
                refreshOverlayBoundsForCurrentDisplay()
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onLowMemory() = Unit
    }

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
                normX = normalizedX.coerceIn(0.18f, 0.82f),
                normY = normalizedY.coerceIn(0.22f, 0.78f),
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
            unregisterConfigCallbacksIfNeeded()
            detachWindow(pointerView, pointerLifecycleOwner)
            pointerView = null
            pointerLifecycleOwner = null
            pointerLayoutParams = null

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
                        resolveRealScreenSize = ::getRealScreenSizePx,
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

        val (realW, realH) = getRealScreenSizePx()
        val params = WindowManager.LayoutParams(
            realW.coerceAtLeast(1),
            realH.coerceAtLeast(1),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                setFitInsetsTypes(0)
                setFitInsetsIgnoringVisibility(true)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        try {
            ensureConfigCallbacksRegistered()
            owner.onAttach()
            windowManager.addView(composeView, params)
            pointerView = composeView
            pointerLifecycleOwner = owner
            pointerLayoutParams = params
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
                    CollapsibleEdgeControlBar(
                        isPrivacyPaused = isPaused,
                        onTogglePrivacy = onTogglePrivacy,
                        onEndSession = onEndSession,
                        onVerticalDrag = { dy -> dragControlPillVertically(dy) }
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
            x = 0
            y = (160 * density).roundToInt()
        }

        try {
            ensureConfigCallbacksRegistered()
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

    private fun dragControlPillVertically(deltaY: Float) {
        val view = pillView ?: return
        val params = pillLayoutParams ?: return
        val (_, screenH) = getRealScreenSizePx()
        params.x = 0
        params.y = clampOverlayVerticalOffset(
            currentY = params.y + deltaY.roundToInt(),
            viewHeight = view.height,
            displayHeight = screenH
        )
        try {
            if (view.isAttachedToWindow) {
                windowManager.updateViewLayout(view, params)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to update control pill overlay position", e)
        }
    }

    private fun ensureConfigCallbacksRegistered() {
        if (!configCallbacksRegistered) {
            appContext.registerComponentCallbacks(configurationCallbacks)
            configCallbacksRegistered = true
        }
    }

    private fun unregisterConfigCallbacksIfNeeded() {
        if (configCallbacksRegistered) {
            try {
                appContext.unregisterComponentCallbacks(configurationCallbacks)
            } catch (_: Exception) {
            } finally {
                configCallbacksRegistered = false
            }
        }
    }

    private fun refreshOverlayBoundsForCurrentDisplay() {
        val (realW, realH) = getRealScreenSizePx()
        val pView = pointerView
        val pParams = pointerLayoutParams
        if (pView != null && pParams != null && pView.isAttachedToWindow) {
            val targetW = realW.coerceAtLeast(1)
            val targetH = realH.coerceAtLeast(1)
            if (pParams.width != targetW || pParams.height != targetH) {
                pParams.width = targetW
                pParams.height = targetH
                try {
                    windowManager.updateViewLayout(pView, pParams)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to resize pointer overlay window on configuration change", e)
                }
            }
        }

        val cView = pillView
        val cParams = pillLayoutParams
        if (cView != null && cParams != null && cView.isAttachedToWindow) {
            val clampedY = clampOverlayVerticalOffset(
                currentY = cParams.y,
                viewHeight = cView.height,
                displayHeight = realH
            )
            if (clampedY != cParams.y) {
                cParams.y = clampedY
                try {
                    windowManager.updateViewLayout(cView, cParams)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to clamp control pill overlay on configuration change", e)
                }
            }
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

internal data class OverlayLocalPoint(
    val x: Float,
    val y: Float
)

internal fun clampOverlayVerticalOffset(
    currentY: Int,
    viewHeight: Int,
    displayHeight: Int
): Int {
    val maxY = (displayHeight - viewHeight.coerceAtLeast(0)).coerceAtLeast(0)
    return currentY.coerceIn(0, maxY)
}

/**
 * Maps normalized physical display coordinates (`0f..1f`, matching MediaProjection capture space)
 * into coordinates local to the overlay window whose top-left screen origin is
 * `([windowOriginX], [windowOriginY])`.
 */
internal fun mapNormalizedDisplayPointToOverlayLocal(
    normX: Float,
    normY: Float,
    realDisplayWidth: Int,
    realDisplayHeight: Int,
    windowOriginX: Int,
    windowOriginY: Int,
    overlayWidth: Int,
    overlayHeight: Int
): OverlayLocalPoint {
    if (realDisplayWidth <= 0 || realDisplayHeight <= 0) {
        return OverlayLocalPoint(0f, 0f)
    }
    val maxX = (if (overlayWidth > 0) overlayWidth else realDisplayWidth).toFloat()
    val maxY = (if (overlayHeight > 0) overlayHeight else realDisplayHeight).toFloat()
    val physicalX = normX.coerceIn(0f, 1f) * realDisplayWidth.toFloat()
    val physicalY = normY.coerceIn(0f, 1f) * realDisplayHeight.toFloat()
    return OverlayLocalPoint(
        x = (physicalX - windowOriginX.toFloat()).coerceIn(0f, maxX),
        y = (physicalY - windowOriginY.toFloat()).coerceIn(0f, maxY)
    )
}

@Composable
private fun TapPointerOverlayLayer(
    activeTap: ActiveTapPointer?,
    activeSwipe: ActiveSwipePointer?,
    @RawRes lottieResId: Int?,
    resolveRealScreenSize: () -> Pair<Int, Int>,
    onTapExpired: (Long) -> Unit,
    onSwipeExpired: (Long) -> Unit
) {
    var tapVisible by remember { mutableStateOf(false) }
    var swipeVisible by remember { mutableStateOf(false) }
    var overlaySize by remember { mutableStateOf(IntSize.Zero) }
    val hostView = LocalView.current
    val screenLocation = remember { IntArray(2) }
    var windowOriginX by remember { mutableIntStateOf(0) }
    var windowOriginY by remember { mutableIntStateOf(0) }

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
            .onGloballyPositioned {
                hostView.getLocationOnScreen(screenLocation)
                windowOriginX = screenLocation[0]
                windowOriginY = screenLocation[1]
            }
    ) {
        val (realW, realH) = remember(overlaySize) { resolveRealScreenSize() }
        val tap = activeTap
        if (tap != null && overlaySize.width > 0 && overlaySize.height > 0) {
            val density = LocalDensity.current
            val mapped = mapNormalizedDisplayPointToOverlayLocal(
                normX = tap.normX,
                normY = tap.normY,
                realDisplayWidth = realW,
                realDisplayHeight = realH,
                windowOriginX = windowOriginX,
                windowOriginY = windowOriginY,
                overlayWidth = overlaySize.width,
                overlayHeight = overlaySize.height
            )
            val pixelX = mapped.x
            val pixelY = mapped.y

            if (lottieResId != null) {
                val lottieSize = 96.dp
                val halfSizePx = with(density) { (lottieSize / 2).toPx() }
                AnimatedVisibility(
                    visible = tapVisible,
                    enter = fadeIn(tween(140)) + scaleIn(initialScale = 0.75f, animationSpec = tween(160)),
                    exit = fadeOut(tween(200)) + scaleOut(targetScale = 0.9f, animationSpec = tween(200)),
                    modifier = Modifier.offset {
                        IntOffset(
                            x = (pixelX - halfSizePx).roundToInt(),
                            y = (pixelY - halfSizePx).roundToInt()
                        )
                    }
                ) {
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
                        modifier = Modifier.size(lottieSize)
                    )
                }
            } else {
                val pointerBoxSize = 72.dp
                val tipOffsetDp = 22.dp
                val tipOffsetPx = with(density) { tipOffsetDp.toPx() }
                AnimatedVisibility(
                    visible = tapVisible,
                    enter = fadeIn(tween(130)) + scaleIn(initialScale = 0.78f, animationSpec = tween(160)),
                    exit = fadeOut(tween(180)) + scaleOut(targetScale = 0.92f, animationSpec = tween(180)),
                    modifier = Modifier.offset {
                        IntOffset(
                            x = (pixelX - tipOffsetPx).roundToInt(),
                            y = (pixelY - tipOffsetPx).roundToInt()
                        )
                    }
                ) {
                    SleekTapCursorPointer(
                        tipOffsetDp = tipOffsetDp,
                        modifier = Modifier.size(pointerBoxSize)
                    )
                }
            }
        }

        val swipe = activeSwipe
        if (swipe != null && overlaySize.width > 0 && overlaySize.height > 0) {
            val isHorizontal = swipe.direction == SwipeDirection.LEFT ||
                swipe.direction == SwipeDirection.RIGHT
            val swipeWidth = if (isHorizontal) 92.dp else 42.dp
            val swipeHeight = if (isHorizontal) 42.dp else 92.dp
            val density = LocalDensity.current
            val halfW = with(density) { (swipeWidth / 2).toPx() }
            val halfH = with(density) { (swipeHeight / 2).toPx() }
            val mappedSwipe = mapNormalizedDisplayPointToOverlayLocal(
                normX = swipe.normX,
                normY = swipe.normY,
                realDisplayWidth = realW,
                realDisplayHeight = realH,
                windowOriginX = windowOriginX,
                windowOriginY = windowOriginY,
                overlayWidth = overlaySize.width,
                overlayHeight = overlaySize.height
            )
            val pixelX = mappedSwipe.x
                .coerceIn(halfW, (overlaySize.width.toFloat() - halfW).coerceAtLeast(halfW))
            val pixelY = mappedSwipe.y
                .coerceIn(halfH, (overlaySize.height.toFloat() - halfH).coerceAtLeast(halfH))

            AnimatedVisibility(
                visible = swipeVisible,
                enter = fadeIn(tween(140)) + scaleIn(initialScale = 0.85f, animationSpec = tween(170)),
                exit = fadeOut(tween(200)) + scaleOut(targetScale = 0.92f, animationSpec = tween(200)),
                modifier = Modifier.offset {
                    IntOffset(
                        x = (pixelX - halfW).roundToInt(),
                        y = (pixelY - halfH).roundToInt()
                    )
                }
            ) {
                MinimalSwipeTrailOverlay(
                    direction = swipe.direction,
                    modifier = Modifier.size(width = swipeWidth, height = swipeHeight)
                )
            }
        }
    }
}

@Composable
private fun MinimalSwipeTrailOverlay(
    direction: SwipeDirection,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "minimal_swipe")
    val progress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "swipe_progress"
    )

    val travelDp = 24f
    val glideOffsetDp = when (direction) {
        SwipeDirection.UP, SwipeDirection.LEFT -> travelDp * (0.5f - progress)
        SwipeDirection.DOWN, SwipeDirection.RIGHT -> travelDp * (progress - 0.5f)
    }
    val motionAlpha = sin(progress * PI).toFloat().coerceIn(0.25f, 1f)
    val isHorizontal = direction == SwipeDirection.LEFT || direction == SwipeDirection.RIGHT

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = Color(0xD9141615),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
        shadowElevation = 6.dp,
        modifier = modifier
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .then(
                        if (isHorizontal) {
                            Modifier.offset(x = glideOffsetDp.dp)
                        } else {
                            Modifier.offset(y = glideOffsetDp.dp)
                        }
                    )
                    .alpha(motionAlpha),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .background(WarmTerracotta.copy(alpha = 0.26f), CircleShape)
                )
                Icon(
                    imageVector = when (direction) {
                        SwipeDirection.UP -> Icons.Filled.KeyboardArrowUp
                        SwipeDirection.DOWN -> Icons.Filled.KeyboardArrowDown
                        SwipeDirection.LEFT -> Icons.AutoMirrored.Filled.KeyboardArrowLeft
                        SwipeDirection.RIGHT -> Icons.AutoMirrored.Filled.KeyboardArrowRight
                    },
                    contentDescription = stringResource(
                        when (direction) {
                            SwipeDirection.UP -> R.string.overlay_swipe_up
                            SwipeDirection.DOWN -> R.string.overlay_swipe_down
                            SwipeDirection.LEFT -> R.string.overlay_swipe_left
                            SwipeDirection.RIGHT -> R.string.overlay_swipe_right
                        }
                    ),
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
private fun SleekTapCursorPointer(
    tipOffsetDp: Dp,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "sleek_cursor")
    val ring1Progress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "cursor_ring1"
    )
    val ring2Progress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1000, delayMillis = 320, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "cursor_ring2"
    )
    val pressNudge by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 2.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 480, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "cursor_nudge"
    )

    Canvas(modifier = modifier) {
        val tipPx = tipOffsetDp.toPx()
        val tip = Offset(tipPx, tipPx)

        // Thin, crisp ripple waves centered at exact pointer tip
        drawCircle(
            color = WarmTerracotta.copy(alpha = (1f - ring1Progress) * 0.72f),
            radius = 4.dp.toPx() + 16.dp.toPx() * ring1Progress,
            center = tip,
            style = Stroke(width = 1.6.dp.toPx())
        )
        drawCircle(
            color = Color.White.copy(alpha = (1f - ring2Progress) * 0.55f),
            radius = 3.dp.toPx() + 12.dp.toPx() * ring2Progress,
            center = tip,
            style = Stroke(width = 1.2.dp.toPx())
        )
        drawCircle(
            color = WarmTerracotta,
            radius = 2.5.dp.toPx(),
            center = tip
        )

        // Precision macOS/Figma-style vector pointer arrow anchored at tip
        val cursorPath = Path().apply {
            moveTo(0f, 0f)
            lineTo(0f, 22.dp.toPx())
            lineTo(5.8.dp.toPx(), 17.dp.toPx())
            lineTo(9.8.dp.toPx(), 25.5.dp.toPx())
            lineTo(13.2.dp.toPx(), 24.dp.toPx())
            lineTo(9.2.dp.toPx(), 15.5.dp.toPx())
            lineTo(16.5.dp.toPx(), 15.2.dp.toPx())
            close()
        }

        val nudgePx = pressNudge.dp.toPx()
        translate(left = tipPx + nudgePx, top = tipPx + nudgePx) {
            translate(left = 1.2.dp.toPx(), top = 1.8.dp.toPx()) {
                drawPath(path = cursorPath, color = Color.Black.copy(alpha = 0.34f))
            }
            drawPath(
                path = cursorPath,
                color = Color.White,
                style = Stroke(
                    width = 2.4.dp.toPx(),
                    join = StrokeJoin.Round,
                    cap = StrokeCap.Round
                )
            )
            drawPath(
                path = cursorPath,
                color = Color(0xFFE05A2B)
            )
        }
    }
}

@Composable
private fun CollapsibleEdgeControlBar(
    isPrivacyPaused: Boolean,
    onTogglePrivacy: () -> Unit,
    onEndSession: () -> Unit,
    onVerticalDrag: (Float) -> Unit
) {
    var isExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(isExpanded, isPrivacyPaused) {
        if (isExpanded) {
            delay(4000L)
            isExpanded = false
        }
    }

    val edgeShape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp)

    Surface(
        shape = edgeShape,
        color = Color(0xE8151716),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
        modifier = Modifier
            .shadow(8.dp, edgeShape)
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    onVerticalDrag(dragAmount.y)
                }
            }
    ) {
        AnimatedContent(
            targetState = isExpanded,
            label = "parent_edge_sidebar"
        ) { expanded ->
            if (!expanded) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .size(width = 26.dp, height = 62.dp)
                        .clickable { isExpanded = true }
                        .testTag("overlay_pill_expand_handle")
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(
                                color = if (isPrivacyPaused) WarmTerracotta else Color(0xFF4CAF50),
                                shape = CircleShape
                            )
                    )
                    Spacer(modifier = Modifier.height(5.dp))
                    Icon(
                        imageVector = Icons.Filled.ChevronLeft,
                        contentDescription = stringResource(R.string.overlay_pill_expand),
                        tint = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
                ) {
                    Button(
                        onClick = {
                            onTogglePrivacy()
                            isExpanded = false
                        },
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isPrivacyPaused) DeepSageGreen else WarmTerracotta,
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier
                            .height(36.dp)
                            .testTag("overlay_pill_privacy_button")
                    ) {
                        Icon(
                            imageVector = if (isPrivacyPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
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
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier
                            .height(36.dp)
                            .testTag("overlay_pill_end_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CallEnd,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.overlay_pill_end),
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White
                        )
                    }

                    IconButton(
                        onClick = { isExpanded = false },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ChevronRight,
                            contentDescription = stringResource(R.string.overlay_pill_collapse),
                            tint = Color.White.copy(alpha = 0.8f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

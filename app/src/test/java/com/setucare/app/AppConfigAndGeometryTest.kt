package com.setucare.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.setucare.app.overlay.clampOverlayVerticalOffset
import com.setucare.app.overlay.mapNormalizedDisplayPointToOverlayLocal
import com.setucare.app.ui.VideoPointerGesture
import com.setucare.app.ui.computeFittedVideoBounds
import com.setucare.app.ui.computeNormalizedVideoTap
import com.setucare.app.ui.resolveVideoPointerGesture
import com.setucare.app.webrtc.SwipeDirection
import com.setucare.app.config.AppConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppConfigAndGeometryTest {

    @Test
    fun `signaling url is configured with wss endpoint and rejects placeholder`() {
        assertTrue(AppConfig.isSignalingConfigured)
        assertFalse(AppConfig.isValidSignalingUrl("wss://REPLACE_WITH_YOUR_SIGNALING_SERVER_URL"))
        assertFalse(AppConfig.isValidSignalingUrl("https://setucare-uivu.onrender.com"))
        assertEquals("SetuCare", AppConfig.APP_DISPLAY_NAME)
    }

    @Test
    fun `healthCheckUrl converts ws and wss endpoints to http health urls`() {
        assertEquals(
            "https://setucare-uivu.onrender.com/health",
            AppConfig.healthCheckUrl("wss://setucare-uivu.onrender.com")
        )
        assertEquals(
            "http://10.0.2.2:8080/health",
            AppConfig.healthCheckUrl("ws://10.0.2.2:8080/signaling")
        )
        assertNull(AppConfig.healthCheckUrl("wss://REPLACE_WITH_YOUR_SIGNALING_SERVER_URL"))
        assertNull(AppConfig.healthCheckUrl("https://setucare-uivu.onrender.com"))
        assertNull(AppConfig.healthCheckUrl(""))
    }

    @Test
    fun `computeNormalizedVideoTap accounts for pillarboxed portrait video`() {
        val (centerX, centerY) = computeNormalizedVideoTap(
            tapOffset = Offset(500f, 500f),
            containerSize = IntSize(1000, 1000),
            videoWidth = 720,
            videoHeight = 1280
        )
        assertEquals(0.5f, centerX, 0.001f)
        assertEquals(0.5f, centerY, 0.001f)

        val (leftEdgeX, topEdgeY) = computeNormalizedVideoTap(
            tapOffset = Offset(100f, 0f),
            containerSize = IntSize(1000, 1000),
            videoWidth = 720,
            videoHeight = 1280
        )
        assertEquals(0f, leftEdgeX, 0.001f)
        assertEquals(0f, topEdgeY, 0.001f)
    }

    @Test
    fun `computeNormalizedVideoTap accounts for letterboxed landscape video`() {
        val (centerX, centerY) = computeNormalizedVideoTap(
            tapOffset = Offset(500f, 500f),
            containerSize = IntSize(1000, 1000),
            videoWidth = 1280,
            videoHeight = 720
        )
        assertEquals(0.5f, centerX, 0.001f)
        assertEquals(0.5f, centerY, 0.001f)

        val (rightEdgeX, bottomEdgeY) = computeNormalizedVideoTap(
            tapOffset = Offset(1000f, 950f),
            containerSize = IntSize(1000, 1000),
            videoWidth = 1280,
            videoHeight = 720
        )
        assertEquals(1f, rightEdgeX, 0.001f)
        assertEquals(1f, bottomEdgeY, 0.001f)
    }

    @Test
    fun `computeFittedVideoBounds preserves full portrait frame when container is shorter`() {
        val bounds = computeFittedVideoBounds(
            containerSize = IntSize(1080, 1900),
            videoWidth = 720,
            videoHeight = 1600
        )
        assertEquals(1900f, bounds.height, 0.5f)
        assertEquals(855f, bounds.width, 0.5f)
        assertEquals(112.5f, bounds.left, 0.5f)
        assertEquals(0f, bounds.top, 0.5f)
    }

    @Test
    fun `mapNormalizedDisplayPointToOverlayLocal maps full-screen zero-origin coordinates accurately`() {
        val point = mapNormalizedDisplayPointToOverlayLocal(
            normX = 0.5f,
            normY = 0.75f,
            realDisplayWidth = 1080,
            realDisplayHeight = 2400,
            windowOriginX = 0,
            windowOriginY = 0,
            overlayWidth = 1080,
            overlayHeight = 2400
        )
        assertEquals(540f, point.x, 0.001f)
        assertEquals(1800f, point.y, 0.001f)
    }

    @Test
    fun `mapNormalizedDisplayPointToOverlayLocal compensates for status bar inset origin shift`() {
        val point = mapNormalizedDisplayPointToOverlayLocal(
            normX = 0.5f,
            normY = 0.5f,
            realDisplayWidth = 1080,
            realDisplayHeight = 2400,
            windowOriginX = 0,
            windowOriginY = 96,
            overlayWidth = 1080,
            overlayHeight = 2304
        )
        assertEquals(540f, point.x, 0.001f)
        assertEquals(1104f, point.y, 0.001f)
    }

    @Test
    fun `mapNormalizedDisplayPointToOverlayLocal handles invalid bounds and out-of-range inputs`() {
        val invalid = mapNormalizedDisplayPointToOverlayLocal(
            normX = 0.5f,
            normY = 0.5f,
            realDisplayWidth = 0,
            realDisplayHeight = 0,
            windowOriginX = 0,
            windowOriginY = 0,
            overlayWidth = 0,
            overlayHeight = 0
        )
        assertEquals(0f, invalid.x, 0.001f)
        assertEquals(0f, invalid.y, 0.001f)

        val clamped = mapNormalizedDisplayPointToOverlayLocal(
            normX = 1.4f,
            normY = 0.01f,
            realDisplayWidth = 1080,
            realDisplayHeight = 2400,
            windowOriginX = 0,
            windowOriginY = 96,
            overlayWidth = 1080,
            overlayHeight = 2200
        )
        assertEquals(1080f, clamped.x, 0.001f)
        assertEquals(0f, clamped.y, 0.001f)
    }

    @Test
    fun `resolveVideoPointerGesture eliminates dead zone between jittery tap and 4-way swipe`() {
        val down = Offset(400f, 600f)

        // Small jitter (< 72f threshold at xxhdpi) still resolves cleanly to Tap at downOffset
        val jitterTap = resolveVideoPointerGesture(down, Offset(440f, 630f), swipeThresholdPx = 72f)
        assertEquals(VideoPointerGesture.Tap(down), jitterTap)

        val swipeLeft = resolveVideoPointerGesture(down, Offset(310f, 610f), swipeThresholdPx = 72f)
        assertEquals(VideoPointerGesture.Swipe(SwipeDirection.LEFT, down), swipeLeft)

        val swipeRight = resolveVideoPointerGesture(down, Offset(490f, 595f), swipeThresholdPx = 72f)
        assertEquals(VideoPointerGesture.Swipe(SwipeDirection.RIGHT, down), swipeRight)

        val swipeUp = resolveVideoPointerGesture(down, Offset(405f, 510f), swipeThresholdPx = 72f)
        assertEquals(VideoPointerGesture.Swipe(SwipeDirection.UP, down), swipeUp)

        val swipeDown = resolveVideoPointerGesture(down, Offset(395f, 690f), swipeThresholdPx = 72f)
        assertEquals(VideoPointerGesture.Swipe(SwipeDirection.DOWN, down), swipeDown)
    }

    @Test
    fun `clampOverlayVerticalOffset keeps edge pill onscreen after rotation`() {
        assertEquals(900, clampOverlayVerticalOffset(currentY = 1900, viewHeight = 180, displayHeight = 1080))
        assertEquals(0, clampOverlayVerticalOffset(currentY = -50, viewHeight = 180, displayHeight = 1080))
        assertEquals(300, clampOverlayVerticalOffset(currentY = 300, viewHeight = 180, displayHeight = 2400))
    }
}

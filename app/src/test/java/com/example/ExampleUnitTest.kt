package com.example

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.example.ui.computeFittedVideoBounds
import com.example.ui.computeNormalizedVideoTap
import com.setucare.app.config.AppConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun `signaling url is configured with wss endpoint and rejects placeholder`() {
        assertTrue(AppConfig.isSignalingConfigured)
        assertFalse(AppConfig.isValidSignalingUrl("wss://REPLACE_WITH_YOUR_SIGNALING_SERVER_URL"))
        assertFalse(AppConfig.isValidSignalingUrl("https://setucare-uivu.onrender.com"))
        assertEquals("SetuCare", AppConfig.APP_DISPLAY_NAME)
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
}

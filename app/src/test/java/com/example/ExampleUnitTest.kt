package com.example

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.example.ui.computeNormalizedVideoTap
import com.setucare.app.config.AppConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun `placeholder signaling url is detected as unconfigured`() {
        assertFalse(AppConfig.isSignalingConfigured)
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
}

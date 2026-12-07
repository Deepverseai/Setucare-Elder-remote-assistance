package com.example

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import androidx.test.core.app.ApplicationProvider
import com.example.ui.computeNormalizedVideoTap
import com.setucare.app.config.AppConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app name matches SetuCare config`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals(AppConfig.APP_DISPLAY_NAME, appName)
    }

    @Test
    fun `configured signaling url passes validation`() {
        assertTrue(AppConfig.isSignalingConfigured)
        assertFalse(AppConfig.isValidSignalingUrl("wss://REPLACE_WITH_YOUR_SIGNALING_SERVER_URL"))
    }

    @Test
    fun `computeNormalizedVideoTap accounts for pillarboxed portrait video`() {
        // 1000x1000 container with 9:16 portrait video -> rendered width = 562.5, left = 218.75
        val (centerX, centerY) = computeNormalizedVideoTap(
            tapOffset = Offset(500f, 500f),
            containerSize = IntSize(1000, 1000),
            videoWidth = 720,
            videoHeight = 1280
        )
        assertEquals(0.5f, centerX, 0.001f)
        assertEquals(0.5f, centerY, 0.001f)

        // Tap inside left black pillarbox clamps cleanly to 0f
        val (leftEdgeX, topEdgeY) = computeNormalizedVideoTap(
            tapOffset = Offset(100f, 0f),
            containerSize = IntSize(1000, 1000),
            videoWidth = 720,
            videoHeight = 1280
        )
        assertEquals(0f, leftEdgeX, 0.001f)
        assertEquals(0f, topEdgeY, 0.001f)
    }
}

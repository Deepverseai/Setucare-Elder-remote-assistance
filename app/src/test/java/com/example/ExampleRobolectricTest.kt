package com.example

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.example.prefs.OnboardingPreferences
import com.example.service.ParentSessionCoordinator
import com.example.service.ParentSessionPhase
import com.example.ui.computeNormalizedVideoTap
import com.example.webrtc.DataChannelControlEvent
import com.example.webrtc.GestureProtocol
import com.example.webrtc.SwipeDirection
import com.setucare.app.config.AppConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test
    fun `gesture protocol encodes and decodes tap swipe and privacy events`() {
        val tapJson = GestureProtocol.encodeTap(0.42f, 0.88f)
        val tapEvent = GestureProtocol.decode(tapJson) as DataChannelControlEvent.Tap
        assertEquals(0.42f, tapEvent.x, 0.001f)
        assertEquals(0.88f, tapEvent.y, 0.001f)

        val swipeUpJson = GestureProtocol.encodeSwipe(SwipeDirection.UP, 0.5f, 0.6f)
        val swipeUpEvent = GestureProtocol.decode(swipeUpJson) as DataChannelControlEvent.Swipe
        assertEquals(SwipeDirection.UP, swipeUpEvent.direction)
        assertEquals(0.5f, swipeUpEvent.x, 0.001f)
        assertEquals(0.6f, swipeUpEvent.y, 0.001f)

        val swipeDownJson = GestureProtocol.encodeSwipe(SwipeDirection.DOWN)
        val swipeDownEvent = GestureProtocol.decode(swipeDownJson) as DataChannelControlEvent.Swipe
        assertEquals(SwipeDirection.DOWN, swipeDownEvent.direction)

        val swipeLeftJson = GestureProtocol.encodeSwipe(SwipeDirection.LEFT, 0.7f, 0.5f)
        val swipeLeftEvent = GestureProtocol.decode(swipeLeftJson) as DataChannelControlEvent.Swipe
        assertEquals(SwipeDirection.LEFT, swipeLeftEvent.direction)
        assertEquals(0.7f, swipeLeftEvent.x, 0.001f)

        val swipeRightJson = GestureProtocol.encodeSwipe(SwipeDirection.RIGHT, 0.3f, 0.5f)
        val swipeRightEvent = GestureProtocol.decode(swipeRightJson) as DataChannelControlEvent.Swipe
        assertEquals(SwipeDirection.RIGHT, swipeRightEvent.direction)
        assertEquals(0.3f, swipeRightEvent.x, 0.001f)

        val privacyJson = GestureProtocol.encodePrivacy(true)
        val privacyEvent = GestureProtocol.decode(privacyJson) as DataChannelControlEvent.Privacy
        assertTrue(privacyEvent.paused)

        assertNull(GestureProtocol.decode("{bad-json"))
        assertNull(GestureProtocol.decode("""{"type":"TAP","x":2.0,"y":0.5}"""))
        assertNull(GestureProtocol.decode("""{"type":"SWIPE","direction":"DIAGONAL"}"""))
    }

    @Test
    fun `parent session coordinator rejects incomplete room code`() {
        ParentSessionCoordinator.endSession()
        ParentSessionCoordinator.beginJoinRoom("123")
        val snapshot = ParentSessionCoordinator.snapshot.value
        assertEquals(ParentSessionPhase.ERROR, snapshot.phase)
        assertTrue(snapshot.errorMessage?.contains("6 digits") == true)
        ParentSessionCoordinator.endSession()
    }

    @Test
    fun `app tagline matches single line brand copy`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Helping Loved Ones, From Anywhere.", context.getString(R.string.app_tagline))
    }

    @Test
    fun `onboarding preferences default false and persist completion across instances`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = OnboardingPreferences(context)
        prefs.resetOnboarding()
        assertFalse(prefs.isOnboardingCompleted())

        prefs.markOnboardingCompleted()
        assertTrue(OnboardingPreferences(context).isOnboardingCompleted())

        OnboardingPreferences(context).resetOnboarding()
        assertFalse(OnboardingPreferences(context).isOnboardingCompleted())
    }

    @Test
    fun `brand and launcher icons preserve square aspect bounds without distortion`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val drawableIds = listOf(
            R.drawable.ic_brand_logo,
            R.drawable.ic_splash_logo,
            R.drawable.ic_launcher_foreground,
            R.drawable.ic_launcher_monochrome
        )
        for (resId in drawableIds) {
            val drawable = ContextCompat.getDrawable(context, resId)
            assertNotNull("Expected drawable resource $resId to load", drawable)
            assertTrue("Expected positive width for $resId", drawable!!.intrinsicWidth > 0)
            assertEquals(
                "Expected 1:1 square aspect ratio for $resId",
                drawable.intrinsicWidth,
                drawable.intrinsicHeight
            )
        }
    }
}

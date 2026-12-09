package com.setucare.app

import android.app.Application
import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.setucare.app.prefs.OnboardingPreferences
import com.setucare.app.service.ParentSessionCoordinator
import com.setucare.app.service.ParentSessionPhase
import com.setucare.app.signaling.SignalingClient
import com.setucare.app.ui.computeNormalizedVideoTap
import com.setucare.app.viewmodel.HelperSessionPhase
import com.setucare.app.viewmodel.HelperViewModel
import com.setucare.app.webrtc.DataChannelControlEvent
import com.setucare.app.webrtc.GestureProtocol
import com.setucare.app.webrtc.SwipeDirection
import com.setucare.app.config.AppConfig
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser
import android.os.Looper
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SessionAndPreferencesTest {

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
            R.drawable.launch_screen,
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

    @Test
    fun `parent session coordinator surfaces error when signaling drops during capture consent`() {
        ParentSessionCoordinator.endSession()
        val (server, wsUrl, serverThread) = startOneShotWsServer("""{"type":"ROOM_JOINED","roomCode":"482910"}""")
        val httpClient = OkHttpClient()

        try {
            val client = SignalingClient(
                signalingUrl = wsUrl,
                clientFactory = { httpClient },
                reconnectDelaysMs = emptyList()
            )
            ParentSessionCoordinator.beginJoinRoom("482910", client)
            val deadline = System.currentTimeMillis() + 5000L
            while (ParentSessionCoordinator.snapshot.value.phase != ParentSessionPhase.ERROR &&
                System.currentTimeMillis() < deadline
            ) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(20L)
            }
            val snap = ParentSessionCoordinator.snapshot.value
            assertEquals(ParentSessionPhase.ERROR, snap.phase)
            assertFalse(snap.errorMessage.isNullOrBlank())
        } finally {
            ParentSessionCoordinator.endSession()
            httpClient.dispatcher.executorService.shutdown()
            httpClient.connectionPool.evictAll()
            server.close()
            serverThread.join(1000)
        }
    }

    @Test
    fun `helper viewmodel transitions to error instead of hanging on unexpected socket close`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val (server, wsUrl, serverThread) = startOneShotWsServer("""{"type":"ROOM_CREATED","roomCode":"778899"}""")
        val httpClient = OkHttpClient()

        val viewModel = HelperViewModel(app) {
            SignalingClient(
                signalingUrl = wsUrl,
                clientFactory = { httpClient },
                reconnectDelaysMs = emptyList()
            )
        }
        try {
            viewModel.ensureRoomStarted()
            val deadline = System.currentTimeMillis() + 5000L
            while (viewModel.uiState.value.phase != HelperSessionPhase.ERROR &&
                System.currentTimeMillis() < deadline
            ) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(20L)
            }
            assertEquals(HelperSessionPhase.ERROR, viewModel.uiState.value.phase)
            assertFalse(viewModel.uiState.value.errorMessage.isNullOrBlank())
        } finally {
            viewModel.endSession()
            httpClient.dispatcher.executorService.shutdown()
            httpClient.connectionPool.evictAll()
            server.close()
            serverThread.join(1000)
        }
    }

    @Test
    fun `backup rules exclude onboarding shared preferences on cloud backup and transfer`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(xmlContainsExcludePath(context, R.xml.backup_rules, "setucare_onboarding_prefs.xml"))
        assertTrue(xmlContainsExcludePath(context, R.xml.data_extraction_rules, "setucare_onboarding_prefs.xml"))
    }

    private fun xmlContainsExcludePath(context: Context, xmlResId: Int, expectedPath: String): Boolean {
        val parser = context.resources.getXml(xmlResId)
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "exclude") {
                val domain = parser.getAttributeValue(null, "domain")
                val path = parser.getAttributeValue(null, "path")
                if (domain == "sharedpref" && path == expectedPath) {
                    return true
                }
            }
            event = parser.next()
        }
        return false
    }

    private fun startOneShotWsServer(initialMessageJson: String): Triple<ServerSocket, String, Thread> {
        val server = ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"))
        val wsUrl = "ws://127.0.0.1:${server.localPort}"
        val thread = Thread {
            server.accept().use { sock ->
                val input = BufferedInputStream(sock.getInputStream())
                val out = sock.getOutputStream()
                val header = ByteArrayOutputStream()
                while (true) {
                    val b = input.read()
                    if (b == -1) return@use
                    header.write(b)
                    val s = header.toString(StandardCharsets.US_ASCII.name())
                    if (s.endsWith("\r\n\r\n")) {
                        val key = s.lines().first { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }
                            .substringAfter(":").trim()
                        val accept = Base64.getEncoder().encodeToString(
                            MessageDigest.getInstance("SHA-1")
                                .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(StandardCharsets.UTF_8))
                        )
                        out.write(
                            ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n")
                                .toByteArray(StandardCharsets.US_ASCII)
                        )
                        out.flush()
                        val msg = initialMessageJson.toByteArray(StandardCharsets.UTF_8)
                        out.write(0x81)
                        out.write(msg.size)
                        out.write(msg)
                        out.flush()
                        Thread.sleep(150L)
                        out.write(byteArrayOf(0x88.toByte(), 0x00))
                        out.flush()
                        break
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        return Triple(server, wsUrl, thread)
    }
}

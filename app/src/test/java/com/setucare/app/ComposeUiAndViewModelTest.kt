package com.setucare.app

import android.app.Activity
import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.setucare.app.service.ParentSessionCoordinator
import com.setucare.app.service.ParentSessionPhase
import com.setucare.app.ui.HomeScreen
import com.setucare.app.ui.OnboardingScreen
import com.setucare.app.ui.SplashScreen
import com.setucare.app.ui.theme.SetuCareTheme
import com.setucare.app.viewmodel.ParentViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ComposeUiAndViewModelTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `splash screen shows brand tagline and invokes onFinished once`() {
        var finishedCalls = 0
        composeTestRule.setContent {
            SetuCareTheme {
                SplashScreen(onFinished = { finishedCalls += 1 })
            }
        }

        composeTestRule.onNodeWithTag("splash_brand_logo").assertIsDisplayed()
        composeTestRule.onNodeWithTag("splash_tagline_text")
            .assertIsDisplayed()
            .assertTextEquals("Helping Loved Ones, From Anywhere.")

        composeTestRule.mainClock.advanceTimeBy(1500L)
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1500L, TimeUnit.MILLISECONDS)
        composeTestRule.waitForIdle()
        assertEquals(1, finishedCalls)
    }

    @Test
    fun `home screen renders mode cards guide button and fires click callbacks`() {
        var parentClicks = 0
        var helperClicks = 0
        var guideClicks = 0

        composeTestRule.setContent {
            SetuCareTheme {
                HomeScreen(
                    onSelectParentMode = { parentClicks += 1 },
                    onSelectHelperMode = { helperClicks += 1 },
                    onOpenGuide = { guideClicks += 1 },
                    prewarmer = null
                )
            }
        }

        composeTestRule.onNodeWithTag("home_brand_logo").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_tagline_text")
            .assertIsDisplayed()
            .assertTextEquals("Helping Loved Ones, From Anywhere.")
        composeTestRule.onNodeWithTag("signaling_status_ready_chip").assertIsDisplayed()

        composeTestRule.onNodeWithTag("home_parent_mode_card").performClick()
        composeTestRule.onNodeWithTag("home_helper_mode_card").performClick()
        composeTestRule.onNodeWithTag("home_guide_button").performClick()

        assertEquals(1, parentClicks)
        assertEquals(1, helperClicks)
        assertEquals(1, guideClicks)
    }

    @Test
    fun `onboarding screen skip and replay flow invoke onFinish cleanly`() {
        var skipped = false
        composeTestRule.setContent {
            SetuCareTheme {
                OnboardingScreen(isReplay = false, onFinish = { skipped = true })
            }
        }

        composeTestRule.onNodeWithTag("onboarding_card_1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("onboarding_skip_button").performClick()
        assertTrue(skipped)
    }

    @Test
    fun `onboarding replay mode advances through 3 cards and shows Got It CTA`() {
        var doneCount = 0
        composeTestRule.setContent {
            SetuCareTheme {
                OnboardingScreen(isReplay = true, onFinish = { doneCount += 1 })
            }
        }

        composeTestRule.onNodeWithTag("onboarding_primary_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("onboarding_primary_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Got It").assertIsDisplayed()
        composeTestRule.onNodeWithTag("onboarding_primary_button").performClick()
        assertEquals(1, doneCount)
    }

    @Test
    fun `parent viewmodel filters room digits enforces permissions and maps denied consent`() {
        ParentSessionCoordinator.endSession()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ParentViewModel()

        vm.updateRoomCode("12a34b5678")
        assertEquals("123456", vm.uiState.value.roomCodeInput)
        assertFalse(vm.uiState.value.canConnect)

        vm.startConnecting()
        assertEquals(ParentSessionPhase.IDLE, vm.uiState.value.session.phase)

        vm.clearRoomCode()
        assertEquals("", vm.uiState.value.roomCodeInput)

        vm.onScreenCaptureConsentResult(context, Activity.RESULT_CANCELED, null)
        assertEquals(ParentSessionPhase.ERROR, vm.uiState.value.session.phase)
        assertEquals(
            context.getString(R.string.parent_projection_denied),
            vm.uiState.value.session.errorMessage
        )

        vm.dismissError()
        assertEquals(ParentSessionPhase.IDLE, vm.uiState.value.session.phase)
        ParentSessionCoordinator.endSession()
    }
}

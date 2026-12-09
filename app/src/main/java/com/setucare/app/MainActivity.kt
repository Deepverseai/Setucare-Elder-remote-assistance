package com.setucare.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.setucare.app.prefs.OnboardingPreferences
import com.setucare.app.ui.HelperScreen
import com.setucare.app.ui.HomeScreen
import com.setucare.app.ui.OnboardingScreen
import com.setucare.app.ui.ParentScreen
import com.setucare.app.ui.SplashScreen
import com.setucare.app.ui.theme.SetuCareTheme

const val ROUTE_SPLASH = "splash"
const val ROUTE_ONBOARDING = "onboarding"
const val ROUTE_GUIDE = "guide"
const val ROUTE_HOME = "home"
const val ROUTE_PARENT = "parent"
const val ROUTE_HELPER = "helper"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SetuCareTheme {
                SetuCareAppNavHost()
            }
        }
    }
}

@Composable
fun SetuCareAppNavHost() {
    val navController = rememberNavController()
    val context = LocalContext.current
    val onboardingPrefs = remember(context) { OnboardingPreferences(context) }

    NavHost(
        navController = navController,
        startDestination = ROUTE_SPLASH
    ) {
        composable(route = ROUTE_SPLASH) {
            SplashScreen(
                onFinished = {
                    val destination = if (onboardingPrefs.isOnboardingCompleted()) {
                        ROUTE_HOME
                    } else {
                        ROUTE_ONBOARDING
                    }
                    navController.navigate(destination) {
                        popUpTo(ROUTE_SPLASH) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            )
        }
        composable(route = ROUTE_ONBOARDING) {
            OnboardingScreen(
                isReplay = false,
                onFinish = {
                    onboardingPrefs.markOnboardingCompleted()
                    navController.navigate(ROUTE_HOME) {
                        popUpTo(ROUTE_ONBOARDING) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            )
        }
        composable(route = ROUTE_GUIDE) {
            OnboardingScreen(
                isReplay = true,
                onFinish = { navController.popBackStack() }
            )
        }
        composable(route = ROUTE_HOME) {
            HomeScreen(
                onSelectParentMode = {
                    navController.navigate(ROUTE_PARENT) { launchSingleTop = true }
                },
                onSelectHelperMode = {
                    navController.navigate(ROUTE_HELPER) { launchSingleTop = true }
                },
                onOpenGuide = {
                    navController.navigate(ROUTE_GUIDE) { launchSingleTop = true }
                }
            )
        }
        composable(route = ROUTE_PARENT) {
            ParentScreen(
                onNavigateBack = { navController.popBackStack() }
            )
        }
        composable(route = ROUTE_HELPER) {
            HelperScreen(
                onNavigateBack = { navController.popBackStack() }
            )
        }
    }
}

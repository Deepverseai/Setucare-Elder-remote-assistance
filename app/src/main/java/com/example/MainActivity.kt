package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.ui.HelperScreen
import com.example.ui.HomeScreen
import com.example.ui.ParentScreen
import com.example.ui.theme.SetuCareTheme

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

    NavHost(
        navController = navController,
        startDestination = ROUTE_HOME
    ) {
        composable(route = ROUTE_HOME) {
            HomeScreen(
                onSelectParentMode = { navController.navigate(ROUTE_PARENT) },
                onSelectHelperMode = { navController.navigate(ROUTE_HELPER) }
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

package com.mymv.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.mymv.app.ui.screens.DetailPlayerScreen
import com.mymv.app.ui.screens.OverviewScreen
import com.mymv.app.ui.screens.SeriesDetailScreen
import com.mymv.app.ui.screens.ServerConnectScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val app = application as MyMVApp
                val store = app.store
                val apiClient = app.apiClient
                val navController = rememberNavController()
                val startDest = remember { if (store.serverUrl.isNotEmpty()) "overview" else "connect" }

                NavHost(navController = navController, startDestination = startDest) {
                    composable("connect") {
                        ServerConnectScreen(
                            store = store,
                            apiClient = apiClient,
                            onConnected = {
                                navController.navigate("overview") {
                                    popUpTo(navController.graph.id) { inclusive = false }
                                    launchSingleTop = true
                                }
                            }
                        )
                    }
                    composable("overview") {
                        OverviewScreen(
                            apiClient = apiClient,
                            store = store,
                            onOpenVideo = { id, full -> navController.navigate("detail/$id?full=$full") },
                            onOpenSeries = { id -> navController.navigate("series/$id") },
                            onOpenServerSettings = { navController.navigate("connect") },
                            onUnauthorized = {
                                store.clearAuth()
                                navController.navigate("connect") {
                                    popUpTo("overview") { inclusive = true }
                                }
                            }
                        )
                    }
                    composable(
                        route = "series/{seriesId}",
                        arguments = listOf(navArgument("seriesId") { type = NavType.IntType })
                    ) { backStackEntry ->
                        val sid = backStackEntry.arguments?.getInt("seriesId") ?: return@composable
                        SeriesDetailScreen(
                            seriesId = sid,
                            apiClient = apiClient,
                            store = store,
                            onBack = { navController.popBackStack() },
                            onContinue = { id -> navController.navigate("detail/$id?full=false&resume=true") },
                            onOpenVideo = { videoId ->
                                navController.navigate("detail/$videoId?full=false")
                            },
                            onUnauthorized = {
                                store.clearAuth()
                                navController.navigate("connect") {
                                    popUpTo("overview") { inclusive = true }
                                }
                            }
                        )
                    }
                    composable(
                        route = "detail/{videoId}?full={full}&resume={resume}",
                        arguments = listOf(navArgument("videoId") { type = NavType.IntType },
                            navArgument("full") { type = NavType.BoolType; defaultValue = false },
                            navArgument("resume") { type = NavType.BoolType; defaultValue = false })
                    ) { backStackEntry ->
                        val vid = backStackEntry.arguments?.getInt("videoId") ?: return@composable
                        // Single-top navigation can reuse this entry for the next episode.
                        key(vid) {
                            DetailPlayerScreen(
                                videoId = vid,
                                explicitResume = backStackEntry.arguments?.getBoolean("resume") == true,
                                startFullscreen = backStackEntry.arguments?.getBoolean("full") == true,
                                activity = this@MainActivity,
                                store = store,
                                apiClient = apiClient,
                                onBack = { navController.popBackStack() },
                                onOpenVideo = { id ->
                                    navController.navigate("detail/$id?full=false") {
                                        launchSingleTop = true
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

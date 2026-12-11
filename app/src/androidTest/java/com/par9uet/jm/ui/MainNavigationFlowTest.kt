package com.par9uet.jm.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.navigation.NavType
import com.par9uet.jm.ui.components.BackIconButton
import com.par9uet.jm.ui.navigation.MainTab
import com.par9uet.jm.ui.navigation.openLoginForGuestTab
import com.par9uet.jm.ui.navigation.returnToHome
import com.par9uet.jm.ui.navigation.LocalMainNavController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

class MainNavigationFlowTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun guestFavoritesReturnsToTheSameHomeEntryWithEitherBackControl() {
        lateinit var controller: NavHostController
        compose.setContent {
            controller = rememberNavController()
            MaterialTheme {
                CompositionLocalProvider(LocalMainNavController provides controller) {
                    NavHost(controller, startDestination = "tab/home") {
                        composable("tab/home") {
                            Button(onClick = { controller.openLoginForGuestTab(MainTab.Collect, isSignedOut = true) }) {
                                Text("收藏")
                            }
                        }
                        composable("login?reauthenticate={reauthenticate}", arguments = listOf(navArgument("reauthenticate") {
                            type = NavType.BoolType
                            defaultValue = false
                        })) {
                            BackIconButton(onClick = { controller.popBackStack() })
                        }
                    }
                }
            }
        }
        val homeEntryId = compose.runOnIdle { controller.currentBackStackEntry?.id }
        compose.onNodeWithText("收藏").performClick()
        compose.onNodeWithContentDescription("返回上一页，长按返回首页").performClick()
        compose.onNodeWithText("收藏").assertIsDisplayed()
        compose.runOnIdle { assertEquals(homeEntryId, controller.currentBackStackEntry?.id) }

        compose.onNodeWithText("收藏").performClick()
        compose.onNodeWithContentDescription("返回上一页，长按返回首页").assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("收藏").assertIsDisplayed()
        compose.runOnIdle { assertEquals(homeEntryId, controller.currentBackStackEntry?.id) }
    }

    @Test
    fun `long back navigation target clears nested pages`() {
        lateinit var controller: androidx.navigation.NavHostController
        compose.setContent {
            controller = rememberNavController()
            MaterialTheme {
                CompositionLocalProvider(LocalMainNavController provides controller) {
                    NavHost(controller, startDestination = "tab/home") {
                        composable("tab/{name}", arguments = listOf(navArgument("name") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = "home"
                        })) {}
                        composable("detail/{id}") {}
                    }
                }
            }
        }
        compose.runOnIdle {
            controller.navigate("detail/1")
            controller.navigate("detail/2")
            controller.returnToHome()
        }
        compose.runOnIdle {
            assertEquals("tab/{name}", controller.currentDestination?.route)
            assertEquals("home", controller.currentBackStackEntry?.arguments?.getString("name"))
            assertFalse(controller.popBackStack())
        }
    }
}

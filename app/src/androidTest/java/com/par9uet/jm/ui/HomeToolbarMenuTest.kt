package com.par9uet.jm.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.rememberNavController
import com.par9uet.jm.ui.glass.GlassCaptureHost
import com.par9uet.jm.ui.navigation.LocalMainNavController
import com.par9uet.jm.ui.screens.HomeGlassTopBar
import com.par9uet.jm.ui.theme.LocalExtendedColors
import com.par9uet.jm.ui.theme.extendedColorSchemeFor
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class HomeToolbarMenuTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun tappingDirectTopBarActionsTriggersCallbacks() {
        var searchClicked = false
        var dinnerClicked = false
        var weeklyClicked = false
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(
                    LocalMainNavController provides rememberNavController(),
                    LocalExtendedColors provides extendedColorSchemeFor(MaterialTheme.colorScheme, false),
                ) {
                    GlassCaptureHost(Modifier.fillMaxSize(), sourceContent = {}, overlayContent = {
                        HomeGlassTopBar(
                            title = "Hitonsee",
                            statusBarInset = 0.dp,
                            onSearch = { searchClicked = true },
                            onDinner = { dinnerClicked = true },
                            onWeekly = { weeklyClicked = true },
                        )
                    })
                }
            }
        }
        compose.onNodeWithContentDescription("搜索").performClick()
        compose.onNodeWithContentDescription("食堂").performClick()
        compose.onNodeWithContentDescription("每周推荐").performClick()
        compose.runOnIdle {
            assertTrue(searchClicked)
            assertTrue(dinnerClicked)
            assertTrue(weeklyClicked)
        }
    }
}

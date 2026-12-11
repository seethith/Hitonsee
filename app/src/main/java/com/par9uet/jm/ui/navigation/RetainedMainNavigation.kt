package com.par9uet.jm.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController

/** Keep a single controller and saver while the app lock removes the main UI. */
@Composable
internal fun RetainedMainNavigation(visible: Boolean, content: @Composable (NavHostController) -> Unit) {
    val stateHolder = rememberSaveableStateHolder()
    // NavHost binds its controller to the Activity lifecycle. Replacing it on every unlock
    // leaves the old controller observing that same owner until the Activity is destroyed.
    val controller = rememberNavController()
    if (visible) {
        stateHolder.SaveableStateProvider("main-navigation") {
            content(controller)
        }
    }
}

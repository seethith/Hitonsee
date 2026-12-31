package com.par9uet.jm.ui.components

import android.net.Uri
import androidx.compose.runtime.Composable
import com.par9uet.jm.ui.navigation.LocalMainNavController
import com.par9uet.jm.ui.theme.ExtendedTheme

@Composable
fun ComicRoleTag(label: String) {
    val mainNavController = LocalMainNavController.current
    val family = ExtendedTheme.colors.roleTag
    RefinedDetailTagPill(
        label = label,
        containerColor = family.colorContainer,
        contentColor = family.onColorContainer,
        onClick = { mainNavController.navigate("comicSearchResult/${Uri.encode(label)}") },
    )
}

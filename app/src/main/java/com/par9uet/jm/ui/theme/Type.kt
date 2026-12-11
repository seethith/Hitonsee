package com.par9uet.jm.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle

private fun TextStyle.withTabularNumbers(): TextStyle = copy(fontFeatureSettings = "tnum")

private val BaseTypography = Typography()

/** 全局排版开启等宽数字（tnum），页码、计数、日期与编号动态更新时不抖动。 */
val AppTypography = Typography(
    displayLarge = BaseTypography.displayLarge.withTabularNumbers(),
    displayMedium = BaseTypography.displayMedium.withTabularNumbers(),
    displaySmall = BaseTypography.displaySmall.withTabularNumbers(),
    headlineLarge = BaseTypography.headlineLarge.withTabularNumbers(),
    headlineMedium = BaseTypography.headlineMedium.withTabularNumbers(),
    headlineSmall = BaseTypography.headlineSmall.withTabularNumbers(),
    titleLarge = BaseTypography.titleLarge.withTabularNumbers(),
    titleMedium = BaseTypography.titleMedium.withTabularNumbers(),
    titleSmall = BaseTypography.titleSmall.withTabularNumbers(),
    bodyLarge = BaseTypography.bodyLarge.withTabularNumbers(),
    bodyMedium = BaseTypography.bodyMedium.withTabularNumbers(),
    bodySmall = BaseTypography.bodySmall.withTabularNumbers(),
    labelLarge = BaseTypography.labelLarge.withTabularNumbers(),
    labelMedium = BaseTypography.labelMedium.withTabularNumbers(),
    labelSmall = BaseTypography.labelSmall.withTabularNumbers(),
)

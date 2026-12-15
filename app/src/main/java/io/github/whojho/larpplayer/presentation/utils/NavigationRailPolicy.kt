package io.github.whojho.larpplayer.presentation.utils

import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.window.core.layout.WindowSizeClass
import io.github.whojho.larpplayer.utils.isLargeScreen

/**
 * Whether the side navigation rail should replace the bottom navigation bar.
 *
 * Requires both a wide window and a genuinely large screen (smallest width >= 600dp) on every
 * Android version, so a phone in landscape keeps the bottom bar.
 */
@Composable
fun rememberUseNavigationRail(): Boolean {
    val isWideWindow = currentWindowAdaptiveInfo().windowSizeClass
        .isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)
    return LocalConfiguration.current.isLargeScreen() && isWideWindow
}

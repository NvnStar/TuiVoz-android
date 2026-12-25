package vn.tuivoz.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp

/** Fit the requested dp layout inside the host so edge controls stay visible and tappable. */
@Composable
internal fun TestViewport(
    width: Dp,
    height: Dp,
    maxDensity: Float = 1f,
    fontScale: Float = 1f,
    content: @Composable () -> Unit
) {
    BoxWithConstraints {
        val density = minOf(maxDensity, constraints.maxWidth / width.value, constraints.maxHeight / height.value)
        CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
            Box(Modifier.requiredSize(width, height)) { content() }
        }
    }
}

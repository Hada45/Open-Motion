package androidx.compose.animation

import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.ui.unit.Density

@Suppress("UNUSED_TYPE_PARAMETER")
fun <T> splineBasedDecay(density: Density) = DecayAnimationSpec(density.density)

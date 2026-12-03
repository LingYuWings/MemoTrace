package com.lingyuwings.memotrace.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.ui.unit.IntOffset

// Material 3 standard fast-effects spring. The MotionScheme API is internal in Material 3 1.4.
internal val standardFastEffects = spring<Float>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = 3800f,
)

internal val standardNavigation = spring<IntOffset>(dampingRatio = 0.9f, stiffness = 300f)

package com.plainbrowser.ui.designsystem

import android.graphics.Paint

/** Core Animation's `shadowRadius` in the unit of Android's shadow layer: the iPhone's is the deviation of the blur, and Android makes that of its own number. */
internal fun shadowBlur(radius: Float) = ((radius - 0.5f) / 0.57735f).coerceAtLeast(0.01f)

/** How far a soft shadow of this radius is seen past its shape. */
internal fun shadowReach(radius: Float) = radius * 3

/**
 * A soft shadow of what is drawn with this paint, drawn with it by the graphics chip (hardware layers know no `BlurMaskFilter`). With a clear paint only
 * the shadow is drawn; its [color] must let something through then, or Android takes the paint's own alpha.
 */
internal fun Paint.setSoftShadow(radius: Float, down: Float, color: Int) = setShadowLayer(shadowBlur(radius), 0f, down, color)

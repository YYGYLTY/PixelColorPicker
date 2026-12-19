package com.pixelcolorpicker.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 拖拽变糊回归：fast(256) 图不能遮挡同参数的全质量(1024) 图。 */
class PreviewSelectionTest {

    private fun sig(offsetX: Float = 0f, canvas: Int = 999) = PreviewSelection.signature(
        scale = 1f, offsetX = offsetX, offsetY = 0f, rotation = 0f,
        algorithmOrdinal = 0, customKernelOrdinal = 1, customSamples = 4,
        colorCap = 0, canvasWidth = canvas, canvasHeight = canvas,
    )

    @Test
    fun sameParams_fastMustNotShadowFull() {
        assertFalse(PreviewSelection.shouldUseFastPreview(sig(), sig()))
    }

    @Test
    fun newerParams_fastWinsDuringDrag() {
        assertTrue(PreviewSelection.shouldUseFastPreview(sig(offsetX = 0.01f), sig()))
    }

    @Test
    fun noFullYet_fastIsOnlyPicture() {
        assertTrue(PreviewSelection.shouldUseFastPreview(sig(), null))
    }

    @Test
    fun noFast_neverUseFast() {
        assertFalse(PreviewSelection.shouldUseFastPreview(null, sig()))
        assertFalse(PreviewSelection.shouldUseFastPreview(null, null))
    }

    @Test
    fun canvasResized_fastCountsAsNewer() {
        assertTrue(PreviewSelection.shouldUseFastPreview(sig(canvas = 16), sig(canvas = 999)))
    }
}

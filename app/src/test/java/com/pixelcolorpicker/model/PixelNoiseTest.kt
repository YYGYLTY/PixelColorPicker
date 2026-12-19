package com.pixelcolorpicker.model

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 噪点纯函数：强度 0 不变、Alpha 不变、透明不动、同 seed 可复现。 */
class PixelNoiseTest {

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        (a shl 24) or (r shl 16) or (g shl 8) or b

    private val sample = intArrayOf(
        argb(0xFF, 128, 128, 128),
        argb(0xFF, 0, 0, 0),
        argb(0xFF, 255, 255, 255),
        argb(0x80, 100, 150, 200),
        0x00000000,
        argb(0x00, 10, 20, 30),
    )

    @Test
    fun intensityZero_unchanged() {
        assertArrayEquals(sample, PixelNoise.apply(sample, 0f, seed = 42L))
        assertArrayEquals(sample, PixelNoise.apply(sample, -1f, seed = 7L))
    }

    @Test
    fun alphaPreserved_transparentUntouched() {
        val out = PixelNoise.apply(sample, 1f, seed = 42L)
        for (i in sample.indices) {
            assertEquals(
                "alpha[$i]",
                (sample[i] ushr 24) and 0xFF,
                (out[i] ushr 24) and 0xFF,
            )
        }
        // 完全透明的格子整格不动（含 RGB）
        assertEquals(0x00000000, out[4])
        assertEquals(sample[5], out[5])
    }

    @Test
    fun deterministic_sameSeedSameResult() {
        val a = PixelNoise.apply(sample, 0.5f, seed = 123L)
        val b = PixelNoise.apply(sample, 0.5f, seed = 123L)
        assertArrayEquals(a, b)
    }

    @Test
    fun differentSeed_differentResult() {
        val many = IntArray(256) { argb(0xFF, 128, 128, 128) }
        val a = PixelNoise.apply(many, 1f, seed = 1L)
        val b = PixelNoise.apply(many, 1f, seed = 2L)
        assertTrue(!a.contentEquals(b))
    }

    @Test
    fun inputNotMutated_channelsClamped() {
        val copy = sample.copyOf()
        val out = PixelNoise.apply(sample, 1f, seed = 99L)
        assertArrayEquals(copy, sample)
        for (px in out) {
            for (shift in listOf(16, 8, 0)) {
                val ch = (px shr shift) and 0xFF
                assertTrue(ch in 0..255)
            }
        }
    }

    @Test
    fun semiTransparent_rgbGetsNoise_alphaKept() {
        val many = IntArray(256) { argb(0x80, 128, 128, 128) }
        val out = PixelNoise.apply(many, 1f, seed = 5L)
        assertTrue(out.all { ((it ushr 24) and 0xFF) == 0x80 })
        assertTrue(out.any { it != many[0] })
    }

    @Test
    fun deltaBoundedByIntensity() {
        val many = IntArray(1024) { argb(0xFF, 128, 128, 128) }
        val intensity = 0.25f
        val maxDelta = (intensity * PixelNoise.MAX_DELTA).toInt() + 1
        val out = PixelNoise.apply(many, intensity, seed = 3L)
        for (px in out) {
            for (shift in listOf(16, 8, 0)) {
                val ch = (px shr shift) and 0xFF
                assertTrue("channel $ch", kotlin.math.abs(ch - 128) <= maxDelta)
            }
        }
    }
}

package com.pixelcolorpicker.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToastThrottleTest {

    @Test
    fun sameKeyWithinWindow_suppressed() {
        val t = ToastThrottle(windowMs = 3_000)
        assertTrue(t.tryAcquire("transparent", 0))
        assertFalse(t.tryAcquire("transparent", 500))
        assertFalse(t.tryAcquire("transparent", 2_999))
    }

    @Test
    fun sameKeyAfterWindow_allowedAgain() {
        val t = ToastThrottle(windowMs = 3_000)
        assertTrue(t.tryAcquire("transparent", 0))
        assertTrue(t.tryAcquire("transparent", 3_000))
        assertFalse(t.tryAcquire("transparent", 3_100))
    }

    @Test
    fun differentKeys_independent() {
        val t = ToastThrottle(windowMs = 3_000)
        assertTrue(t.tryAcquire("transparent", 0))
        assertTrue(t.tryAcquire("picked:#FF0000", 100))
        assertFalse(t.tryAcquire("picked:#FF0000", 200))
        assertTrue(t.tryAcquire("picked:#00FF00", 200))
    }
}

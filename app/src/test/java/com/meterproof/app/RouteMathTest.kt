package com.meterproof.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteMathTest {

    @Test
    fun thin_keeps_first_and_last_and_drops_close_points() {
        val xs = floatArrayOf(0f, 0.5f, 1f, 5f, 5.2f, 10f)
        val ys = FloatArray(6)
        val k = RouteMath.thin(xs, ys, 2f)
        assertArrayEquals(intArrayOf(0, 3, 5), k)
    }

    @Test
    fun thin_handles_empty_and_single() {
        assertEquals(0, RouteMath.thin(FloatArray(0), FloatArray(0), 2f).size)
        assertArrayEquals(intArrayOf(0), RouteMath.thin(floatArrayOf(1f), floatArrayOf(1f), 2f))
    }

    @Test
    fun arrows_are_spaced_and_never_on_last_point() {
        val xs = FloatArray(11) { it * 10f }
        val ys = FloatArray(11)
        val idx = IntArray(11) { it }
        val s = RouteMath.arrowSlots(xs, ys, idx, 30f)
        assertTrue(s.isNotEmpty())
        assertTrue(s.all { it < idx.size - 1 })
        for (i in 1 until s.size) assertTrue(s[i] - s[i - 1] >= 3)
    }

    @Test
    fun angle_points_right_and_down() {
        assertEquals(0f, RouteMath.screenAngleDeg(0f, 0f, 5f, 0f), 0.01f)
        assertEquals(90f, RouteMath.screenAngleDeg(0f, 0f, 0f, 5f), 0.01f)
    }

    @Test
    fun meters_about_111km_per_degree_latitude() {
        val d = RouteMath.totalMeters(doubleArrayOf(34.0, 35.0), doubleArrayOf(-5.0, -5.0))
        assertEquals(110_540.0, d, 1.0)
    }

    @Test
    fun reveal_is_monotonic_and_reaches_all_points() {
        var prev = 0
        for (f in 0 until 100) {
            val r = RouteMath.revealed(f, 100, 500)
            assertTrue(r >= prev)
            prev = r
        }
        assertEquals(500, RouteMath.revealed(99, 100, 500))
        assertEquals(0, RouteMath.revealed(0, 100, 0))
    }
}

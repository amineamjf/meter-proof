package com.meterproof.app.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteConfigTest {

    @Test
    fun valid_values_pass_through() {
        val c = RemoteConfig.sanitize(
            mapOf(
                "minMinutes" to 3, "maxMinutes" to 20L, "startHour" to 7, "endHour" to 18,
                "stopAfterSeconds" to 45, "syncIntervalSeconds" to 120,
                "photoOnStop" to true, "paused" to false, "privacyMode" to "FULL"
            ), 2, 30
        )
        assertEquals(3, c.minMinutes)
        assertEquals(20, c.maxMinutes)
        assertEquals(7, c.startHour)
        assertEquals(18, c.endHour)
        assertEquals(45, c.stopAfterSeconds)
        assertEquals(120, c.syncIntervalSeconds)
        assertEquals(true, c.photoOnStop)
        assertEquals(false, c.paused)
        assertEquals("FULL", c.privacyMode)
    }

    @Test
    fun out_of_range_and_wrong_types_are_ignored() {
        val c = RemoteConfig.sanitize(
            mapOf(
                "minMinutes" to 0, "maxMinutes" to 9999, "startHour" to 24, "endHour" to 0,
                "stopAfterSeconds" to 5, "syncIntervalSeconds" to 10,
                "photoOnStop" to "yes", "paused" to 1, "privacyMode" to "NONE"
            ), 2, 30
        )
        assertNull(c.minMinutes)
        assertNull(c.maxMinutes)
        assertNull(c.startHour)
        assertNull(c.endHour)
        assertNull(c.stopAfterSeconds)
        assertNull(c.syncIntervalSeconds)
        assertNull(c.photoOnStop)
        assertNull(c.paused)
        assertNull(c.privacyMode)
    }

    @Test
    fun fractional_numbers_are_rejected() {
        val c = RemoteConfig.sanitize(mapOf("startHour" to 7.5), 2, 30)
        assertNull(c.startHour)
    }

    @Test
    fun whole_doubles_are_accepted() {
        val c = RemoteConfig.sanitize(mapOf("startHour" to 7.0), 2, 30)
        assertEquals(7, c.startHour)
    }

    @Test
    fun min_greater_than_max_drops_both() {
        val c = RemoteConfig.sanitize(mapOf("minMinutes" to 40, "maxMinutes" to 10), 2, 30)
        assertNull(c.minMinutes)
        assertNull(c.maxMinutes)
    }

    @Test
    fun new_min_above_current_max_is_dropped() {
        val c = RemoteConfig.sanitize(mapOf("minMinutes" to 50), 2, 30)
        assertNull(c.minMinutes)
    }

    @Test
    fun new_max_below_current_min_is_dropped() {
        val c = RemoteConfig.sanitize(mapOf("maxMinutes" to 1), 5, 30)
        assertNull(c.maxMinutes)
    }

    @Test
    fun empty_config_changes_nothing() {
        val c = RemoteConfig.sanitize(emptyMap(), 2, 30)
        assertNull(c.minMinutes)
        assertNull(c.paused)
        assertNull(c.privacyMode)
    }

    @Test
    fun worker_minimal_accepts_only_boolean() {
        assertEquals(true, RemoteConfig.sanitize(mapOf("workerMinimal" to true), 2, 30).workerMinimal)
        assertEquals(false, RemoteConfig.sanitize(mapOf("workerMinimal" to false), 2, 30).workerMinimal)
        assertNull(RemoteConfig.sanitize(mapOf("workerMinimal" to "true"), 2, 30).workerMinimal)
        assertNull(RemoteConfig.sanitize(mapOf("workerMinimal" to 1), 2, 30).workerMinimal)
    }
}

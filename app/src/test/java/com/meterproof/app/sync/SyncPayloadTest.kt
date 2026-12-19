package com.meterproof.app.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncPayloadTest {

    private fun status(battery: Int = 80, err: String = "") =
        SyncPayload.Status(true, false, "moving", battery, 3, "0.2.0", err)

    @Test
    fun quote_escapes_special_characters() {
        assertEquals("\"a\\\"b\"", SyncPayload.quote("a\"b"))
        assertEquals("\"a\\\\b\"", SyncPayload.quote("a\\b"))
        assertEquals("\"a\\nb\"", SyncPayload.quote("a\nb"))
        assertEquals("\"\\u0001\"", SyncPayload.quote("\u0001"))
        assertEquals("\"توقف\"", SyncPayload.quote("توقف"))
    }

    @Test
    fun empty_batches_produce_empty_arrays() {
        val s = SyncPayload.build(emptyList(), emptyList(), emptyList(), status(), 4)
        assertTrue(s.contains("\"cfgv\":4"))
        assertTrue(s.contains("\"track\":[]"))
        assertTrue(s.contains("\"events\":[]"))
        assertTrue(s.contains("\"records\":[]"))
    }

    @Test
    fun lines_are_embedded_verbatim_and_comma_separated() {
        val s = SyncPayload.build(
            listOf("{\"t\":\"1\"}", "{\"t\":\"2\"}"), listOf("{\"id\":\"e\"}"), listOf("{\"id\":\"r\"}"), status(), 0
        )
        assertTrue(s.contains("\"track\":[{\"t\":\"1\"},{\"t\":\"2\"}]"))
        assertTrue(s.contains("\"events\":[{\"id\":\"e\"}]"))
        assertTrue(s.contains("\"records\":[{\"id\":\"r\"}]"))
    }

    @Test
    fun unknown_battery_is_omitted() {
        assertFalse(SyncPayload.build(emptyList(), emptyList(), emptyList(), status(battery = -1), 0).contains("battery"))
        assertTrue(SyncPayload.build(emptyList(), emptyList(), emptyList(), status(battery = 55), 0).contains("\"battery\":55"))
    }

    @Test
    fun last_error_is_escaped() {
        val s = SyncPayload.build(emptyList(), emptyList(), emptyList(), status(err = "فشل \"الكاميرا\""), 0)
        assertTrue(s.contains("\"lastError\":\"فشل \\\"الكاميرا\\\"\""))
    }

    @Test
    fun status_flags_are_written() {
        val s = SyncPayload.build(emptyList(), emptyList(), emptyList(), status(), 0)
        assertTrue(s.contains("\"sessionActive\":true"))
        assertTrue(s.contains("\"paused\":false"))
        assertTrue(s.contains("\"motion\":\"moving\""))
        assertTrue(s.contains("\"photos\":3"))
    }
}

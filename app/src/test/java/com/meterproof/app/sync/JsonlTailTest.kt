package com.meterproof.app.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class JsonlTailTest {

    private fun tmp(text: String): File {
        val f = File.createTempFile("jsonl", ".jsonl")
        f.deleteOnExit()
        f.writeText(text, Charsets.UTF_8)
        return f
    }

    @Test
    fun reads_all_complete_lines_and_advances() {
        val f = tmp("{\"a\":1}\n{\"a\":2}\n")
        val c = JsonlTail.read(f, 0L, 10)
        assertEquals(listOf("{\"a\":1}", "{\"a\":2}"), c.lines)
        assertEquals(f.length(), c.nextOffset)
    }

    @Test
    fun resumes_from_saved_offset_and_sees_only_new_lines() {
        val f = tmp("{\"a\":1}\n")
        val first = JsonlTail.read(f, 0L, 10)
        f.appendText("{\"a\":2}\n")
        val second = JsonlTail.read(f, first.nextOffset, 10)
        assertEquals(listOf("{\"a\":2}"), second.lines)
        assertEquals(f.length(), second.nextOffset)
    }

    @Test
    fun does_not_read_a_line_still_being_written() {
        val f = tmp("{\"a\":1}\n{\"a\":2")
        val c = JsonlTail.read(f, 0L, 10)
        assertEquals(listOf("{\"a\":1}"), c.lines)
        assertEquals("{\"a\":1}\n".length.toLong(), c.nextOffset)
        f.appendText("}\n")
        val d = JsonlTail.read(f, c.nextOffset, 10)
        assertEquals(listOf("{\"a\":2}"), d.lines)
    }

    @Test
    fun respects_max_lines() {
        val f = tmp("1\n2\n3\n4\n")
        val c = JsonlTail.read(f, 0L, 2)
        assertEquals(listOf("1", "2"), c.lines)
        val d = JsonlTail.read(f, c.nextOffset, 2)
        assertEquals(listOf("3", "4"), d.lines)
    }

    @Test
    fun blank_lines_are_skipped_but_consumed() {
        val f = tmp("1\n\n\n2\n")
        val c = JsonlTail.read(f, 0L, 10)
        assertEquals(listOf("1", "2"), c.lines)
        assertEquals(f.length(), c.nextOffset)
    }

    @Test
    fun missing_file_returns_nothing() {
        val c = JsonlTail.read(File("/nonexistent/none.jsonl"), 0L, 10)
        assertTrue(c.lines.isEmpty())
        assertEquals(0L, c.nextOffset)
    }

    @Test
    fun offset_beyond_file_restarts_from_zero() {
        val f = tmp("1\n2\n")
        val c = JsonlTail.read(f, 9999L, 10)
        assertEquals(listOf("1", "2"), c.lines)
    }

    @Test
    fun arabic_text_survives_utf8_round_trip() {
        val f = tmp("{\"detail\":\"توقف طويل\"}\n")
        val c = JsonlTail.read(f, 0L, 10)
        assertEquals(listOf("{\"detail\":\"توقف طويل\"}"), c.lines)
    }

    @Test
    fun nothing_new_keeps_offset() {
        val f = tmp("1\n")
        val c = JsonlTail.read(f, f.length(), 10)
        assertTrue(c.lines.isEmpty())
        assertEquals(f.length(), c.nextOffset)
    }
}

package com.meterproof.app.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskLogicTest {
    private fun c(id: String, lat: Double, lon: Double, r: Int = 30, st: String = "PENDING") =
        TaskLogic.Cand(id, lat, lon, r, st)

    @Test fun picksPointInsideRadius() {
        val p = TaskLogic.pickNear(listOf(c("a", 34.0, -5.0)), 34.0001, -5.0, 10f)
        assertEquals("a", p?.id)
    }

    @Test fun ignoresPointOutsideRadius() {
        assertNull(TaskLogic.pickNear(listOf(c("a", 34.0, -5.0)), 34.01, -5.0, 10f))
    }

    @Test fun picksNearestWhenSeveral() {
        val p = TaskLogic.pickNear(listOf(c("far", 34.0002, -5.0), c("near", 34.00005, -5.0)), 34.0, -5.0, 5f)
        assertEquals("near", p?.id)
    }

    @Test fun ignoresDoneAndSkipped() {
        val l = listOf(c("d", 34.0, -5.0, st = "DONE"), c("s", 34.0, -5.0, st = "SKIPPED"))
        assertNull(TaskLogic.pickNear(l, 34.0, -5.0, 5f))
    }

    @Test fun arrivedStillCandidateForReminder() {
        assertEquals("x", TaskLogic.pickNear(listOf(c("x", 34.0, -5.0, st = "ARRIVED")), 34.0, -5.0, 5f)?.id)
    }

    @Test fun badAccuracyIsIgnored() {
        assertNull(TaskLogic.pickNear(listOf(c("a", 34.0, -5.0)), 34.0, -5.0, 120f))
    }

    @Test fun cooldown() {
        assertFalse(TaskLogic.shouldFire(1_000L + 60_000L, 1_000L))
        assertTrue(TaskLogic.shouldFire(1_000L + TaskLogic.COOLDOWN_MS, 1_000L))
    }
}

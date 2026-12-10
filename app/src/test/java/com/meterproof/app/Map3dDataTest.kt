package com.meterproof.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Map3dDataTest {

    private fun m(id: Long, state: MeterMarkState, visited: Long, no: String = "M$id", name: String = "") =
        MeterPoint(id, no, "t", "d", 34.2, -5.7, state, null, visited, customerName = name)

    @Test fun visitOrderFollowsTimeAndSkipsUnvisited() {
        val order = Map3dData.visitOrder(
            listOf(
                m(1, MeterMarkState.DONE, 300), m(2, MeterMarkState.PENDING, 0),
                m(3, MeterMarkState.ARRIVED, 100), m(4, MeterMarkState.FLAGGED, 200)
            )
        )
        assertEquals(mapOf(3L to 1, 4L to 2, 1L to 3), order)
    }

    @Test fun metersJsonEscapesAndMarksDone() {
        val j = Map3dData.metersJson(
            listOf(m(1, MeterMarkState.DONE, 5, name = "a\"b\\c\nd"), m(2, MeterMarkState.PENDING, 0))
        )
        assertTrue(j.contains("\"nom\":\"a\\\"b\\\\c\\nd\""))
        assertTrue(j.contains("\"etat\":\"Terminé\""))
        assertTrue(j.contains("\"rep\":1"))
        assertTrue(j.contains("\"ord\":1"))
        // العداد الثاني لم يُسلَّم ولم يُزَر: لا rep ولا ord
        val second = j.substringAfter("},{")
        assertFalse(second.contains("\"rep\""))
        assertFalse(second.contains("\"ord\""))
        assertTrue(second.contains("\"etat\":\"À faire\""))
    }

    @Test fun emptyListsAreValidJson() {
        assertEquals("[]", Map3dData.metersJson(emptyList()))
        assertEquals("{\"pts\":[]}", Map3dData.trackJson(emptyList()))
    }

    @Test fun trackIsSortedAndThinnedKeepingEnds() {
        val pts = (0 until 10_000).map { TimedPoint((10_000 - it).toLong(), 34.0 + it * 1e-5, -5.0) }
        val thin = Map3dData.thin(pts.sortedBy { it.t }, 1000)
        assertTrue(thin.size <= 1000 && thin.size > 900)
        val sorted = pts.sortedBy { it.t }
        assertEquals(sorted.first(), thin.first())
        assertEquals(sorted.last(), thin.last())
    }

    @Test fun nonFinitePointsAreDropped() {
        val t = Map3dData.thin(listOf(TimedPoint(1, Double.NaN, 1.0), TimedPoint(2, 34.0, -5.0)))
        assertEquals(1, t.size)
        assertEquals("{\"pts\":[[-5.0,34.0,2]]}", Map3dData.trackJson(listOf(TimedPoint(2, 34.0, -5.0))))
    }
}

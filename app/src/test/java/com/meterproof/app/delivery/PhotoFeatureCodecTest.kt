package com.meterproof.app.delivery

import com.meterproof.app.privacy.Region
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoFeatureCodecTest {
    private val id1 = "11111111-2222-3333-4444-555555555555"
    private val id2 = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"

    private fun cand() = InvoiceCandidate(
        InvoiceFeatures(0.2f, 0.9f, 0.4f, 0.5f, 0.05f, 0.2f),
        Region(0.1f, 0.2f, 0.7f, 0.8f)
    )

    @Test fun roundTripKeepsCandidateAndNoPaper() {
        val m = linkedMapOf(id1 to PhotoFeature(cand()), id2 to PhotoFeature(null))
        val back = PhotoFeatureCodec.decode(PhotoFeatureCodec.encode(m))
        assertEquals(setOf(id1, id2), back.keys)
        assertNull(back[id2]!!.candidate)
        val c = back[id1]!!.candidate!!
        assertEquals(cand().features, c.features)
        assertEquals(cand().region, c.region)
    }

    @Test fun emptyAndBlankDecodeToEmpty() {
        assertTrue(PhotoFeatureCodec.decode("").isEmpty())
        assertTrue(PhotoFeatureCodec.decode("\n\n").isEmpty())
    }

    @Test fun otherAnalyzerVersionIsIgnoredWholesale() {
        val text = PhotoFeatureCodec.encode(mapOf(id1 to PhotoFeature(null)))
            .replaceFirst(";${PhotoFeatureCodec.ANALYZER_VERSION}", ";${PhotoFeatureCodec.ANALYZER_VERSION + 1}")
        assertTrue(PhotoFeatureCodec.decode(text).isEmpty())
    }

    @Test fun wrongHeaderIsIgnored() {
        assertTrue(PhotoFeatureCodec.decode("XX9;1\n$id1;-").isEmpty())
    }

    @Test fun corruptLinesAreSkippedNotFatal() {
        val good = PhotoFeatureCodec.encode(mapOf(id1 to PhotoFeature(cand())))
        val text = good + "\n" + listOf(
            "$id2;0.1,0.2,abc,0.4,0.5,0.6;0,0,1,1", // رقم تالف
            "$id2;0.1,0.2;0,0,1,1",                  // عدد سمات خاطئ
            "$id2;0.1,0.2,0.3,0.4,0.5,0.6;0,0,1",    // منطقة ناقصة
            "$id2;NaN,0.2,0.3,0.4,0.5,0.6;0,0,1,1",  // قيمة غير منتهية
            "not-an-id;-",
            "garbage"
        ).joinToString("\n")
        val back = PhotoFeatureCodec.decode(text)
        assertEquals(setOf(id1), back.keys)
    }

    @Test fun unsafeIdsAreNotWritten() {
        val text = PhotoFeatureCodec.encode(mapOf("x;y\nz" to PhotoFeature(null), id1 to PhotoFeature(null)))
        assertEquals(setOf(id1), PhotoFeatureCodec.decode(text).keys)
    }

    @Test fun trainRecordRoundTrip() {
        val ok = TrainRecord(10L, true, emptyList(), 0.97f, 0.9f, 20, 18)
        assertEquals(ok, TrainRecordCodec.decode(TrainRecordCodec.encode(ok)))
        val bad = TrainRecord(11L, false, listOf("LOW_PRECISION", "LOW_RECALL"), 0.6f, null, 15, 15)
        assertEquals(bad, TrainRecordCodec.decode(TrainRecordCodec.encode(bad)))
        val few = TrainRecord(12L, false, listOf("NEED_MORE_POSITIVES"), null, null, 3, 0)
        assertEquals(few, TrainRecordCodec.decode(TrainRecordCodec.encode(few)))
    }

    @Test fun trainRecordRejectsGarbage() {
        assertNull(TrainRecordCodec.decode(""))
        assertNull(TrainRecordCodec.decode("LT1;1;1;;0.9;0.9;1"))
        assertNull(TrainRecordCodec.decode("LT2;1;1;;0.9;0.9;1;1"))
        assertNull(TrainRecordCodec.decode("LT1;x;1;;0.9;0.9;1;1"))
        assertNull(TrainRecordCodec.decode("LT1;1;1;;NaN;0.9;1;1"))
        assertNotNull(TrainRecordCodec.decode("LT1;1;1;;0.9;0.9;1;1"))
    }
}

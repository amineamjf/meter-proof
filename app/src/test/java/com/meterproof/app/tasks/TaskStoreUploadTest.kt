package com.meterproof.app.tasks

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * يثبّت أن حالة رفع صورة نقطة المهمة (uploaded / uploadError) لا تُخلط: نقطة فشل رفعها فشلاً
 * دائمًا تبقى مميَّزة بذلك إلى أن تُراجَع، ولا تُعاد تلقائيًا في كل مزامنة، ولا تُعرَض أبدًا على
 * أنها رُفعت بنجاح. راجع [com.meterproof.app.sync.SyncManagerPhotoUploadTest] لجدول قرار الرموز.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TaskStoreUploadTest {

    private val ctx get() = RuntimeEnvironment.getApplication()

    private fun seedOnePoint(id: String = "p1"): Unit {
        val point = JSONObject()
            .put("id", id).put("idx", 1).put("name", "عداد تجريبي").put("meter_no", "A-1")
            .put("address", "").put("lat", 34.0).put("lon", -5.0).put("radius_m", 30).put("mode", "ASK")
            .put("status", "PENDING")
        val task = JSONObject().put("id", "t1").put("title", "مهمة").put("points", JSONArray().put(point))
        TaskStore.applyServer(ctx, 1, JSONArray().put(task))
    }

    @Test fun needingPhoto_excludesAlreadyUploaded() {
        seedOnePoint()
        TaskStore.markCaptured(ctx, "p1", "rec-1", 1000L)
        assertEquals(1, TaskStore.needingPhoto(ctx).size)
        TaskStore.markUploaded(ctx, "p1")
        assertTrue(TaskStore.needingPhoto(ctx).isEmpty())
        assertTrue(TaskStore.get(ctx, "p1")!!.uploaded)
    }

    @Test fun markUploadFailed_doesNotMarkUploaded_andStopsAutoRetry() {
        seedOnePoint()
        TaskStore.markCaptured(ctx, "p1", "rec-1", 1000L)
        TaskStore.markUploadFailed(ctx, "p1", "ملف مفقود")
        val p = TaskStore.get(ctx, "p1")!!
        assertFalse("a permanently failed upload must never be marked uploaded", p.uploaded)
        assertEquals("ملف مفقود", p.uploadError)
        assertTrue("a failed point must not be silently retried every sync", TaskStore.needingPhoto(ctx).isEmpty())
        assertEquals(1, TaskStore.uploadFailures(ctx).size)
    }

    @Test fun markUploaded_clearsAnyPriorFailureFlag() {
        seedOnePoint()
        TaskStore.markCaptured(ctx, "p1", "rec-1", 1000L)
        TaskStore.markUploadFailed(ctx, "p1", "خطأ مؤقت ظنّ أنه دائم")
        TaskStore.markUploaded(ctx, "p1")
        val p = TaskStore.get(ctx, "p1")!!
        assertTrue(p.uploaded)
        assertEquals("", p.uploadError)
    }

    @Test fun applyServer_preservesUploadErrorAcrossATaskRefresh() {
        seedOnePoint()
        TaskStore.markCaptured(ctx, "p1", "rec-1", 1000L)
        TaskStore.markUploadFailed(ctx, "p1", "صيغة غير صالحة")
        // الخادم يرسل نفس المهمة مجددًا (كما يحدث في كل مزامنة تالية)
        seedOnePoint()
        val p = TaskStore.get(ctx, "p1")!!
        assertEquals("a server task refresh must not silently resume auto-retry of a flagged failure",
            "صيغة غير صالحة", p.uploadError)
        assertFalse(p.uploaded)
    }
}

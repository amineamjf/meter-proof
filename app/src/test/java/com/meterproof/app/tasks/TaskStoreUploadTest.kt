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

    // معرّف فريد لكل اختبار (انظر الملاحظة في TaskStoreClearDirtyTest حول عزل TaskStore بين الاختبارات).
    private var seq = 0
    private fun newId(): String = "p-upload-${System.nanoTime()}-${seq++}"

    private fun seedOnePoint(id: String) {
        val point = JSONObject()
            .put("id", id).put("idx", 1).put("name", "عداد تجريبي").put("meter_no", "A-1")
            .put("address", "").put("lat", 34.0).put("lon", -5.0).put("radius_m", 30).put("mode", "ASK")
            .put("status", "PENDING")
        val task = JSONObject().put("id", "t1").put("title", "مهمة").put("points", JSONArray().put(point))
        TaskStore.applyServer(ctx, 1, JSONArray().put(task))
    }

    @Test fun needingPhoto_excludesAlreadyUploaded() {
        val id = newId()
        seedOnePoint(id)
        TaskStore.markCaptured(ctx, id, "rec-1", 1000L)
        assertEquals(1, TaskStore.needingPhoto(ctx).count { it.id == id })
        TaskStore.markUploaded(ctx, id)
        assertTrue(TaskStore.needingPhoto(ctx).none { it.id == id })
        assertTrue(TaskStore.get(ctx, id)!!.uploaded)
    }

    @Test fun markUploadFailed_doesNotMarkUploaded_andStopsAutoRetry() {
        val id = newId()
        seedOnePoint(id)
        TaskStore.markCaptured(ctx, id, "rec-1", 1000L)
        TaskStore.markUploadFailed(ctx, id, "ملف مفقود")
        val p = TaskStore.get(ctx, id)!!
        assertFalse("a permanently failed upload must never be marked uploaded", p.uploaded)
        assertEquals("ملف مفقود", p.uploadError)
        assertTrue("a failed point must not be silently retried every sync",
            TaskStore.needingPhoto(ctx).none { it.id == id })
        assertEquals(1, TaskStore.uploadFailures(ctx).count { it.id == id })
    }

    @Test fun markUploaded_clearsAnyPriorFailureFlag() {
        val id = newId()
        seedOnePoint(id)
        TaskStore.markCaptured(ctx, id, "rec-1", 1000L)
        TaskStore.markUploadFailed(ctx, id, "خطأ مؤقت ظنّ أنه دائم")
        TaskStore.markUploaded(ctx, id)
        val p = TaskStore.get(ctx, id)!!
        assertTrue(p.uploaded)
        assertEquals("", p.uploadError)
    }

    @Test fun applyServer_preservesUploadErrorAcrossATaskRefresh() {
        val id = newId()
        seedOnePoint(id)
        TaskStore.markCaptured(ctx, id, "rec-1", 1000L)
        TaskStore.markUploadFailed(ctx, id, "صيغة غير صالحة")
        // الخادم يرسل نفس المهمة مجددًا (كما يحدث في كل مزامنة تالية)
        seedOnePoint(id)
        val p = TaskStore.get(ctx, id)!!
        assertEquals("a server task refresh must not silently resume auto-retry of a flagged failure",
            "صيغة غير صالحة", p.uploadError)
        assertFalse(p.uploaded)
    }
}

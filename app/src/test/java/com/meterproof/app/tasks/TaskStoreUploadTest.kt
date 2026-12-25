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

    // --- retryUpload: طلب العامل اليدوي بعد التحذير الجديد في TaskListActivity ---

    @Test fun retryUpload_clearsErrorOnly_leavesUploadedAndRecordIdAndFileUntouched() {
        val id = newId()
        seedOnePoint(id)
        TaskStore.markCaptured(ctx, id, "rec-9", 1000L)
        TaskStore.markUploadFailed(ctx, id, "ملف مفقود")
        TaskStore.retryUpload(ctx, id)
        val p = TaskStore.get(ctx, id)!!
        assertEquals("retryUpload must clear only the error flag", "", p.uploadError)
        assertFalse("retryUpload must never fabricate a success", p.uploaded)
        assertEquals("retryUpload must not touch which evidence record this point points at",
            "rec-9", p.recordId)
    }

    @Test fun retryUpload_putsThePointBackIntoNeedingPhoto_soNextSyncAttemptsItNaturally() {
        val id = newId()
        seedOnePoint(id)
        TaskStore.markCaptured(ctx, id, "rec-1", 1000L)
        TaskStore.markUploadFailed(ctx, id, "خطأ خادم 500")
        assertTrue(TaskStore.needingPhoto(ctx).none { it.id == id })
        TaskStore.retryUpload(ctx, id)
        assertTrue("after retryUpload the point must flow through the normal upload cycle again",
            TaskStore.needingPhoto(ctx).any { it.id == id })
    }

    @Test fun retryUpload_onAPointWithNoFailure_doesNothing() {
        val id = newId()
        seedOnePoint(id)
        TaskStore.markCaptured(ctx, id, "rec-1", 1000L)
        // لا خطأ مسجَّل أصلًا (ما زالت قيد الرفع العادي)
        TaskStore.retryUpload(ctx, id)
        val p = TaskStore.get(ctx, id)!!
        assertEquals("", p.uploadError)
        assertFalse(p.uploaded)
    }

    // --- إعادة التصوير (زر «إعادة تصوير صورة الإثبات» في TaskListActivity) ---

    @Test fun recapturingAfterAFailure_clearsTheStaleErrorAndPointsAtTheNewRecord_keepingTheReading() {
        val id = newId()
        seedOnePoint(id)
        TaskStore.markCaptured(ctx, id, "rec-old-failed", 1000L)
        TaskStore.setReading(ctx, id, "12345")
        TaskStore.markUploadFailed(ctx, id, "ملف تالف")
        assertTrue(TaskStore.needingPhoto(ctx).none { it.id == id })

        // العامل يضغط «إعادة تصوير صورة الإثبات»، يلتقط صورة جديدة فعليًا (CaptureService ينشئ
        // سجل أدلة جديدًا تمامًا بمعرّف جديد ثم يستدعي markCaptured، تمامًا كأي تصوير جديد)
        TaskStore.markCaptured(ctx, id, "rec-new", 2000L)

        val p = TaskStore.get(ctx, id)!!
        assertEquals(
            "a fresh capture must point at the new evidence record, not the old failed one",
            "rec-new", p.recordId
        )
        assertEquals(
            "the stale error belonged only to the old record; it must not block the new photo",
            "", p.uploadError
        )
        assertFalse("a brand-new photo has not been attempted yet, so it is not uploaded=true", p.uploaded)
        assertEquals("the reading entered before the re-shoot must survive it", "12345", p.reading)
        assertEquals("DONE", p.status)
        assertTrue(
            "the new photo must flow through the normal upload cycle like any other capture",
            TaskStore.needingPhoto(ctx).any { it.id == id }
        )
    }

    @Test fun retryUpload_canFailAgainRepeatedly_withoutEverClaimingSuccess() {
        val id = newId()
        seedOnePoint(id)
        TaskStore.markCaptured(ctx, id, "rec-1", 1000L)
        // محاولة 1: تفشل
        TaskStore.markUploadFailed(ctx, id, "ملف مفقود")
        assertEquals("ملف مفقود", TaskStore.get(ctx, id)!!.uploadError)
        // العامل يطلب إعادة المحاولة
        TaskStore.retryUpload(ctx, id)
        assertEquals("", TaskStore.get(ctx, id)!!.uploadError)
        // محاولة 2: تفشل مجددًا (نفس السبب أو سبب آخر) — لا حلقة لا نهائية ولا نجاح وهمي
        TaskStore.markUploadFailed(ctx, id, "ملف مفقود")
        var p = TaskStore.get(ctx, id)!!
        assertEquals("ملف مفقود", p.uploadError)
        assertFalse(p.uploaded)
        assertTrue(TaskStore.needingPhoto(ctx).none { it.id == id })
        // العامل يحاول مرة ثالثة بعد إصلاح السبب فعليًا هذه المرة
        TaskStore.retryUpload(ctx, id)
        TaskStore.markUploaded(ctx, id)
        p = TaskStore.get(ctx, id)!!
        assertTrue("a third, genuinely successful retry must still be able to mark the point uploaded",
            p.uploaded)
        assertEquals("", p.uploadError)
    }
}

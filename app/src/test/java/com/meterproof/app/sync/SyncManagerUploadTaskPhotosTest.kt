package com.meterproof.app.sync

import com.meterproof.app.EvidenceStore
import com.meterproof.app.tasks.TaskStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * يغطي مسارَي الفشل المحليَّين في [SyncManager.uploadTaskPhotos] اللذين لا يحتاجان شبكة
 * فعليًا (ملف صورة مفقود، وملف أكبر من الحد المسموح): كانا سابقًا يُعلَّمان "مرفوع" رغم عدم
 * وصول أي صورة فعلية للخادم. مسارات رموز HTTP نفسها مُغطاة بلا شبكة في
 * [SyncManagerPhotoUploadTest] عبر الدالة الخالصة [SyncManager.photoUploadOutcome].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncManagerUploadTaskPhotosTest {

    private val ctx get() = RuntimeEnvironment.getApplication()

    // معرّف فريد لكل اختبار (انظر الملاحظة في TaskStoreClearDirtyTest حول عزل TaskStore بين الاختبارات).
    private var seq = 0
    private fun newId(): String = "p-photo-${System.nanoTime()}-${seq++}"

    private fun seedDonePoint(id: String, recordId: String) {
        val point = JSONObject()
            .put("id", id).put("idx", 1).put("name", "عداد تجريبي").put("meter_no", "A-1")
            .put("address", "").put("lat", 34.0).put("lon", -5.0).put("radius_m", 30).put("mode", "ASK")
            .put("status", "PENDING")
        val task = JSONObject().put("id", "t1").put("title", "مهمة").put("points", JSONArray().put(point))
        TaskStore.applyServer(ctx, 1, JSONArray().put(task))
        TaskStore.markCaptured(ctx, id, recordId, 1000L)
    }

    @Test fun missingLocalFile_isFlaggedForReview_neverMarkedUploaded() {
        val id = newId()
        seedDonePoint(id, "rec-missing-$id")
        // عمدًا: لا نكتب ملف الصورة، فتبقى store.imageFile(id) غير موجودة
        SyncManager.uploadTaskPhotos(ctx, "fake-token", EvidenceStore(ctx))
        val p = TaskStore.get(ctx, id)!!
        assertFalse("missing evidence file must never be reported as uploaded", p.uploaded)
        assertTrue("missing evidence file must be flagged for investigation", p.uploadError.isNotEmpty())
    }

    @Test fun oversizedLocalFile_isFlaggedForReview_neverMarkedUploaded() {
        val id = newId()
        val recordId = "rec-big-$id"
        seedDonePoint(id, recordId)
        val store = EvidenceStore(ctx)
        val f = store.imageFile(recordId)
        f.parentFile?.mkdirs()
        f.writeBytes(ByteArray(3_000_001))
        SyncManager.uploadTaskPhotos(ctx, "fake-token", store)
        val p = TaskStore.get(ctx, id)!!
        assertFalse("an oversized file must never be reported as uploaded", p.uploaded)
        assertTrue("an oversized file must be flagged for investigation", p.uploadError.isNotEmpty())
    }
}

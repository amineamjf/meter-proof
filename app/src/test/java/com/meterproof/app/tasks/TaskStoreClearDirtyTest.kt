package com.meterproof.app.tasks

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
 * الدليل السابق: الخادم قد يُرجع 2xx لطلب /sync حتى لو فشل تحديث نقطة مهمة بعينها في قاعدة
 * البيانات (معرّف غير مطابق لهذا الجهاز مثلًا)، وكان الهاتف ينظّف علامة dirty لكل ما أُرسل
 * بمجرد نجاح طلب /sync نفسه، فتُفقد القراءة أو الحالة من منظور الخادم دون أن يُعاد إرسالها أبدًا.
 * الإصلاح: clearDirty لا تُنظّف إلا المعرّفات التي يُمرَّر تأكيدها صراحةً (القادمة من حقل الخادم
 * الجديد taskUpdatesApplied)، لا كل ما أُرسل.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TaskStoreClearDirtyTest {

    private val ctx get() = RuntimeEnvironment.getApplication()

    // معرّف فريد لكل اختبار: TaskStore كائن مفرد (object) ذاكرته (cache) الداخلية لا تُصفَّر
    // بالضرورة بين دوال اختبار داخل نفس الفئة (يعتمد على كيفية تشغيل Robolectric)، فإعادة استخدام
    // نفس المعرّف الحرفي عبر اختبارات مختلفة قد يُسرّب حالة اختبار سابق (dirty/status) إلى هذا
    // الاختبار. معرّف جديد لكل اختبار يضمن عزلًا حقيقيًا بلا الاعتماد على تفاصيل تنفيذ الاختبار.
    private var seq = 0
    private fun newId(): String = "p-clear-${System.nanoTime()}-${seq++}"

    private fun seedOnePoint(id: String) {
        val point = JSONObject()
            .put("id", id).put("idx", 1).put("name", "عداد تجريبي").put("meter_no", "A-1")
            .put("address", "").put("lat", 34.0).put("lon", -5.0).put("radius_m", 30).put("mode", "ASK")
            .put("status", "PENDING")
        val task = JSONObject().put("id", "t1").put("title", "مهمة").put("points", JSONArray().put(point))
        TaskStore.applyServer(ctx, 1, JSONArray().put(task))
    }

    @Test fun unconfirmedUpdate_staysDirty_soItIsResentNextSync() {
        val id = newId()
        seedOnePoint(id)
        TaskStore.markArrived(ctx, id, 1000L)
        val (sentJson, _) = TaskStore.pendingUpdates(ctx)
        // الخادم ردّ 2xx لكن لم يؤكّد تحديث هذه النقطة تحديدًا (مثلًا: لم تُطابق صفًا)
        TaskStore.clearDirty(ctx, sentJson, emptyList())
        assertTrue("an update the server never confirmed must not be dropped from the resend queue",
            TaskStore.get(ctx, id)!!.dirty)
    }

    @Test fun confirmedUpdate_withNoConcurrentChange_isCleared() {
        val id = newId()
        seedOnePoint(id)
        TaskStore.markArrived(ctx, id, 1000L)
        val (sentJson, ids) = TaskStore.pendingUpdates(ctx)
        TaskStore.clearDirty(ctx, sentJson, ids)
        assertFalse(TaskStore.get(ctx, id)!!.dirty)
    }

    @Test fun confirmedUpdate_butChangedLocallyDuringTheRoundTrip_staysDirty() {
        val id = newId()
        seedOnePoint(id)
        TaskStore.markArrived(ctx, id, 1000L)
        val (sentJson, ids) = TaskStore.pendingUpdates(ctx)
        // تغيير محلي جديد يصل أثناء رحلة الشبكة (مثلًا: التُقطت الصورة قبل عودة ردّ المزامنة)
        TaskStore.markCaptured(ctx, id, "rec-9", 2000L)
        TaskStore.clearDirty(ctx, sentJson, ids)
        assertTrue("a newer local change made during the request must survive even if the server confirmed the older value",
            TaskStore.get(ctx, id)!!.dirty)
    }
}

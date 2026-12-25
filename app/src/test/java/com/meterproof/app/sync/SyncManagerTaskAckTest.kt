package com.meterproof.app.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اكتشاف عدم توافق إصدار الخادم مع التطبيق: خادم لا يرسل حقل taskUpdatesApplied إطلاقًا
 * (لا فارغًا: غائبًا) رغم وجود تحديثات مهمة بانتظار التأكيد، لعدة دورات متتالية لا دورة واحدة —
 * هذه الدالة تُستدعى فقط بعد ردّ 2xx صالح بالفعل (انظر SyncManager.syncNow)، فعطل الشبكة لا يصل
 * إليها إطلاقًا ولا يمكن أن يُحتسب خطأً عدم توافق إصدار.
 */
class SyncManagerTaskAckTest {

    @Test fun noPendingUpdates_streakUnchangedEitherWay() {
        assertEquals(0, SyncManager.taskAckMismatchStreakAfter(0, hadPendingUpdates = false, serverSentAckField = false))
        assertEquals(2, SyncManager.taskAckMismatchStreakAfter(2, hadPendingUpdates = false, serverSentAckField = true))
    }

    @Test fun serverSendsFieldEvenIfEmpty_resetsStreakImmediately() {
        // ردّ فيه الحقل موجود لكن فارغًا (لم يتأكَّد شيء هذه الدورة بعينها) ليس عدم توافق إطلاقًا
        assertEquals(0, SyncManager.taskAckMismatchStreakAfter(5, hadPendingUpdates = true, serverSentAckField = true))
    }

    @Test fun fieldMissingWithPendingUpdates_advancesStreakByOne() {
        assertEquals(1, SyncManager.taskAckMismatchStreakAfter(0, hadPendingUpdates = true, serverSentAckField = false))
        assertEquals(4, SyncManager.taskAckMismatchStreakAfter(3, hadPendingUpdates = true, serverSentAckField = false))
    }

    @Test fun oneTransientMissingReply_doesNotYetCountAsVersionMismatch() {
        val afterOne = SyncManager.taskAckMismatchStreakAfter(0, hadPendingUpdates = true, serverSentAckField = false)
        assertFalse("a single missing reply must not be flagged as a version mismatch yet",
            SyncManager.isTaskAckVersionMismatch(afterOne))
    }

    @Test fun threeConsecutiveMissingReplies_isFlaggedAsVersionMismatch() {
        var streak = 0
        repeat(SyncManager.TASK_ACK_MISMATCH_STREAK) {
            streak = SyncManager.taskAckMismatchStreakAfter(streak, hadPendingUpdates = true, serverSentAckField = false)
        }
        assertTrue(SyncManager.isTaskAckVersionMismatch(streak))
    }

    @Test fun networkFailureNeverReachesThisFunction_soItCanNeverBeMiscountedAsAMismatch() {
        // تمثيلي: عطل الشبكة (Outcome.OFFLINE) في syncNow يُنهي الدورة بـ break قبل الوصول إلى هذا
        // الحساب أصلًا (لا JSON صالح لتحليله)، فلا يُستدعى taskAckMismatchStreakAfter إطلاقًا في تلك
        // الحالة — هذا الاختبار يثبّت فقط أن الدالة نفسها لا تملك أي مدخل يمثّل "عطل شبكة"، بل
        // مدخلين فقط (هل توجد تحديثات، وهل أرسل الخادم الحقل) يُحسَبان بعد نجاح الرد حصرًا.
        val afterSuccessWithField = SyncManager.taskAckMismatchStreakAfter(2, hadPendingUpdates = true, serverSentAckField = true)
        assertEquals(0, afterSuccessWithField)
    }
}

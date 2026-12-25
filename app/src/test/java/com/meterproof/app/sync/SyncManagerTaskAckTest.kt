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
 *
 * القسم الثاني من هذا الملف يختبر taskAckMismatchStreakAfterCycle: دورة المزامنة الواحدة
 * (استدعاء واحد لـ syncNow) قد تضم عدة دفعات ناجحة (حلقة while الداخلية)؛ يجب أن تُحتسب الدورة
 * كلها كخطوة واحدة فقط في العدّاد، لا كل دفعة على حدة — فالعدّاد يتقدّم فقط عبر دورات مزامنة
 * مستقلة ومتتالية عبر الزمن، لا عبر دفعات داخل نفس الدورة.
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

    // ---- taskAckMismatchStreakAfterCycle: دورة واحدة قد تضم عدة دفعات ----

    private fun missingRound() = SyncManager.AckRoundResult(hadPendingUpdates = true, serverSentAckField = false)
    private fun ackedRound() = SyncManager.AckRoundResult(hadPendingUpdates = true, serverSentAckField = true)
    private fun noUpdatesRound() = SyncManager.AckRoundResult(hadPendingUpdates = false, serverSentAckField = false)

    @Test fun emptyRoundsList_leavesStreakUnchanged() {
        // دورة بلا أي دفعة ناجحة (عطل شبكة منذ البداية): لا تُستدعى هذه الدالة من syncNow أصلًا،
        // لكن إن استُدعيت بقائمة فارغة فالعدّاد يبقى كما هو بلا أي دليل.
        assertEquals(2, SyncManager.taskAckMismatchStreakAfterCycle(2, emptyList()))
    }

    @Test fun severalMissingBatchesInOneCycle_advanceStreakByOnlyOne() {
        // المشكلة المُصلَحة: ثلاث دفعات ناجحة كلها بلا الحقل، لكن داخل *دورة واحدة* (استدعاء واحد
        // لـ syncNow) — يجب أن تُحتسب كدورة واحدة فقط، لا ثلاث.
        val oneCycleWithThreeBatches = listOf(missingRound(), missingRound(), missingRound())
        assertEquals(1, SyncManager.taskAckMismatchStreakAfterCycle(0, oneCycleWithThreeBatches))
    }

    @Test fun anyAckedBatchInTheCycle_resetsStreakEvenIfOtherBatchesInSameCycleAreMissing() {
        // إن أرسل الخادم الحقل ولو في دفعة واحدة من دفعات الدورة، فهذا دليل كافٍ أنه يدعم البروتوكول:
        // ينقطع العدّاد فورًا، حتى لو جاءت دفعات أخرى من نفس الدورة بلا الحقل.
        val mixedCycle = listOf(missingRound(), ackedRound(), missingRound())
        assertEquals(0, SyncManager.taskAckMismatchStreakAfterCycle(5, mixedCycle))
    }

    @Test fun cycleWithNoPendingUpdatesInAnyBatch_leavesStreakUnchanged() {
        val cycle = listOf(noUpdatesRound(), noUpdatesRound())
        assertEquals(3, SyncManager.taskAckMismatchStreakAfterCycle(3, cycle))
    }

    @Test fun threeIndependentConsecutiveCycles_isWhatTriggersTheWarning_notThreeBatchesInOneCycle() {
        // ثلاث دفعات داخل دورة واحدة: لا تُطلق التحذير (تُحتسب كدورة واحدة فقط = 1).
        val oneCycleWithThreeBatches = listOf(missingRound(), missingRound(), missingRound())
        val afterOneCycle = SyncManager.taskAckMismatchStreakAfterCycle(0, oneCycleWithThreeBatches)
        assertFalse(
            "ثلاث دفعات داخل دورة مزامنة واحدة لا يجوز أن تُطلق التحذير",
            SyncManager.isTaskAckVersionMismatch(afterOneCycle)
        )

        // أما ثلاث دورات مستقلة ومتتالية (كل واحدة دفعة ناجحة واحدة بلا الحقل)، فهذا ما يُطلق التحذير.
        var streak = 0
        repeat(SyncManager.TASK_ACK_MISMATCH_STREAK) {
            streak = SyncManager.taskAckMismatchStreakAfterCycle(streak, listOf(missingRound()))
        }
        assertTrue(
            "ثلاث دورات مزامنة مستقلة ومتتالية بلا الحقل يجب أن تُطلق التحذير",
            SyncManager.isTaskAckVersionMismatch(streak)
        )
    }
}

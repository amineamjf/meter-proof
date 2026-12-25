package com.meterproof.app.sync

import com.meterproof.app.sync.SyncManager.PhotoUploadOutcome
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * الدليل السابق: ردود 404/413/415 من /photo، أو ملف محلي مفقود/كبير، كانت تُعلَّم "مرفوعة" رغم
 * عدم وصولها فعليًا للخادم. هذه الاختبارات تثبّت جدول القرار الصحيح: النجاح وحده (2xx) يُعلَّم
 * مرفوعًا؛ أخطاء الصيغة/الحجم/النقطة غير المعروفة أخطاء دائمة تحتاج مراجعة لا نجاحًا؛ وانعدام
 * الاتصال أو رفض الرمز يوقفان الدفعة لإعادة المحاولة لاحقًا دون ادّعاء أي نجاح.
 */
class SyncManagerPhotoUploadTest {

    @Test fun successCodesMarkUploaded() {
        for (code in listOf(200, 201, 204, 299)) {
            assertEquals("code $code", PhotoUploadOutcome.MARK_UPLOADED, SyncManager.photoUploadOutcome(code))
        }
    }

    @Test fun oversizedAndBadFormatAndUnknownPointArePermanentFailures_notSuccess() {
        assertEquals(PhotoUploadOutcome.MARK_FAILED, SyncManager.photoUploadOutcome(413))
        assertEquals(PhotoUploadOutcome.MARK_FAILED, SyncManager.photoUploadOutcome(415))
        assertEquals(PhotoUploadOutcome.MARK_FAILED, SyncManager.photoUploadOutcome(404))
    }

    @Test fun noNetworkStopsTheBatch_doesNotMarkUploaded() {
        assertEquals(PhotoUploadOutcome.STOP_BATCH, SyncManager.photoUploadOutcome(null))
    }

    @Test fun rejectedTokenStopsTheBatch_doesNotMarkUploaded() {
        assertEquals(PhotoUploadOutcome.STOP_BATCH, SyncManager.photoUploadOutcome(401))
    }

    @Test fun transientServerErrorRetriesLater_doesNotMarkUploadedOrFailed() {
        assertEquals(PhotoUploadOutcome.RETRY_LATER, SyncManager.photoUploadOutcome(500))
        assertEquals(PhotoUploadOutcome.RETRY_LATER, SyncManager.photoUploadOutcome(503))
    }
}

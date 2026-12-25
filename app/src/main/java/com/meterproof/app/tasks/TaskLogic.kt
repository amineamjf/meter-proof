package com.meterproof.app.tasks

import com.meterproof.app.Geo

/** منطق نقي لنقاط مهام الجولة (بلا أندرويد): من أي نقطة اقترب العامل، ومتى نكرر التنبيه. */
object TaskLogic {

    /** أسوأ دقة GPS نقبلها لاعتبار العامل «وصل». */
    const val MAX_ACC_M = 60f

    /** أقل فاصل بين تنبيهين لنفس النقطة. */
    const val COOLDOWN_MS = 10 * 60_000L

    class Cand(val id: String, val lat: Double, val lon: Double, val radius: Int, val status: String)

    /** النقطة غير المنجزة الأقرب داخل نصف قطرها، أو null. الوصول مع دقة ضعيفة لا يُعتبر. */
    fun pickNear(c: List<Cand>, lat: Double, lon: Double, acc: Float): Cand? {
        if (acc > MAX_ACC_M) return null
        var best: Cand? = null
        var bestD = Double.MAX_VALUE
        for (p in c) {
            if (p.status != "PENDING" && p.status != "ARRIVED") continue
            val d = Geo.distanceM(lat, lon, p.lat, p.lon)
            if (d <= p.radius && d < bestD) {
                best = p
                bestD = d
            }
        }
        return best
    }

    fun shouldFire(now: Long, lastFiredAt: Long): Boolean = now - lastFiredAt >= COOLDOWN_MS

    /**
     * هل تحتاج هذه النقطة فتح نافذة «صوّر العداد» لإدخال القراءة فقط (الصورة محفوظة أصلًا)؟
     * ينطبق على أي نمط (ASK أو AUTO): نقطة أُنجزت (صُوّرت) ولم تُدخَل قراءتها بعد.
     */
    fun needsReadingEntry(status: String, reading: String): Boolean = status == "DONE" && reading.isEmpty()

    /**
     * هل لا تزال صورة إثبات هذه النقطة بانتظار تأكيد الخادم؟ تشمل حالتين بنفس المعنى من منظور
     * العامل: صورة جديدة لم تُرفع بعد، أو صورة فشلت ثم طُلبت إعادة رفعها لتوّها
     * ([TaskStore.retryUpload] تمسح uploadError فقط فتعود هذه الدالة صحيحة من جديد).
     */
    fun isUploadingPhoto(status: String, recordId: String, uploaded: Boolean, uploadError: String): Boolean =
        status == "DONE" && recordId.isNotEmpty() && !uploaded && uploadError.isEmpty()
}

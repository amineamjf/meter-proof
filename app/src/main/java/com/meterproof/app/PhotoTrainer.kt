package com.meterproof.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.meterproof.app.PhotoLabels.Label
import com.meterproof.app.delivery.DeliveryStore
import com.meterproof.app.delivery.InvoiceAnalyzer
import com.meterproof.app.delivery.InvoiceTrainer
import com.meterproof.app.delivery.PhotoFeature
import java.io.File

/**
 * استخراج سمات الفاتورة من صورة محفوظة على الجهاز. لا يكتب شيئًا ولا يعدّل الصورة؛ البكسلات في الذاكرة
 * فقط وتُصفَّر بعد الاستعمال.
 *
 * الإطار بحد أقصى 1280 بكسلًا للضلع الأطول، مثل إطارات الكاشف الحي (PrivacyGate.MAX_SIDE)، ليكون
 * مقياس السمات (خصوصًا كثافة الحواف) من نفس النوع الذي دُرّب عليه النموذج ويقيّمه.
 */
object PhotoAnalyzer {

    private const val MAX_SIDE = 1280

    /** null يعني تعذّر فك الصورة (فلا يُخزَّن شيء). PhotoFeature(null) تعني: فُكّت ولم تُرَ ورقة. */
    fun analyze(file: File): PhotoFeature? {
        var bmp: Bitmap? = null
        var scaled: Bitmap? = null
        var px: IntArray? = null
        try {
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            bmp = BitmapFactory.decodeFile(file.path, opts) ?: return null
            val longest = maxOf(bmp.width, bmp.height)
            val work = if (longest > MAX_SIDE) {
                val k = MAX_SIDE / longest.toFloat()
                Bitmap.createScaledBitmap(
                    bmp, (bmp.width * k).toInt().coerceAtLeast(1), (bmp.height * k).toInt().coerceAtLeast(1), true
                ).also { scaled = it }
            } else {
                bmp
            }
            val w = work.width
            val h = work.height
            val arr = IntArray(w * h)
            px = arr
            work.getPixels(arr, 0, w, 0, 0, w, h)
            return PhotoFeature(InvoiceAnalyzer.analyze(arr, w, h))
        } catch (e: Throwable) {
            return null
        } finally {
            px?.fill(0)
            scaled?.recycle()
            bmp?.recycle()
        }
    }
}

/**
 * يربط المخزنَين: الأدلة (الصور والتصنيفات) ومخزن المعايرة (العينات والنموذج).
 * القراءة فقط من الأدلة. الكتابة في مخزن المعايرة فقط (مشتقات رقمية، ليست أدلة).
 */
class PhotoTrainer(context: Context) {

    private val evidence = EvidenceStore(context)
    val delivery = DeliveryStore(context)

    /** صور مصنَّفة وسجلها سليم: المعرّف ← (الملف، الوقت، هل تصلح للتحليل). */
    class Entry(val id: String, val file: File, val time: Long, val clear: Boolean)

    class Snapshot(
        val labels: Map<String, Label>,
        val entries: Map<String, Entry>
    ) {
        /** الصور التي يمكن تحليلها (موجودة وغير مجرّدة). */
        val analyzable: Set<String> get() = entries.filterValues { it.clear }.keys
        val times: Map<String, Long> get() = entries.mapValues { it.value.time }
    }

    fun snapshot(): Snapshot {
        val labels = PhotoLabels.latest(evidence.events())
        val entries = LinkedHashMap<String, Entry>()
        try {
            for (r in evidence.readRecords()) {
                val id = r.optString("id")
                if (id.isEmpty()) continue
                val f = evidence.imageFile(id)
                if (!f.exists()) continue
                entries[id] = Entry(
                    id, f, r.optString("t").toLongOrNull() ?: 0L,
                    PhotoLabels.clearForAnalysis(r.optString("flags"))
                )
            }
        } catch (e: Exception) {
            // سجل تالف: نكتفي بما قُرئ
        }
        return Snapshot(labels, entries)
    }

    fun collected(snap: Snapshot): PhotoTraining.Collected =
        PhotoTraining.collect(snap.labels, snap.analyzable, snap.times, delivery.photoFeatures())

    fun status(snap: Snapshot, detectionEnabled: Boolean, privacyFull: Boolean): TrainingStatus.Status {
        val samples = delivery.samples()
        val calibPos = samples.count { it.positive }
        return TrainingStatus.build(
            labels = snap.labels,
            collected = collected(snap),
            calibPos = calibPos,
            calibNeg = samples.size - calibPos,
            model = delivery.model(),
            detectionEnabled = detectionEnabled,
            last = delivery.lastTrain(),
            privacyFull = privacyFull
        )
    }

    class Outcome(
        val result: InvoiceTrainer.Result,
        val collected: PhotoTraining.Collected,
        /** صور مصنَّفة تعذّر فكّها هذه المرة (لم تدخل التدريب). */
        val unreadable: Int
    )

    /**
     * يحلّل الصور المصنَّفة التي لا سمات محفوظة لها، ثم يدرّب على كل العينات (المعايرة اللحظية + الصور).
     * يعمل على خيط الاستدعاء (يجب ألا يكون خيط الواجهة). progress(done, total) أثناء التحليل.
     */
    fun train(progress: (Int, Int) -> Unit): Outcome {
        val snap = snapshot()
        val known = delivery.photoFeatures()
        val todo = snap.labels
            .filter { (id, l) -> (l == Label.INVOICE || l == Label.NONE) && id in snap.analyzable && id !in known }
            .keys.toList()

        var unreadable = 0
        val fresh = LinkedHashMap<String, PhotoFeature>()
        for ((i, id) in todo.withIndex()) {
            progress(i, todo.size)
            val entry = snap.entries[id] ?: continue
            val f = PhotoAnalyzer.analyze(entry.file)
            if (f == null) unreadable++ else fresh[id] = f
            // حفظ دوري: إن أُغلق التطبيق وسط التحليل لا يضيع ما أُنجز
            if (fresh.size >= 20) {
                delivery.putPhotoFeatures(fresh)
                fresh.clear()
            }
        }
        delivery.putPhotoFeatures(fresh)
        progress(todo.size, todo.size)

        val collected = collected(snap)
        val result = delivery.trainWith(collected.samples)
        return Outcome(result, collected, unreadable)
    }

    /**
     * سمات صورة واحدة (من الذاكرة أو تُحسب الآن وتُحفظ). null إن تعذّر فك الصورة أو لا تصلح للتحليل
     * (clear=false للصور المجرّدة). يُستدعى من خيط خلفي.
     */
    fun featureFor(id: String, file: File, clear: Boolean): PhotoFeature? {
        delivery.photoFeatures()[id]?.let { return it }
        if (!clear) return null
        val f = PhotoAnalyzer.analyze(file) ?: return null
        delivery.putPhotoFeatures(mapOf(id to f))
        return f
    }
}

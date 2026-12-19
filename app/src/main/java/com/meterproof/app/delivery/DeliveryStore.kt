package com.meterproof.app.delivery

import android.content.Context
import java.io.File

/**
 * مخزن المعايرة المحلي. يحفظ سمات رقمية وتصنيفها فقط، ولا يحفظ أي صورة أو بكسل.
 *
 * - مجلد filesDir/delivery منفصل عن مجلد الأدلة، فلا يدخل التصدير ولا سلسلة البصمات.
 * - لا يغادر الجهاز، ويُمسح كله بـ clear().
 * - photo_features.txt وlast_train.txt مشتقّان (سمات رقمية لصور محفوظة وسجل آخر تدريب)، يُمسحان مع clear().
 * - الحد الأقصى MAX_SAMPLES عينة، والأقدم يُحذف أولًا.
 */
class DeliveryStore(context: Context) {

    private val dir = File(context.applicationContext.filesDir, "delivery").apply { mkdirs() }
    private val samplesFile = File(dir, "samples.txt")
    private val modelFile = File(dir, "model.txt")
    private val lastTrainFile = File(dir, "last_train.txt")
    private val photoFeaturesFile = File(dir, "photo_features.txt")

    companion object {
        const val MAX_SAMPLES = 400
        private val LOCK = Any()
    }

    fun samples(): List<Sample> = synchronized(LOCK) {
        if (!samplesFile.exists()) emptyList() else SampleCodec.decode(samplesFile.readText())
    }

    fun addSample(s: Sample) {
        synchronized(LOCK) {
            val list = (samples() + s).takeLast(MAX_SAMPLES)
            samplesFile.writeText(SampleCodec.encode(list))
        }
    }

    /** النموذج المعايَر الحالي، أو null إن لم يوجد نموذج صالح. */
    fun model(): InvoiceModel? = synchronized(LOCK) {
        if (!modelFile.exists()) null else ModelCodec.decode(modelFile.readText())
    }

    /**
     * يدرّب من العينات المحفوظة. عند النجاح يُحفظ النموذج، وعند الفشل يُحذف النموذج السابق:
     * إن قالت العينات الحالية إن الكاشف غير موثوق فالأمان أن يتوقف.
     */
    fun train(now: Long = System.currentTimeMillis()): InvoiceTrainer.Result = trainWith(emptyList(), now)

    /**
     * كـ [train] لكن مع عينات إضافية غير محفوظة في samples.txt (سمات الصور المصنَّفة، تُعاد حسابها
     * من التصنيفات الحالية في كل مرة، فلا تتكرر ولا تبقى بعد تغيير تصنيف). القاعدة نفسها: الفشل يحذف النموذج.
     * يُكتب سجل آخر محاولة (نجحت أو فشلت) ليعرضه شاشة حالة التدريب.
     */
    fun trainWith(extra: List<Sample>, now: Long = System.currentTimeMillis()): InvoiceTrainer.Result =
        synchronized(LOCK) {
            val all = samples() + extra
            val r = InvoiceTrainer.train(all, now)
            when (r) {
                is InvoiceTrainer.Result.Ready -> modelFile.writeText(ModelCodec.encode(r.model))
                is InvoiceTrainer.Result.NotReady -> modelFile.delete()
            }
            val pos = all.count { it.positive }
            val record = when (r) {
                is InvoiceTrainer.Result.Ready -> TrainRecord(
                    now, true, emptyList(), r.model.metrics.precision, r.model.metrics.recall, pos, all.size - pos
                )
                is InvoiceTrainer.Result.NotReady -> TrainRecord(
                    now, false, r.reasons, r.metrics?.precision, r.metrics?.recall, pos, all.size - pos
                )
            }
            lastTrainFile.writeText(TrainRecordCodec.encode(record))
            r
        }

    /** آخر محاولة تدريب، أو null إن لم تُجرَ أو كان الملف تالفًا. */
    fun lastTrain(): TrainRecord? = synchronized(LOCK) {
        if (!lastTrainFile.exists()) null else TrainRecordCodec.decode(lastTrainFile.readText())
    }

    /** سمات الصور المحلَّلة سابقًا (معرّف السجل ← السمات). أرقام فقط. */
    fun photoFeatures(): Map<String, PhotoFeature> = synchronized(LOCK) {
        if (!photoFeaturesFile.exists()) emptyMap() else PhotoFeatureCodec.decode(photoFeaturesFile.readText())
    }

    /** يضيف سمات صور جديدة إلى الذاكرة (القديم يبقى، والمكرر يُستبدل). */
    fun putPhotoFeatures(add: Map<String, PhotoFeature>) {
        if (add.isEmpty()) return
        synchronized(LOCK) {
            val merged = LinkedHashMap(photoFeatures())
            merged.putAll(add)
            photoFeaturesFile.writeText(PhotoFeatureCodec.encode(merged))
        }
    }

    fun clear() {
        synchronized(LOCK) {
            samplesFile.delete()
            modelFile.delete()
            lastTrainFile.delete()
            photoFeaturesFile.delete()
        }
    }
}

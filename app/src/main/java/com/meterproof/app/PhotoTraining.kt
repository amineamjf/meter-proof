package com.meterproof.app

import com.meterproof.app.PhotoLabels.Label
import com.meterproof.app.delivery.DeliveryDetector
import com.meterproof.app.delivery.DeliveryState
import com.meterproof.app.delivery.InvoiceCandidate
import com.meterproof.app.delivery.InvoiceModel
import com.meterproof.app.delivery.InvoiceTrainer
import com.meterproof.app.delivery.PhotoFeature
import com.meterproof.app.delivery.Sample
import com.meterproof.app.delivery.TrainRecord

/**
 * التدريب من الصور المصنَّفة (C4): منطق نقي بلا أندرويد، يُختبر على JVM.
 *
 * التصنيف أحداث PHOTO_LABEL (انظر PhotoLabels)، والسمات تُستخرج من الصورة المحفوظة بالمحلل نفسه الذي
 * يعمل في الكشف الحي (InvoiceAnalyzer)، فيتدرّب النموذج على نفس نوع المدخلات التي سيقيّمها.
 * لا شيء هنا يكتب في السجل المبصوم.
 */
object PhotoTraining {

    /** ناتج جمع العينات من الصور المصنَّفة. */
    data class Collected(
        val samples: List<Sample>,
        /** صور «فاتورة» رأى المحلل فيها ورقة: عينات موجبة. */
        val invoicePositives: Int,
        /** صور «بلا فاتورة» رأى المحلل فيها مرشح ورقة: عينات سالبة. */
        val noneNegatives: Int,
        /** صور وُسمت «فاتورة» ولم يرَ المحلل فيها ورقة (لن يلتقطها الكاشف أبدًا بالإعدادات الحالية). */
        val invoiceNoPaper: Int,
        /** صور «بلا فاتورة» بلا مرشح ورقة: لا تُحتسب (الكاشف لا يقيّمها أصلًا). */
        val noneNoPaper: Int,
        /** صور مصنّفة لا تصلح للتحليل (مجرّدة، أو الملف مفقود). */
        val excluded: Int,
        /** صور مصنّفة وصالحة لم تُحلَّل بعد (تُحلَّل عند الضغط على «تدرّب»). */
        val notAnalyzed: Int
    )

    /**
     * @param labels آخر تصنيف ساري لكل صورة.
     * @param analyzable معرّفات الصور الصالحة للتحليل (السجل موجود، الملف موجود، غير مجرّدة).
     * @param times أوقات السجلات (لترتيب العينات حتميًا).
     * @param features سمات الصور المحسوبة سابقًا.
     */
    fun collect(
        labels: Map<String, Label>,
        analyzable: Set<String>,
        times: Map<String, Long>,
        features: Map<String, PhotoFeature>
    ): Collected {
        val samples = ArrayList<Sample>()
        var invPos = 0
        var noneNeg = 0
        var invNoPaper = 0
        var noneNoPaper = 0
        var excluded = 0
        var notAnalyzed = 0

        // ترتيب حتمي: بالوقت ثم بالمعرّف
        val ids = labels.keys.sortedWith(compareBy({ times[it] ?: 0L }, { it }))
        for (id in ids) {
            val label = labels[id] ?: continue
            if (label != Label.INVOICE && label != Label.NONE) continue // «غير واضح» لا يدخل التدريب
            if (id !in analyzable) {
                excluded++
                continue
            }
            val f = features[id]
            if (f == null) {
                notAnalyzed++
                continue
            }
            val cand = f.candidate
            val positive = label == Label.INVOICE
            if (cand == null) {
                if (positive) invNoPaper++ else noneNoPaper++
                continue
            }
            samples.add(Sample(cand.features, positive, times[id] ?: 0L))
            if (positive) invPos++ else noneNeg++
        }
        return Collected(samples, invPos, noneNeg, invNoPaper, noneNoPaper, excluded, notAnalyzed)
    }
}

/**
 * حالة التدريب كما تعرضها الشاشة: العينات مقابل الحد الأدنى، الدقة مقابل الهدف، هل الكاشف مفعّل، وما الناقص.
 * الرموز (Gap.code) ثابتة والنص العربي في الواجهة.
 */
object TrainingStatus {

    /** نقص أو تنبيه. n رقم مساعد (مثل عدد العينات الناقصة). */
    data class Gap(val code: String, val n: Int = 0)

    enum class PrecisionSource { MODEL, LAST_ATTEMPT, NONE }

    data class Status(
        val needPerClass: Int,
        val labeledInvoice: Int,
        val labeledNone: Int,
        val labeledUnclear: Int,
        /** عينات صالحة للتدريب من الصور + من المعايرة اللحظية. */
        val posSamples: Int,
        val negSamples: Int,
        val photoPos: Int,
        val photoNeg: Int,
        val calibPos: Int,
        val calibNeg: Int,
        val collected: PhotoTraining.Collected,
        val precision: Float?,
        val recall: Float?,
        val precisionSource: PrecisionSource,
        val precisionTarget: Float,
        val modelReady: Boolean,
        val detectionEnabled: Boolean,
        /** الكشف الحي مسموح في وضع الخصوصية الحالي (وضع «الكاملة» فقط، انظر HANDOFF). */
        val privacyFull: Boolean,
        /** الكاشف يعمل فعلًا في الالتقاط: مفعّل ومعه نموذج وفي وضع الخصوصية الكاملة. */
        val detectorActive: Boolean,
        val gaps: List<Gap>
    ) {
        val samplesEnough get() = posSamples >= needPerClass && negSamples >= needPerClass
    }

    fun build(
        labels: Map<String, Label>,
        collected: PhotoTraining.Collected,
        calibPos: Int,
        calibNeg: Int,
        model: InvoiceModel?,
        detectionEnabled: Boolean,
        last: TrainRecord?,
        privacyFull: Boolean,
        cfg: InvoiceTrainer.Config = InvoiceTrainer.Config()
    ): Status {
        val counts = PhotoLabels.counts(labels)
        val pos = collected.invoicePositives + calibPos
        val neg = collected.noneNegatives + calibNeg
        val need = maxOf(cfg.minPositives, cfg.minNegatives)

        // آخر محاولة تُعتمد فقط إن كانت على العينات الحالية نفسها (وإلا فهي قديمة)
        val lastIsCurrent = last != null && last.positives == pos && last.negatives == neg

        val gaps = ArrayList<Gap>()
        if (collected.notAnalyzed > 0) gaps.add(Gap("NOT_ANALYZED", collected.notAnalyzed))
        if (pos < cfg.minPositives) gaps.add(Gap("MORE_POSITIVES", cfg.minPositives - pos))
        if (neg < cfg.minNegatives) gaps.add(Gap("MORE_NEGATIVES", cfg.minNegatives - neg))

        if (model == null) {
            if (lastIsCurrent && last != null && !last.ok) {
                for (r in last.reasons) if (r == "LOW_PRECISION" || r == "LOW_RECALL") gaps.add(Gap(r))
            } else if (pos >= cfg.minPositives && neg >= cfg.minNegatives && collected.notAnalyzed == 0) {
                gaps.add(Gap("NOT_TRAINED"))
            }
            if (detectionEnabled) gaps.add(Gap("ENABLED_WITHOUT_MODEL"))
        } else {
            if (model.positives != pos || model.negatives != neg) gaps.add(Gap("RETRAIN_SUGGESTED"))
            if (!detectionEnabled) gaps.add(Gap("NOT_ENABLED"))
        }
        // الكشف الحي مبني على بوابة الخصوصية الكاملة؛ في وضع «الوجوه فقط» لا يعمل مهما كان مفعّلًا
        if (!privacyFull) gaps.add(Gap("FACES_MODE"))

        val precision: Float?
        val recall: Float?
        val source: PrecisionSource
        when {
            model != null -> {
                precision = model.metrics.precision
                recall = model.metrics.recall
                source = PrecisionSource.MODEL
            }
            lastIsCurrent && last != null && last.precision != null -> {
                precision = last.precision
                recall = last.recall
                source = PrecisionSource.LAST_ATTEMPT
            }
            else -> {
                precision = null
                recall = null
                source = PrecisionSource.NONE
            }
        }

        return Status(
            needPerClass = need,
            labeledInvoice = counts.invoice,
            labeledNone = counts.none,
            labeledUnclear = counts.unclear,
            posSamples = pos,
            negSamples = neg,
            photoPos = collected.invoicePositives,
            photoNeg = collected.noneNegatives,
            calibPos = calibPos,
            calibNeg = calibNeg,
            collected = collected,
            precision = precision,
            recall = recall,
            precisionSource = source,
            precisionTarget = cfg.targetPrecision.toFloat(),
            modelReady = model != null,
            detectionEnabled = detectionEnabled,
            privacyFull = privacyFull,
            detectorActive = detectionEnabled && model != null && privacyFull,
            gaps = gaps
        )
    }
}

/**
 * مقارنة ما يكتشفه النموذج في صورة بتصنيف المستخدم، لعرضها على الصورة.
 * القرار نفسه الذي يتخذه الكاشف الحي (DeliveryDetector.classify)، لا منطق موازٍ.
 */
object DetectionReview {

    enum class Agreement { MATCH, MISSED, UNSURE, FALSE_ALARM }

    data class Info(
        /** null يعني: لا مرشح ورقة في الصورة (الكاشف لن يقيّمها). */
        val state: DeliveryState?,
        val score: Float?,
        val candidate: InvoiceCandidate?,
        /** null إن لم تُصنَّف الصورة (أو «غير واضح») فلا مقارنة. */
        val agreement: Agreement?
    )

    fun review(feature: PhotoFeature, model: InvoiceModel, label: Label?): Info {
        val cand = feature.candidate
        val result = cand?.let { DeliveryDetector.classify(it, model) }
        val state = result?.state
        val detected = state == DeliveryState.DETECTED
        val agreement = when (label) {
            Label.INVOICE -> when (state) {
                DeliveryState.DETECTED -> Agreement.MATCH
                DeliveryState.UNCERTAIN -> Agreement.UNSURE
                else -> Agreement.MISSED
            }
            Label.NONE -> if (detected) Agreement.FALSE_ALARM else Agreement.MATCH
            else -> null
        }
        return Info(state, result?.score, cand, agreement)
    }
}

package com.meterproof.app

import com.meterproof.app.PhotoLabels.Label
import com.meterproof.app.delivery.DeliveryState
import com.meterproof.app.delivery.InvoiceAnalyzer
import com.meterproof.app.delivery.InvoiceCandidate
import com.meterproof.app.delivery.InvoiceFeatures
import com.meterproof.app.delivery.InvoiceModel
import com.meterproof.app.delivery.InvoiceTrainer
import com.meterproof.app.delivery.ModelMetrics
import com.meterproof.app.delivery.PhotoFeature
import com.meterproof.app.delivery.Sample
import com.meterproof.app.delivery.TestFrames
import com.meterproof.app.delivery.TrainRecord
import com.meterproof.app.privacy.Region
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoTrainingTest {

    private fun analyzeScene(textured: Boolean, w: Int, h: Int): InvoiceCandidate? =
        InvoiceAnalyzer.analyze(TestFrames.paperScene(textured, w, h), w, h)

    private fun id(n: Int) = "%08d-0000-0000-0000-000000000000".format(n)

    private fun feat(textiness: Float = 0.25f, fill: Float = 0.92f) = InvoiceCandidate(
        InvoiceFeatures(0.2f, fill, 0.4f, 0.5f, 0.05f, textiness), Region(0.1f, 0.1f, 0.6f, 0.6f)
    )

    private fun model(pos: Int = 15, neg: Int = 15, accept: Float = 0.7f, unc: Float = 0.4f): InvoiceModel {
        val six = List(InvoiceFeatures.SIZE) { 0f }
        return InvoiceModel(
            mean = six, std = List(InvoiceFeatures.SIZE) { 1f }, weights = List(InvoiceFeatures.SIZE) { if (it == 5) 8f else 0f },
            bias = -2f, acceptThreshold = accept, uncertainThreshold = unc, trainedAt = 1L,
            positives = pos, negatives = neg, metrics = ModelMetrics(0.97f, 0.9f, 0.95f, 4)
        )
    }

    // ------------------------------------------------------------------ جمع العينات

    @Test fun collectSplitsLabelsAndCountsWhatIsNotUsable() {
        val labels = linkedMapOf(
            id(1) to Label.INVOICE, id(2) to Label.INVOICE, id(3) to Label.INVOICE, // 3: بلا ورقة
            id(4) to Label.NONE, id(5) to Label.NONE,                                // 5: بلا ورقة
            id(6) to Label.UNCLEAR,                                                  // لا يدخل
            id(7) to Label.INVOICE,                                                  // مجرّدة: مستبعدة
            id(8) to Label.NONE                                                      // لم تُحلَّل
        )
        val analyzable = setOf(id(1), id(2), id(3), id(4), id(5), id(6), id(8))
        val features = mapOf(
            id(1) to PhotoFeature(feat()), id(2) to PhotoFeature(feat()), id(3) to PhotoFeature(null),
            id(4) to PhotoFeature(feat(0.01f, 0.6f)), id(5) to PhotoFeature(null)
        )
        val c = PhotoTraining.collect(labels, analyzable, emptyMap(), features)
        assertEquals(2, c.invoicePositives)
        assertEquals(1, c.noneNegatives)
        assertEquals(1, c.invoiceNoPaper)
        assertEquals(1, c.noneNoPaper)
        assertEquals(1, c.excluded)
        assertEquals(1, c.notAnalyzed)
        assertEquals(3, c.samples.size)
        assertEquals(2, c.samples.count { it.positive })
    }

    @Test fun collectIsDeterministicRegardlessOfLabelOrder() {
        val a = linkedMapOf(id(1) to Label.INVOICE, id(2) to Label.INVOICE, id(3) to Label.NONE)
        val b = linkedMapOf(id(3) to Label.NONE, id(2) to Label.INVOICE, id(1) to Label.INVOICE)
        val feats = mapOf(
            id(1) to PhotoFeature(feat(0.2f)), id(2) to PhotoFeature(feat(0.3f)), id(3) to PhotoFeature(feat(0.0f))
        )
        val times = mapOf(id(1) to 30L, id(2) to 10L, id(3) to 20L)
        val ids = setOf(id(1), id(2), id(3))
        val ca = PhotoTraining.collect(a, ids, times, feats)
        val cb = PhotoTraining.collect(b, ids, times, feats)
        assertEquals(ca.samples.map { it.t to it.positive }, cb.samples.map { it.t to it.positive })
        assertEquals(listOf(10L, 20L, 30L), ca.samples.map { it.t })
    }

    @Test fun nothingLabeledGivesEmpty() {
        val c = PhotoTraining.collect(emptyMap(), emptySet(), emptyMap(), emptyMap())
        assertTrue(c.samples.isEmpty())
        assertEquals(0, c.notAnalyzed + c.excluded + c.invoiceNoPaper + c.noneNoPaper)
    }

    @Test fun clearForAnalysisExcludesAbstractedAndRevealedOnly() {
        assertTrue(PhotoLabels.clearForAnalysis(""))
        assertTrue(PhotoLabels.clearForAnalysis("PRIVACY_LEGACY"))
        assertTrue(PhotoLabels.clearForAnalysis("FAR_FROM_METER,PRIVACY_LEGACY"))
        assertFalse(PhotoLabels.clearForAnalysis("PRIVACY_T2"))
        assertFalse(PhotoLabels.clearForAnalysis("PRIVACY_T0,DELIVERY"))
    }

    // ------------------------------------------------------------------ من الصور إلى نموذج

    /** صور اصطناعية: ورقة بيضاء بنص مقابل ورقة بيضاء بلا نص، تمر بالمحلل الحقيقي ثم بالمدرّب الحقيقي. */
    @Test fun endToEndSyntheticPhotosTrainAReadyModel() {
        val labels = LinkedHashMap<String, Label>()
        val features = LinkedHashMap<String, PhotoFeature>()
        for (i in 0 until 20) {
            val w = 160 + (i % 5) * 8
            val h = 120 + (i % 3) * 6
            val posId = id(100 + i)
            val negId = id(200 + i)
            labels[posId] = Label.INVOICE
            labels[negId] = Label.NONE
            features[posId] = PhotoFeature(analyzeScene(true, w, h))
            features[negId] = PhotoFeature(analyzeScene(false, w, h))
        }
        assertTrue("analyzer should see paper in all synthetic photos", features.values.all { it.candidate != null })
        val c = PhotoTraining.collect(labels, labels.keys, emptyMap(), features)
        assertEquals(20, c.invoicePositives)
        assertEquals(20, c.noneNegatives)

        val r = InvoiceTrainer.train(c.samples, now = 5L)
        assertTrue("got $r", r is InvoiceTrainer.Result.Ready)
        val m = (r as InvoiceTrainer.Result.Ready).model
        assertTrue(m.metrics.precision >= 0.95f)

        // التقييم بنفس مسار الكاشف الحي: فاتورة بنص تُكتشف، وورقة بلا نص لا تُكتشف
        val pos = DetectionReview.review(features[id(100)]!!, m, Label.INVOICE)
        val neg = DetectionReview.review(features[id(200)]!!, m, Label.NONE)
        assertEquals(DeliveryState.DETECTED, pos.state)
        assertEquals(DetectionReview.Agreement.MATCH, pos.agreement)
        assertTrue(neg.state != DeliveryState.DETECTED)
        assertEquals(DetectionReview.Agreement.MATCH, neg.agreement)
    }

    // ------------------------------------------------------------------ حالة التدريب

    private fun collected(invPos: Int = 0, nonNeg: Int = 0, notAnalyzed: Int = 0) =
        PhotoTraining.Collected(emptyList(), invPos, nonNeg, 0, 0, 0, notAnalyzed)

    private fun status(
        c: PhotoTraining.Collected, calibPos: Int = 0, calibNeg: Int = 0,
        model: InvoiceModel? = null, enabled: Boolean = false, last: TrainRecord? = null,
        labels: Map<String, Label> = emptyMap(), full: Boolean = true
    ) = TrainingStatus.build(labels, c, calibPos, calibNeg, model, enabled, last, full)

    private fun codes(s: TrainingStatus.Status) = s.gaps.map { it.code }

    @Test fun emptyStateListsWhatIsMissingAndNothingElse() {
        val s = status(collected())
        assertEquals(15, s.needPerClass)
        assertFalse(s.samplesEnough)
        assertEquals(listOf("MORE_POSITIVES", "MORE_NEGATIVES"), codes(s))
        assertEquals(15, s.gaps[0].n)
        assertEquals(15, s.gaps[1].n)
        assertNull(s.precision)
        assertEquals(TrainingStatus.PrecisionSource.NONE, s.precisionSource)
        assertFalse(s.detectorActive)
    }

    @Test fun samplesAddUpFromPhotosAndLiveCalibration() {
        val s = status(collected(invPos = 10, nonNeg = 4), calibPos = 5, calibNeg = 11)
        assertEquals(15, s.posSamples)
        assertEquals(15, s.negSamples)
        assertTrue(s.samplesEnough)
        // العينات تكفي ولا نموذج: الناقص هو التدريب فقط
        assertEquals(listOf("NOT_TRAINED"), codes(s))
    }

    @Test fun unanalyzedPhotosAreReportedAndBlockNotTrainedHint() {
        val s = status(collected(invPos = 15, nonNeg = 15, notAnalyzed = 3))
        assertEquals(listOf("NOT_ANALYZED"), codes(s))
        assertEquals(3, s.gaps[0].n)
    }

    @Test fun readyModelButDetectorOffSaysEnableIt() {
        val s = status(collected(15, 15), model = model(15, 15), enabled = false)
        assertEquals(listOf("NOT_ENABLED"), codes(s))
        assertTrue(s.modelReady)
        assertFalse(s.detectorActive)
        assertEquals(0.97f, s.precision!!, 1e-6f)
        assertEquals(TrainingStatus.PrecisionSource.MODEL, s.precisionSource)
        assertEquals(0.95f, s.precisionTarget, 1e-6f)
    }

    @Test fun readyAndEnabledHasNoGaps() {
        val s = status(collected(15, 15), model = model(15, 15), enabled = true)
        assertTrue(s.gaps.isEmpty())
        assertTrue(s.detectorActive)
    }

    @Test fun facesModeMeansLiveDetectionCannotRunEvenIfEnabledWithModel() {
        val s = status(collected(15, 15), model = model(15, 15), enabled = true, full = false)
        assertEquals(listOf("FACES_MODE"), codes(s))
        assertTrue(s.modelReady)
        assertTrue(s.detectionEnabled)
        assertFalse(s.detectorActive)
    }

    @Test fun enabledWithoutModelIsFlaggedAsStopped() {
        val s = status(collected(15, 15), enabled = true)
        assertTrue("ENABLED_WITHOUT_MODEL" in codes(s))
        assertFalse(s.detectorActive)
    }

    @Test fun modelTrainedOnFewerSamplesSuggestsRetrain() {
        val s = status(collected(20, 15), model = model(15, 15), enabled = true)
        assertEquals(listOf("RETRAIN_SUGGESTED"), codes(s))
    }

    @Test fun failedCurrentAttemptShowsItsReasonAndApproxPrecision() {
        val last = TrainRecord(1L, false, listOf("LOW_PRECISION"), 0.72f, 0.8f, 15, 15)
        val s = status(collected(15, 15), last = last)
        assertEquals(listOf("LOW_PRECISION"), codes(s))
        assertEquals(0.72f, s.precision!!, 1e-6f)
        assertEquals(TrainingStatus.PrecisionSource.LAST_ATTEMPT, s.precisionSource)
        assertFalse(s.modelReady)
    }

    @Test fun staleFailedAttemptIsNotShownAsCurrent() {
        // العينات تغيّرت منذ المحاولة الفاشلة (16 بدل 15): لا نعرض سببها ولا دقتها كأنها حالية
        val last = TrainRecord(1L, false, listOf("LOW_PRECISION"), 0.72f, 0.8f, 15, 15)
        val s = status(collected(16, 15), last = last)
        assertEquals(listOf("NOT_TRAINED"), codes(s))
        assertNull(s.precision)
        assertEquals(TrainingStatus.PrecisionSource.NONE, s.precisionSource)
    }

    @Test fun labeledCountsComeFromLabels() {
        val labels = mapOf(id(1) to Label.INVOICE, id(2) to Label.NONE, id(3) to Label.NONE, id(4) to Label.UNCLEAR)
        val s = status(collected(), labels = labels)
        assertEquals(1, s.labeledInvoice)
        assertEquals(2, s.labeledNone)
        assertEquals(1, s.labeledUnclear)
    }

    // ------------------------------------------------------------------ مقارنة الكشف بالتصنيف

    @Test fun reviewAgreementMatrix() {
        val m = model()
        val high = PhotoFeature(feat(textiness = 0.9f))   // درجة عالية
        val low = PhotoFeature(feat(textiness = 0.0f))    // درجة منخفضة
        val none = PhotoFeature(null)

        assertEquals(DeliveryState.DETECTED, DetectionReview.review(high, m, null).state)
        assertEquals(DetectionReview.Agreement.MATCH, DetectionReview.review(high, m, Label.INVOICE).agreement)
        assertEquals(DetectionReview.Agreement.FALSE_ALARM, DetectionReview.review(high, m, Label.NONE).agreement)
        assertEquals(DetectionReview.Agreement.MISSED, DetectionReview.review(low, m, Label.INVOICE).agreement)
        assertEquals(DetectionReview.Agreement.MATCH, DetectionReview.review(low, m, Label.NONE).agreement)
        // بلا مرشح ورقة: لا حالة ولا درجة، وإن وُسمت «فاتورة» فهي فائتة
        val n = DetectionReview.review(none, m, Label.INVOICE)
        assertNull(n.state)
        assertNull(n.score)
        assertNull(n.candidate)
        assertEquals(DetectionReview.Agreement.MISSED, n.agreement)
        assertEquals(DetectionReview.Agreement.MATCH, DetectionReview.review(none, m, Label.NONE).agreement)
        // غير مصنّفة أو «غير واضح»: لا مقارنة
        assertNull(DetectionReview.review(high, m, null).agreement)
        assertNull(DetectionReview.review(high, m, Label.UNCLEAR).agreement)
    }

    @Test fun reviewUsesTheSameDecisionAsTheLiveDetector() {
        val m = model(accept = 0.7f, unc = 0.4f)
        // درجة بين العتبتين → غير مؤكد، ولا يُعدّ كشفًا
        val mid = (0 until 200).map { it / 100f }
            .map { PhotoFeature(feat(textiness = it)) }
            .firstOrNull { DetectionReview.review(it, m, null).state == DeliveryState.UNCERTAIN }
        assertNotNull("expected some feature value to land between thresholds", mid)
        assertEquals(DetectionReview.Agreement.UNSURE, DetectionReview.review(mid!!, m, Label.INVOICE).agreement)
        assertEquals(DetectionReview.Agreement.MATCH, DetectionReview.review(mid, m, Label.NONE).agreement)
    }
}

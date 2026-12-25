package com.meterproof.app.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات MeterRevealProbe على جزأين:
 *
 * 1. اختبار وحدة بسيط يثبت أن المنطقة المقترَحة ثابتة، متوسِّطة، وتحت MAX_REVEAL_AREA.
 * 2. اختبار تكاملي (بنمط GateEngineTest) يثبت بالسياسة والمحرّك الحقيقيين — لا افتراضًا — أن أي
 *    خطر مكتشَف في أي مكان من الإطار يُسقط هذا الاقتراح ويُتلف الصورة، سواء كان الخطر داخل منطقة
 *    العداد المقترَحة أو خارجها تمامًا.
 *
 * **تنويه صريح**: هذا الاختبار الثاني يثبت أن منطق القرار (PrivacyPolicy/GateEngine) أعمى عن
 * موضع الخطر نسبة إلى منطقة الكشف المقترَحة — وهو ما يضمن بنيويًا أن MeterRevealProbe لا يمكنه
 * إضعاف الحماية. هو لا يثبت ولا يدّعي أن كاشفات الوجه/الشخص الحقيقية (ML Kit) تكتشف كل شخص في كل
 * صورة حقيقية؛ تلك الكواشف تُختبر في Detectors.kt وبمعزل عن هذا الملف، وهنا تُستبدل بكواشف وهمية
 * (FakeDetector) فقط لإثبات منطق القرار نفسه.
 */
class MeterRevealProbeTest {

    private class FakeFrame(override val width: Int = 400, override val height: Int = 300) : Frame {
        override fun argb() = IntArray(width * height)
    }

    private class FakeDetector(
        override val name: String,
        private val action: () -> List<Hazard>
    ) : HazardDetector {
        override fun detect(frame: Frame): List<Hazard> = action()
    }

    // ---- الجزء 1: اقتراح المنطقة نفسه ----

    @Test
    fun proposesFixedCenteredRegionWithFullDetail() {
        val proposal = MeterRevealProbe.propose(FakeFrame())
        assertNotNull(proposal)
        assertEquals(InvoiceDetail.FULL, proposal!!.detail)
        assertEquals(MeterRevealProbe.MARGIN_X, proposal.region.left, 0.0001f)
        assertEquals(MeterRevealProbe.MARGIN_Y, proposal.region.top, 0.0001f)
        assertEquals(1f - MeterRevealProbe.MARGIN_X, proposal.region.right, 0.0001f)
        assertEquals(1f - MeterRevealProbe.MARGIN_Y, proposal.region.bottom, 0.0001f)
    }

    @Test
    fun proposedAreaIsUnderGateMaxRevealArea() {
        val proposal = MeterRevealProbe.propose(FakeFrame())!!
        assertTrue(
            "المساحة المقترَحة (${proposal.region.area}) يجب أن تبقى دون الحد المسموح " +
                "(${PrivacyGate.MAX_REVEAL_AREA}) وإلا تُجرَّد الصورة بالكامل (ABSTRACT) دومًا",
            proposal.region.area < PrivacyGate.MAX_REVEAL_AREA
        )
    }

    @Test
    fun proposalIsSizeIndependent() {
        val small = MeterRevealProbe.propose(FakeFrame(100, 100))
        val large = MeterRevealProbe.propose(FakeFrame(4000, 3000))
        assertEquals(small, large)
    }

    @Test
    fun degenerateFrameYieldsNoProposal() {
        assertNull(MeterRevealProbe.propose(FakeFrame(0, 300)))
        assertNull(MeterRevealProbe.propose(FakeFrame(400, 0)))
    }

    // ---- الجزء 2: القرار الحقيقي عمياء عن موضع الخطر نسبة إلى المنطقة المقترَحة ----

    private fun engine(vararg d: HazardDetector) =
        GateEngine(d.toList(), PrivacyPolicy(PrivacyConfig(maxRevealArea = PrivacyGate.MAX_REVEAL_AREA)))

    @Test
    fun cleanFrameWithMeterProbeRegionIsRevealed() {
        val region = MeterRevealProbe.propose(FakeFrame())!!.region
        val r = engine(FakeDetector("FACE") { emptyList() }, FakeDetector("PERSON") { emptyList() })
            .evaluate(FakeFrame(), region)
        assertEquals(PrivacyTier.REVEAL, r.decision.tier)
        assertEquals(region, r.decision.revealRegion)
    }

    @Test
    fun hazardInsideProposedMeterRegionStillDiscards() {
        val region = MeterRevealProbe.propose(FakeFrame())!!.region
        // خطر داخل نفس المنطقة المقترَحة بالضبط (وسط الإطار)
        val r = engine(
            FakeDetector("PERSON") { listOf(Hazard(HazardKind.PERSON, 0.9f, region)) }
        ).evaluate(FakeFrame(), region)
        assertEquals(PrivacyTier.DISCARD, r.decision.tier)
    }

    @Test
    fun hazardOutsideProposedMeterRegionAlsoDiscards() {
        val region = MeterRevealProbe.propose(FakeFrame())!!.region
        // خطر في الزاوية (0..0.1)، خارج تمامًا عن منطقة العداد المقترَحة (0.2..0.8 أفقيًا)
        val edgeHazard = Hazard(HazardKind.PERSON, 0.9f, Region(0f, 0f, 0.1f, 0.1f))
        val r = engine(FakeDetector("PERSON") { listOf(edgeHazard) }).evaluate(FakeFrame(), region)
        assertEquals(
            "خطر خارج منطقة العداد المقترَحة يجب أن يُتلف الصورة أيضًا، لا أن يُكشف جزء منها فقط",
            PrivacyTier.DISCARD, r.decision.tier
        )
    }

    @Test
    fun detectorFailureWithMeterProbeRegionDiscards() {
        val region = MeterRevealProbe.propose(FakeFrame())!!.region
        val r = engine(FakeDetector("FACE") { throw RuntimeException("x") })
            .evaluate(FakeFrame(), region)
        assertEquals(PrivacyTier.DISCARD, r.decision.tier)
    }
}

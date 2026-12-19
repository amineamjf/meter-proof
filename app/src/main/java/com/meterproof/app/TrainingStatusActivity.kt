package com.meterproof.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.meterproof.app.delivery.InvoiceTrainer
import com.meterproof.app.delivery.SampleCodec

/**
 * «حالة التدريب»: ما يملكه التطبيق من عينات مقابل الحد الأدنى، دقة النموذج مقابل الهدف، هل الكاشف مفعّل،
 * وما الناقص. وزر «تدرّب» يحلّل الصور المصنَّفة ويدرّب النموذج عليها (مع عينات المعايرة اللحظية).
 *
 * لا يكتب في السجل المبصوم. التفعيل نفسه يبقى في شاشة كشف التسليم (DeliveryActivity) كما كان.
 */
class TrainingStatusActivity : Activity() {

    companion object {
        const val EXTRA_AUTO_TRAIN = "autoTrain"
    }

    private lateinit var settings: Settings
    private lateinit var trainer: PhotoTrainer
    private lateinit var statusView: TextView
    private lateinit var progressView: TextView
    private lateinit var trainButton: Button

    private val ui = Handler(Looper.getMainLooper())
    private var training = false

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        trainer = PhotoTrainer(this)
        buildUi()
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_AUTO_TRAIN, false)) {
            startTraining()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!training) refresh()
    }

    private fun buildUi() {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16), dp(40), dp(16), dp(32))
        }
        col.addView(TextView(this).apply {
            text = "حالة التدريب"
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, dp(8))
        })
        statusView = TextView(this).apply { textSize = 14f }
        col.addView(statusView)
        progressView = TextView(this).apply {
            textSize = 14f
            setPadding(0, dp(8), 0, dp(4))
            visibility = View.GONE
        }
        col.addView(progressView)

        trainButton = Button(this).apply {
            text = "تدرّب على الصور المصنَّفة"
            setOnClickListener { startTraining() }
        }
        col.addView(trainButton)
        col.addView(Button(this).apply {
            text = "فتح معرض الصور (للتصنيف ومراجعة ما يكتشفه النموذج)"
            setOnClickListener { startActivity(Intent(this@TrainingStatusActivity, PhotoGalleryActivity::class.java)) }
        })
        col.addView(Button(this).apply {
            text = "شاشة كشف التسليم (التفعيل والمعايرة اللحظية)"
            setOnClickListener { startActivity(Intent(this@TrainingStatusActivity, DeliveryActivity::class.java)) }
        })
        setContentView(ScrollView(this).apply { addView(col) })
    }

    // ---------------------------------------------------------------- العرض

    private fun mark(ok: Boolean) = if (ok) "✅" else "❌"

    private fun refresh() {
        val snap = trainer.snapshot()
        val s = trainer.status(snap, settings.deliveryDetection, settings.privacyMode == "FULL")
        val need = s.needPerClass
        val sb = StringBuilder()

        sb.append("الصور المصنَّفة: فاتورة ").append(s.labeledInvoice)
            .append("، بلا فاتورة ").append(s.labeledNone)
            .append("، غير واضح ").append(s.labeledUnclear).append("\n\n")

        sb.append("عينات التدريب الصالحة (الحد الأدنى ").append(need).append(" + ").append(need).append("):\n")
        sb.append(mark(s.posSamples >= need)).append(" مع فاتورة: ").append(s.posSamples)
            .append(" من ").append(need)
            .append("  (من الصور ").append(s.photoPos).append("، من المعايرة اللحظية ").append(s.calibPos).append(")\n")
        sb.append(mark(s.negSamples >= need)).append(" بلا فاتورة: ").append(s.negSamples)
            .append(" من ").append(need)
            .append("  (من الصور ").append(s.photoNeg).append("، من المعايرة اللحظية ").append(s.calibNeg).append(")\n")

        val c = s.collected
        if (c.invoiceNoPaper > 0) {
            sb.append("• ").append(c.invoiceNoPaper)
                .append(" صورة وُسمت «فاتورة» ولم يرَ المحلل فيها ورقة، فلا تُحتسب، والكاشف الحي لن يلتقط مثلها بالإعدادات الحالية\n")
        }
        if (c.noneNoPaper > 0) {
            sb.append("• ").append(c.noneNoPaper)
                .append(" صورة «بلا فاتورة» بلا مرشح ورقة فيها، لا تُحتسب (الكاشف لا يقيّمها أصلًا)؛ المفيد سلبيات فيها ورقة أو ما يشبهها\n")
        }
        if (c.excluded > 0) {
            sb.append("• ").append(c.excluded).append(" صورة مصنَّفة لا تصلح للتحليل (مجرّدة بالخصوصية أو الملف مفقود)\n")
        }
        if (c.notAnalyzed > 0) {
            sb.append("• ").append(c.notAnalyzed).append(" صورة مصنَّفة لم تُحلَّل بعد: تُحلَّل عند الضغط على «تدرّب»\n")
        }

        sb.append("\nالدقة (تحقق متقاطع على عيناتك): ")
        val p = s.precision
        if (p == null) {
            sb.append("غير متوفرة بعد، لم يُدرَّب نموذج على العينات الحالية\n")
        } else {
            val pct = SampleCodec.pct(p)
            val target = SampleCodec.pct(s.precisionTarget)
            sb.append(mark(s.modelReady && pct >= target)).append(" ").append(pct).append("% مقابل الهدف ").append(target).append("%")
            if (s.precisionSource == TrainingStatus.PrecisionSource.LAST_ATTEMPT) {
                sb.append("  (آخر محاولة فاشلة، تقريبية عند عتبة 0.5)")
            }
            sb.append("\n")
            s.recall?.let { sb.append("الاستدعاء: ").append(SampleCodec.pct(it)).append("%\n") }
        }
        sb.append("تنبيه: هذه ليست دقة ميدانية. تُقاس على صورك أنت، وتتغير مع الإضاءة وأنواع الورق وطريقة الحمل.\n")

        sb.append("\nالنموذج: ").append(if (s.modelReady) "جاهز" else "غير جاهز").append("\n")
        sb.append("الكاشف: ").append(
            when {
                s.detectorActive -> "✅ مفعّل ويعمل عند الالتقاط"
                s.detectionEnabled && !s.modelReady -> "⚠ مفعّل في الإعدادات لكنه متوقف لأن لا نموذج صالح"
                s.detectionEnabled && !s.privacyFull -> "⚠ مفعّل في الإعدادات لكنه لا يعمل في وضع «الوجوه فقط»"
                else -> "❌ معطّل"
            }
        ).append("\n")

        sb.append("\nالناقص:\n")
        if (s.gaps.isEmpty()) {
            sb.append("لا شيء. النموذج جاهز والكاشف يعمل.\n")
        } else {
            for (g in s.gaps) sb.append("• ").append(gapText(g)).append("\n")
        }
        statusView.text = sb.toString()
    }

    private fun gapText(g: TrainingStatus.Gap): String = when (g.code) {
        "NOT_ANALYZED" -> "${g.n} صورة مصنَّفة لم تُحلَّل بعد: اضغط «تدرّب»"
        "MORE_POSITIVES" -> "ينقص ${g.n} عينة «مع فاتورة» (صنّف صورًا فيها فاتورة ظاهرة، أو التقط عينات معايرة)"
        "MORE_NEGATIVES" -> "ينقص ${g.n} عينة «بلا فاتورة» فيها مرشح ورقة (أبواب، لافتات، أوراق أخرى)"
        "NOT_TRAINED" -> "العينات تكفي لكن لم يُدرَّب نموذج عليها بعد: اضغط «تدرّب»"
        "LOW_PRECISION" -> "لا يفصل النموذج الفاتورة عن غيرها بدقة 95%. أضف صورًا أوضح وأكثر تنوعًا (إضاءات وأبواب مختلفة)"
        "LOW_RECALL" -> "يفوّت النموذج فواتير كثيرة عند الدقة المطلوبة. أضف صورًا وحسّن الإضاءة"
        "RETRAIN_SUGGESTED" -> "تغيّرت العينات منذ آخر تدريب: أعد «تدرّب» ليشملها النموذج"
        "NOT_ENABLED" -> "النموذج جاهز لكن الكاشف معطّل: يُفعَّل من شاشة كشف التسليم"
        "FACES_MODE" -> "وضع الخصوصية الحالي «الوجوه فقط»: الكشف الحي لا يعمل فيه. يعمل في وضع الخصوصية الكاملة فقط (تُحفظ فيه الصور مجرّدة إلا ورقة الفاتورة المكتشَفة)"
        "ENABLED_WITHOUT_MODEL" -> "الكاشف مفعّل في الإعدادات ولا نموذج صالح، فهو متوقف حتى ينجح تدريب"
        else -> g.code
    }

    private fun reasonText(reason: String): String = when (reason) {
        "NEED_MORE_POSITIVES" -> "عينات «مع فاتورة» أقل من الحد الأدنى"
        "NEED_MORE_NEGATIVES" -> "عينات «بلا فاتورة» أقل من الحد الأدنى"
        "LOW_PRECISION" -> "لا يفصل النموذج الفاتورة عن غيرها بدقة كافية (95% مطلوبة)"
        "LOW_RECALL" -> "يفوّت النموذج فواتير كثيرة عند مستوى الدقة المطلوب"
        else -> reason
    }

    // ---------------------------------------------------------------- التدريب

    private fun startTraining() {
        if (training) return
        training = true
        trainButton.isEnabled = false
        progressView.visibility = View.VISIBLE
        progressView.text = "جارٍ التحضير..."
        Thread {
            val outcome = try {
                trainer.train { done, total ->
                    ui.post { progressView.text = if (total == 0) "لا صور جديدة للتحليل، جارٍ التدريب..." else "تحليل الصور: $done من $total" }
                }
            } catch (e: Throwable) {
                null
            }
            ui.post { finishTraining(outcome) }
        }.start()
    }

    private fun finishTraining(outcome: PhotoTrainer.Outcome?) {
        training = false
        trainButton.isEnabled = true
        progressView.visibility = View.GONE
        if (isFinishing) return
        if (outcome == null) {
            AlertDialog.Builder(this)
                .setTitle("تعذّر التدريب")
                .setMessage("حدث خطأ أثناء تحليل الصور أو التدريب. لم يتغيّر شيء في الصور ولا في السجل.")
                .setPositiveButton("حسنًا", null)
                .show()
            refresh()
            return
        }
        val extra = if (outcome.unreadable > 0) "\n\nتعذّر فك ${outcome.unreadable} صورة فلم تدخل التدريب." else ""
        when (val r = outcome.result) {
            is InvoiceTrainer.Result.Ready -> {
                val m = r.model.metrics
                AlertDialog.Builder(this)
                    .setTitle("اكتمل التدريب")
                    .setMessage(
                        "الدقة ${SampleCodec.pct(m.precision)}% والاستدعاء ${SampleCodec.pct(m.recall)}% " +
                            "(تحقق متقاطع على عيناتك، وليست دقة ميدانية).\n" +
                            "الكاشف " + (if (settings.deliveryDetection) "مفعّل." else "ما زال معطّلًا؛ يُفعَّل من شاشة كشف التسليم.") + extra
                    )
                    .setPositiveButton("حسنًا", null)
                    .show()
            }
            is InvoiceTrainer.Result.NotReady -> {
                // القاعدة القائمة: إن قالت العينات الحالية إن الكاشف غير موثوق فيتوقف (والنموذج السابق حُذف)
                settings.deliveryDetection = false
                AlertDialog.Builder(this)
                    .setTitle("النموذج غير جاهز، وأُوقف الكشف")
                    .setMessage(r.reasons.joinToString("\n") { "• " + reasonText(it) } + extra)
                    .setPositiveButton("حسنًا", null)
                    .show()
            }
        }
        refresh()
    }
}

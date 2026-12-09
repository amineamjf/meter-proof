package com.meterproof.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.meterproof.app.delivery.DeliveryStore
import com.meterproof.app.delivery.GalleryTraining
import com.meterproof.app.delivery.InstructionKind
import com.meterproof.app.delivery.InstructionStores
import com.meterproof.app.delivery.InvoiceTrainer
import com.meterproof.app.delivery.ModelLabels
import com.meterproof.app.delivery.SampleCodec
import com.meterproof.app.delivery.TrainingInstruction
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** نافذة نتيجة التدريب بكل التفاصيل (أسباب الرفض، عدد الصور المستعملة، صور بلا مربع)، مشتركة بين الشاشتين. */
object TrainingOutcomeDialog {
    fun show(activity: Activity, o: WindowTraining.Outcome) {
        val settings = Settings(activity)
        val extra = StringBuilder()
        if (o.invoiceWithoutBox > 0) {
            extra.append("\n• ${o.invoiceWithoutBox} صورة صنّفتها «فاتورة» بلا مربع، فلا يتعلم منها: " +
                "افتحها واضغط «علّم المناطق» وارسم مربعًا حول الفاتورة.")
        }
        when (val t = o.twoStage) {
            is com.meterproof.app.delivery.TwoStageTrainer.Result.Ready ->
                extra.append("\n• المدقِّق الدلالي (نموذج الرؤية الجاهز) جاهز: على الصور خارج العينة أُصيبت " +
                    "${t.report.hit} من ${t.report.invoiceImages} فاتورة وقُبلت ${t.report.falseAccepts} خطأً " +
                    "من ${t.report.noneImages}. وهو المعتمد في الكشف الحي.")
            is com.meterproof.app.delivery.TwoStageTrainer.Result.NotReady ->
                extra.append("\n• المدقِّق الدلالي لم يبلغ الهدف (${t.reasons.joinToString { GalleryTraining.reasonArabic(it) }})، " +
                    "فيعمل كاشف النوافذ وحده.")
            null -> if (o.twoStageSkipped != null) extra.append("\n• المدقِّق الدلالي لم يُجرَّ: ${o.twoStageSkipped}.")
        }
        o.decision?.let { d ->
            extra.append(
                if (d.accepted) "\n• اعتُمد النموذج الجديد إصدارًا رقم ${d.entry.meta.version}."
                else "\n• رُفض النموذج الجديد (إصدار ${d.entry.meta.version}) لأنه ${ModelLabels.reasonArabic(d.reason)}؛ " +
                    "ما زال الإصدار المستقر السابق معتمدًا."
            )
        }
        if (o.unreadable > 0) extra.append("\n• ${o.unreadable} صورة تعذّرت قراءتها أو محذوفة أو مجرّدة.")
        when (val r = o.result) {
            is com.meterproof.app.delivery.WindowTrainer.Result.Ready -> {
                val rep = r.report
                val hold = rep.holdout?.let {
                    "\nصور محجوزة لم يرها التدريب: اكتُشفت ${it.detected} من ${it.invoiceImages} فاتورة، " +
                        "وقُبلت ${it.falseAccepts} خطأً من ${it.noneImages} «بلا فاتورة»."
                } ?: "\n(الصور قليلة لقياس محجوز بعد.)"
                val problems = rep.problems.size
                AlertDialog.Builder(activity)
                    .setTitle("النموذج جاهز")
                    .setMessage(
                        "على صور التدريب نفسها: أُصيبت ${rep.hit} من ${rep.invoiceImages} فاتورة، " +
                            "وقُبلت ${rep.falseAccepts} خطأً من ${rep.noneImages} «بلا فاتورة».$hold" +
                            (if (problems > 0) "\nصور ما زالت خاطئة: $problems (أضف مربعات أدق أو أمثلة أكثر)." else "") +
                            extra +
                            "\nلا يعمل الكشف حتى تفعّله من شاشة «كشف تسليم الفواتير»."
                    )
                    .setPositiveButton("حسنًا", null)
                    .show()
            }
            is com.meterproof.app.delivery.WindowTrainer.Result.NotReady -> {
                if (DeliveryStore(activity).windowModel() == null) settings.deliveryDetection = false
                val counts = "\nصور فيها مربع «فاتورة»: ${o.usedInvoiceImages}، صور «بلا فاتورة»: ${o.usedNoneImages}."
                val diag = r.report?.diagnosis?.let { d ->
                    "\n\nأفضل ما أمكن على صور التدريب نفسها: لو لم يُقبل أي خطأ لاكتُشفت ${d.hitsAtZeroWrong} من ${d.invoiceTotal} فاتورة." +
                        (if (d.hitsAtRecall80 != null) " ولاكتشاف 80% منها (${d.hitsAtRecall80}) يُقبل خطأً ${d.wrongAtRecall80} صورة." else
                            " ولا يبلغ 80% منها أصلًا.") +
                        "\nافتح «قائمة المراجعة» في المعرض: الصور الخاطئة غالبًا فيها ورقة تشبه الفاتورة. صنّفها «ورقة مشابهة»، أو راجع إن كانت «بلا فاتورة» فعلًا، وأضف فواتير بمربعات متنوعة."
                } ?: ""
                AlertDialog.Builder(activity)
                    .setTitle("النموذج الجديد غير جاهز (لم يتغير المستقر إن وُجد)")
                    .setMessage(
                        r.reasons.joinToString("\n") { "• " + GalleryTraining.reasonArabic(it) } + counts + diag + extra
                    )
                    .setPositiveButton("حسنًا", null)
                    .show()
            }
        }
    }
}

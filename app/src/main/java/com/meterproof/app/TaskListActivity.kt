package com.meterproof.app

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.meterproof.app.sync.SyncManager
import com.meterproof.app.tasks.TaskStore

/** قائمة مهام الجولة المرسلة من المدير وحالة كل نقطة. */
class TaskListActivity : Activity() {

    private lateinit var list: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            render()
            handler.postDelayed(this, 2000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(Ui.dp(this@TaskListActivity, 16), Ui.dp(this@TaskListActivity, 40), Ui.dp(this@TaskListActivity, 16), Ui.dp(this@TaskListActivity, 32))
        }
        col.addView(TextView(this).apply {
            text = "مهام اليوم"
            textSize = 22f
            setTextColor(Ui.INK)
            setTypeface(typeface, Typeface.BOLD)
        })
        col.addView(Ui.button(this, "تحديث من الخادم") { SyncManager.syncAsync(this) })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list)
        setContentView(ScrollView(this).apply { addView(col) })
        Ui.apply(this)
    }

    override fun onResume() {
        super.onResume()
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    private fun statusAr(s: String) = when (s) {
        "ARRIVED" -> "وصلت"
        "DONE" -> "أُنجزت"
        "SKIPPED" -> "تُخطّيت"
        else -> "بانتظار الوصول"
    }

    private fun render() {
        list.removeAllViews()
        // بانر دائم (لا يعتمد على Settings.lastError العام الذي قد يُستبدَل بأي خطأ لاحق): الخادم
        // لا يدعم تأكيد تحديثات المهام منذ عدة دورات مزامنة متتالية — عدم توافق إصدار حقيقي، لا
        // عطل شبكة عابر (انظر SyncManager.taskAckMismatchStreakAfter). لا فقدان بيانات، فقط تأخير
        // التأكيد؛ القراءات والحالات محفوظة محليًا وتُعاد تلقائيًا.
        if (SyncManager.isTaskAckVersionMismatch(Settings(this).taskAckMissingStreak)) {
            list.addView(TextView(this).apply {
                text = "⚠ الخادم المتصل به هذا الجهاز أقدم من التطبيق: لا يؤكّد استلام تحديثات " +
                    "المهام بعد. القراءات والحالات محفوظة محليًا بأمان ولن تضيع، لكنها ستبقى " +
                    "«غير مؤكَّدة» حتى يُحدَّث الخادم. أبلغ المسؤول."
                textSize = 13f
                setTextColor(Ui.DANGER)
                setPadding(0, 0, 0, Ui.dp(this@TaskListActivity, 8))
            })
        }
        val pts = TaskStore.all(this)
        if (pts.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "لا توجد مهام الآن. حين يرسل المدير جولة تظهر هنا بعد المزامنة."
                textSize = 15f
                setPadding(0, Ui.dp(this@TaskListActivity, 16), 0, 0)
            })
            return
        }
        var lastTitle: String? = null
        for (p in pts) {
            if (p.taskTitle != lastTitle) {
                lastTitle = p.taskTitle
                list.addView(TextView(this).apply {
                    text = p.taskTitle.ifBlank { "جولة" }
                    textSize = 17f
                    setTextColor(Ui.INK)
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(0, Ui.dp(this@TaskListActivity, 18), 0, 0)
                })
            }
            val card = Ui.card(this)
            val reading = if (p.reading.isNotEmpty()) " · القراءة ${p.reading}" else ""
            val mode = if (p.mode == "AUTO") "تصوير تلقائي" else "تصوير يدوي"
            card.addView(TextView(this).apply {
                text = "${p.idx}. ${p.label()}"
                textSize = 16f
                setTextColor(Ui.INK)
            })
            // "جارٍ رفع الصورة" تشمل حالتين بنفس المعنى: صورة جديدة لم تُرفع بعد، أو صورة أُعيدت
            // محاولتها للتو (uploadError مُسحت لكن المزامنة لم تؤكّد النجاح بعد) — حالة واحدة واضحة
            // بدل اختفاء التحذير بصمت فور الضغط على «إعادة المحاولة».
            val uploading = com.meterproof.app.tasks.TaskLogic.isUploadingPhoto(
                p.status, p.recordId, p.uploaded, p.uploadError
            )
            val uploadNote = if (uploading) " · جارٍ رفع صورة الإثبات…" else ""
            card.addView(TextView(this).apply {
                text = statusAr(p.status) + reading + " (" + mode + ")" + uploadNote
                textSize = 14f
            })
            // صورة إثبات هذه النقطة فشل رفعها فشلًا دائمًا (ملف مفقود/كبير/صيغة مرفوضة...):
            // تحذير واضح لكل نقطة بعينها (لا نعتمد على Settings.lastError العام الذي يُستبدَل
            // بأي خطأ لاحق)، مع زر يعيدها إلى دورة المزامنة العادية دون مسّ الصورة الأصلية.
            if (p.uploadError.isNotEmpty()) {
                card.addView(TextView(this).apply {
                    text = "⚠ صورة الإثبات لم يتأكَّد وصولها إلى الخادم بعد: ${p.uploadError}"
                    textSize = 13f
                    setTextColor(Ui.DANGER)
                    setPadding(0, Ui.dp(this@TaskListActivity, 4), 0, 0)
                })
                card.addView(Ui.button(this, "إعادة محاولة رفع الصورة", Ui.Kind.DANGER, null, true) {
                    TaskStore.retryUpload(this, p.id)
                    SyncManager.syncAsync(this)
                    Toast.makeText(
                        this, "سيُعاد رفع صورة «${p.label()}» في المزامنة القادمة", Toast.LENGTH_SHORT
                    ).show()
                    render()
                })
                // مسار واضح لإعادة التصوير إن كان الملف الأصلي نفسه هو سبب المشكلة (تالف/مفقود)،
                // لا مجرد إعادة محاولة رفع نفس الملف. يعمل مهما كانت حالة النقطة (حتى DONE) ومهما
                // كان نمطها (AUTO أو يدوي): TaskCaptureActivity تعرض «إعادة التصوير» تلقائيًا لأي
                // نقطة مُصوَّرة أصلًا (انظر refresh() هناك)، وتصويرها من جديد يسجّل صورة جديدة
                // بمعرّف جديد تمامًا عبر مسار الالتقاط المعتاد (CaptureService.captureForTask)
                // ويستبدل بها الصورة الفاشلة؛ TaskStore.markCaptured يمسح uploadError القديم حينها
                // لأنه يخصّ الصورة القديمة فقط، فتدخل الصورة الجديدة دورة الرفع المعتادة بلا خطأ عالق.
                card.addView(Ui.button(this, "إعادة تصوير صورة الإثبات", Ui.Kind.DANGER, null, true) {
                    startActivity(Intent(this, TaskCaptureActivity::class.java).putExtra(TaskCaptureActivity.EXTRA_POINT, p.id))
                })
            }
            if (p.mode != "AUTO" && p.status != "DONE" && p.status != "SKIPPED") {
                card.addView(Ui.button(this, "تصوير الآن", Ui.Kind.PRIMARY, null, true) {
                    startActivity(Intent(this, TaskCaptureActivity::class.java).putExtra(TaskCaptureActivity.EXTRA_POINT, p.id))
                })
            } else if (com.meterproof.app.tasks.TaskLogic.needsReadingEntry(p.status, p.reading)) {
                card.addView(Ui.button(this, "إدخال القراءة", Ui.Kind.PRIMARY, null, true) {
                    startActivity(Intent(this, TaskCaptureActivity::class.java).putExtra(TaskCaptureActivity.EXTRA_POINT, p.id))
                })
            }
            list.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.dp(this@TaskListActivity, 8) })
        }
    }
}

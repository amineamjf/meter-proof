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
            card.addView(TextView(this).apply {
                text = statusAr(p.status) + reading + " (" + mode + ")"
                textSize = 14f
            })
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

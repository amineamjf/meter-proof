package com.meterproof.app

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.meterproof.app.sync.SyncManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ربط هذا الهاتف بالخادم (لوحة المدير) مرة واحدة برمز تفعيل يُصدره المدير، ومزامنة يدوية.
 * يستعملها المشرف عند تجهيز الهاتف؛ العامل لا يحتاجها.
 */
class SyncActivity : Activity() {

    private lateinit var settings: Settings
    private lateinit var statusView: TextView
    private lateinit var codeField: EditText
    private lateinit var linkButton: Button
    private lateinit var syncButton: Button

    private val timeFormat = SimpleDateFormat("HH:mm:ss dd/MM", Locale.US)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16), dp(40), dp(16), dp(32))
        }

        col.addView(TextView(this).apply {
            text = "الربط بالخادم (لوحة المدير)"
            textSize = 18f
            setPadding(0, 0, 0, dp(8))
        })
        col.addView(TextView(this).apply {
            text = "يرفع التطبيق المسار والأحداث وبيانات الصور (الموقع والوقت والبصمة، لا الصور نفسها) " +
                "إلى الخادم عند توفر الإنترنت، ويستلم إعدادات المدير. أدخل رمز التفعيل الذي أصدره المدير لهذا الهاتف."
            textSize = 14f
            setPadding(0, 0, 0, dp(12))
        })

        statusView = TextView(this).apply { textSize = 15f }
        col.addView(statusView)

        codeField = EditText(this).apply {
            hint = "رمز التفعيل"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = true
            textDirection = View.TEXT_DIRECTION_LTR
        }
        col.addView(codeField)

        linkButton = Button(this).apply {
            text = "ربط هذا الهاتف"
            setOnClickListener { link() }
        }
        col.addView(linkButton)

        syncButton = Button(this).apply {
            text = "مزامنة الآن"
            setOnClickListener { syncNow() }
        }
        col.addView(syncButton)

        setContentView(ScrollView(this).apply { addView(col) })
        render()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun render() {
        val linked = settings.syncToken.isNotEmpty()
        val sb = StringBuilder()
        sb.append("الحالة: ").append(if (linked) "✅ مربوط بالخادم" else "⚪ غير مربوط").append("\n")
        if (settings.lastSyncAt > 0L) {
            sb.append("آخر محاولة: ").append(timeFormat.format(Date(settings.lastSyncAt)))
                .append(" (").append(resultText(settings.lastSyncResult)).append(")\n")
        }
        if (!linked && settings.lastSyncResult == SyncManager.Outcome.UNAUTHORIZED.name) {
            sb.append("⚠ رفض الخادم هذا الهاتف (أُوقف أو أُعيد ربطه). البيانات محفوظة؛ أدخل رمز تفعيل جديدًا من المدير.\n")
        }
        statusView.text = sb.toString()
        codeField.visibility = if (linked) View.GONE else View.VISIBLE
        linkButton.visibility = if (linked) View.GONE else View.VISIBLE
        syncButton.visibility = if (linked) View.VISIBLE else View.GONE
    }

    private fun resultText(r: String): String = when (r) {
        "OK" -> "نجحت"
        "OFFLINE" -> "لا إنترنت، ستُعاد المحاولة"
        "UNAUTHORIZED" -> "رفضها الخادم"
        "ERROR" -> "خطأ من الخادم، ستُعاد المحاولة"
        "BUSY" -> "مزامنة أخرى جارية"
        else -> "لم تُجرَ بعد"
    }

    private fun link() {
        val code = codeField.text.toString().trim()
        if (code.length < 8) {
            toast("أدخل رمز التفعيل كاملًا")
            return
        }
        linkButton.isEnabled = false
        Thread {
            val r = SyncManager.activate(applicationContext, code)
            runOnUiThread {
                linkButton.isEnabled = true
                when (r) {
                    SyncManager.ActivationResult.OK -> {
                        toast("تم الربط")
                        SyncManager.syncAsync(applicationContext)
                    }
                    SyncManager.ActivationResult.INVALID_CODE -> toast("الرمز غير صحيح أو مستعمل سابقًا")
                    SyncManager.ActivationResult.OFFLINE -> toast("لا يوجد اتصال بالإنترنت")
                    SyncManager.ActivationResult.ERROR -> toast("تعذّر الربط، حاول لاحقًا")
                }
                render()
            }
        }.start()
    }

    private fun syncNow() {
        syncButton.isEnabled = false
        Thread {
            val r = SyncManager.syncNow(applicationContext)
            runOnUiThread {
                syncButton.isEnabled = true
                toast(
                    when (r) {
                        SyncManager.Outcome.OK -> "تمت المزامنة"
                        SyncManager.Outcome.OFFLINE -> "لا يوجد اتصال بالإنترنت"
                        SyncManager.Outcome.UNAUTHORIZED -> "رفض الخادم هذا الهاتف"
                        SyncManager.Outcome.BUSY -> "مزامنة أخرى جارية"
                        SyncManager.Outcome.NOT_ACTIVATED -> "الهاتف غير مربوط"
                        SyncManager.Outcome.ERROR -> "خطأ من الخادم، حاول لاحقًا"
                    }
                )
                render()
            }
        }.start()
    }
}

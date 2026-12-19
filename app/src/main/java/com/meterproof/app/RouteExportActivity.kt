package com.meterproof.app

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.meterproof.app.sync.SyncManager

/**
 * تصدير المسار (صورة وفيديو فوق القمر الصناعي + GPX وCSV) ثم، اختياريًا، مسحه من الهاتف.
 * المسح يطال مسار GPS المصدَّر فقط: الصور وسجل الأدلة وسلسلة البصمات والأحداث (ومنها التوقفات) تبقى كما هي.
 */
class RouteExportActivity : Activity() {

    private lateinit var settings: Settings
    private lateinit var store: EvidenceStore
    private lateinit var info: TextView
    private lateinit var exportBtn: Button
    private lateinit var wipeBtn: Button
    private val ui = Handler(Looper.getMainLooper())
    private var plan: RouteExport.Plan? = null
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        store = EvidenceStore(this)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16), dp(40), dp(16), dp(32))
        }
        col.addView(TextView(this).apply {
            text = "صورة وفيديو المسار"
            textSize = 18f
            setPadding(0, 0, 0, dp(8))
        })
        col.addView(TextView(this).apply {
            text = "يُنتج على هذا الهاتف: صورة PNG وفيديو MP4 للمسار فوق صور القمر الصناعي بأسهم اتجاه وتوقفات مرقّمة بمدتها، " +
                "مع ملف GPX وCSV بكل نقاط GPS. تُحفظ في التنزيلات."
            textSize = 14f
            setPadding(0, 0, 0, dp(12))
        })
        info = TextView(this).apply { textSize = 15f }
        col.addView(info)

        exportBtn = Button(this).apply {
            text = "تصدير الصورة والفيديو"
            setOnClickListener { onExport() }
        }
        col.addView(exportBtn)
        wipeBtn = Button(this).apply {
            text = "مسح المسار المصدَّر من الهاتف"
            setOnClickListener { onWipe() }
        }
        col.addView(wipeBtn)
        setContentView(ScrollView(this).apply { addView(col) })
        refresh()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun refresh() {
        info.text = "جارٍ قراءة المسار…"
        exportBtn.isEnabled = false
        wipeBtn.visibility = View.GONE
        Thread {
            val data = RouteExport.load(store)
            val p = RouteExport.plan(this, data)
            ui.post {
                if (isFinishing) return@post
                plan = p
                val sb = StringBuilder()
                sb.append("نقاط GPS: ").append(data.pts.size).append("\n")
                sb.append("توقفات: ").append(data.stops.size).append("\n")
                if (p != null) {
                    sb.append("طول المسار: ").append("%.2f".format(java.util.Locale.US, p.meters / 1000.0)).append(" كم\n")
                    if (p.prep.missing.isNotEmpty()) {
                        sb.append("بلاطات القمر الصناعي الناقصة على الهاتف: ").append(p.prep.missing.size)
                            .append(" (≈ ").append(p.prep.estimateMb()).append(" م.ب)\n")
                    } else {
                        sb.append("الخارطة كاملة على الهاتف.\n")
                    }
                } else {
                    sb.append("\nلا يوجد مسار صالح للتصدير بعد.\n")
                }
                val pending = settings.routeExportedBytes
                if (pending > 0) sb.append("\nمسار مصدَّر بانتظار المسح من الهاتف.\n")
                info.text = sb.toString()
                exportBtn.isEnabled = p != null && !busy
                wipeBtn.visibility = if (pending > 0) View.VISIBLE else View.GONE
            }
        }.start()
    }

    private fun onExport() {
        val p = plan ?: return
        if (busy) return
        val needDl = p.prep.missing.isNotEmpty() && Net.online(this)
        if (!needDl) {
            runExport(p, false)
            return
        }
        AlertDialog.Builder(this)
            .setTitle("تنزيل بلاطات الخارطة؟")
            .setMessage(
                "ينقص ${p.prep.missing.size} صورة قمر صناعي (≈ ${p.prep.estimateMb()} م.ب) لتكون الصورة والفيديو واضحين. " +
                    "التنزيل يُعلم مزوّد الخرائط بالمنطقة التي تعمل فيها."
            )
            .setPositiveButton("نزّل ثم صدّر") { _, _ -> runExport(p, true) }
            .setNeutralButton("صدّر بما هو موجود") { _, _ -> runExport(p, false) }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun runExport(p: RouteExport.Plan, download: Boolean) {
        busy = true
        exportBtn.isEnabled = false
        Thread {
            try {
                if (download) {
                    ui.post { info.text = "جارٍ تنزيل بلاطات الخارطة…" }
                    try { ReportTiles.fetch(this, p.prep) } catch (e: Throwable) { }
                }
                val r = RouteExport.export(this, p) { msg -> ui.post { info.text = msg } }
                if (r.ok) settings.routeExportedBytes = p.data.exportedBytes
                ui.post {
                    busy = false
                    AlertDialog.Builder(this)
                        .setTitle(if (r.ok) "تم" else "تعذّر")
                        .setMessage(r.message + if (r.ok) "\n\nيمكنك الآن مسح المسار من الهاتف إن أردت." else "")
                        .setPositiveButton("حسنًا", null)
                        .show()
                    refresh()
                }
            } catch (e: Throwable) {
                ui.post {
                    busy = false
                    info.text = "فشل: " + (e.message ?: e.javaClass.simpleName)
                    exportBtn.isEnabled = true
                }
            }
        }.start()
    }

    private fun onWipe() {
        val bytes = settings.routeExportedBytes
        if (bytes <= 0) return
        if (settings.active) {
            toast("أوقف الجلسة أولًا ثم امسح.")
            return
        }
        val linked = settings.syncToken.isNotEmpty()
        if (linked && settings.syncTrackOffset < bytes) {
            SyncManager.syncAsync(this)
            toast("لم يكتمل رفع المسار إلى الخادم بعد. بدأت المزامنة؛ أعد المحاولة بعد قليل.")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("مسح المسار المصدَّر؟")
            .setMessage(
                "سيُمسح مسار GPS المصدَّر من الهاتف فقط. لا تُمسح الصور ولا سجل الأدلة ولا سلسلة البصمات ولا الأحداث. " +
                    "تأكد أنك حفظت الملفات من التنزيلات. لا رجعة في هذا."
            )
            .setPositiveButton("امسح") { _, _ ->
                Thread {
                    val ok = store.dropTrackPrefix(bytes)
                    if (ok) {
                        settings.syncTrackOffset = (settings.syncTrackOffset - bytes).coerceAtLeast(0L)
                        settings.routeExportedBytes = 0L
                    }
                    ui.post {
                        toast(if (ok) "تم مسح المسار المصدَّر." else "لم يُمسح شيء (الملف تغيّر).")
                        refresh()
                    }
                }.start()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun toast(m: String) = android.widget.Toast.makeText(this, m, android.widget.Toast.LENGTH_LONG).show()
}

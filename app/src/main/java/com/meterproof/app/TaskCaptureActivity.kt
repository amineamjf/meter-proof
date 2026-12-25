package com.meterproof.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.meterproof.app.sync.SyncManager
import com.meterproof.app.tasks.TaskStore

/**
 * نافذة «صوّر العداد» لنقطة من مهام الجولة: يفتحها الإشعار عند وصول العامل في نمط ASK،
 * أو من قائمة المهام (في نمط ASK قبل التصوير، أو في أي نمط بعد أن أُنجزت النقطة وتحتاج
 * إدخال القراءة فقط — الصورة محفوظة أصلًا فيظهر زر «إعادة التصوير» بدل «تصوير العداد»).
 * تصوير العداد ثم إدخال القراءة ثم حفظ، فتُغلق النافذة وتُرفع النتيجة.
 */
class TaskCaptureActivity : Activity() {

    companion object {
        const val EXTRA_POINT = "point"
    }

    private lateinit var pointId: String
    private var location: Location? = null
    private lateinit var statusView: TextView
    private lateinit var shootButton: android.widget.Button
    private lateinit var readingEdit: EditText
    private lateinit var saveButton: android.widget.Button
    private val handler = Handler(Looper.getMainLooper())
    private var shootRequestedAt = 0L

    private val locListener = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            location = l
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 700L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // تظهر فوق شاشة القفل عند التنبيه
        try {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } catch (e: Exception) {
            // لا شيء
        }
        pointId = intent.getStringExtra(EXTRA_POINT) ?: ""
        val p = TaskStore.get(this, pointId)
        if (p == null) {
            Toast.makeText(this, "هذه النقطة لم تعد موجودة", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        buildUi(p)
    }

    private fun dp(v: Int) = Ui.dp(this, v)

    private fun buildUi(p: TaskStore.Point) {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16), dp(40), dp(16), dp(32))
        }
        col.addView(TextView(this).apply {
            text = "صوّر العداد"
            textSize = 22f
            setTextColor(Ui.INK)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        val card = Ui.card(this)
        card.addView(TextView(this).apply {
            text = p.label()
            textSize = 18f
            setTextColor(Ui.INK)
        })
        val details = StringBuilder()
        if (p.taskTitle.isNotBlank()) details.append("الجولة: ").append(p.taskTitle).append('\n')
        if (p.meterNo.isNotBlank()) details.append("رقم العداد: ").append(p.meterNo).append('\n')
        if (p.address.isNotBlank()) details.append("العنوان: ").append(p.address).append('\n')
        if (details.isNotEmpty()) {
            card.addView(TextView(this).apply {
                text = details.toString().trimEnd()
                textSize = 15f
                setPadding(0, dp(8), 0, 0)
            })
        }
        col.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })

        statusView = TextView(this).apply { textSize = 15f; setPadding(0, dp(12), 0, dp(4)) }
        col.addView(statusView)

        shootButton = Ui.button(this, "تصوير العداد", Ui.Kind.PRIMARY) { shoot() }
        col.addView(shootButton)

        readingEdit = EditText(this).apply {
            hint = "قراءة العداد (الأندكس)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            textDirection = View.TEXT_DIRECTION_LTR
            setText(p.reading)
        }
        col.addView(readingEdit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })

        saveButton = Ui.button(this, "حفظ وإغلاق", Ui.Kind.SUCCESS) { save() }
        col.addView(saveButton)
        col.addView(Ui.button(this, "لاحقًا") { finish() })
        col.addView(Ui.button(this, "تخطّي هذا العداد") { skip() })

        setContentView(ScrollView(this).apply { addView(col) })
        Ui.apply(this)
    }

    override fun onResume() {
        super.onResume()
        startLocation()
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        try {
            (getSystemService(Context.LOCATION_SERVICE) as LocationManager).removeUpdates(locListener)
        } catch (e: Exception) {
            // لا شيء
        }
        super.onPause()
    }

    private fun startLocation() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) return
        try {
            val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val last = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            if (last != null && location == null) location = last
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, locListener)
        } catch (e: Exception) {
            // يبقى الزر معطّلًا حتى يتوفر موقع
        }
    }

    private fun fresh(): Location? {
        val l = location ?: return null
        val ageSec = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000_000L
        return if (ageSec <= 60) l else null
    }

    private fun shoot() {
        val l = fresh()
        if (l == null) {
            Toast.makeText(this, "لا يوجد موقع GPS حديث بعد. انتظر ثوانٍ في مكان مكشوف", Toast.LENGTH_LONG).show()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "صلاحية الكاميرا غير ممنوحة", Toast.LENGTH_LONG).show()
            return
        }
        shootRequestedAt = System.currentTimeMillis()
        CaptureService.captureForTask(this, pointId, l.latitude, l.longitude, l.accuracy, l.elapsedRealtimeNanos, l.isMockCompat())
    }

    private fun refresh() {
        val p = TaskStore.get(this, pointId) ?: return
        val photographed = p.recordId.isNotEmpty() && p.status == "DONE"
        val waiting = !photographed && shootRequestedAt > 0 && System.currentTimeMillis() - shootRequestedAt < 20_000L
        statusView.text = when {
            photographed -> "✅ تم تصوير العداد. أدخل القراءة ثم احفظ."
            waiting -> "جارٍ التصوير..."
            p.status == "SKIPPED" -> "تم تخطي هذه النقطة."
            fresh() == null -> "بانتظار إشارة GPS..."
            else -> "اضغط «تصوير العداد» ووجّه الكاميرا إليه."
        }
        shootButton.isEnabled = !waiting && fresh() != null
        shootButton.text = if (photographed) "إعادة التصوير" else "تصوير العداد"
        saveButton.isEnabled = photographed
    }

    private fun save() {
        val r = readingEdit.text.toString().trim()
        if (r.isEmpty()) {
            Toast.makeText(this, "أدخل قراءة العداد", Toast.LENGTH_SHORT).show()
            return
        }
        TaskStore.setReading(this, pointId, r)
        SyncManager.syncAsync(this)
        finish()
    }

    private fun skip() {
        TaskStore.skip(this, pointId, System.currentTimeMillis())
        SyncManager.syncAsync(this)
        finish()
    }
}

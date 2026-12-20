package com.meterproof.app

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import org.junit.Assume
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * يلتقط صور شاشات التطبيق الحقيقية (للمراجعة البصرية فقط). لا يعمل إلا عند MP_SCREENSHOTS=1،
 * أي في مسار «لقطات الشاشات» على GitHub، فلا يؤثر على الاختبارات العادية.
 * الخطوط العربية في المحاكي قد تختلف عن الهاتف، فالمقصود البنية والألوان والمسافات.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xxhdpi")
class ScreenshotTest {
    companion object {
        @BeforeClass @JvmStatic fun gate() {
            Assume.assumeTrue(System.getenv("MP_SCREENSHOTS") == "1")
        }
    }

    private val outDir = File("build/screens").apply { mkdirs() }
    private val report = StringBuilder()

    private fun find(v: View): ScrollView? {
        if (v is ScrollView) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
        return null
    }

    private fun shoot(name: String, cls: Class<out Activity>) {
        try {
            val act = Robolectric.buildActivity(cls).create().start().resume().visible().get()
            val w = 1080
            val root = act.window.decorView
            root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, w, 2400)
            val sv = find(root)
            val target: View = sv?.getChildAt(0) ?: root
            if (sv != null) {
                target.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                target.layout(0, 0, w, target.measuredHeight)
            }
            val h = if (sv != null) target.measuredHeight else 2400
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.drawColor(Ui.BG)
            target.draw(c)
            File(outDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            report.append("OK $name ${w}x$h\n")
        } catch (t: Throwable) {
            report.append("FAIL $name: ${t.javaClass.simpleName}: ${t.message?.take(200)}\n")
        }
    }

    @Test fun capture_screens() {
        shoot("main", MainActivity::class.java)
        shoot("sync", SyncActivity::class.java)
        shoot("gallery", PhotoGalleryActivity::class.java)
        shoot("instructions", InstructionListActivity::class.java)
        shoot("evidence", EvidenceBoxActivity::class.java)
        shoot("round", RoundActivity::class.java)
        shoot("training", TrainingActivity::class.java)
        shoot("routeexport", RouteExportActivity::class.java)
        File(outDir, "report.txt").writeText(report.toString())
    }
}

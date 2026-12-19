package com.meterproof.app

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * حسابات رسم المسار (منطق نقي بلا أندرويد، يُختبر على JVM): تخفيف النقاط المتقاربة بالبكسل، مواضع الأسهم،
 * مسافة المسار، وعدد النقاط المكشوفة في كل إطار من الفيديو.
 */
object RouteMath {

    /** فهارس النقاط المحتفظ بها: كل نقطة تبعد minPx على الأقل عن آخر محتفظ بها، والأولى والأخيرة دائمًا. */
    fun thin(xs: FloatArray, ys: FloatArray, minPx: Float): IntArray {
        val n = min(xs.size, ys.size)
        if (n == 0) return IntArray(0)
        val keep = ArrayList<Int>()
        keep.add(0)
        var lx = xs[0]
        var ly = ys[0]
        for (i in 1 until n - 1) {
            if (hypot(xs[i] - lx, ys[i] - ly) >= minPx) {
                keep.add(i)
                lx = xs[i]
                ly = ys[i]
            }
        }
        if (n > 1) keep.add(n - 1)
        return keep.toIntArray()
    }

    /**
     * مواضع الأسهم: مواقع داخل [idx] (أي فهرس في قائمة المحتفظ بها) كلما قُطعت مسافة spacingPx على الشاشة.
     * السهم يُرسم عند النقطة idx[k] متجهًا نحو idx[k+1]، فلا يُعاد السهم الأخير.
     */
    fun arrowSlots(xs: FloatArray, ys: FloatArray, idx: IntArray, spacingPx: Float): IntArray {
        val out = ArrayList<Int>()
        var acc = spacingPx / 2f
        for (k in 1 until idx.size) {
            val a = idx[k - 1]
            val b = idx[k]
            acc += hypot(xs[b] - xs[a], ys[b] - ys[a])
            if (acc >= spacingPx && k < idx.size) {
                out.add(k - 1)
                acc = 0f
            }
        }
        return out.toIntArray()
    }

    /** زاوية الاتجاه من a إلى b بالدرجات في إحداثيات الشاشة (0 = يمينًا، تزداد مع عقارب الساعة). */
    fun screenAngleDeg(ax: Float, ay: Float, bx: Float, by: Float): Float =
        (atan2((by - ay).toDouble(), (bx - ax).toDouble()) * 180.0 / PI).toFloat()

    /** طول المسار بالأمتار (تقريب مستوٍ محلي كافٍ للمسافات القصيرة). */
    fun totalMeters(lat: DoubleArray, lon: DoubleArray): Double {
        var sum = 0.0
        for (i in 1 until min(lat.size, lon.size)) {
            val k = cos(lat[i] * PI / 180.0)
            val dy = (lat[i] - lat[i - 1]) * 110_540.0
            val dx = (lon[i] - lon[i - 1]) * 111_320.0 * k
            sum += hypot(dx, dy)
        }
        return sum
    }

    /** عدد نقاط المسار المكشوفة في الإطار [frame] من [frames]: تسارع ثم تباطؤ، ويصل إلى n في الإطار الأخير. */
    fun revealed(frame: Int, frames: Int, n: Int): Int {
        if (n <= 0) return 0
        if (frames <= 1 || frame >= frames - 1) return n
        val t = max(0f, min(1f, frame / (frames - 1f)))
        val e = t * t * (3f - 2f * t)
        return max(1, min(n, (e * n).toInt()))
    }
}

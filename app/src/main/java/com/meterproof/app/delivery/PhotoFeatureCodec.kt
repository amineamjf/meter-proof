package com.meterproof.app.delivery

import com.meterproof.app.privacy.Region

/**
 * ما استُخرج من صورة محفوظة بالمحلل: مرشح الورقة (سمات رقمية ومنطقته) أو null إن لم تُرَ ورقة.
 * أرقام فقط، لا بكسلات.
 */
class PhotoFeature(val candidate: InvoiceCandidate?)

/**
 * ترميز نصي لذاكرة سمات الصور (معرّف السجل ← السمات)، منطق نقي يُختبر على JVM.
 *
 * الصور المحفوظة لا تتغير (مبصومة)، فسماتها لا تتغير ما دام المحلل نفسه. لذلك تُحسب مرة واحدة
 * وتُحفظ، فلا تُفك الصور كل مرة تُفتح فيها شاشة الحالة. عند تغيير المحلل يُرفع [ANALYZER_VERSION]
 * فتُهمل الذاكرة القديمة كلها وتُحسب من جديد.
 *
 * صيغة السطر: `id;-` (بلا ورقة) أو `id;f1,f2,f3,f4,f5,f6;left,top,right,bottom`.
 */
object PhotoFeatureCodec {
    const val VERSION = "PF1"

    /** يُرفع عند أي تغيير في InvoiceAnalyzer أو إعداداته يغيّر السمات الناتجة. */
    const val ANALYZER_VERSION = 1

    private val ID_PATTERN = Regex("^[0-9a-fA-F-]{8,40}$")

    fun encode(map: Map<String, PhotoFeature>): String {
        val sb = StringBuilder()
        sb.append(VERSION).append(';').append(ANALYZER_VERSION)
        for ((id, f) in map) {
            if (!ID_PATTERN.matches(id)) continue
            sb.append('\n').append(id).append(';')
            val c = f.candidate
            if (c == null) {
                sb.append('-')
            } else {
                val r = c.region
                sb.append(c.features.toList().joinToString(",") { it.toString() })
                    .append(';')
                    .append(listOf(r.left, r.top, r.right, r.bottom).joinToString(",") { it.toString() })
            }
        }
        return sb.toString()
    }

    /** يتجاهل أي سطر تالف، ويعيد خارطة فارغة إن اختلفت النسخة أو الترويسة. */
    fun decode(text: String): Map<String, PhotoFeature> {
        val lines = text.lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return emptyMap()
        val head = lines[0].trim().split(';')
        if (head.size != 2 || head[0] != VERSION || head[1].toIntOrNull() != ANALYZER_VERSION) {
            return emptyMap()
        }
        val out = LinkedHashMap<String, PhotoFeature>()
        for (line in lines.drop(1)) {
            try {
                val p = line.trim().split(';')
                if (p.isEmpty() || !ID_PATTERN.matches(p[0])) continue
                if (p.size == 2 && p[1] == "-") {
                    out[p[0]] = PhotoFeature(null)
                    continue
                }
                if (p.size != 3) continue
                val feats = InvoiceFeatures.fromList(p[1].split(',').map { it.toFloat() }) ?: continue
                val r = p[2].split(',').map { it.toFloat() }
                if (r.size != 4 || r.any { !it.isFinite() }) continue
                out[p[0]] = PhotoFeature(InvoiceCandidate(feats, Region(r[0], r[1], r[2], r[3])))
            } catch (e: Exception) {
                // سطر تالف: يُتجاهل
            }
        }
        return out
    }
}

/**
 * سجل آخر محاولة تدريب (نجحت أو فشلت)، ليعرضها شاشة الحالة حتى لو فشل التدريب ولم يُحفظ نموذج.
 * precision/recall هنا مقاسة بالتحقق المتقاطع على عينات المستخدم نفسه، وفي الفشل تكون عند عتبة 0.5 تقريبية.
 */
data class TrainRecord(
    val t: Long,
    val ok: Boolean,
    val reasons: List<String>,
    val precision: Float?,
    val recall: Float?,
    val positives: Int,
    val negatives: Int
)

object TrainRecordCodec {
    private const val VERSION = "LT1"
    private val REASON = Regex("^[A-Z_]{1,40}$")

    fun encode(r: TrainRecord): String = listOf(
        VERSION, r.t.toString(), if (r.ok) "1" else "0",
        r.reasons.filter { REASON.matches(it) }.joinToString(","),
        r.precision?.toString() ?: "-", r.recall?.toString() ?: "-",
        r.positives.toString(), r.negatives.toString()
    ).joinToString(";")

    fun decode(s: String): TrainRecord? {
        return try {
            val p = s.trim().split(';')
            if (p.size != 8 || p[0] != VERSION) return null
            val precision = if (p[4] == "-") null else p[4].toFloat()
            val recall = if (p[5] == "-") null else p[5].toFloat()
            if ((precision != null && !precision.isFinite()) || (recall != null && !recall.isFinite())) return null
            TrainRecord(
                t = p[1].toLong(),
                ok = p[2] == "1",
                reasons = p[3].split(',').filter { REASON.matches(it) },
                precision = precision,
                recall = recall,
                positives = p[6].toInt(),
                negatives = p[7].toInt()
            )
        } catch (e: Exception) {
            null
        }
    }
}

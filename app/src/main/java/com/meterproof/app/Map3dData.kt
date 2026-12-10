package com.meterproof.app

/**
 * بيانات الخارطة ثلاثية الأبعاد كنص JSON (منطق نقي بلا أندرويد ليُختبر على JVM).
 * العدادات: ترتيب الزيارة (ord) يُحسب من وقت آخر وصول أو تصوير، من الأقدم إلى الأحدث، ويبدأ من 1.
 * المسار: نقاط [lon, lat, t] بالترتيب الزمني، مع تخفيف إن زادت عن الحد دون المساس بأول نقطة وآخرها.
 */
object Map3dData {

    const val MAX_TRACK_POINTS = 4000

    /** ترتيب زيارة كل عداد: معرّف العداد → رقمه (1 للأقدم). العدادات التي لم تُزَر لا ترتيب لها. */
    fun visitOrder(meters: List<MeterPoint>): Map<Long, Int> {
        val out = HashMap<Long, Int>()
        meters.filter { it.visitedAt > 0 }
            .sortedWith(compareBy({ it.visitedAt }, { it.id }))
            .forEachIndexed { i, m -> out[m.id] = i + 1 }
        return out
    }

    /** الحالة بالمفاتيح التي تفهمها صفحة الخارطة. */
    fun etat(s: MeterMarkState): String = when (s) {
        MeterMarkState.DONE -> "Terminé"
        MeterMarkState.FLAGGED -> "Problème"
        MeterMarkState.ARRIVED -> "Arrivé"
        MeterMarkState.PENDING -> "À faire"
    }

    fun metersJson(meters: List<MeterPoint>): String {
        val order = visitOrder(meters)
        val sb = StringBuilder("[")
        var first = true
        for (m in meters) {
            if (!first) sb.append(',')
            first = false
            val done = m.state == MeterMarkState.DONE || m.state == MeterMarkState.FLAGGED
            sb.append('{')
            kv(sb, "id", m.id.toString()); sb.append(',')
            kv(sb, "num", m.meterNo); sb.append(',')
            kv(sb, "contrat", m.contract); sb.append(',')
            kv(sb, "nom", m.customerName); sb.append(',')
            kv(sb, "adresse", m.address); sb.append(',')
            kv(sb, "gps", "${m.lat}, ${m.lon}"); sb.append(',')
            kv(sb, "tour", m.quartier); sb.append(',')
            kv(sb, "etat", etat(m.state)); sb.append(',')
            kv(sb, "photo", m.photoId ?: "")
            if (done) sb.append(",\"rep\":1")
            order[m.id]?.let { sb.append(",\"ord\":").append(it) }
            sb.append('}')
        }
        return sb.append(']').toString()
    }

    /** نقاط المسار الصالحة (إحداثيات منتهية) بعد التخفيف. */
    fun thin(track: List<TimedPoint>, max: Int = MAX_TRACK_POINTS): List<TimedPoint> {
        val ok = track.filter { it.lat.isFinite() && it.lon.isFinite() }
        if (ok.size <= max || max < 2) return ok
        val out = ArrayList<TimedPoint>(max)
        val step = (ok.size - 1).toDouble() / (max - 1)
        var last = -1
        for (i in 0 until max) {
            val idx = Math.round(i * step).toInt().coerceAtMost(ok.size - 1)
            if (idx != last) out.add(ok[idx])
            last = idx
        }
        return out
    }

    fun trackJson(track: List<TimedPoint>, max: Int = MAX_TRACK_POINTS): String {
        val pts = thin(track.sortedBy { it.t }, max)
        val sb = StringBuilder("{\"pts\":[")
        pts.forEachIndexed { i, p ->
            if (i > 0) sb.append(',')
            sb.append('[').append(p.lon).append(',').append(p.lat).append(',').append(p.t).append(']')
        }
        return sb.append("]}").toString()
    }

    private fun kv(sb: StringBuilder, k: String, v: String) {
        sb.append('"').append(k).append("\":\"").append(esc(v)).append('"')
    }

    fun esc(s: String): String {
        val sb = StringBuilder(s.length + 8)
        for (c in s) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c.code < 0x20 || c == ' ' || c == ' ' -> sb.append(String.format("\\u%04x", c.code))
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }
}

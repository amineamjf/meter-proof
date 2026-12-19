package com.meterproof.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * تصدير المسار: صورة PNG وفيديو MP4 للمسار فوق صور القمر الصناعي (من مخزن البلاطات على الجهاز) بأسهم اتجاه
 * وتوقفات مرقّمة بمدتها، مع ملف GPX وCSV بكل النقاط. كله يجري على الهاتف.
 *
 * لا يغيّر أي دليل: القراءة فقط. المسح اختياري ومنفصل ([EvidenceStore.dropTrackPrefix]) ولا يمس الصور
 * ولا سجل الأدلة ولا الأحداث.
 */
object RouteExport {

    private const val W_PTS = 960.0
    private const val H_PTS = 544.0
    private const val SCALE = 2f // 1920 × 1088 (مضاعف 16 كي يقبله مرمّز الفيديو)
    private const val FPS = 30
    private const val ANIM_FRAMES = 25 * FPS
    private const val HOLD_FRAMES = 2 * FPS

    class Data(val pts: List<TimedPoint>, val stops: List<Stop>, val exportedBytes: Long)

    class Plan(val view: ReportMapView, val prep: ReportTiles.Prep, val data: Data) {
        val meters: Double
            get() = RouteMath.totalMeters(
                DoubleArray(data.pts.size) { data.pts[it].lat },
                DoubleArray(data.pts.size) { data.pts[it].lon }
            )
    }

    class Result(val ok: Boolean, val message: String, val dir: String? = null)

    /** لقطة من المسار الحالي حتى آخر سطر مكتمل (ما بعده يبقى للمسح اللاحق). */
    fun load(store: EvidenceStore): Data {
        val f = store.trackFileRaw()
        val bytes = try { if (f.exists()) f.readBytes() else ByteArray(0) } catch (e: Exception) { ByteArray(0) }
        val cut = bytes.lastIndexOf('\n'.code.toByte()) + 1
        val pts = ArrayList<TimedPoint>()
        if (cut > 0) {
            for (line in String(bytes, 0, cut, Charsets.UTF_8).split('\n')) {
                if (line.isBlank()) continue
                try {
                    val j = JSONObject(line)
                    val t = j.getString("t").toLongOrNull()
                    val la = j.getString("lat").toDoubleOrNull()
                    val lo = j.getString("lon").toDoubleOrNull()
                    if (t != null && la != null && lo != null && ReportMapPlanner.valid(la, lo)) {
                        pts.add(TimedPoint(t, la, lo))
                    }
                } catch (e: Exception) {
                    // سطر تالف يُتجاوز
                }
            }
        }
        pts.sortBy { it.t }
        val stops = try {
            StopPairing.pair(store.events()).filter { ReportMapPlanner.valid(it.lat, it.lon) }
        } catch (e: Exception) {
            emptyList()
        }
        return Data(pts, stops, cut.toLong())
    }

    fun plan(context: Context, data: Data): Plan? {
        val coords = data.pts.map { it.lat to it.lon } + data.stops.map { it.lat to it.lon }
        val box = ReportMapPlanner.boxOf(coords) ?: return null
        val view = ReportMapPlanner.fit(box, W_PTS, H_PTS)
        val prep = ReportTiles.prepare(context, ReportMapPlan(view, emptyList(), emptyList()))
        return Plan(view, prep, data)
    }

    // ------------------------------------------------------------------ المشهد

    private class Scene(context: Context, val plan: Plan) {
        val w = (W_PTS * SCALE).toInt()
        val h = (H_PTS * SCALE).toInt()
        val base: Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val casing: Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val core: Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        private val cc = Canvas(casing)
        private val kc = Canvas(core)
        private val renderer = ReportMapRenderer(ReportTiles.source(context))
        val outcome: ReportMapRenderer.Outcome

        val px: FloatArray
        val py: FloatArray
        val idx: IntArray
        val arrows: Set<Int>
        private val stopAt: List<Pair<Int, Stop>> // موضع التوقف في قائمة المخفَّف
        private var drawn = -1
        private var stopsDrawn = 0

        private val casePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            strokeWidth = 18f; color = Color.parseColor("#E60B1F33")
        }
        private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            strokeWidth = 10f; color = Color.parseColor("#00E5FF")
        }
        private val arrowFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val arrowLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 3.5f; color = Color.parseColor("#0B1F33"); strokeJoin = Paint.Join.ROUND
        }
        private val arrowPath = Path().apply {
            moveTo(-13f, -12f); lineTo(15f, 0f); lineTo(-13f, 12f); lineTo(-5f, 0f); close()
        }
        private val dotFill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dotLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 4f; color = Color.WHITE
        }
        private val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = 26f; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
        }
        private val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = 24f; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
        }
        private val tagBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#CC0B1F33") }

        init {
            val bc = Canvas(base)
            bc.scale(SCALE, SCALE)
            outcome = renderer.drawBackground(bc, plan.view)
            renderer.drawAttribution(bc, plan.view)

            val proj = renderer.projector(plan.view)
            val pts = plan.data.pts
            val xs = FloatArray(pts.size) { proj.x(pts[it].lon) * SCALE }
            val ys = FloatArray(pts.size) { proj.y(pts[it].lat) * SCALE }
            px = xs
            py = ys
            idx = RouteMath.thin(xs, ys, 2.5f)
            arrows = RouteMath.arrowSlots(xs, ys, idx, 70f).toSet()

            // موضع كل توقف على المسار بالزمن: أول نقطة مخفَّفة وقتها >= بداية التوقف
            val sp = ArrayList<Pair<Int, Stop>>()
            for (s in plan.data.stops.sortedBy { it.startMs }) {
                var k = idx.indexOfFirst { pts[it].t >= s.startMs }
                if (k < 0) k = (idx.size - 1).coerceAtLeast(0)
                sp.add(k to s)
            }
            stopAt = sp
            drawHeader(bc)
        }

        private fun drawHeader(bc: Canvas) {
            val d = plan.data
            val km = plan.meters / 1000.0
            val day = if (d.pts.isNotEmpty()) SimpleDateFormat("dd/MM/yyyy", Locale.US).format(Date(d.pts.first().t)) else ""
            val text = "مسار العامل  $day  ·  %.2f كم  ·  %d نقطة GPS  ·  %d توقف".format(Locale.US, km, d.pts.size, d.stops.size)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE; textSize = 16f; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.LEFT
            }
            val tw = p.measureText(text)
            val bg = Paint().apply { color = Color.parseColor("#CC0B1F33") }
            bc.drawRect(8f, 8f, 8f + tw + 20f, 40f, bg)
            bc.drawText(text, 18f, 30f, p)
        }

        /** يرسم المسار حتى [count] نقطة مخفَّفة (تراكميًا: لا يعيد ما رُسم). */
        fun advanceTo(count: Int) {
            val m = idx.size
            if (m == 0) return
            val last = (count - 1).coerceIn(0, m - 1)
            if (last <= drawn) return
            val from = if (drawn < 0) 0 else drawn
            val path = Path()
            path.moveTo(px[idx[from]], py[idx[from]])
            if (last == from) path.lineTo(px[idx[from]] + 0.01f, py[idx[from]])
            for (k in from + 1..last) path.lineTo(px[idx[k]], py[idx[k]])
            cc.drawPath(path, casePaint)
            kc.drawPath(path, corePaint)

            for (k in from..last) {
                if (k in arrows && k + 1 < m) {
                    val a = idx[k]
                    val b = idx[k + 1]
                    kc.save()
                    kc.translate(px[a], py[a])
                    kc.rotate(RouteMath.screenAngleDeg(px[a], py[a], px[b], py[b]))
                    kc.drawPath(arrowPath, arrowFill)
                    kc.drawPath(arrowPath, arrowLine)
                    kc.restore()
                }
            }
            if (drawn < 0) flag(px[idx[0]], py[idx[0]], "انطلاق", "#16A34A")
            if (last == m - 1) flag(px[idx[m - 1]], py[idx[m - 1]], "نهاية", "#DC2626")
            while (stopsDrawn < stopAt.size && stopAt[stopsDrawn].first <= last) {
                stopMark(stopsDrawn + 1, stopAt[stopsDrawn].second)
                stopsDrawn++
            }
            drawn = last
        }

        private fun flag(x: Float, y: Float, text: String, color: String) {
            dotFill.color = Color.parseColor(color)
            kc.drawCircle(x, y, 15f, dotFill)
            kc.drawCircle(x, y, 15f, dotLine)
            label(x, y - 24f, text)
        }

        private fun stopMark(n: Int, s: Stop) {
            val proj = renderer.projector(plan.view)
            val x = proj.x(s.lon) * SCALE
            val y = proj.y(s.lat) * SCALE
            dotFill.color = Color.parseColor("#F59E0B")
            kc.drawCircle(x, y, 22f, dotFill)
            kc.drawCircle(x, y, 22f, dotLine)
            kc.drawText(n.toString(), x, y + 9f, numPaint)
            val end = s.endMs
            val dur = if (end != null) durationText(end - s.startMs) else "جارٍ"
            label(x, y + 56f, dur)
        }

        private fun label(x: Float, y: Float, text: String) {
            val tw = tagPaint.measureText(text)
            kc.drawRoundRect(RectF(x - tw / 2 - 9f, y - 22f, x + tw / 2 + 9f, y + 8f), 8f, 8f, tagBg)
            kc.drawText(text, x, y, tagPaint)
        }

        fun compose(c: Canvas, count: Int) {
            c.drawBitmap(base, 0f, 0f, null)
            c.drawBitmap(casing, 0f, 0f, null)
            c.drawBitmap(core, 0f, 0f, null)
            val m = idx.size
            if (m > 0 && count in 1 until m) {
                val k = idx[count - 1]
                dotFill.color = Color.parseColor("#EF4444")
                c.drawCircle(px[k], py[k], 14f, dotFill)
                c.drawCircle(px[k], py[k], 14f, dotLine)
            }
        }

        fun release() {
            renderer.release()
            for (b in listOf(base, casing, core)) if (!b.isRecycled) b.recycle()
        }
    }

    fun durationText(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s < 60) "$s ث" else if (s < 3600) "${s / 60} د" else "${s / 3600} س ${(s % 3600) / 60} د"
    }

    // ------------------------------------------------------------------ التصدير

    /**
     * يكتب في Download/MeterProof/Route_<الوقت>/: route.png وroute.mp4 وroute.gpx وroute.csv.
     * يُستدعى من خيط خلفي. [progress] يستقبل نصًا قصيرًا للعرض.
     */
    fun export(context: Context, plan: Plan, progress: (String) -> Unit): Result {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val dir = "MeterProof/Route_$stamp"
        var scene: Scene? = null
        val tmp = File(context.cacheDir, "route_$stamp.mp4")
        try {
            progress("جارٍ رسم الخارطة…")
            val sc1 = try {
                Scene(context, plan)
            } catch (e: OutOfMemoryError) {
                return Result(false, "الذاكرة لا تكفي لرسم الصورة")
            }
            scene = sc1
            if (sc1.idx.isEmpty()) return Result(false, "لا توجد نقاط مسار صالحة")
            val tiles = sc1.outcome

            // الصورة: المسار كله
            sc1.advanceTo(sc1.idx.size)
            val still = Bitmap.createBitmap(sc1.w, sc1.h, Bitmap.Config.ARGB_8888)
            try {
                sc1.compose(Canvas(still), sc1.idx.size)
                Exporter.write(context, dir, "route.png", "image/png") { out ->
                    still.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            } finally {
                still.recycle()
            }

            // GPX وCSV بكل النقاط والتوقفات
            progress("جارٍ كتابة النقاط…")
            Exporter.write(context, dir, "route.gpx", "application/gpx+xml") { out ->
                out.write(gpx(plan.data).toByteArray(Charsets.UTF_8))
            }
            Exporter.write(context, dir, "route.csv", "text/csv") { out ->
                out.write(csv(plan.data).toByteArray(Charsets.UTF_8))
            }

            // الفيديو
            val videoOk = try {
                sc1.release()
                val sc2 = Scene(context, plan)
                scene = sc2
                encode(sc2, tmp, progress)
                Exporter.write(context, dir, "route.mp4", "video/mp4") { out ->
                    tmp.inputStream().use { it.copyTo(out) }
                }
                true
            } catch (e: Throwable) {
                false
            }

            val note = if (tiles.complete) "" else
                "\nملاحظة: بعض بلاطات الخارطة غير محمّلة على الهاتف فظهرت أقل وضوحًا (حمّل الخارطة عند توفر إنترنت وأعد التصدير)."
            val vtxt = if (videoOk) "" else "\nتعذر إنتاج الفيديو على هذا الهاتف؛ الصورة والنقاط صُدّرت."
            return Result(true, "تم التصدير إلى Download/$dir$vtxt$note", dir)
        } catch (e: Throwable) {
            return Result(false, "فشل التصدير: " + (e.message ?: e.javaClass.simpleName))
        } finally {
            try { scene?.release() } catch (e: Throwable) { }
            tmp.delete()
        }
    }

    private fun encode(scene: Scene, out: File, progress: (String) -> Unit) {
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, scene.w, scene.h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 10_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        var muxer: MediaMuxer? = null
        var surface: android.view.Surface? = null
        try {
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = codec.createInputSurface()
            codec.start()
            muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val info = MediaCodec.BufferInfo()
            var track = -1
            var started = false
            var written = 0L

            fun drain(eos: Boolean) {
                var spins = 0
                while (true) {
                    val i = codec.dequeueOutputBuffer(info, if (eos) 10_000L else 0L)
                    when {
                        i == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!eos) return
                            if (++spins > 3000) throw IllegalStateException("انتهت مهلة المرمّز")
                        }
                        i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            track = muxer!!.addTrack(codec.outputFormat)
                            muxer!!.start()
                            started = true
                        }
                        i >= 0 -> {
                            val buf = codec.getOutputBuffer(i)
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                            if (info.size > 0 && started && buf != null) {
                                buf.position(info.offset)
                                buf.limit(info.offset + info.size)
                                info.presentationTimeUs = written * 1_000_000L / FPS
                                muxer!!.writeSampleData(track, buf, info)
                                written++
                            }
                            codec.releaseOutputBuffer(i, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                        }
                    }
                }
            }

            val total = ANIM_FRAMES + HOLD_FRAMES
            val n = scene.idx.size
            for (f in 0 until total) {
                val r = RouteMath.revealed(minOf(f, ANIM_FRAMES - 1), ANIM_FRAMES, n)
                scene.advanceTo(r)
                val c = surface.lockCanvas(null)
                try {
                    scene.compose(c, r)
                } finally {
                    surface.unlockCanvasAndPost(c)
                }
                drain(false)
                if (f % 30 == 0) progress("جارٍ إنتاج الفيديو… ${f * 100 / total}٪")
            }
            codec.signalEndOfInputStream()
            drain(true)
        } finally {
            try { codec.stop() } catch (e: Throwable) { }
            codec.release()
            surface?.release()
            try { muxer?.stop() } catch (e: Throwable) { }
            try { muxer?.release() } catch (e: Throwable) { }
        }
    }

    private fun gpx(d: Data): String {
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"MeterProof\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        d.stops.forEachIndexed { i, s ->
            sb.append("<wpt lat=\"").append(s.lat).append("\" lon=\"").append(s.lon).append("\"><time>")
                .append(iso.format(Date(s.startMs))).append("</time><name>stop ").append(i + 1).append("</name>")
            s.endMs?.let { sb.append("<desc>").append(durationText(it - s.startMs)).append("</desc>") }
            sb.append("</wpt>\n")
        }
        sb.append("<trk><name>MeterProof route</name><trkseg>\n")
        for (p in d.pts) {
            sb.append("<trkpt lat=\"").append(p.lat).append("\" lon=\"").append(p.lon).append("\"><time>")
                .append(iso.format(Date(p.t))).append("</time></trkpt>\n")
        }
        sb.append("</trkseg></trk>\n</gpx>\n")
        return sb.toString()
    }

    private fun csv(d: Data): String {
        val iso = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val sb = StringBuilder("type,time,lat,lon,duration_s\n")
        for (p in d.pts) sb.append("fix,").append(iso.format(Date(p.t))).append(',').append(p.lat).append(',').append(p.lon).append(",\n")
        d.stops.forEachIndexed { i, s ->
            sb.append("stop").append(i + 1).append(',').append(iso.format(Date(s.startMs))).append(',')
                .append(s.lat).append(',').append(s.lon).append(',')
                .append(s.endMs?.let { (it - s.startMs) / 1000 } ?: "").append('\n')
        }
        return sb.toString()
    }
}

package com.meterproof.app.tasks

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * مهام الجولة المرسلة من المدير، محفوظة في ملف JSON داخل مخزن التطبيق.
 * التقدّم المحلي (وصل/أُنجز/القراءة) يُرسل للخادم مع المزامنة ولا يضيع إن انقطعت الشبكة.
 * كل الدوال متزامنة لأنها تُستدعى من الخدمة والمزامنة والشاشات.
 */
object TaskStore {

    class Point(
        val id: String,
        val taskId: String,
        val taskTitle: String,
        val idx: Int,
        val name: String,
        val meterNo: String,
        val address: String,
        val lat: Double,
        val lon: Double,
        val radius: Int,
        val mode: String,
        var status: String,
        var arrivedAt: Long,
        var doneAt: Long,
        var reading: String,
        var recordId: String,
        var dirty: Boolean,
        var uploaded: Boolean,
        var uploadError: String = ""
    ) {
        fun label(): String = if (name.isNotBlank()) name else "نقطة $idx"
        fun toJson(): JSONObject = JSONObject()
            .put("id", id).put("taskId", taskId).put("taskTitle", taskTitle).put("idx", idx)
            .put("name", name).put("meterNo", meterNo).put("address", address)
            .put("lat", lat).put("lon", lon).put("radius", radius).put("mode", mode)
            .put("status", status).put("arrivedAt", arrivedAt).put("doneAt", doneAt)
            .put("reading", reading).put("recordId", recordId)
            .put("dirty", dirty).put("uploaded", uploaded).put("uploadError", uploadError)

        companion object {
            fun fromJson(j: JSONObject) = Point(
                j.getString("id"), j.optString("taskId"), j.optString("taskTitle"), j.optInt("idx"),
                j.optString("name"), j.optString("meterNo"), j.optString("address"),
                j.getDouble("lat"), j.getDouble("lon"), j.optInt("radius", 30), j.optString("mode", "ASK"),
                j.optString("status", "PENDING"), j.optLong("arrivedAt"), j.optLong("doneAt"),
                j.optString("reading"), j.optString("recordId"), j.optBoolean("dirty"), j.optBoolean("uploaded"),
                j.optString("uploadError", "")
            )
        }
    }

    private val lock = Any()
    private var cache: MutableList<Point>? = null
    private var version = -1

    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, "tasks.json")

    private fun load(ctx: Context): MutableList<Point> {
        cache?.let { return it }
        val list = ArrayList<Point>()
        try {
            val f = file(ctx)
            if (f.exists()) {
                val j = JSONObject(f.readText())
                version = j.optInt("version", -1)
                val a = j.optJSONArray("points") ?: JSONArray()
                for (i in 0 until a.length()) {
                    try { list.add(Point.fromJson(a.getJSONObject(i))) } catch (e: Exception) { /* سطر تالف */ }
                }
            }
        } catch (e: Exception) {
            // ملف تالف: نبدأ فارغين، المزامنة التالية تعيد المهام
            version = -1
        }
        cache = list
        return list
    }

    private fun save(ctx: Context) {
        val list = cache ?: return
        try {
            val a = JSONArray()
            list.forEach { a.put(it.toJson()) }
            val tmp = File(ctx.applicationContext.filesDir, "tasks.json.tmp")
            tmp.writeText(JSONObject().put("version", version).put("points", a).toString())
            tmp.renameTo(file(ctx))
        } catch (e: Exception) {
            // الحفظ بأفضل جهد
        }
    }

    fun taskVersion(ctx: Context): Int = synchronized(lock) { load(ctx); version }

    fun all(ctx: Context): List<Point> = synchronized(lock) {
        load(ctx).sortedWith(compareBy({ it.taskTitle }, { it.idx }))
    }

    fun get(ctx: Context, id: String): Point? = synchronized(lock) { load(ctx).firstOrNull { it.id == id } }

    fun candidates(ctx: Context): List<TaskLogic.Cand> = synchronized(lock) {
        load(ctx).map { TaskLogic.Cand(it.id, it.lat, it.lon, it.radius, it.status) }
    }

    /** يدمج ردّ الخادم: يحدّث بيانات النقاط الثابتة ويحفظ التقدّم المحلي، ويحذف ما لم يعد مطلوبًا. */
    fun applyServer(ctx: Context, newVersion: Int, tasks: JSONArray) = synchronized(lock) {
        val list = load(ctx)
        val byId = HashMap<String, Point>()
        list.forEach { byId[it.id] = it }
        val out = ArrayList<Point>()
        for (i in 0 until tasks.length()) {
            val t = tasks.optJSONObject(i) ?: continue
            val title = t.optString("title")
            val pts = t.optJSONArray("points") ?: continue
            for (k in 0 until pts.length()) {
                val p = pts.optJSONObject(k) ?: continue
                val id = p.optString("id")
                if (id.isEmpty() || p.isNull("lat") || p.isNull("lon")) continue
                val old = byId[id]
                val serverStatus = p.optString("status", "PENDING")
                val status = when {
                    old == null -> serverStatus
                    old.status == "DONE" || old.status == "SKIPPED" -> old.status
                    serverStatus == "DONE" || serverStatus == "SKIPPED" -> serverStatus
                    else -> old.status
                }
                out.add(
                    Point(
                        id, t.optString("id"), title, p.optInt("idx"),
                        p.optString("name"), p.optString("meter_no"), p.optString("address"),
                        p.getDouble("lat"), p.getDouble("lon"), p.optInt("radius_m", 30),
                        p.optString("mode", "ASK"), status,
                        old?.arrivedAt ?: 0L, old?.doneAt ?: 0L, old?.reading ?: "", old?.recordId ?: "",
                        old?.dirty ?: false, old?.uploaded ?: false, old?.uploadError ?: ""
                    )
                )
            }
        }
        // ما لا يزال بحاجة إرسال تقدّمه يبقى حتى يُرسل ولو حُذفت مهمته
        list.filter { o -> o.dirty && out.none { it.id == o.id } }.forEach { out.add(it) }
        list.clear()
        list.addAll(out)
        version = newVersion
        save(ctx)
    }

    fun markArrived(ctx: Context, id: String, now: Long) = synchronized(lock) {
        val p = load(ctx).firstOrNull { it.id == id } ?: return@synchronized
        if (p.status == "PENDING") {
            p.status = "ARRIVED"
            p.arrivedAt = now
            p.dirty = true
            save(ctx)
        }
    }

    /**
     * صورة العداد التُقطت وسُجّلت: النقطة أُنجزت (القراءة تُدخل لاحقًا في نمط ASK).
     *
     * يُستدعى أيضًا لإعادة تصوير نقطة سبق أن فشل رفع صورتها (recordId جديد من سجل جديد تمامًا في
     * EvidenceStore، لا تعديلًا للصورة القديمة): [uploadError] القديم يُمسح هنا لأنه كان يخصّ
     * [Point.recordId] السابق حصرًا، وهذا السجل الجديد لم يُحاوَل رفعه بعد فلا يجوز أن يبقى مرتبطًا
     * بخطأ لا يخصّه — وإلا بقيت النقطة مستبعدة من [needingPhoto] رغم وجود صورة جديدة صالحة بانتظار
     * الرفع. [reading] لا تُمسّ هنا أبدًا فتبقى القراءة المحفوظة كما هي.
     */
    fun markCaptured(ctx: Context, id: String, recordId: String, now: Long) = synchronized(lock) {
        val p = load(ctx).firstOrNull { it.id == id } ?: return@synchronized
        p.status = "DONE"
        p.recordId = recordId
        p.doneAt = now
        if (p.arrivedAt == 0L) p.arrivedAt = now
        p.dirty = true
        p.uploaded = false
        p.uploadError = ""
        save(ctx)
    }

    fun setReading(ctx: Context, id: String, reading: String) = synchronized(lock) {
        val p = load(ctx).firstOrNull { it.id == id } ?: return@synchronized
        p.reading = reading.trim().take(40)
        p.dirty = true
        save(ctx)
    }

    fun skip(ctx: Context, id: String, now: Long) = synchronized(lock) {
        val p = load(ctx).firstOrNull { it.id == id } ?: return@synchronized
        if (p.status == "DONE") return@synchronized
        p.status = "SKIPPED"
        p.doneAt = now
        p.dirty = true
        save(ctx)
    }

    /** تحديثات التقدّم بصيغة الخادم + أرقام النقاط المرسلة. */
    fun pendingUpdates(ctx: Context): Pair<String, List<String>> = synchronized(lock) {
        val a = JSONArray()
        val ids = ArrayList<String>()
        for (p in load(ctx)) {
            if (!p.dirty || p.status == "PENDING") continue
            val o = JSONObject().put("id", p.id).put("status", p.status)
            if (p.arrivedAt > 0) o.put("arrivedAt", p.arrivedAt)
            if (p.doneAt > 0) o.put("doneAt", p.doneAt)
            if (p.reading.isNotEmpty()) o.put("reading", p.reading)
            if (p.recordId.isNotEmpty()) o.put("recordId", p.recordId)
            a.put(o)
            ids.add(p.id)
            if (a.length() >= 150) break
        }
        Pair(a.toString(), ids)
    }

    /**
     * ننظّف علامة dirty فقط لما أكّد الخادم تحديثه فعلًا ([ids]) ولم يتغيّر محليًا أثناء الإرسال.
     * [sentJson] هو ما حاولنا إرساله (من [pendingUpdates]) و[ids] هي المعرّفات التي ردّ الخادم
     * بأنها طابقت صفًا فعلًا تحدَّث، لا مجرّد ما أُرسل: نقطة أُرسلت لكن لم يؤكّد الخادم تحديثها
     * (معرّف غير موجود، أو ردّ خادم لا يحمل هذا التأكيد) تبقى dirty فتُعاد في المزامنة التالية
     * بدل أن تُعتبر مُزامَنة خطأً.
     */
    fun clearDirty(ctx: Context, sentJson: String, ids: List<String>) = synchronized(lock) {
        val sent = HashMap<String, JSONObject>()
        try {
            val a = JSONArray(sentJson)
            for (i in 0 until a.length()) a.getJSONObject(i).let { sent[it.getString("id")] = it }
        } catch (e: Exception) { return@synchronized }
        for (p in load(ctx)) {
            val s = sent[p.id] ?: continue
            if (!ids.contains(p.id)) continue
            // تغيّرت القراءة أو الحالة بعد بناء الطلب: تبقى dirty لدورة تالية
            if (s.optString("reading") == p.reading && s.optString("status") == p.status) p.dirty = false
        }
        save(ctx)
    }

    /**
     * نقاط أُنجزت ولها صورة لم تُرفع بعد ولم يُسجَّل لها خطأ رفع دائم بعد.
     * نقطة فشل رفعها بخطأ دائم (ملف مفقود، حجم كبير، صيغة غير صالحة...) تبقى محفوظة محليًا
     * ومعلَّمة بـ[Point.uploadError] لمن يراجعها، لكنها لا تُعاد تلقائيًا كل مزامنة.
     */
    fun needingPhoto(ctx: Context): List<Point> = synchronized(lock) {
        load(ctx).filter { it.status == "DONE" && it.recordId.isNotEmpty() && !it.uploaded && it.uploadError.isEmpty() }
    }

    /** لا تُستدعى إلا بعد تأكيد الخادم استلام الصورة (ردّ 2xx). */
    fun markUploaded(ctx: Context, id: String) = synchronized(lock) {
        load(ctx).firstOrNull { it.id == id }?.let { it.uploaded = true; it.uploadError = "" }
        save(ctx)
    }

    /**
     * يسجّل أن رفع صورة هذه النقطة فشل فشلاً لا تُجدي معه إعادة المحاولة بنفس الملف
     * (ملف مفقود، حجم أكبر من الحد المسموح، صيغة رفضها الخادم، أو خطأ غير متوقع).
     * لا يضع uploaded=true أبدًا: الدليل المحلي يبقى كما هو، والنقطة تُستبعد من إعادة المحاولة
     * التلقائية حتى تُراجَع، لا أنها نُجحت. يُسجَّل الخطأ أيضًا في [Settings.lastError] الموجودة
     * أصلًا فتظهر في حالة الجهاز بالتطبيق وفي لوحة المدير عبر المزامنة التالية.
     */
    fun markUploadFailed(ctx: Context, id: String, reason: String) = synchronized(lock) {
        load(ctx).firstOrNull { it.id == id }?.uploadError = reason.take(200)
        save(ctx)
        try { com.meterproof.app.Settings(ctx).lastError = reason.take(200) } catch (e: Exception) { }
    }

    /** نقاط يحتاج رفع صورتها إلى مراجعة يدوية (خطأ دائم لا يُحَل بإعادة المحاولة وحدها). */
    fun uploadFailures(ctx: Context): List<Point> = synchronized(lock) {
        load(ctx).filter { it.uploadError.isNotEmpty() }
    }

    /**
     * طلب يدوي من العامل لإعادة محاولة رفع صورة فشلت فشلًا دائمًا (مثلًا بعد حذف الملف المفقود
     * القديم والتقاط صورة جديدة لنفس النقطة، أو بعد إصلاح سبب الرفض على الخادم).
     *
     * يمسح [Point.uploadError] فقط — لا يغيّر [Point.uploaded] ولا [Point.recordId] ولا يمسّ ملف
     * الصورة في [com.meterproof.app.EvidenceStore] إطلاقًا. بعدها تعود النقطة تلقائيًا ضمن
     * [needingPhoto] فتُحاول [com.meterproof.app.sync.SyncManager] رفعها في دورة المزامنة التالية
     * بالضبط كأي صورة لم تُرفع بعد؛ فشلت الإعادة مرة أخرى؟ ستُسجَّل في uploadError من جديد
     * بنفس آلية [markUploadFailed] المعتادة، فلا حلقة لا نهائية ولا افتراض نجاح كاذب.
     * لا تفعل شيئًا إن لم تكن هذه النقطة في حالة فشل أصلًا (لا خطأ في ذلك، تُتجاهَل بصمت).
     */
    fun retryUpload(ctx: Context, id: String) = synchronized(lock) {
        val p = load(ctx).firstOrNull { it.id == id } ?: return@synchronized
        if (p.uploadError.isEmpty()) return@synchronized
        p.uploadError = ""
        save(ctx)
    }
}

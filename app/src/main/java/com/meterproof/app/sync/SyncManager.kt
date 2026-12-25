package com.meterproof.app.sync

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.meterproof.app.EvidenceStore
import com.meterproof.app.Settings
import com.meterproof.app.tasks.TaskStore
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * رفع ما أنتجه التطبيق إلى الخادم عند توفر الإنترنت، وتلقّي إعدادات المدير.
 *
 * - يرفع بصيغة إلحاق فقط: المسار والأحداث وسجلات الصور (بيانات الصور لا الصور نفسها).
 * - لا يتقدّم مؤشر الرفع إلا بعد ردّ ناجح من الخادم، فانقطاع الشبكة لا يُضيّع شيئًا،
 *   وإعادة الإرسال آمنة لأن الخادم يتجاهل المكرر.
 * - لا يغيّر أي ملف أدلة ولا يلمس سلسلة البصمات.
 */
object SyncManager {

    const val BASE_URL = "https://asmiztrqztaqaxmgsxwf.supabase.co/functions/v1/mp-api"

    private const val MAX_TRACK = 500
    private const val MAX_EVENTS = 200
    private const val MAX_RECORDS = 200
    private const val MAX_ROUNDS = 20

    /**
     * كم مزامنة ناجحة متتالية (لا عطل شبكة) يجب أن يغيب فيها حقل taskUpdatesApplied تمامًا،
     * رغم وجود تحديثات مهمة فعلية بانتظار التأكيد، قبل اعتباره عدم توافق إصدار حقيقيًا لا عطلًا
     * عابرًا (وسيطًا حذف الحقل مرة واحدة، ردًّا مخزَّنًا قديمًا...). 3 يوازن بين سرعة الإنذار
     * وتفادي إنذار كاذب من حادثة واحدة.
     */
    const val TASK_ACK_MISMATCH_STREAK = 3

    enum class Outcome { OK, NOT_ACTIVATED, OFFLINE, UNAUTHORIZED, ERROR, BUSY }

    /**
     * العدّاد الجديد بعد مزامنة ناجحة واحدة (ردّ 2xx بجسم JSON صالح — عطل الشبكة لا يصل هنا إطلاقًا
     * فلا يُحتسب أبدًا كعدم توافق). دالة نقية قابلة للاختبار بلا أندرويد.
     *
     * - بلا تحديثات مهمة كانت بانتظار التأكيد هذه الدورة ([hadPendingUpdates]=false): لا دليل
     *   في أي اتجاه، فالعدّاد يبقى كما هو.
     * - احتوى الردّ الحقل ولو فارغًا ([serverSentAckField]=true): الخادم يدعم البروتوكول، ينقطع
     *   العدّاد فورًا (حتى لو لم يتأكَّد شيء في هذه الدورة بعينها — ذلك طبيعي، لا عدم توافق).
     * - غاب الحقل تمامًا رغم وجود ما يحتاج تأكيدًا: يتقدّم العدّاد خطوة واحدة فقط.
     */
    internal fun taskAckMismatchStreakAfter(
        prevStreak: Int, hadPendingUpdates: Boolean, serverSentAckField: Boolean
    ): Int = when {
        !hadPendingUpdates -> prevStreak
        serverSentAckField -> 0
        else -> prevStreak + 1
    }

    /** نتيجة دفعة واحدة ناجحة (ردّ 2xx بجسم JSON صالح) داخل دورة مزامنة واحدة قد تضم عدة دفعات. */
    internal data class AckRoundResult(val hadPendingUpdates: Boolean, val serverSentAckField: Boolean)

    /**
     * يحوّل كل دفعات دورة مزامنة واحدة (قد تكون دفعة أو أكثر داخل نفس استدعاء [syncNow]) إلى تحديث
     * واحد فقط للعدّاد، بدل تحديثه عند كل دفعة على حدة — فثلاث دفعات ناجحة داخل دورة واحدة تُحتسب
     * كدورة واحدة فقط، لا ثلاث. العدّاد الحقيقي يتقدّم فقط عبر دورات مزامنة مستقلة ومتتالية (أي عبر
     * عدة استدعاءات لـ [syncNow] عبر الزمن)، تمامًا كما يفعل [taskAckMismatchStreakAfter] أصلًا.
     * دورة بلا أي دفعة ناجحة (انقطاع شبكة أو خطأ HTTP منذ أول دفعة) لا تُستدعى لها هذه الدالة إطلاقًا
     * من [syncNow]، فلا تُحتسب كدليل في أي اتجاه.
     */
    internal fun taskAckMismatchStreakAfterCycle(
        prevStreak: Int, roundResults: List<AckRoundResult>
    ): Int {
        if (roundResults.isEmpty()) return prevStreak
        val hadPendingUpdates = roundResults.any { it.hadPendingUpdates }
        val serverSentAckField = roundResults.any { it.serverSentAckField }
        return taskAckMismatchStreakAfter(prevStreak, hadPendingUpdates, serverSentAckField)
    }

    /** هل تجاوز العدّاد الحالي حدّ اعتباره عدم توافق إصدار حقيقيًا يستحق تنبيه العامل/المدير؟ */
    fun isTaskAckVersionMismatch(streak: Int): Boolean = streak >= TASK_ACK_MISMATCH_STREAK

    private val running = AtomicBoolean(false)

    fun isActivated(ctx: Context): Boolean = Settings(ctx).syncToken.isNotEmpty()

    private class Resp(val code: Int, val body: String)

    private fun post(path: String, token: String?, body: String): Resp? {
        var c: HttpURLConnection? = null
        return try {
            c = URL(BASE_URL + path).openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.connectTimeout = 15_000
            c.readTimeout = 25_000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            val bytes = body.toByteArray(Charsets.UTF_8)
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""
            Resp(code, text)
        } catch (e: Exception) {
            null
        } finally {
            try {
                c?.disconnect()
            } catch (e: Exception) {
                // لا شيء
            }
        }
    }

    // ---------------------------------------------------------------- التفعيل

    enum class ActivationResult { OK, INVALID_CODE, OFFLINE, ERROR }

    /** يربط هذا الهاتف برمز التفعيل. يُستدعى من خيط خلفي. */
    fun activate(ctx: Context, rawCode: String): ActivationResult {
        val code = rawCode.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }
        if (code.length < 8) return ActivationResult.INVALID_CODE
        val resp = post("/activate", null, "{\"code\":${SyncPayload.quote(code)}}")
            ?: return ActivationResult.OFFLINE
        if (resp.code == 403 || resp.code == 400) return ActivationResult.INVALID_CODE
        if (resp.code !in 200..299) return ActivationResult.ERROR
        return try {
            val j = JSONObject(resp.body)
            val token = j.optString("token")
            if (token.isEmpty()) return ActivationResult.ERROR
            val s = Settings(ctx)
            s.syncToken = token
            // ربط جديد: نبدأ الرفع من أول الملفات (الخادم يتجاهل ما رُفع سابقًا)
            s.syncTrackOffset = 0L
            s.syncEventsOffset = 0L
            s.syncRecordsOffset = 0L
            s.syncCfgVersion = -1
            j.optJSONObject("config")?.let { applyConfig(s, it) }
            s.syncCfgVersion = j.optInt("config_version", 0)
            s.lastSyncResult = ""
            ActivationResult.OK
        } catch (e: Exception) {
            ActivationResult.ERROR
        }
    }

    // ---------------------------------------------------------------- المزامنة

    /** يشغّل المزامنة على خيط جديد إن لم تكن جارية. آمن للاستدعاء من أي مكان. */
    fun syncAsync(ctx: Context) {
        val app = ctx.applicationContext
        if (!isActivated(app)) return
        Thread { syncNow(app) }.start()
    }

    /** مزامنة كاملة (قد تضم عدة دفعات). حاجزة، فتُستدعى من خيط خلفي فقط. */
    fun syncNow(ctx: Context): Outcome {
        val app = ctx.applicationContext
        val settings = Settings(app)
        if (settings.syncToken.isEmpty()) return Outcome.NOT_ACTIVATED
        if (!running.compareAndSet(false, true)) return Outcome.BUSY
        try {
            val store = EvidenceStore(app)
            var result = Outcome.OK
            var rounds = 0
            // كل عنصر هنا دفعة ناجحة واحدة داخل هذه الدورة؛ العدّاد يُحدَّث مرة واحدة بعد الحلقة
            // من كل هذه الدفعات مجتمعة، لا عند كل دفعة (انظر taskAckMismatchStreakAfterCycle).
            val ackRounds = mutableListOf<AckRoundResult>()
            while (rounds++ < MAX_ROUNDS) {
                val track = JsonlTail.read(store.trackFileRaw(), settings.syncTrackOffset, MAX_TRACK)
                val events = JsonlTail.read(store.eventsFileRaw(), settings.syncEventsOffset, MAX_EVENTS)
                val records = JsonlTail.read(store.recordsFileRaw(), settings.syncRecordsOffset, MAX_RECORDS)

                // سطر تالف لا يجوز أن يعطّل الدفعة كلها: نتحقق من كل سطر ونُسقط التالف
                val t = track.lines.filter(::validLine)
                val e = events.lines.filter(::validLine)
                val r = records.lines.filter(::validLine)

                val nothingNew = track.lines.isEmpty() && events.lines.isEmpty() && records.lines.isEmpty()
                // حتى بلا بيانات جديدة نرسل نبضة حالة واحدة (لتظهر الحالة في اللوحة ونستلم الإعدادات)
                if (nothingNew && rounds > 1) break

                val tu = TaskStore.pendingUpdates(app)
                val body = SyncPayload.build(
                    t, e, r, currentStatus(app, settings, store), settings.syncCfgVersion,
                    TaskStore.taskVersion(app), tu.first
                )
                val resp = post("/sync", settings.syncToken, body)
                if (resp == null) {
                    result = Outcome.OFFLINE
                    break
                }
                if (resp.code == 401) {
                    // الخادم رفض الجهاز (أُوقف أو أُعيد ربطه): نحتفظ بكل البيانات ونتوقف حتى يُعاد التفعيل
                    settings.syncToken = ""
                    result = Outcome.UNAUTHORIZED
                    break
                }
                if (resp.code !in 200..299) {
                    result = Outcome.ERROR
                    break
                }

                // نجح الرفع: نتقدّم بالمؤشرات
                settings.syncTrackOffset = track.nextOffset
                settings.syncEventsOffset = events.nextOffset
                settings.syncRecordsOffset = records.nextOffset
                try {
                    val j = JSONObject(resp.body)
                    val cfg = j.optJSONObject("config")
                    if (cfg != null) applyConfig(settings, cfg)
                    if (j.has("config_version")) settings.syncCfgVersion = j.optInt("config_version", settings.syncCfgVersion)
                    // لا نُنظّف "غير مُزامَن" إلا لما أكّد الخادم تحديثه فعلًا (انظر TaskStore.clearDirty)؛
                    // غياب الحقل (خادم أقدم لم يُحدَّث بعد) يُعامَل بأمان كأن لا شيء أُكِّد، فتُعاد المحاولة لاحقًا.
                    val serverSentAckField = j.has("taskUpdatesApplied")
                    val appliedArr = j.optJSONArray("taskUpdatesApplied")
                    val applied = if (appliedArr != null) (0 until appliedArr.length()).map { appliedArr.optString(it) } else emptyList()
                    TaskStore.clearDirty(app, tu.first, applied)
                    // نسجّل نتيجة هذه الدفعة فقط؛ العدّاد نفسه يُحدَّث مرة واحدة بعد نهاية الحلقة
                    // من كل دفعات هذه الدورة مجتمعة (انظر التعليق عند ackRounds أعلاه).
                    ackRounds.add(AckRoundResult(tu.second.isNotEmpty(), serverSentAckField))
                    val tasks = j.optJSONArray("tasks")
                    if (tasks != null && j.has("task_version")) TaskStore.applyServer(app, j.optInt("task_version"), tasks)
                } catch (ex: Exception) {
                    // ردّ غريب: البيانات رُفعت، نتجاهل الإعدادات هذه المرة
                }
                if (nothingNew) break
            }
            // تحديث واحد فقط لكل دورة مزامنة (هذا الاستدعاء لـ syncNow)، من كل دفعاتها الناجحة
            // مجتمعة: دفعات عدة داخل نفس الدورة لا ترفع العدّاد إلا مرة واحدة. دورة بلا أي دفعة
            // ناجحة (انقطاع شبكة أو خطأ HTTP منذ البداية) لا تستدعي هذا إطلاقًا فلا تُحتسب.
            if (ackRounds.isNotEmpty()) {
                settings.taskAckMissingStreak = taskAckMismatchStreakAfterCycle(
                    settings.taskAckMissingStreak, ackRounds
                )
                if (isTaskAckVersionMismatch(settings.taskAckMissingStreak)) {
                    settings.lastError = "⚠ الخادم المتصل به هذا الجهاز أقدم من التطبيق (لا يؤكّد " +
                        "تحديثات المهام)؛ القراءات والحالات محفوظة محليًا بأمان وستُرسَل تلقائيًا " +
                        "فور تحديث الخادم، دون أي فقدان"
                }
            }
            if (result == Outcome.OK) uploadTaskPhotos(app, settings.syncToken, store)
            settings.lastSyncAt = System.currentTimeMillis()
            settings.lastSyncResult = result.name
            return result
        } catch (ex: Exception) {
            settings.lastSyncResult = Outcome.ERROR.name
            return Outcome.ERROR
        } finally {
            running.set(false)
        }
    }

    /** قرار ما يُفعل بعد محاولة رفع صورة نقطة مهمة، حسب ردّ الخادم. منطق خالص قابل للاختبار بلا شبكة. */
    internal enum class PhotoUploadOutcome { MARK_UPLOADED, MARK_FAILED, STOP_BATCH, RETRY_LATER }

    /**
     * يترجم رمز ردّ HTTP من `/photo` (أو null عند انعدام الاتصال) إلى قرار واحد فقط:
     * - نجاح (2xx) هو الحالة الوحيدة التي تُعلَّم فيها الصورة مرفوعة.
     * - 413/415/404 أخطاء دائمة (حجم، صيغة، أو نقطة غير معروفة لدى الخادم): تُسجَّل للمراجعة ولا تُعاد تلقائيًا.
     * - 401 أو انعدام الاتصال: نوقف الدفعة كاملة، فلا جدوى من إكمالها الآن.
     * - أي ردّ آخر (خطأ خادم مؤقت مثلًا): لا نُعلّم شيئًا، تُعاد المحاولة في المزامنة التالية.
     */
    internal fun photoUploadOutcome(httpCode: Int?): PhotoUploadOutcome = when {
        httpCode == null -> PhotoUploadOutcome.STOP_BATCH
        httpCode in 200..299 -> PhotoUploadOutcome.MARK_UPLOADED
        httpCode == 401 -> PhotoUploadOutcome.STOP_BATCH
        httpCode == 413 || httpCode == 415 || httpCode == 404 -> PhotoUploadOutcome.MARK_FAILED
        else -> PhotoUploadOutcome.RETRY_LATER
    }

    private fun photoFailureReason(label: String, httpCode: Int): String = when (httpCode) {
        413 -> "⚠ رفض الخادم صورة «$label»: حجمها كبير جدًا"
        415 -> "⚠ رفض الخادم صورة «$label»: صيغة غير صالحة"
        404 -> "⚠ تعذّر رفع صورة «$label»: الخادم لا يعرف هذه النقطة"
        else -> "⚠ رفض الخادم صورة «$label» (رمز $httpCode)"
    }

    /**
     * يرفع صور نقاط المهام المنجزة (مرة لكل نقطة). لا يُعلَّم أي شيء "مرفوع" إلا بردّ 2xx
     * صريح من الخادم (انظر [photoUploadOutcome]). خطأ دائم (ملف مفقود، حجم كبير، صيغة مرفوضة،
     * نقطة غير معروفة لدى الخادم) يُسجَّل عبر [TaskStore.markUploadFailed] للمراجعة ولا يُحتسب
     * نجاحًا، وانقطاع الشبكة يوقف الدفعة كاملة لإعادة المحاولة في المزامنة التالية دون فقدان أي شيء.
     */
    internal fun uploadTaskPhotos(ctx: Context, token: String, store: EvidenceStore) {
        if (token.isEmpty()) return
        for (p in TaskStore.needingPhoto(ctx).take(10)) {
            try {
                val f = store.imageFile(p.recordId)
                if (!f.exists()) {
                    TaskStore.markUploadFailed(ctx, p.id, "⚠ لم يُعثر على ملف صورة «${p.label()}» محليًا؛ تحتاج مراجعة")
                    continue
                }
                if (f.length() > 3_000_000L) {
                    TaskStore.markUploadFailed(ctx, p.id, "⚠ صورة «${p.label()}» أكبر من الحد المسموح؛ لم تُرفع")
                    continue
                }
                val ok = postBytes("/photo?record=${p.recordId}&point=${p.id}", token, f.readBytes())
                when (photoUploadOutcome(ok)) {
                    PhotoUploadOutcome.MARK_UPLOADED -> TaskStore.markUploaded(ctx, p.id)
                    PhotoUploadOutcome.MARK_FAILED -> TaskStore.markUploadFailed(ctx, p.id, photoFailureReason(p.label(), ok!!))
                    PhotoUploadOutcome.STOP_BATCH -> return // لا اتصال أو رمز مرفوض: نوقف الدفعة، لا شيء يُفقد
                    PhotoUploadOutcome.RETRY_LATER -> { /* خطأ خادم مؤقت: تُعاد المحاولة في المزامنة التالية */ }
                }
            } catch (e: Exception) {
                // خطأ محلي خاص بهذه النقطة فقط: نسجّله ونتابع البقية، لا نوقف الدفعة كلها بسببه
                TaskStore.markUploadFailed(ctx, p.id, "⚠ خطأ غير متوقع أثناء رفع صورة «${p.label()}»: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun postBytes(path: String, token: String, bytes: ByteArray): Int? {
        var c: HttpURLConnection? = null
        return try {
            c = URL(BASE_URL + path).openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.connectTimeout = 15_000
            c.readTimeout = 40_000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "image/jpeg")
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
            c.responseCode
        } catch (e: Exception) {
            null
        } finally {
            try { c?.disconnect() } catch (e: Exception) { }
        }
    }

    private fun validLine(s: String): Boolean = try {
        JSONObject(s)
        true
    } catch (e: Exception) {
        false
    }

    private fun currentStatus(ctx: Context, s: Settings, store: EvidenceStore): SyncPayload.Status {
        val battery = try {
            val i: Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            if (level >= 0 && scale > 0) level * 100 / scale else -1
        } catch (e: Exception) {
            -1
        }
        val version = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
        } catch (e: Exception) {
            ""
        }
        return SyncPayload.Status(
            sessionActive = s.active,
            paused = s.paused,
            motion = s.motionState,
            battery = battery,
            photos = try { store.count() } catch (e: Exception) { 0 },
            appVersion = version,
            lastError = s.lastError.take(200)
        )
    }

    // ---------------------------------------------------------------- إعدادات المدير

    private fun applyConfig(s: Settings, json: JSONObject) {
        val m = HashMap<String, Any?>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            m[k] = json.opt(k)
        }
        val c = RemoteConfig.sanitize(m, s.minMinutes, s.maxMinutes)
        c.minMinutes?.let { s.minMinutes = it }
        c.maxMinutes?.let { s.maxMinutes = it }
        c.startHour?.let { s.startHour = it }
        c.endHour?.let { s.endHour = it }
        c.stopAfterSeconds?.let { s.stopAfterSeconds = it }
        c.syncIntervalSeconds?.let { s.syncIntervalSeconds = it }
        c.photoOnStop?.let { s.photoOnStop = it }
        c.paused?.let { s.paused = it }
        c.privacyMode?.let { s.privacyMode = it }
        c.workerMinimal?.let { s.workerMinimal = it }
    }
}

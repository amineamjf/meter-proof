package com.meterproof.manager

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicBoolean

/**
 * مخزن بلاطات الخريطة على الهاتف: يقرأ من القرص أولًا (تعمل الخريطة دون إنترنت)،
 * وإن لم توجد البلاطة وكان الإنترنت متاحًا يجلبها ويحفظها. وفيه تحميل منطقة كاملة بطلب من المدير.
 * ملفات فقط داخل مجلد التطبيق الخاص (لا أذونات تخزين).
 */
internal class TileStore(root: File) {
    private val dir = File(root, "tiles").apply { mkdirs() }
    private val bytes = AtomicLong(-1)

    // تحميل المنطقة
    private val running = AtomicBoolean(false)
    private val cancel = AtomicBoolean(false)
    private val total = AtomicLong(0)
    private val done = AtomicLong(0)
    private val failed = AtomicLong(0)
    private val gotBytes = AtomicLong(0)

    companion object {
        const val MAX_TILES = 60_000L
        const val AUTO_CACHE_LIMIT = 400L * 1024 * 1024 // التخزين التلقائي لما يتصفحه المدير
        private const val UA = "MeterProofManager/1.0 (field supervision app)"
    }

    private fun file(t: TileMath.Tile) = File(dir, "${t.kind}/${t.z}/${t.x}/${t.y}")

    fun read(t: TileMath.Tile): ByteArray? = try {
        val f = file(t)
        if (f.isFile && f.length() > 0) f.readBytes() else null
    } catch (_: Exception) { null }

    fun cacheBytes(): Long {
        var b = bytes.get()
        if (b < 0) {
            b = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            bytes.set(b)
        }
        return b
    }

    private fun write(t: TileMath.Tile, data: ByteArray, force: Boolean): Boolean {
        if (!force && cacheBytes() + data.size > AUTO_CACHE_LIMIT) return false
        return try {
            val f = file(t)
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeBytes(data)
            if (!tmp.renameTo(f)) { tmp.delete(); return false }
            bytes.addAndGet(data.size.toLong())
            true
        } catch (_: Exception) { false }
    }

    private fun fetch(t: TileMath.Tile): ByteArray? = try {
        val c = URL(TileMath.url(t)).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 12000
        c.setRequestProperty("User-Agent", UA)
        if (c.responseCode == 200) c.inputStream.use { it.readBytes() }.takeIf { it.isNotEmpty() } else null
    } catch (_: Exception) { null }

    /** للعرض: قرص ثم شبكة (مع حفظ). null = غير متاحة الآن. */
    fun get(t: TileMath.Tile): ByteArray? {
        read(t)?.let { return it }
        val d = fetch(t) ?: return null
        write(t, d, force = false)
        return d
    }

    // ---- تحميل منطقة
    fun status(): String =
        "{\"running\":${running.get()},\"done\":${done.get()},\"total\":${total.get()},\"failed\":${failed.get()}," +
            "\"bytes\":${gotBytes.get()},\"cache\":${cacheBytes()}}"

    fun cancelJob() { cancel.set(true) }

    fun clear() {
        cancel.set(true)
        dir.deleteRecursively(); dir.mkdirs(); bytes.set(0)
    }

    /** يبدأ التحميل؛ يعيد null عند النجاح أو سبب الرفض. */
    fun start(kinds: List<String>, w: Double, s: Double, e: Double, n: Double, minZ: Int, maxZ: Int): String? {
        if (running.get()) return "تحميل آخر جارٍ"
        if (kinds.isEmpty() || kinds.any { it !in TileMath.KINDS }) return "طبقة غير معروفة"
        if (minZ < 0 || maxZ > 19 || minZ > maxZ) return "مستويات التقريب غير صحيحة"
        if (!(w < e && s < n) || w < -180 || e > 180 || s < -85.1 || n > 85.1) return "حدود المنطقة غير صحيحة"
        val count = kinds.sumOf { TileMath.count(it, w, s, e, n, minZ, maxZ) }
        if (count > MAX_TILES) return "المنطقة كبيرة ($count بلاطة). صغّر المنطقة أو قلّل التقريب (الحد $MAX_TILES)"
        running.set(true); cancel.set(false)
        total.set(count); done.set(0); failed.set(0); gotBytes.set(0)
        Thread {
            val pool = Executors.newFixedThreadPool(4)
            val active = AtomicInteger(0)
            try {
                for (k in kinds) for (t in TileMath.tiles(k, w, s, e, n, minZ, maxZ)) {
                    if (cancel.get()) break
                    while (active.get() >= 8 && !cancel.get()) Thread.sleep(5)
                    active.incrementAndGet()
                    pool.execute {
                        try {
                            if (!cancel.get()) {
                                if (file(t).isFile) { done.incrementAndGet() }
                                else {
                                    val d = fetch(t)
                                    if (d != null && write(t, d, force = true)) { gotBytes.addAndGet(d.size.toLong()); done.incrementAndGet() }
                                    else failed.incrementAndGet()
                                }
                            }
                        } finally { active.decrementAndGet() }
                    }
                }
                pool.shutdown()
                pool.awaitTermination(2, java.util.concurrent.TimeUnit.HOURS)
            } finally { running.set(false) }
        }.start()
        return null
    }
}

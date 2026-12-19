package com.meterproof.app

import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * ذاكرة قرص لبلاطات وأنماط الخارطة ثلاثية الأبعاد (الصفحة داخل WebView): بلاطة رُئيت أو حُمّلت مرة
 * تبقى متاحة دون إنترنت. تشمل خوادم الخرائط المعروفة فقط، ولا تمس باقي الصفحة.
 * منفصلة عن [TileCache] (قاعدة بيانات الخارطة الأصلية) فلا يتأثر عملها.
 */
object WebTileCache {

    private const val MAX_BYTES = 900L * 1024 * 1024
    private const val KEEP_BYTES = 750L * 1024 * 1024
    private var writes = 0

    private fun allowed(host: String?): Boolean =
        host != null && (host.endsWith("arcgisonline.com") || host.endsWith("cartocdn.com") ||
            host.endsWith("openfreemap.org") || host == "s3.amazonaws.com")

    fun dir(c: Context): File = File(c.applicationContext.filesDir, "webtiles").apply { mkdirs() }

    private fun hash(s: String): String = try {
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    } catch (e: Exception) {
        Integer.toHexString(s.hashCode())
    }

    private fun cors(): Map<String, String> =
        mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "max-age=86400")

    private fun resp(mime: String, data: ByteArray) =
        WebResourceResponse(mime, null, 200, "OK", cors(), ByteArrayInputStream(data))

    private fun notFound() =
        WebResourceResponse("text/plain", "utf-8", 404, "Not Found", cors(), ByteArrayInputStream(ByteArray(0)))

    /** null = اترك WebView يتصرف (الصفحة المحلية وباقي المضيفين). */
    fun get(c: Context, rq: WebResourceRequest?): WebResourceResponse? {
        try {
            if (rq == null || !"GET".equals(rq.method, ignoreCase = true)) return null
            val url = rq.url.toString()
            if (!url.startsWith("https://") || !allowed(rq.url.host)) return null
            if (rq.url.host == "s3.amazonaws.com" && rq.url.path?.startsWith("/elevation-tiles-prod/") != true) return null
            val d = dir(c)
            val k = hash(url)
            val bin = File(d, "$k.bin")
            val meta = File(d, "$k.mime")
            if (bin.exists() && meta.exists()) {
                val mime = String(readAll(FileInputStream(meta))).trim()
                val data = readAll(FileInputStream(bin))
                bin.setLastModified(System.currentTimeMillis())
                return resp(if (mime.isEmpty()) "application/octet-stream" else mime, data)
            }
            val cn = URL(url).openConnection() as HttpURLConnection
            cn.connectTimeout = 6000
            cn.readTimeout = 15000
            cn.setRequestProperty("User-Agent", "MeterProof/1.0 (offline map cache)")
            if (cn.responseCode != 200) return notFound()
            var mime = cn.contentType ?: "application/octet-stream"
            val sc = mime.indexOf(';')
            if (sc > 0) mime = mime.substring(0, sc)
            val data = readAll(cn.inputStream)
            if (data.isNotEmpty() && data.size < 8 * 1024 * 1024) {
                val t = File(d, "$k.tmp")
                FileOutputStream(t).use { it.write(data) }
                FileOutputStream(meta).use { it.write(mime.toByteArray()) }
                if (!t.renameTo(bin)) {
                    bin.delete()
                    t.renameTo(bin)
                }
                synchronized(this) { writes++; if (writes % 200 == 0) trim(d) }
            }
            return resp(mime, data)
        } catch (t: Throwable) {
            return notFound()
        }
    }

    private fun readAll(input: InputStream): ByteArray = input.use {
        val bo = ByteArrayOutputStream()
        val buf = ByteArray(16384)
        while (true) {
            val n = it.read(buf)
            if (n <= 0) break
            bo.write(buf, 0, n)
        }
        bo.toByteArray()
    }

    fun size(c: Context): Long = (dir(c).listFiles() ?: emptyArray()).sumOf { it.length() }

    fun clear(c: Context) {
        (dir(c).listFiles() ?: emptyArray()).forEach { it.delete() }
    }

    @Synchronized
    private fun trim(d: File) {
        val fs = d.listFiles() ?: return
        var total = fs.sumOf { it.length() }
        if (total <= MAX_BYTES) return
        for (f in fs.sortedBy { it.lastModified() }) {
            if (total <= KEEP_BYTES) break
            total -= f.length()
            f.delete()
        }
    }
}

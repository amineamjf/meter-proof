package com.meterproof.app.sync

import java.io.File
import java.io.RandomAccessFile

/**
 * قراءة الأسطر الجديدة من ملف jsonl يُكتب بالإلحاق فقط، ابتداءً من موضع بايت محفوظ.
 * منطق نقي (java.io فقط) فيُختبر على JVM.
 */
object JsonlTail {

    class Chunk(val lines: List<String>, val nextOffset: Long)

    private const val NEWLINE: Byte = 10

    /**
     * يقرأ حتى [maxLines] سطرًا كاملًا بعد [offset]. السطر الأخير غير المنتهي بسطر جديد لا يُقرأ
     * (قد يكون قيد الكتابة). إن صار الملف أصغر من [offset] (أُعيد إنشاؤه) تبدأ القراءة من الصفر،
     * وإعادة الرفع آمنة لأن الخادم يتجاهل المكرر.
     */
    fun read(file: File, offset: Long, maxLines: Int, maxBytes: Int = 512 * 1024): Chunk {
        if (!file.exists() || maxLines <= 0) return Chunk(emptyList(), if (offset < 0) 0L else offset)
        val len = file.length()
        val start = if (offset in 0..len) offset else 0L
        val want = minOf(maxBytes.toLong(), len - start).toInt()
        if (want <= 0) return Chunk(emptyList(), start)

        val buf = ByteArray(want)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(start)
            raf.readFully(buf)
        }

        val lines = ArrayList<String>()
        var lineStart = 0
        var consumed = 0
        var i = 0
        while (i < want && lines.size < maxLines) {
            if (buf[i] == NEWLINE) {
                if (i > lineStart) {
                    val s = String(buf, lineStart, i - lineStart, Charsets.UTF_8).trim()
                    if (s.isNotEmpty()) lines.add(s)
                }
                lineStart = i + 1
                consumed = lineStart
            }
            i++
        }
        // سطر واحد أطول من النافذة كلها بلا سطر جديد: نتخطاه كي لا نعلق عليه للأبد
        if (consumed == 0 && lines.isEmpty() && want == maxBytes) consumed = want
        return Chunk(lines, start + consumed)
    }
}

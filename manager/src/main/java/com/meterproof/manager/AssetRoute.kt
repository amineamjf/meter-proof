package com.meterproof.manager

/**
 * اللوحة تطلب MapLibre من unpkg. نقدّم نسخة مضمّنة في التطبيق بدل الشبكة (أسرع ولا تتعطل اللوحة إن حُجب unpkg).
 * نقبل ملفين مُثبَّتَي الإصدار فقط، ولا نمرّر أي مسار آخر إلى الأصول.
 */
internal object AssetRoute {
    private const val PREFIX = "https://unpkg.com/maplibre-gl@4.7.1/dist/"

    /** مسار الملف داخل assets أو null إن لم يكن الطلب لأحد الملفين المضمّنين */
    fun bundled(url: String): String? {
        if (!url.startsWith(PREFIX)) return null
        return when (url.substring(PREFIX.length).substringBefore('?')) {
            "maplibre-gl.js" -> "map/maplibre-gl.js"
            "maplibre-gl.css" -> "map/maplibre-gl.css"
            else -> null
        }
    }

    /** يُسمح بالتنقل داخل التطبيق لأصل الأصول فقط؛ أي رابط خارجي يُفتح في المتصفح */
    fun isInternal(url: String): Boolean = url.startsWith("https://appassets.androidplatform.net/")
}

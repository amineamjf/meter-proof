package com.meterproof.app.sync

/**
 * إعدادات يحدّدها المدير من اللوحة. التطبيق لا يثق بما يصله: يتحقق من النوع والمدى هنا
 * مرة ثانية، فقيمة خارج المدى تُتجاهل ولا تُطبَّق. منطق نقي يُختبر على JVM.
 */
class RemoteConfig(
    val minMinutes: Int? = null,
    val maxMinutes: Int? = null,
    val startHour: Int? = null,
    val endHour: Int? = null,
    val stopAfterSeconds: Int? = null,
    val syncIntervalSeconds: Int? = null,
    val photoOnStop: Boolean? = null,
    val paused: Boolean? = null,
    val privacyMode: String? = null,
    val workerMinimal: Boolean? = null
) {
    companion object {
        const val DEFAULT_SYNC_SECONDS = 300

        private fun int(v: Any?, lo: Int, hi: Int): Int? {
            val n = (v as? Number) ?: return null
            val d = n.toDouble()
            if (d != Math.floor(d) || d < lo || d > hi) return null
            return d.toInt()
        }

        private fun bool(v: Any?): Boolean? = v as? Boolean

        /**
         * [curMin] و[curMax] الحاليان: إن صار الحد الأدنى بعد التطبيق أكبر من الأقصى نتجاهل الاثنين معًا.
         */
        fun sanitize(m: Map<String, Any?>, curMin: Int, curMax: Int): RemoteConfig {
            var mn = int(m["minMinutes"], 1, 240)
            var mx = int(m["maxMinutes"], 1, 480)
            if ((mn ?: curMin) > (mx ?: curMax)) {
                mn = null
                mx = null
            }
            val pm = m["privacyMode"] as? String
            return RemoteConfig(
                minMinutes = mn,
                maxMinutes = mx,
                startHour = int(m["startHour"], 0, 23),
                endHour = int(m["endHour"], 1, 24),
                stopAfterSeconds = int(m["stopAfterSeconds"], 10, 600),
                syncIntervalSeconds = int(m["syncIntervalSeconds"], 30, 3600),
                photoOnStop = bool(m["photoOnStop"]),
                paused = bool(m["paused"]),
                privacyMode = if (pm == "FACES" || pm == "FULL") pm else null,
                workerMinimal = bool(m["workerMinimal"])
            )
        }
    }
}

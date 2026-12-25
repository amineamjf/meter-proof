package com.meterproof.app.sync

/**
 * بناء جسم طلب المزامنة. منطق نقي بلا أندرويد (يُبنى النص يدويًا كما في Map3dData)،
 * فالسطور تأتي جاهزة من ملفات jsonl وتُضمَّن كما هي في المصفوفات.
 */
object SyncPayload {

    class Status(
        val sessionActive: Boolean,
        val paused: Boolean,
        val motion: String,
        /** -1 إن لم تُعرف */
        val battery: Int,
        val photos: Int,
        val appVersion: String,
        val lastError: String
    )

    /** يقتبس نصًا كقيمة JSON. */
    fun quote(s: String): String {
        val sb = StringBuilder(s.length + 2)
        sb.append('"')
        for (c in s) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append(String.format("\\u%04x", c.code))
                else -> sb.append(c)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    /** أسطر JSON جاهزة (كل سطر كائن كامل) تُضمَّن كما هي في مصفوفة. */
    private fun array(lines: List<String>): String = lines.joinToString(",", "[", "]")

    fun build(
        track: List<String>,
        events: List<String>,
        records: List<String>,
        status: Status,
        cfgVersion: Int,
        taskVersion: Int = -1,
        taskUpdatesJson: String = "[]"
    ): String {
        val sb = StringBuilder()
        sb.append("{\"cfgv\":").append(cfgVersion)
        sb.append(",\"taskv\":").append(taskVersion)
        sb.append(",\"taskUpdates\":").append(taskUpdatesJson)
        sb.append(",\"status\":{")
        sb.append("\"sessionActive\":").append(status.sessionActive)
        sb.append(",\"paused\":").append(status.paused)
        sb.append(",\"motion\":").append(quote(status.motion))
        if (status.battery in 0..100) sb.append(",\"battery\":").append(status.battery)
        sb.append(",\"photos\":").append(status.photos.coerceAtLeast(0))
        sb.append(",\"appVersion\":").append(quote(status.appVersion))
        sb.append(",\"lastError\":").append(quote(status.lastError))
        sb.append("}")
        sb.append(",\"track\":").append(array(track))
        sb.append(",\"events\":").append(array(events))
        sb.append(",\"records\":").append(array(records))
        sb.append("}")
        return sb.toString()
    }
}

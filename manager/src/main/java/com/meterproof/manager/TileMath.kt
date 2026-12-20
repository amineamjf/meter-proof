package com.meterproof.manager

import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.floor
import kotlin.math.tan

/** حساب البلاطات وروابطها (منطق نقي يُختبر على JVM). */
internal object TileMath {
    data class Tile(val kind: String, val z: Int, val x: Int, val y: Int)

    const val ESRI = "esri"
    const val CARTO = "carto"
    val KINDS = listOf(ESRI, CARTO)

    private val esriRe = Regex("^https://server\\.arcgisonline\\.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/(\\d{1,2})/(\\d{1,7})/(\\d{1,7})$")
    private val cartoRe = Regex("^https://basemaps\\.cartocdn\\.com/rastertiles/voyager/(\\d{1,2})/(\\d{1,7})/(\\d{1,7})\\.png$")

    /** يتعرّف على بلاطة صور الأقمار (Esri) أو المخطط (CARTO) بالضبط؛ غير ذلك null فيمرّ من الشبكة كما هو. */
    fun parse(url: String): Tile? {
        val u = url.substringBefore('?')
        esriRe.matchEntire(u)?.let { return Tile(ESRI, it.groupValues[1].toInt(), it.groupValues[3].toInt(), it.groupValues[2].toInt()) }
        cartoRe.matchEntire(u)?.let { return Tile(CARTO, it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3].toInt()) }
        return null
    }

    fun url(t: Tile): String = when (t.kind) {
        ESRI -> "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/${t.z}/${t.y}/${t.x}"
        else -> "https://basemaps.cartocdn.com/rastertiles/voyager/${t.z}/${t.x}/${t.y}.png"
    }

    fun mime(kind: String) = if (kind == ESRI) "image/jpeg" else "image/png"
    fun maxZoom(kind: String) = if (kind == ESRI) 18 else 19

    fun tx(lon: Double, z: Int): Int {
        val n = 1 shl z
        return floor((lon + 180.0) / 360.0 * n).toInt().coerceIn(0, n - 1)
    }

    fun ty(lat: Double, z: Int): Int {
        val n = 1 shl z
        val la = lat.coerceIn(-85.05, 85.05) * PI / 180.0
        return floor((1.0 - asinh(tan(la)) / PI) / 2.0 * n).toInt().coerceIn(0, n - 1)
    }

    /** كل بلاطات المنطقة من المستوى الأدنى إلى الأعلى (ما فوق حد الطبقة يُتجاوز). */
    fun tiles(kind: String, west: Double, south: Double, east: Double, north: Double, minZ: Int, maxZ: Int): Sequence<Tile> = sequence {
        for (z in minZ..minOf(maxZ, maxZoom(kind))) {
            val x0 = tx(west, z); val x1 = tx(east, z)
            val y0 = ty(north, z); val y1 = ty(south, z)
            for (x in minOf(x0, x1)..maxOf(x0, x1)) for (y in minOf(y0, y1)..maxOf(y0, y1)) yield(Tile(kind, z, x, y))
        }
    }

    fun count(kind: String, west: Double, south: Double, east: Double, north: Double, minZ: Int, maxZ: Int): Long {
        var n = 0L
        for (z in minZ..minOf(maxZ, maxZoom(kind))) {
            val x0 = tx(west, z); val x1 = tx(east, z)
            val y0 = ty(north, z); val y1 = ty(south, z)
            n += (kotlin.math.abs(x1 - x0) + 1).toLong() * (kotlin.math.abs(y1 - y0) + 1)
        }
        return n
    }

    /** تقدير الحجم بالميغابايت (متوسط تقريبي لكل بلاطة). */
    fun estimateMb(kind: String, tiles: Long): Double = tiles * (if (kind == ESRI) 22.0 else 9.0) / 1024.0
}

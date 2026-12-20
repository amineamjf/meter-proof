package com.meterproof.manager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TileMathTest {
    @Test fun parses_esri_with_y_before_x() {
        val t = TileMath.parse("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/15/12345/6789")!!
        assertEquals(TileMath.Tile("esri", 15, 6789, 12345), t)
        assertEquals("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/15/12345/6789", TileMath.url(t))
    }

    @Test fun parses_carto_with_x_before_y() {
        val t = TileMath.parse("https://basemaps.cartocdn.com/rastertiles/voyager/10/500/400.png?x=1")!!
        assertEquals(TileMath.Tile("carto", 10, 500, 400), t)
        assertEquals("https://basemaps.cartocdn.com/rastertiles/voyager/10/500/400.png", TileMath.url(t))
    }

    @Test fun rejects_other_hosts_and_traversal() {
        assertNull(TileMath.parse("https://evil.example/ArcGIS/rest/services/World_Imagery/MapServer/tile/1/2/3"))
        assertNull(TileMath.parse("https://basemaps.cartocdn.com/rastertiles/voyager/1/../../etc/passwd.png"))
        assertNull(TileMath.parse("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/1/2/3/extra"))
    }

    @Test fun tile_index_for_known_point() {
        // سيدي قاسم تقريبًا: 34.22N, -5.71E عند z=12
        assertEquals(1983, TileMath.tx(-5.71, 12))
        assertEquals(1633, TileMath.ty(34.22, 12))
    }

    @Test fun count_matches_enumeration_and_zoom_cap() {
        val n = TileMath.count("esri", -5.72, 34.20, -5.70, 34.23, 12, 20)
        val list = TileMath.tiles("esri", -5.72, 34.20, -5.70, 34.23, 12, 20).toList()
        assertEquals(n, list.size.toLong())
        assertTrue(list.all { it.z <= 18 })
    }
}

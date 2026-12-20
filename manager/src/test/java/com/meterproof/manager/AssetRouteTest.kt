package com.meterproof.manager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssetRouteTest {
    @Test fun maps_pinned_maplibre_files() {
        assertEquals("map/maplibre-gl.js", AssetRoute.bundled("https://unpkg.com/maplibre-gl@4.7.1/dist/maplibre-gl.js"))
        assertEquals("map/maplibre-gl.css", AssetRoute.bundled("https://unpkg.com/maplibre-gl@4.7.1/dist/maplibre-gl.css?x=1"))
    }

    @Test fun rejects_other_versions_files_and_traversal() {
        assertNull(AssetRoute.bundled("https://unpkg.com/maplibre-gl@5.0.0/dist/maplibre-gl.js"))
        assertNull(AssetRoute.bundled("https://unpkg.com/maplibre-gl@4.7.1/dist/../package.json"))
        assertNull(AssetRoute.bundled("https://evil.example/maplibre-gl@4.7.1/dist/maplibre-gl.js"))
        assertNull(AssetRoute.bundled("https://unpkg.com/maplibre-gl@4.7.1/dist/maplibre-gl-csp-worker.js"))
    }

    @Test fun only_asset_origin_is_internal() {
        assertTrue(AssetRoute.isInternal("https://appassets.androidplatform.net/assets/index.html"))
        assertFalse(AssetRoute.isInternal("https://appassets.androidplatform.net.evil.com/"))
        assertFalse(AssetRoute.isInternal("https://example.com/"))
    }
}

package com.meterproof.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import android.widget.Toast
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale

/**
 * الخارطة ثلاثية الأبعاد (MapLibre GL JS)، منقولة من تطبيق Smart Keyboard: إمالة وتدوير ومباني 3D وطبقات
 * (قمر صناعي، مخطط، 3D)، تجميع العدادات، بحث وتصفية، تحميل منطقة للعمل دون إنترنت، وتوجيه بالصوت.
 * وتضيف عليها مسار GPS الفعلي بأسهم اتجاه، ونقطة الانطلاق وآخر موقع، وترقيم ترتيب زيارة العدادات.
 * شاشة منفصلة: الخارطة الأصلية (MapActivity) تبقى كما هي.
 */
class Map3dActivity : Activity() {

    private lateinit var store: EvidenceStore
    private val roundDb by lazy { RoundDb(this) }
    private var web: WebView? = null
    private var pendingGeo: GeolocationPermissions.Callback? = null
    private var pendingOrigin: String? = null
    private var tts: TextToSpeech? = null
    @Volatile private var ttsOk = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val libOk = try {
            assets.list("map3d")?.contains("maplibre-gl.js") == true
        } catch (e: Exception) {
            false
        }
        if (!libOk) {
            Toast.makeText(this, "الخارطة ثلاثية الأبعاد غير متاحة: المكتبة غير مضمّنة في هذه النسخة", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        store = EvidenceStore(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val w = WebView(this)
        web = w
        w.setBackgroundColor(Color.parseColor("#1b1f27"))
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            setGeolocationEnabled(true)
            mediaPlaybackRequiresUserGesture = false
            cacheMode = android.webkit.WebSettings.LOAD_DEFAULT
        }
        try {
            tts = TextToSpeech(applicationContext) { st ->
                if (st != TextToSpeech.SUCCESS) return@TextToSpeech
                try {
                    val r = tts?.setLanguage(Locale("ar"))
                    // لا نقرأ نصًا عربيًا بصوت لغة أخرى: إن لم تتوفر العربية يبقى التوجيه مكتوبًا فقط
                    ttsOk = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
                } catch (e: Throwable) {
                    ttsOk = false
                }
            }
        } catch (e: Throwable) {
        }
        w.addJavascriptInterface(Bridge(), "KB")
        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, rq: WebResourceRequest): WebResourceResponse? {
                if (rq.url.toString() == "https://kb.local/rtl.js") {
                    return try {
                        WebResourceResponse(
                            "application/javascript", "utf-8", 200, "OK",
                            mapOf("Access-Control-Allow-Origin" to "*"), assets.open("map3d/rtl.js")
                        )
                    } catch (e: Throwable) {
                        WebResourceResponse(
                            "text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0))
                        )
                    }
                }
                return WebTileCache.get(this@Map3dActivity, rq) ?: super.shouldInterceptRequest(v, rq)
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onGeolocationPermissionsShowPrompt(origin: String, cb: GeolocationPermissions.Callback) {
                if (hasLocation()) {
                    cb.invoke(origin, true, false)
                } else {
                    pendingGeo = cb
                    pendingOrigin = origin
                    if (Build.VERSION.SDK_INT >= 23) {
                        requestPermissions(
                            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                            77
                        )
                    }
                }
            }
        }
        setContentView(w, ViewGroup.LayoutParams(-1, -1))
        w.loadUrl("file:///android_asset/map3d/map3d.html")
    }

    private fun hasLocation(): Boolean =
        Build.VERSION.SDK_INT < 23 ||
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (code == 77) {
            pendingGeo?.invoke(pendingOrigin, res.any { it == PackageManager.PERMISSION_GRANTED }, false)
            pendingGeo = null
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        finish()
    }

    override fun onDestroy() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (e: Throwable) {
        }
        try {
            web?.destroy()
        } catch (e: Throwable) {
        }
        super.onDestroy()
    }

    private fun showPhoto(id: String) {
        val idx = store.photoPoints().firstOrNull { it.id == id }?.index ?: return
        val file = store.imageFiles().getOrNull(idx) ?: return
        val bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 2 }) ?: return
        val img = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(bmp)
        }
        AlertDialog.Builder(this).setView(img).setPositiveButton("إغلاق", null).show()
    }

    /** الدوال التي تنادي بها صفحة الخارطة. تُنفَّذ على خيط مختلف عن الرئيسي. */
    private inner class Bridge {
        @JavascriptInterface
        fun focusId(): String = intent.getStringExtra(EXTRA_KEY) ?: ""

        @JavascriptInterface
        fun close() {
            runOnUiThread { finish() }
        }

        @JavascriptInterface
        fun meters(): String = try {
            Map3dData.metersJson(roundDb.markers())
        } catch (e: Throwable) {
            "[]"
        }

        @JavascriptInterface
        fun track(): String = try {
            Map3dData.trackJson(store.timedTrack())
        } catch (e: Throwable) {
            "{\"pts\":[]}"
        }

        @JavascriptInterface
        fun photo(id: String?) {
            if (id.isNullOrEmpty()) return
            runOnUiThread { try { showPhoto(id) } catch (e: Throwable) { } }
        }

        @JavascriptInterface
        fun gmaps(lat: Double, lon: Double) {
            try {
                val i = Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lon?q=$lat,$lon"))
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(i)
            } catch (e: Throwable) {
            }
        }

        @JavascriptInterface
        fun speak(t: String?) {
            try {
                if (ttsOk && !t.isNullOrEmpty()) tts?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "nav")
            } catch (e: Throwable) {
            }
        }

        @JavascriptInterface
        fun stopSpeak() {
            try {
                tts?.stop()
            } catch (e: Throwable) {
            }
        }

        @JavascriptInterface
        fun roadsGet(): String = try {
            val f = File(filesDir, "roads3d.json")
            if (!f.exists()) "" else String(FileInputStream(f).use { it.readBytes() }, Charsets.UTF_8)
        } catch (e: Throwable) {
            ""
        }

        @JavascriptInterface
        fun roadsPut(json: String) {
            try {
                val tmp = File(filesDir, "roads3d.json.tmp")
                FileOutputStream(tmp).use { it.write(json.toByteArray(Charsets.UTF_8)) }
                tmp.renameTo(File(filesDir, "roads3d.json"))
            } catch (e: Throwable) {
            }
        }

        @JavascriptInterface
        fun cacheInfo(): String = (WebTileCache.size(this@Map3dActivity) / (1024 * 1024)).toString()

        @JavascriptInterface
        fun clearCache() {
            WebTileCache.clear(this@Map3dActivity)
        }
    }

    companion object {
        const val EXTRA_KEY = "key"
    }
}

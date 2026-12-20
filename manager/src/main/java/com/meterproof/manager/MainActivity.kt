package com.meterproof.manager

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebChromeClient
import android.webkit.JsResult
import android.webkit.JsPromptResult
import android.app.AlertDialog
import android.widget.EditText
import org.json.JSONObject
import androidx.webkit.WebViewAssetLoader

/**
 * لوحة المدير داخل تطبيق: تعرض dashboard/index.html المضمّنة من أصل https ثابت
 * (فتبقى localStorage ومفتاح المدير محفوظين بين مرات التشغيل).
 * المفتاح يُخزَّن داخل التطبيق فقط (allowBackup=false)، وكل الطلبات تذهب إلى خادم Supabase عبر HTTPS.
 */
class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var tiles: TileStore

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        tiles = TileStore(filesDir)
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        web = WebView(this)
        setContentView(web)

        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = true
        }
        web.addJavascriptInterface(PrintBridge(), "MPApp")

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url.toString()
                AssetRoute.bundled(url)?.let { path ->
                    try {
                        val mime = if (path.endsWith(".css")) "text/css" else "application/javascript"
                        return WebResourceResponse(mime, "utf-8", assets.open(path))
                    } catch (_: Exception) {
                        // الملف غير مضمّن في هذا البناء: نكمل من الشبكة
                    }
                }
                // بلاطات الخريطة: من القرص أولًا (تعمل دون إنترنت) ثم الشبكة مع الحفظ
                if (request.method == "GET") TileMath.parse(url)?.let { t ->
                    val data = tiles.get(t)
                    val headers = mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-store")
                    return if (data != null) {
                        WebResourceResponse(TileMath.mime(t.kind), null, 200, "OK", headers, java.io.ByteArrayInputStream(data))
                    } else {
                        WebResourceResponse(TileMath.mime(t.kind), null, 404, "Not Found", headers, java.io.ByteArrayInputStream(ByteArray(0)))
                    }
                }
                return loader.shouldInterceptRequest(request.url)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (AssetRoute.isInternal(url)) return false
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (_: Exception) {
                }
                return true
            }

            override fun onPageFinished(view: WebView, url: String?) {
                // window.print لا يعمل داخل WebView؛ نحوّله إلى نافذة الطباعة / حفظ PDF في أندرويد
                view.evaluateJavascript("window.print=function(){MPApp.print();};", null)
            }
        }

        // نوافذ التأكيد والإدخال في JavaScript لا تعمل في WebView دون هذا العميل (فك الربط، إيقاف جهاز، تغيير اسم)
        web.webChromeClient = object : WebChromeClient() {
            override fun onJsAlert(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
                AlertDialog.Builder(this@MainActivity).setMessage(message).setCancelable(false)
                    .setPositiveButton("حسنًا") { _, _ -> result.confirm() }.show()
                return true
            }

            override fun onJsConfirm(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
                AlertDialog.Builder(this@MainActivity).setMessage(message).setCancelable(false)
                    .setPositiveButton("نعم") { _, _ -> result.confirm() }
                    .setNegativeButton("لا") { _, _ -> result.cancel() }.show()
                return true
            }

            override fun onJsPrompt(view: WebView, url: String?, message: String?, defaultValue: String?, result: JsPromptResult): Boolean {
                val input = EditText(this@MainActivity).apply { setText(defaultValue ?: "") }
                AlertDialog.Builder(this@MainActivity).setMessage(message).setView(input).setCancelable(false)
                    .setPositiveButton("موافق") { _, _ -> result.confirm(input.text.toString()) }
                    .setNegativeButton("إلغاء") { _, _ -> result.cancel() }.show()
                return true
            }
        }

        if (savedInstanceState != null) web.restoreState(savedInstanceState)
        else web.loadUrl("https://appassets.androidplatform.net/assets/index.html")
    }

    inner class PrintBridge {
        private fun kindsOf(mask: String) = mask.split(",").map { it.trim() }.filter { it.isNotEmpty() }

        @JavascriptInterface
        fun tileEstimate(w: Double, s: Double, e: Double, n: Double, minZ: Int, maxZ: Int, kinds: String): String = try {
            var tilesN = 0L; var mb = 0.0
            for (k in kindsOf(kinds)) {
                if (k !in TileMath.KINDS) continue
                val c = TileMath.count(k, w, s, e, n, minZ, maxZ)
                tilesN += c; mb += TileMath.estimateMb(k, c)
            }
            JSONObject().put("tiles", tilesN).put("mb", mb).put("max", TileStore.MAX_TILES).toString()
        } catch (_: Exception) { "{\"error\":\"bad_args\"}" }

        @JavascriptInterface
        fun tileStart(w: Double, s: Double, e: Double, n: Double, minZ: Int, maxZ: Int, kinds: String): String {
            val err = tiles.start(kindsOf(kinds), w, s, e, n, minZ, maxZ)
            return JSONObject().put("ok", err == null).put("error", err ?: "").toString()
        }

        @JavascriptInterface fun tileStatus(): String = tiles.status()
        @JavascriptInterface fun tileCancel() { tiles.cancelJob() }
        @JavascriptInterface fun tileClear() { tiles.clear() }

        @JavascriptInterface
        fun print() {
            runOnUiThread {
                val pm = getSystemService(PRINT_SERVICE) as PrintManager
                val name = getString(R.string.app_name)
                pm.print(name, web.createPrintDocumentAdapter(name), PrintAttributes.Builder().build())
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }
}

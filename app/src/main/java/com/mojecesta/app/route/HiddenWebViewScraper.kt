package com.mojecesta.app.route

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume

class HiddenWebViewScraper(private val context: Context) {

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun fetchRouteDetails(
        originCoords: String,
        destinationQuery: String,
        mode: TravelMode
    ): RouteResult {
        val encodedOrigin = Uri.encode(originCoords)
        val encodedDest = Uri.encode(destinationQuery)
        val url = "https://www.google.com/maps/dir/?api=1&origin=$encodedOrigin&destination=$encodedDest&travelmode=${
            if (mode == TravelMode.TRANSIT) "transit" else "walking"
        }&hl=cs"

        val parsed = withTimeoutOrNull(14000L) {
            suspendCancellableCoroutine<RouteResult?> { cont ->
                val mainHandler = Handler(Looper.getMainLooper())
                mainHandler.post {
                    val webView = WebView(context.applicationContext)
                    webView.settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = true
                        cacheMode = WebSettings.LOAD_DEFAULT
                        userAgentString =
                            "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                    }

                    var finished = false

                    fun cleanupAndResume(result: RouteResult?) {
                        if (!finished) {
                            finished = true
                            try {
                                webView.stopLoading()
                                webView.destroy()
                            } catch (_: Exception) {
                            }
                            if (cont.isActive) cont.resume(result)
                        }
                    }

                    webView.addJavascriptInterface(object {
                        @JavascriptInterface
                        fun onExtracted(jsonPayload: String) {
                            mainHandler.post {
                                val route = parseJsonToRoute(jsonPayload, mode)
                                if (route != null && route.steps.isNotEmpty()) {
                                    cleanupAndResume(route)
                                }
                            }
                        }
                    }, "AndroidExtractor")

                    webView.webChromeClient = WebChromeClient()
                    webView.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val u = request?.url?.toString() ?: return false
                            return !u.startsWith("http")
                        }

                        override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                            super.onPageFinished(view, loadedUrl)
                            val delays = listOf(1800L, 3800L, 6200L, 9000L)
                            delays.forEach { delay ->
                                mainHandler.postDelayed({
                                    if (!finished) {
                                        view?.evaluateJavascript(EXTRACTION_JS, null)
                                    }
                                }, delay)
                            }
                        }
                    }

                    cont.invokeOnCancellation {
                        mainHandler.post { cleanupAndResume(null) }
                    }

                    webView.loadUrl(url)
                }
            }
        }

        return parsed ?: createDirectFallbackResult(destinationQuery, mode)
    }

    private fun parseJsonToRoute(jsonStr: String, mode: TravelMode): RouteResult? {
        return try {
            val obj = JSONObject(jsonStr)
            val duration = obj.optString("duration", "")
            val distance = obj.optString("distance", "")
            val arr = obj.optJSONArray("steps") ?: return null
            val steps = mutableListOf<RouteStepItem>()
            for (i in 0 until arr.length()) {
                val item = arr.getJSONObject(i)
                val title = item.optString("title", "").trim()
                val detail = item.optString("detail", "").trim()
                val badge = item.optString("badge", "").trim().ifEmpty { null }
                if (title.isNotEmpty()) {
                    steps.add(RouteStepItem(title = title, detail = detail, badge = badge))
                }
            }
            if (steps.isEmpty()) return null
            RouteResult(
                mode = mode,
                totalDuration = duration.ifEmpty { "Viz rozpis" },
                totalDistance = distance,
                steps = steps,
                isFallback = false
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun createDirectFallbackResult(destination: String, mode: TravelMode): RouteResult {
        val steps = if (mode == TravelMode.TRANSIT) {
            listOf(
                RouteStepItem(
                    title = "Vyhledání spojení MHD / vlaků do cíle: $destination",
                    detail = "Google Mapy vyžadují potvrzení spojení v aplikaci nebo aktuální jízdní řád.",
                    badge = "MHD"
                ),
                RouteStepItem(
                    title = "Klepněte na mapový panel ve spodní třetině obrazovky",
                    detail = "Otevře se okamžitý přehled linek autobusů, vlaků, nástupišť a přesných odjezdů."
                )
            )
        } else {
            listOf(
                RouteStepItem(
                    title = "Pěší trasa do cíle: $destination",
                    detail = "Trasa je připravena ke spuštění v navigaci.",
                    badge = "PĚŠKY"
                ),
                RouteStepItem(
                    title = "Klepněte na mapový panel ve spodní třetině obrazovky",
                    detail = "Zobrazí se podrobná pěší navigace krok za krokem."
                )
            )
        }
        return RouteResult(
            mode = mode,
            totalDuration = "Připraveno",
            totalDistance = "",
            steps = steps,
            isFallback = true
        )
    }

    companion object {
        private val EXTRACTION_JS = """
            (function() {
                try {
                    var buttons = document.querySelectorAll('button');
                    for (var i = 0; i < buttons.length; i++) {
                        var txt = (buttons[i].innerText || '').toLowerCase();
                        if (txt.includes('přijmout vše') || txt.includes('accept all') || txt.includes('souhlasím')) {
                            buttons[i].click();
                            return;
                        }
                    }

                    var tripCard = document.querySelector('[data-trip-index="0"], .section-directions-trip');
                    if (tripCard && !document.querySelector('.directions-mode-step, [data-step-index]')) {
                        tripCard.click();
                    }

                    var steps = [];
                    var duration = '';
                    var distance = '';

                    var durEl = document.querySelector('.section-directions-trip-duration, [jstcache*="duration"]');
                    if (durEl) duration = durEl.innerText.trim();

                    var distEl = document.querySelector('.section-directions-trip-distance');
                    if (distEl) distance = distEl.innerText.trim();

                    var stepNodes = document.querySelectorAll('.directions-mode-step, .transit-logical-step, [role="listitem"]');
                    stepNodes.forEach(function(node) {
                        var rawText = (node.innerText || '').trim();
                        if (rawText.length > 3 && rawText.length < 450) {
                            var lines = rawText.split('\n').map(function(l) { return l.trim(); }).filter(Boolean);
                            if (lines.length > 0) {
                                var badge = '';
                                var lineMatch = rawText.match(/\b([0-9]{1,3}|R[0-9]{1,2}|Os\s?[0-9]+|Sp\s?[0-9]+|IC|EC|Ex|S[0-9]{1,2}|MHD)\b/);
                                if (lineMatch) badge = lineMatch[0];
                                steps.push({
                                    title: lines[0],
                                    detail: lines.slice(1).join(' • '),
                                    badge: badge
                                });
                            }
                        }
                    });

                    if (steps.length > 0 && window.AndroidExtractor) {
                        window.AndroidExtractor.onExtracted(JSON.stringify({
                            duration: duration,
                            distance: distance,
                            steps: steps.slice(0, 25)
                        }));
                    }
                } catch (e) {}
            })();
        """.trimIndent()
    }
}

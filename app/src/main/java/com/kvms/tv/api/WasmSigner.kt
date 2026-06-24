package com.kvms.tv.api

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay

/**
 * 方案：WebView 加载 4kvms 播放页，注入 JS 重写 fetch 捕获 /video/play 请求。
 * 页面和所有 JS/wasm 正常加载运行，只在 fetch 发起时拦截签名 URL。
 */
object WasmSigner {

    private const val TAG = "WasmSigner"
    private const val BASE = "https://www.4kvms.com"
    private val mainHandler = Handler(Looper.getMainLooper())

    // 注入的 JS：重写 fetch，捕获 /video/play 请求
    private const val INJECT_JS = """
(function() {
    if (window.__fetchHooked) return;
    window.__fetchHooked = true;
    window.__capturedPlayUrl = null;
    var origFetch = window.fetch;
    window.fetch = function(url, opts) {
        var urlStr = typeof url === 'string' ? url : (url && url.url ? url.url : String(url));
        if (urlStr && urlStr.indexOf('/video/play') !== -1 && urlStr.indexOf('&s=') !== -1) {
            window.__capturedPlayUrl = urlStr;
            Android.onCaptured(urlStr);
            // 返回空响应，不实际加载视频
            return Promise.resolve(new Response('{"code":200,"data":{"quality_urls":[]}}', {
                status: 200, headers: {'Content-Type': 'application/json'}
            }));
        }
        return origFetch.apply(this, arguments);
    };
    // 也重写 XMLHttpRequest
    var origOpen = XMLHttpRequest.prototype.open;
    XMLHttpRequest.prototype.open = function(method, url) {
        if (url && url.indexOf('/video/play') !== -1 && url.indexOf('&s=') !== -1) {
            window.__capturedPlayUrl = url;
            Android.onCaptured(url);
        }
        return origOpen.apply(this, arguments);
    };
    console.log('fetch hook installed');
})();
"""

    suspend fun getSignedUrl(dataid: String, playId: String, quality: String): String {
        val deferred = CompletableDeferred<String>()

        mainHandler.post {
            try {
                val ctx = com.kvms.tv.App.appContext!!
                val wv = WebView(ctx)

                @SuppressLint("SetJavaScriptEnabled")
                wv.settings.javaScriptEnabled = true
                wv.settings.domStorageEnabled = true
                wv.settings.mediaPlaybackRequiresUserGesture = false
                wv.settings.blockNetworkImage = true
                wv.settings.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE

                // JS 接口接收捕获的 URL
                wv.addJavascriptInterface(object {
                    @android.webkit.JavascriptInterface
                    fun onCaptured(url: String) {
                        Log.d(TAG, "✓ 捕获签名URL: $url")
                        if (!deferred.isCompleted) deferred.complete(url)
                    }
                }, "Android")

                wv.webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        // 尽早注入 fetch hook（在页面 JS 执行前）
                        view?.evaluateJavascript(INJECT_JS, null)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        Log.d(TAG, "页面加载完成: $url")
                        // 再次注入确保生效
                        view?.evaluateJavascript(INJECT_JS, null)
                        // 延迟检查是否捕获到
                        view?.postDelayed({
                            view?.evaluateJavascript("window.__capturedPlayUrl || ''") { result ->
                                val r = result?.trim()?.removeSurrounding("\"") ?: ""
                                if (r.isNotEmpty() && !deferred.isCompleted) {
                                    Log.d(TAG, "从变量获取: $r")
                                    deferred.complete(r)
                                }
                            }
                        }, 2000)
                    }

                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                        val url = request?.url?.toString() ?: return null
                        // 拦截视频流和广告，不拦截 JS/wasm
                        if (url.contains(".m3u8") || url.contains("xhscdn.com") ||
                            url.contains("googletagmanager") || url.contains("douyinbit.com/m3u8") ||
                            url.contains("dmservce.org") || url.contains("btbtlb") ||
                            url.contains("huyuetf") || url.contains("xk4562")) {
                            return WebResourceResponse("text/plain", "utf-8",
                                java.io.ByteArrayInputStream("{}".toByteArray()))
                        }
                        return null
                    }
                }

                val playUrl = "$BASE/play/$playId"
                Log.d(TAG, "加载: $playUrl")
                wv.loadUrl(playUrl)

                mainHandler.postDelayed({
                    if (!deferred.isCompleted) {
                        deferred.complete("ERROR:超时20s")
                    }
                    try { wv.destroy() } catch (_: Exception) {}
                }, 20000)

            } catch (e: Exception) {
                Log.e(TAG, "异常", e)
                if (!deferred.isCompleted) deferred.completeExceptionally(e)
            }
        }

        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < 20000) {
            if (deferred.isCompleted) {
                val result = deferred.await()
                if (result.startsWith("ERROR")) throw RuntimeException(result)
                return result
            }
            delay(200)
        }
        throw RuntimeException("超时")
    }
}

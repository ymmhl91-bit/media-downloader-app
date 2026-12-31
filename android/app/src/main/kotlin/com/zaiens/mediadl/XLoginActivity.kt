package com.zaiens.mediadl

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayInputStream

/**
 * X/Twitter 网页版登录页。由用户在页面里自行登录（密码/验证码均由用户本人输入），
 * 登录态由 WebView 的 CookieManager 持久化，供收藏列表接口复用。
 *
 * Google/Apple 第三方登录在嵌入式 WebView 中会被 Google 拒绝（400 malformed），
 * 所以这里拦截 accounts.google.com 等域名，只允许 X 自己的邮箱/手机号登录流程。
 */
class XLoginActivity : Activity() {
    private var webView: WebView? = null
    private var progress: ProgressBar? = null
    private val handler = Handler(Looper.getMainLooper())
    private var finished = false
    private var lastBlockedToastAt = 0L

    companion object {
        private const val TAG = "XLogin"
        private const val LOGIN_URL = "https://x.com/login"
        private val BLOCKED_SUFFIXES = listOf(
            "accounts.google.com", "accounts.google.com.cn", "accounts.youtube.com",
            "accounts.googleusercontent.com", "gsi.gstatic.com", "appleid.apple.com",
            "google.com"
        )
    }

    private fun hostOf(url: String?): String {
        if (url == null) return ""
        return try {
            Uri.parse(url).host?.lowercase() ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun isBlockedHost(url: String?): Boolean {
        val h = hostOf(url)
        if (h.isEmpty()) return false
        for (s in BLOCKED_SUFFIXES) {
            if (h == s || h.endsWith(".$s")) return true
        }
        return false
    }

    private fun toast(msg: String) {
        try { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() } catch (_: Exception) { }
    }

    private fun toastBlockedOnce() {
        val now = System.currentTimeMillis()
        if (now - lastBlockedToastAt < 3000L) return
        lastBlockedToastAt = now
        toast("已拦截 Google 登录跳转，请用邮箱/用户名或手机号登录")
    }

    private fun loadXLogin() {
        handler.post {
            try { webView?.stopLoading() } catch (_: Exception) { }
            try { webView?.loadUrl(LOGIN_URL) } catch (_: Exception) { }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.parseColor("#0B0F17"))

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setBackgroundColor(Color.parseColor("#1A2232"))
        bar.setPadding(8, 8, 8, 8)

        val back = Button(this)
        back.text = "返回"
        back.setTextColor(Color.WHITE)
        back.setBackgroundColor(Color.TRANSPARENT)
        back.setOnClickListener { onBackPressed() }
        bar.addView(back, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val title = TextView(this)
        title.text = "登录 X / Twitter 网页版"
        title.setTextColor(Color.WHITE)
        title.textSize = 15f
        title.gravity = Gravity.CENTER_VERTICAL
        bar.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val reload = Button(this)
        reload.text = "刷新"
        reload.setTextColor(Color.WHITE)
        reload.setBackgroundColor(Color.TRANSPARENT)
        reload.setOnClickListener {
            val cur = webView?.url
            val h = hostOf(cur)
            if (h == "x.com" || h == "twitter.com" || h.endsWith(".x.com") || h.endsWith(".twitter.com")) {
                try { webView?.loadUrl(cur ?: LOGIN_URL) } catch (_: Exception) { loadXLogin() }
            } else {
                loadXLogin()
            }
            toast("正在重新加载 X 登录页")
        }
        bar.addView(reload, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val done = Button(this)
        done.text = "完成"
        done.setTextColor(Color.WHITE)
        done.setBackgroundColor(Color.parseColor("#4F46E5"))
        done.setOnClickListener { finishWithResult() }
        bar.addView(done, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val hint = TextView(this)
        hint.text = "请用邮箱/用户名或手机号登录（不支持 Google/Apple 登录），完成后点右上角「完成」"
        hint.setTextColor(Color.parseColor("#94A3B8"))
        hint.textSize = 12f
        hint.setPadding(16, 8, 16, 8)
        root.addView(hint, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        pb.max = 100
        pb.visibility = View.GONE
        root.addView(pb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 6))
        progress = pb

        val wv = WebView(this)
        webView = wv
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0)
        lp.weight = 1f
        root.addView(wv, lp)
        setContentView(root)

        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(wv, true)

        try {
            wv.settings.javaScriptEnabled = true
            wv.settings.domStorageEnabled = true
            wv.settings.databaseEnabled = true
            wv.settings.loadsImagesAutomatically = true
            wv.settings.allowFileAccess = false
            wv.settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            wv.settings.userAgentString = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
            wv.settings.setSupportMultipleWindows(false)
            wv.settings.javaScriptCanOpenWindowsAutomatically = true
        } catch (_: Exception) { }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                val bar2 = progress ?: return
                if (newProgress >= 100) bar2.visibility = View.GONE else {
                    bar2.visibility = View.VISIBLE
                    bar2.progress = newProgress
                }
            }
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val u = request?.url?.toString()
                if (isBlockedHost(u)) {
                    Log.i(TAG, "blocked subresource url=$u")
                    return try {
                        WebResourceResponse("text/plain", "utf-8", 204, "No Content", mapOf(), ByteArrayInputStream(ByteArray(0)))
                    } catch (_: Exception) { null }
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url?.toString()
                Log.i(TAG, "shouldOverrideUrlLoading url=$u")
                if (isBlockedHost(u)) {
                    Log.i(TAG, "blocked navigation url=$u")
                    toastBlockedOnce()
                    loadXLogin()
                    return true
                }
                return false
            }

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                Log.i(TAG, "shouldOverrideUrlLoading url=$url")
                if (isBlockedHost(url)) {
                    toastBlockedOnce()
                    loadXLogin()
                    return true
                }
                return false
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                Log.i(TAG, "onPageStarted url=$url")
                if (isBlockedHost(url)) {
                    toastBlockedOnce()
                    loadXLogin()
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                Log.i(TAG, "onPageFinished url=$url")
                try { CookieManager.getInstance().flush() } catch (_: Exception) { }
                if (isBlockedHost(url)) {
                    toastBlockedOnce()
                    loadXLogin()
                    return
                }
                if (hostOf(url) == "x.com" || hostOf(url) == "twitter.com") {
                    injectHideThirdPartyLogin(view)
                }
                maybeAutoFinish(url)
            }
        }

        wv.loadUrl(LOGIN_URL)
    }

    // 在 X 登录页上隐藏 Google/Apple 等第三方登录入口，避免误点再次触发 Google 400
    private fun injectHideThirdPartyLogin(view: WebView?) {
        val js = """
        (function(){
          function hide(){
            try {
              var nodes = document.querySelectorAll('div[role="button"],a,button');
              for (var i=0;i<nodes.length;i++){
                var el = nodes[i];
                var t = (el.textContent||'').trim();
                if (t.indexOf('Google')>=0 || t.indexOf('Apple')>=0) { el.style.display='none'; }
              }
              var fr = document.querySelectorAll('iframe');
              for (var j=0;j<fr.length;j++){
                var src = fr[j].src||'';
                if (src.indexOf('accounts.google.com')>=0 || src.indexOf('gsi')>=0) { fr[j].style.display='none'; }
              }
            } catch(e) {}
          }
          hide();
          setTimeout(hide, 500);
          setTimeout(hide, 1500);
          setTimeout(hide, 3000);
          setTimeout(hide, 6000);
        })();
        """.trimIndent()
        try { view?.evaluateJavascript(js, null) } catch (_: Exception) { }
    }

    private fun cookieString(): String {
        val cm = CookieManager.getInstance()
        return (cm.getCookie("https://x.com") ?: "") + ";" + (cm.getCookie("https://twitter.com") ?: "")
    }

    private fun hasAuthCookie(): Boolean {
        val c = cookieString()
        return Regex("(^|;)\\s*auth_token=[^;]{10,}").containsMatchIn(c)
    }

    // 用户以正常登录流程进入首页后自动提示并返回；否则用户可随时手动点「完成」
    private fun maybeAutoFinish(url: String?) {
        if (finished) return
        if (!hasAuthCookie()) return
        val u = url ?: return
        val onHome = (u.startsWith("https://x.com/") || u.startsWith("https://twitter.com/")) &&
                !u.contains("/login") && !u.contains("/i/flow") && !u.contains("/signup")
        if (!onHome) return
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ if (!finished && !isDestroyed) finishWithResult() }, 1500)
    }

    private fun finishWithResult() {
        if (finished) return
        finished = true
        try { CookieManager.getInstance().flush() } catch (_: Exception) { }
        val data = Intent()
        data.putExtra("loggedIn", hasAuthCookie())
        setResult(Activity.RESULT_OK, data)
        finish()
    }

    override fun onBackPressed() {
        val wv = webView
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
            return
        }
        finishWithResult()
    }

    override fun onPause() {
        super.onPause()
        try { CookieManager.getInstance().flush() } catch (_: Exception) { }
        try { webView?.onPause() } catch (_: Exception) { }
    }

    override fun onResume() {
        super.onResume()
        try { webView?.onResume() } catch (_: Exception) { }
    }

    override fun onDestroy() {
        try { CookieManager.getInstance().flush() } catch (_: Exception) { }
        try { webView?.stopLoading() } catch (_: Exception) { }
        try { webView?.destroy() } catch (_: Exception) { }
        webView = null
        super.onDestroy()
    }
}

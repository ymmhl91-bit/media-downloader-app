package com.zaiens.mediadl

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * X/Twitter 网页版登录页。由用户在页面里自行登录（密码/验证码均由用户本人输入），
 * 登录态由 WebView 的 CookieManager 持久化，供收藏列表接口复用。
 */
class XLoginActivity : Activity() {
    private var webView: WebView? = null
    private var progress: ProgressBar? = null
    private val handler = Handler(Looper.getMainLooper())
    private var finished = false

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
        reload.setOnClickListener { webView?.reload() }
        bar.addView(reload, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val done = Button(this)
        done.text = "完成"
        done.setTextColor(Color.WHITE)
        done.setBackgroundColor(Color.parseColor("#4F46E5"))
        done.setOnClickListener { finishWithResult() }
        bar.addView(done, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val hint = TextView(this)
        hint.text = "请在此页面自行登录，登录完成后点右上角「完成」返回"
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
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                try { CookieManager.getInstance().flush() } catch (_: Exception) { }
                maybeAutoFinish(url)
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                return false
            }
        }

        wv.loadUrl("https://x.com/login")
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

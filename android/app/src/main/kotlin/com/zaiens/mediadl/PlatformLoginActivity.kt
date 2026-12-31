package com.zaiens.mediadl

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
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
 * 通用平台登录 WebView（Bilibili / 抖音 / TikTok）。
 * Cookie 由系统 CookieManager 持久化，覆盖安装不会丢登录态；不接触密码，全由用户自己输入。
 */
class PlatformLoginActivity : Activity() {
    companion object {
        const val EXTRA_PLATFORM = "platform"
    }

    private var webView: WebView? = null
    private var progress: ProgressBar? = null
    private var platform: String = "bilibili"

    private fun startUrl(): String = PlatformFav.loginUrl(platform)

    private fun titleOf(): String = when (platform) {
        "bilibili" -> "登录 哔哩哔哩"
        "douyin" -> "登录 抖音网页版"
        "tiktok" -> "登录 TikTok"
        else -> "平台登录"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        platform = intent?.getStringExtra(EXTRA_PLATFORM)?.ifEmpty { null } ?: "bilibili"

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
        title.text = titleOf()
        title.setTextColor(Color.WHITE)
        title.textSize = 15f
        bar.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val reload = Button(this)
        reload.text = "刷新"
        reload.setTextColor(Color.WHITE)
        reload.setBackgroundColor(Color.TRANSPARENT)
        reload.setOnClickListener { try { webView?.reload() } catch (_: Exception) { } }
        bar.addView(reload, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val done = Button(this)
        done.text = "完成"
        done.setTextColor(Color.WHITE)
        done.setBackgroundColor(Color.parseColor("#4F46E5"))
        done.setOnClickListener { finishWithResult() }
        bar.addView(done, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val hint = TextView(this)
        hint.text = "请在页面里自行登录（扫码或账号密码由您本人输入），登录后点右上角「完成」"
        hint.setTextColor(Color.parseColor("#94A3B8"))
        hint.textSize = 12f
        hint.setPadding(16, 8, 16, 8)
        root.addView(hint, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        pb.max = 100
        pb.visibility = android.view.View.GONE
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
                val p = progress ?: return
                if (newProgress >= 100) p.visibility = android.view.View.GONE else {
                    p.visibility = android.view.View.VISIBLE
                    p.progress = newProgress
                }
            }
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean = false

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                try { CookieManager.getInstance().flush() } catch (_: Exception) { }
            }
        }

        wv.loadUrl(startUrl())
    }

    private fun finishWithResult() {
        try { CookieManager.getInstance().flush() } catch (_: Exception) { }
        val data = Intent()
        data.putExtra("platform", platform)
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
        super.onDestroy()
    }
}

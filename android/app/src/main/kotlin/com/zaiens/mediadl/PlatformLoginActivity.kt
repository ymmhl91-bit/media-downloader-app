package com.zaiens.mediadl

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
 *
 * 抖音：手机 UA 会被抖音网页重定向到「抖音精选 / 下载 APP」推广页，必须用桌面 UA + 桌面视口
 * 才能在 WebView 里看到桌面版网页与登录弹窗（扫码 / 手机验证码）。
 */
class PlatformLoginActivity : Activity() {
    companion object {
        const val EXTRA_PLATFORM = "platform"
        private const val UA_DESKTOP =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        private const val UA_MOBILE =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    }

    private var webView: WebView? = null
    private var progress: ProgressBar? = null
    private var platform: String = "bilibili"
    private val handler = Handler(Looper.getMainLooper())
    private var loginClickAttempts = 0

    private fun isDesktopPlatform(): Boolean = platform == "douyin" || platform == "tiktok"

    private fun startUrl(): String = PlatformFav.loginUrl(platform)

    private fun titleOf(): String = when (platform) {
        "bilibili" -> "登录 哔哩哔哩"
        "douyin" -> "登录 抖音网页版"
        "tiktok" -> "登录 TikTok"
        else -> "平台登录"
    }

    private fun hostOf(url: String?): String {
        val u = url ?: return ""
        return try { android.net.Uri.parse(u).host ?: "" } catch (_: Exception) { "" }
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
        hint.text = if (isDesktopPlatform())
            "已用桌面版网页打开（宽屏缩放）；请扫码或输入手机号/验证码登录，登录后点右上角「完成」"
        else "请在页面里自行登录（扫码或账号密码由您本人输入），登录后点右上角「完成」"
        hint.setTextColor(Color.parseColor("#94A3B8"))
        hint.textSize = 12f
        hint.setPadding(16, 8, 16, 8)
        root.addView(hint, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        if (platform == "douyin") {
            val openLogin = Button(this)
            openLogin.text = "点这里弹出登录框"
            openLogin.setTextColor(Color.WHITE)
            openLogin.textSize = 13f
            openLogin.setBackgroundColor(Color.parseColor("#FE2C55"))
            openLogin.setPadding(16, 10, 16, 10)
            openLogin.setOnClickListener { triggerLoginPopup() }
            val llp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            llp.setMargins(12, 0, 12, 8)
            root.addView(openLogin, llp)
        }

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
            wv.settings.setSupportMultipleWindows(false)
            wv.settings.javaScriptCanOpenWindowsAutomatically = true
            if (isDesktopPlatform()) {
                // 桌面 UA + 宽视口缩放：避免抖音/TikTok 把 WebView 当手机浏览器跳去 App 下载页
                wv.settings.userAgentString = UA_DESKTOP
                wv.settings.useWideViewPort = true
                wv.settings.loadWithOverviewMode = true
                wv.setInitialScale(60)
            } else {
                wv.settings.userAgentString = UA_MOBILE
            }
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
                if (platform == "douyin" && hostOf(url).contains("douyin.com")) {
                    scheduleLoginPopupAttempts()
                }
            }
        }

        wv.loadUrl(startUrl())
        if (platform == "douyin") {
            // 页面加载后延时再尝试几次（页面 JS 首屏渲染需时间）
            handler.postDelayed({ triggerLoginPopup(quiet = true) }, 2500)
            handler.postDelayed({ triggerLoginPopup(quiet = true) }, 5000)
        }
    }

    /** 找当前 WebView 里是否已打开登录弹窗（有二维码或手机号输入框）。 */
    private val jsHasLoginDialog = """
(function(){
  function vis(el){ if(!el) return false; var r=el.getBoundingClientRect(); if(r.width<=0||r.height<=0) return false; var s=getComputedStyle(el); return s.display!=='none' && s.visibility!=='hidden' && s.opacity!=='0'; }
  var inp=document.querySelector('input[placeholder*="手机号"], input[placeholder*="请输入手机"], input[placeholder*="验证码"], input[type="tel"]');
  if(inp && vis(inp)) return 'dialog';
  var qr=document.querySelector('[class*="qrcode"], [class*="qr-code"], [class*="qrcode-image"], [id*="qrcode"]');
  if(qr && vis(qr)) return 'dialog';
  var t=(document.body && document.body.innerText) || '';
  if(t.indexOf('扫码登录')>=0 || t.indexOf('验证码登录')>=0 || t.indexOf('手机号登录')>=0) return 'dialog';
  return 'none';
})()
""".trimIndent()

    /** 点击页面上可见的「登录」按钮触发登录弹窗。 */
    private val jsClickLogin = """
(function(){
  function vis(el){ if(!el) return false; var r=el.getBoundingClientRect(); if(r.width<=0||r.height<=0) return false; var s=getComputedStyle(el); return s.display!=='none' && s.visibility!=='hidden' && s.opacity!=='0'; }
  var nodes=document.querySelectorAll('button, a, div, span, p, li');
  for(var i=0;i<nodes.length;i++){
    var el=nodes[i];
    if(el.children.length>0) continue;
    var t=(el.innerText||'').trim();
    if(t==='登录' && vis(el)){ try{ el.click(); return 'clicked'; }catch(e){} }
  }
  // 兼底：含「登录」字样的按钮
  var bs=document.querySelectorAll('button');
  for(var j=0;j<bs.length;j++){
    var b=bs[j]; var bt=(b.innerText||'').trim();
    if(bt.indexOf('登录')>=0 && vis(b)){ try{ b.click(); return 'clicked2'; }catch(e){} }
  }
  return 'none';
})()
""".trimIndent()

    /** 关闭登录弹窗（如存在关闭按钮）；返回 closed / nopopup。 */
    private val jsCloseLoginDialog = """
(function(){
  function vis(el){ if(!el) return false; var r=el.getBoundingClientRect(); if(r.width<=0||r.height<=0) return false; var s=getComputedStyle(el); return s.display!=='none' && s.visibility!=='hidden' && s.opacity!=='0'; }
  var sels=['[class*="login"] [class*="close"]','[class*="login"] [aria-label*="关闭"]','[class*="login"] [class*="close-btn"]','[class*="close"]'];
  for(var k=0;k<sels.length;k++){
    var el=document.querySelector(sels[k]);
    if(el && vis(el)){ try{ el.click(); return 'closed'; }catch(e){} }
  }
  return 'nopopup';
})()
""".trimIndent()

    private fun scheduleLoginPopupAttempts() {
        loginClickAttempts = 0
        attemptLoginPopup()
    }

    private fun attemptLoginPopup() {
        val wv = webView ?: return
        if (platform != "douyin") return
        if (loginClickAttempts >= 3) return
        wv.evaluateJavascript(jsHasLoginDialog) { r ->
            if (r != null && r.contains("dialog")) return@evaluateJavascript
            loginClickAttempts++
            wv.evaluateJavascript(jsClickLogin, null)
            handler.postDelayed({
                attemptLoginPopup()
            }, 2000)
        }
    }

    /** 「点这里弹出登录框」按钮：直接点击可见的登录按钮（无视已弹检测）。 */
    private fun triggerLoginPopup(quiet: Boolean = false) {
        val wv = webView ?: return
        if (platform != "douyin") return
        wv.evaluateJavascript(jsHasLoginDialog) { r ->
            if (r != null && r.contains("dialog")) return@evaluateJavascript
            wv.evaluateJavascript(jsClickLogin) { res ->
                if (!quiet && (res == null || !res.contains("clicked"))) {
                    runOnUiThread { android.widget.Toast.makeText(this, "没找到页面上的「登录」按钮，请稍后手动点击页面右上角登录", android.widget.Toast.LENGTH_SHORT).show() }
                }
            }
        }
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
        if (wv == null) { finishWithResult(); return }
        if (platform == "douyin") {
            // 若登录弹窗打开：先尝试关闭弹窗，不直接退出登录页
            wv.evaluateJavascript(jsCloseLoginDialog) { r ->
                if (r != null && r.contains("closed")) return@evaluateJavascript
                runOnUiThread {
                    if (wv.canGoBack()) {
                        wv.goBack()
                    } else {
                        val host = hostOf(wv.url)
                        if (host.contains("douyin.com") || host.isEmpty()) {
                            // 还在抖音页面根上：首次不退出，再按一次才 finish
                            if (backPressedOnce) finishWithResult() else {
                                backPressedOnce = true
                                android.widget.Toast.makeText(this, "再按一次返回退出登录页", android.widget.Toast.LENGTH_SHORT).show()
                                handler.postDelayed({ backPressedOnce = false }, 2000)
                            }
                        } else finishWithResult()
                    }
                }
            }
            return
        }
        if (wv.canGoBack()) {
            wv.goBack()
            return
        }
        finishWithResult()
    }

    private var backPressedOnce = false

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
        try { handler.removeCallbacksAndMessages(null) } catch (_: Exception) { }
        try { CookieManager.getInstance().flush() } catch (_: Exception) { }
        try { webView?.stopLoading() } catch (_: Exception) { }
        try { webView?.destroy() } catch (_: Exception) { }
        super.onDestroy()
    }
}

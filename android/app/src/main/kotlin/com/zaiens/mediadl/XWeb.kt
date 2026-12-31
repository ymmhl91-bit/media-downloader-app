package com.zaiens.mediadl

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.ProxyInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.CookieManager
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * X/Twitter 网页版登录态（WebView CookieManager）与网页 GraphQL 接口访问。
 * 只做“读取当前登录账号的收藏/喜欢媒体”，不接触账号密码。
 */
object XWeb {
    private const val TAG = "XWeb"
    private const val BEARER = "AAAAAAAAAAAAAAAAAAAAANRILgAAAAAAnNwIzUejRCOuH5E6I8xnZz4puTs%3D1Zv7ttfk8LF81IUq16cHjhLTvJu4FA33AGWWjCpTnA"
    private const val UA_DESKTOP = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    // 内置回退 queryId（从 x.com 前端 JS 动态提取失败时使用；失效时会自动重抓）
    private val FALLBACK_QID = mapOf(
        "Bookmarks" to "RV1g3b8n_SGOHwkqKYSCFw",
        "Likes" to "JR2gceKucIKcVNB_9JkhsA",
        "Viewer" to "TpQxQtWMTMnIAMPlMGMqNw"
    )

    // 实测（2026-12）：Bookmarks / Likes 仅需该开关即返回 200
    private const val TIMELINE_FEATURES = "{\"graphql_timeline_v2_bookmark_timeline\":true}"
    private const val VIEWER_FEATURES = "{\"creator_subscriptions_tweet_preview_api_enabled\":true,\"hidden_profile_subscriptions_enabled\":true,\"highlights_tweets_tab_ui_enabled\":true,\"responsive_web_graphql_exclude_directive_enabled\":true,\"responsive_web_graphql_timeline_navigation_enabled\":true,\"responsive_web_twitter_article_notes_tab_enabled\":true,\"subscriptions_feature_can_gift_premium\":true,\"verified_phone_label_enabled\":false,\"responsive_web_graphql_skip_user_profile_image_extensions_enabled\":false}"

    private const val DEFAULT_FEATURES = "{\"rweb_tipjar_consumption_enabled\":true," +
            "\"responsive_web_graphql_exclude_directive_enabled\":true," +
            "\"verified_phone_label_enabled\":false," +
            "\"creator_subscriptions_tweet_preview_api_enabled\":true," +
            "\"responsive_web_graphql_timeline_navigation_enabled\":true," +
            "\"responsive_web_graphql_skip_user_profile_image_extensions_enabled\":false," +
            "\"communities_web_enable_tweet_community_results_fetch\":true," +
            "\"c9s_tweet_anatomy_moderator_badge_enabled\":true," +
            "\"articles_preview_enabled\":true," +
            "\"responsive_web_edit_tweet_api_enabled\":true," +
            "\"graphql_is_translatable_rweb_tweet_is_translatable_enabled\":true," +
            "\"view_counts_everywhere_api_enabled\":true," +
            "\"longform_notetweets_consumption_enabled\":true," +
            "\"responsive_web_twitter_article_tweet_consumption_enabled\":true," +
            "\"tweet_awards_web_tipping_enabled\":false," +
            "\"creator_subscriptions_quote_tweet_preview_enabled\":false," +
            "\"freedom_of_speech_not_reach_fetch_enabled\":true," +
            "\"standardized_nudges_misinfo\":true," +
            "\"tweet_with_visibility_results_prefer_gql_limited_actions_policy_enabled\":true," +
            "\"rweb_video_timestamps_enabled\":true," +
            "\"longform_notetweets_rich_text_read_enabled\":true," +
            "\"longform_notetweets_inline_media_enabled\":true," +
            "\"responsive_web_enhance_cards_enabled\":false," +
            "\"graphql_timeline_v2_bookmark_timeline\":true}"

    private fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("media_dl", Context.MODE_PRIVATE)

    private fun js(jo: JSONObject?, key: String): String {
        if (jo == null) return ""
        val v = jo.opt(key)
        if (v == null || v == JSONObject.NULL) return ""
        return v.toString()
    }

    private class Resp(val code: Int, val body: String)

    private class Scrape(val qid: String, val features: String)

    // 沿用 App 设置里的代理：优先 media_dl，其次 Flutter shared_preferences，最后系统 HttpProxy
    fun proxyOf(ctx: Context): Proxy? {
        var cfg = prefs(ctx).getString("proxy_url", "")?.trim().orEmpty()
        if (cfg.isEmpty()) {
            try {
                val fp = ctx.getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
                cfg = fp.getString("flutter.proxy_url", "")?.trim().orEmpty()
            } catch (_: Exception) { }
        }
        if (cfg.isNotEmpty()) {
            try {
                val s = if (cfg.contains("://")) cfg else "http://$cfg"
                val u = URI(s)
                val host = u.host
                val port = u.port
                if (host != null && port > 0) {
                    val scheme = (u.scheme ?: "").lowercase()
                    return Proxy(if (scheme.startsWith("socks")) Proxy.Type.SOCKS else Proxy.Type.HTTP, InetSocketAddress(host, port))
                }
            } catch (_: Exception) { }
        }
        try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val pi: ProxyInfo? = cm.defaultProxy
            if (pi != null && pi.host != null) return Proxy(Proxy.Type.HTTP, InetSocketAddress(pi.host, pi.port))
        } catch (_: Exception) { }
        return null
    }

    private fun readAll(input: InputStream): ByteArray {
        val bo = ByteArrayOutputStream()
        val buf = ByteArray(65536)
        var n: Int
        while (input.read(buf).also { n = it } > 0) bo.write(buf, 0, n)
        try { input.close() } catch (_: Exception) { }
        return bo.toByteArray()
    }

    private fun request(ctx: Context, urlStr: String, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 20000): Resp {
        var conn: HttpURLConnection? = null
        try {
            val p = proxyOf(ctx)
            val c = if (p != null) URL(urlStr).openConnection(p) else URL(urlStr).openConnection()
            val hc = c as HttpURLConnection
            conn = hc
            hc.requestMethod = "GET"
            hc.connectTimeout = 15000
            hc.readTimeout = timeoutMs
            hc.instanceFollowRedirects = true
            for ((k, v) in headers) {
                try { hc.setRequestProperty(k, v) } catch (_: Exception) { }
            }
            val code = hc.responseCode
            val stream: InputStream? = if (code in 200..299) hc.inputStream else hc.errorStream
            val body = if (stream != null) String(readAll(stream), Charsets.UTF_8) else ""
            return Resp(code, body)
        } finally {
            try { conn?.disconnect() } catch (_: Exception) { }
        }
    }

    fun readCookies(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        try {
            val latch = CountDownLatch(1)
            val holder = arrayOf("", "")
            Handler(Looper.getMainLooper()).post {
                try {
                    val cm = CookieManager.getInstance()
                    holder[0] = cm.getCookie("https://x.com") ?: ""
                    holder[1] = cm.getCookie("https://twitter.com") ?: ""
                } catch (_: Exception) { }
                latch.countDown()
            }
            latch.await(3, TimeUnit.SECONDS)
            for (raw in holder) {
                for (part in raw.split(";")) {
                    val p = part.trim()
                    val i = p.indexOf('=')
                    if (i > 0) {
                        val k = p.substring(0, i).trim()
                        val v = p.substring(i + 1).trim()
                        if (k.isNotEmpty() && !out.containsKey(k)) out[k] = v
                    }
                }
            }
        } catch (_: Exception) { }
        return out
    }

    fun flushCookies() {
        try {
            Handler(Looper.getMainLooper()).post {
                try { CookieManager.getInstance().flush() } catch (_: Exception) { }
            }
        } catch (_: Exception) { }
    }

    fun logout(ctx: Context) {
        try {
            val latch = CountDownLatch(1)
            Handler(Looper.getMainLooper()).post {
                try {
                    val cm = CookieManager.getInstance()
                    cm.removeAllCookies(null)
                    cm.flush()
                } catch (_: Exception) { }
                latch.countDown()
            }
            latch.await(3, TimeUnit.SECONDS)
        } catch (_: Exception) { }
        try {
            prefs(ctx).edit()
                .remove("x_qid_Bookmarks").remove("x_qid_Likes")
                .remove("x_qid_Bookmarks_ts").remove("x_qid_Likes_ts")
                .apply()
        } catch (_: Exception) { }
    }

    private fun apiHeaders(ck: Map<String, String>): Map<String, String> {
        val cookieStr = ck.entries.joinToString("; ") { "${it.key}=${it.value}" }
        val ct0 = ck["ct0"] ?: ""
        return linkedMapOf(
            "Authorization" to "Bearer $BEARER",
            "Cookie" to cookieStr,
            "x-csrf-token" to ct0,
            "x-twitter-auth-type" to "OAuth2Session",
            "x-twitter-active-user" to "yes",
            "x-twitter-client-language" to "en",
            "Accept" to "*/*",
            "Referer" to "https://x.com/",
            "Origin" to "https://x.com",
            "User-Agent" to UA_DESKTOP
        )
    }

    /** 从 twid cookie（形如 v1%3A... 或 u%3D12345）解析数字 userId，最可靠。 */
    private fun userIdFromCookies(ck: Map<String, String>): String {
        val raw = ck["twid"] ?: return ""
        var s = raw
        try { s = java.net.URLDecoder.decode(raw, "UTF-8") } catch (_: Exception) { }
        try { s = java.net.URLDecoder.decode(s, "UTF-8") } catch (_: Exception) { }
        val m = Regex("u=(\\d{3,25})").find(s)
        if (m != null) return m.groupValues[1]
        val any = Regex("(\\d{6,25})").find(s)
        return any?.groupValues?.get(1) ?: ""
    }

    fun session(ctx: Context): Map<String, Any?> {
        val ck = readCookies()
        val auth = ck["auth_token"] ?: ""
        val ct0 = ck["ct0"] ?: ""
        val res = HashMap<String, Any?>()
        res["loggedIn"] = auth.isNotEmpty()
        res["hasCt0"] = ct0.isNotEmpty()
        res["screenName"] = ""
        res["name"] = ""
        res["userId"] = userIdFromCookies(ck)
        res["avatarUrl"] = ""
        res["note"] = ""
        if (auth.isEmpty()) {
            res["note"] = "未登录"
            Log.i(TAG, "session: no auth_token cookie")
            return res
        }
        if (ct0.isEmpty()) {
            res["loggedIn"] = false
            res["note"] = "会话校验信息(ct0)缺失，请重新登录"
            Log.i(TAG, "session: no ct0 cookie")
            return res
        }
        Log.i(TAG, "session: userIdFromTwid=${res["userId"]}")

        // 1) 主路径：GraphQL Viewer（v1.1 的 account/settings.json 已下线，返回 404）
        try {
            val qid = resolveQueryId(ctx, "Viewer", false)
            if (qid.isNotEmpty()) {
                val url = "https://x.com/i/api/graphql/$qid/Viewer?variables=${enc("{}")}&features=${enc(VIEWER_FEATURES)}"
                val r = request(ctx, url, apiHeaders(ck), 20000)
                Log.i(TAG, "session: Viewer HTTP ${r.code} len=${r.body.length}")
                if (r.code == 200) {
                    val root = try { JSONObject(r.body) } catch (_: Exception) { null }
                    val ur = root?.optJSONObject("data")?.optJSONObject("viewer")?.optJSONObject("user_results")?.optJSONObject("result")
                    if (ur != null) {
                        val rid = js(ur, "rest_id")
                        if (rid.isNotEmpty()) res["userId"] = rid
                        val core = ur.optJSONObject("core")
                        val legacy = ur.optJSONObject("legacy")
                        val sn = js(core, "screen_name").ifEmpty { js(legacy, "screen_name") }
                        val nm = js(core, "name").ifEmpty { js(legacy, "name") }
                        if (sn.isNotEmpty()) res["screenName"] = sn
                        if (nm.isNotEmpty()) res["name"] = nm
                        val av = js(ur.optJSONObject("avatar"), "image_url")
                            .ifEmpty { js(legacy, "profile_image_url_https") }
                        if (av.isNotEmpty()) res["avatarUrl"] = av
                        Log.i(TAG, "session: Viewer user rest_id=$rid screen_name=$sn")
                    } else {
                        Log.i(TAG, "session: Viewer 200 but no user_results; body=${r.body.take(160)}")
                    }
                } else if (r.code == 401 || r.code == 403) {
                    res["loggedIn"] = false
                    res["note"] = "登录已失效（HTTP ${r.code}），请重新登录"
                    return res
                } else if (r.code == 404) {
                    invalidateQueryId(ctx, "Viewer")
                }
            }
        } catch (e: Exception) {
            Log.i(TAG, "session: Viewer failed ${e.message}")
        }

        // 2) 备用：旧 v1.1 verify_credentials（若仍可用）
        if ((res["screenName"] as String).isEmpty()) {
            try {
                val r2 = request(ctx, "https://x.com/i/api/1.1/account/verify_credentials.json?include_entities=false&skip_status=true", apiHeaders(ck))
                Log.i(TAG, "session: verify_credentials HTTP ${r2.code}")
                if (r2.code == 200) {
                    val j2 = JSONObject(r2.body)
                    res["screenName"] = js(j2, "screen_name")
                    res["name"] = js(j2, "name")
                    if ((res["userId"] as String).isEmpty()) res["userId"] = js(j2, "id_str")
                    res["avatarUrl"] = js(j2, "profile_image_url_https")
                }
            } catch (_: Exception) { }
        }

        // 3) 头像兜底：用 screenName 调 fxtwitter 公开接口
        val sn = res["screenName"] as String
        if ((res["avatarUrl"] as String).isEmpty() && sn.isNotEmpty()) {
            try {
                val r3 = request(ctx, "https://api.fxtwitter.com/$sn", mapOf("User-Agent" to UA_DESKTOP, "Accept" to "application/json"))
                if (r3.code == 200) {
                    val u = JSONObject(r3.body).optJSONObject("user")
                    if (u != null) {
                        val av = js(u, "avatar_url")
                        val uid = js(u, "id")
                        val nm = js(u, "name")
                        if (av.isNotEmpty()) res["avatarUrl"] = av
                        if ((res["userId"] as String).isEmpty() && uid.isNotEmpty()) res["userId"] = uid
                        if ((res["name"] as String).isEmpty() && nm.isNotEmpty()) res["name"] = nm
                    }
                }
            } catch (_: Exception) { }
        }
        if ((res["screenName"] as String).isEmpty() && (res["userId"] as String).isNotEmpty()) {
            res["note"] = "已登录（昵称获取失败）"
            Log.i(TAG, "session: resolved userId=${res["userId"]} but screenName empty")
        }
        return res
    }

    private fun fetchUserId(ctx: Context, ck: Map<String, String>, screenName: String): String {
        for (attempt in 0 until 2) {
            val qid = resolveQueryId(ctx, "UserByScreenName", attempt > 0)
            if (qid.isEmpty()) return ""
            val vars = JSONObject().apply {
                put("screen_name", screenName)
                put("withSafetyModeUserFields", true)
            }
            val features = JSONObject().apply {
                put("hidden_profile", true)
                put("highlights_tweets_tab_ui_enabled", true)
                put("responsive_web_twitter_article_notes_tab_enabled", true)
                put("subscriptions_feature_can_gift_premium", true)
            }
            val url = "https://x.com/i/api/graphql/$qid/UserByScreenName?variables=${enc(vars.toString())}&features=${enc(features.toString())}"
            val r = try { request(ctx, url, apiHeaders(ck), 20000) } catch (_: Exception) { Resp(0, "") }
            if (r.code == 200) {
                val root = try { JSONObject(r.body) } catch (_: Exception) { null }
                val result = root?.optJSONObject("data")?.optJSONObject("user")?.optJSONObject("result")
                return js(result, "rest_id")
            } else if (r.code == 404) {
                invalidateQueryId(ctx, "UserByScreenName")
            } else {
                return ""
            }
        }
        return ""
    }

    fun timeline(ctx: Context, kind: String, cursor: String, count: Int): Map<String, Any?> {
        val result = HashMap<String, Any?>()
        result["ok"] = false
        result["items"] = emptyList<Map<String, Any?>>()
        result["nextCursor"] = ""
        result["error"] = ""
        result["needRelogin"] = false
        val ck = readCookies()
        val auth = ck["auth_token"] ?: ""
        if (auth.isEmpty()) {
            result["error"] = "尚未登录 X 账号"
            result["needRelogin"] = true
            return result
        }
        val ct0 = ck["ct0"] ?: ""
        if (ct0.isEmpty()) {
            result["error"] = "缺少会话校验信息(ct0)，请重新登录"
            result["needRelogin"] = true
            return result
        }
        val opName = if (kind == "likes") "Likes" else "Bookmarks"
        var userId = ""
        if (kind == "likes") {
            userId = userIdFromCookies(ck)
            if (userId.isEmpty()) {
                userId = try { (session(ctx)["userId"] as String) } catch (_: Exception) { "" }
            }
            if (userId.isEmpty()) {
                result["error"] = "无法获取当前账号 ID，暂时无法加载「喜欢」列表；可改用「书签」或重新登录后重试"
                Log.i(TAG, "timeline: likes missing userId")
                return result
            }
        }

        // 实测（2026-12）：Bookmarks 必需 withDownvotePerspective/withReactionsMetadata/withReactionsPerspective；
        // 缺任何一个都会 422 must be defined。先用完整参数集，遇到 422 时再按 path 自动补参数。
        val vars = JSONObject()
        if (kind == "likes") vars.put("userId", userId)
        vars.put("count", count)
        if (cursor.isNotEmpty()) vars.put("cursor", cursor)
        vars.put("includePromotedContent", false)
        vars.put("withClientEventToken", false)
        vars.put("withBirdwatchNotes", false)
        vars.put("withVoice", true)
        vars.put("withV2Timeline", true)
        vars.put("withDownvotePerspective", true)
        vars.put("withReactionsMetadata", true)
        vars.put("withReactionsPerspective", true)

        var lastErr = ""
        for (attempt in 0 until 3) {
            val qid = resolveQueryId(ctx, opName, attempt > 0)
            if (qid.isEmpty()) {
                lastErr = "未能获取 $opName 接口版本（queryId），请检查网络或代理后重试"
                break
            }
            val features = resolveFeatures(ctx, opName, attempt > 0)
            val url = "https://x.com/i/api/graphql/$qid/$opName?variables=${enc(vars.toString())}&features=${enc(features)}"
            val r: Resp = try {
                request(ctx, url, apiHeaders(ck), 25000)
            } catch (e: Exception) {
                lastErr = "网络请求失败：${e.message}"
                Log.i(TAG, "timeline: $opName network error ${e.message}")
                break
            }
            Log.i(TAG, "timeline: $opName attempt=$attempt HTTP ${r.code} varlen=${vars.toString().length} featlen=${features.length} bodylen=${r.body.length}")
            if (r.code == 200) {
                val parsed = parseTimeline(r.body)
                val perr = parsed["error"]?.toString() ?: ""
                if (perr.isNotEmpty()) {
                    Log.i(TAG, "timeline: $opName graphql error $perr")
                    if (perr.contains("verification", true) || perr.contains("challenge", true) || perr.contains("locked", true) || perr.contains("suspend", true)) {
                        result["needRelogin"] = true
                        result["error"] = "账号需要在网页端完成验证：$perr"
                    } else {
                        result["error"] = perr
                    }
                    return result
                }
                result["ok"] = true
                result["items"] = parsed["items"]
                result["nextCursor"] = parsed["nextCursor"]
                result["error"] = ""
                return result
            } else if (r.code == 422) {
                // GraphQL 校验失败：“must be defined”，把缺失变量按 path 补上再试
                val missing = missingVarFromError(r.body)
                Log.i(TAG, "timeline: $opName 422 missing=$missing body=${r.body.take(220)}")
                if (missing.isNotEmpty() && !vars.has(missing)) {
                    if (missing == "userId") {
                        vars.put("userId", userId.ifEmpty { try { (session(ctx)["userId"] as String) } catch (_: Exception) { "" } })
                    } else {
                        vars.put(missing, true)
                    }
                    lastErr = "接口参数缺失（HTTP 422），已自动补全参数 "$missing 并重试"
                    continue
                }
                result["error"] = "接口参数被拒绝（HTTP 422）：${graphqlErrMessage(r.body)}"
                return result
            } else if (r.code == 404) {
                invalidateQueryId(ctx, opName)
                lastErr = "接口版本已更新（HTTP 404），已自动重新获取并重试"
                continue
            } else if (r.code == 400) {
                try { prefs(ctx).edit().remove("x_feat_$opName").apply() } catch (_: Exception) { }
                invalidateQueryId(ctx, opName)
                lastErr = "接口参数不被接受（HTTP 400）：${graphqlErrMessage(r.body)}"
                continue
            } else if (r.code == 401) {
                result["needRelogin"] = true
                result["error"] = "登录已过期（HTTP 401），请重新登录"
                return result
            } else if (r.code == 403) {
                result["needRelogin"] = true
                result["error"] = "登录校验失败或无权限（HTTP 403）：账号可能需要验证，请在网页登录页完成验证后再试"
                return result
            } else if (r.code == 429) {
                result["error"] = "请求过于频繁（HTTP 429），请稍后再试"
                return result
            } else {
                val msg = graphqlErrMessage(r.body)
                Log.i(TAG, "timeline: $opName HTTP ${r.code} msg=$msg body=${r.body.take(220)}")
                if (msg.contains("verification", true) || msg.contains("challenge", true) || msg.contains("locked", true)) {
                    result["needRelogin"] = true
                    result["error"] = "账号需要在网页端完成验证：$msg"
                } else {
                    result["error"] = "请求失败（HTTP ${r.code}）${if (msg.isNotEmpty()) "：$msg" else ""}"
                }
                return result
            }
        }
        result["error"] = if (lastErr.isNotEmpty()) lastErr else "加载失败"
        return result
    }

    private fun graphqlErrMessage(body: String): String {
        return try {
            val e0 = JSONObject(body).optJSONArray("errors")?.optJSONObject(0)
            if (e0 == null) "" else js(e0, "message")
        } catch (_: Exception) { "" }
    }

    /** 从 {"errors":[{...,"path":["variable","withXXX"]}]} 抽出缺失的变量名 */
    private fun missingVarFromError(body: String): String {
        return try {
            val e0 = JSONObject(body).optJSONArray("errors")?.optJSONObject(0) ?: return ""
            val path = e0.optJSONArray("path") ?: return ""
            if (path.length() >= 2 && path.optString(0) == "variable") path.optString(1) else ""
        } catch (_: Exception) { "" }
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun invalidateQueryId(ctx: Context, op: String) {
        try {
            prefs(ctx).edit().remove("x_qid_$op").remove("x_qid_${op}_ts").apply()
        } catch (_: Exception) { }
    }

    private fun resolveQueryId(ctx: Context, op: String, force: Boolean): String {
        val p = prefs(ctx)
        if (!force) {
            val cached = p.getString("x_qid_$op", "") ?: ""
            val ts = p.getLong("x_qid_${op}_ts", 0L)
            if (cached.isNotEmpty() && System.currentTimeMillis() - ts < 6L * 3600L * 1000L) return cached
        }
        val found = scrapeOp(ctx, op)
        val resolved = if (found.qid.isNotEmpty()) found.qid else (FALLBACK_QID[op] ?: "")
        if (resolved.isNotEmpty()) {
            p.edit()
                .putString("x_qid_$op", resolved)
                .putLong("x_qid_${op}_ts", System.currentTimeMillis())
                .apply()
            return resolved
        }
        if (force) return ""
        return p.getString("x_qid_$op", "") ?: ""
    }

    private fun defaultFeaturesFor(op: String): String {
        return if (op == "Viewer") VIEWER_FEATURES else TIMELINE_FEATURES
    }

    private fun resolveFeatures(ctx: Context, op: String, forceDefault: Boolean = false): String {
        if (forceDefault) return defaultFeaturesFor(op)
        val cached = prefs(ctx).getString("x_feat_$op", "") ?: ""
        if (cached.isNotEmpty()) {
            // 只接受含关键开关的 features（抓 JS 失败时可能抽到不完整对象）
            try {
                val o = JSONObject(cached)
                if (op != "Viewer" && o.length() > 0 && o.has("graphql_timeline_v2_bookmark_timeline")) return cached
                if (op == "Viewer" && o.length() >= 5) return cached
            } catch (_: Exception) { }
        }
        return defaultFeaturesFor(op)
    }

    private fun scrapeOp(ctx: Context, op: String): Scrape {
        var html = ""
        try {
            val home = request(ctx, "https://x.com/", mapOf("User-Agent" to UA_DESKTOP, "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8", "Accept-Language" to "en-US,en;q=0.9"), 20000)
            if (home.code in 200..299) html = home.body
        } catch (_: Exception) { }
        if (html.isEmpty()) return Scrape("", "")
        val urls = LinkedHashSet<String>()
        val rx = Regex("https://abs\\.twimg\\.com/responsive-web/client-web[^\\\"'\\\\<> ]+\\.js")
        for (m in rx.findAll(html)) urls.add(m.value)
        if (urls.isEmpty()) {
            val rx2 = Regex("/responsive-web/client-web[^\\\"'\\\\<> ]+\\.js")
            for (m in rx2.findAll(html)) urls.add("https://abs.twimg.com" + m.value)
        }
        val sorted = urls.sortedByDescending {
            if (it.contains("/main.")) 2 else if (it.contains("/shared")) 1 else 0
        }
        val deadline = System.currentTimeMillis() + 45000L
        var tried = 0
        for (u in sorted) {
            if (tried >= 16 || System.currentTimeMillis() > deadline) break
            tried++
            val jsBody = try {
                val r = request(ctx, u, mapOf("User-Agent" to UA_DESKTOP, "Accept" to "*/*"), 25000)
                if (r.code in 200..299) r.body else ""
            } catch (_: Exception) { "" }
            if (jsBody.isEmpty()) continue
            val found = findOp(jsBody, op)
            if (found.qid.isNotEmpty()) return found
        }
        return Scrape("", "")
    }

    private fun findOp(jsBody: String, op: String): Scrape {
        val needles = listOf(
            "operationName:\"$op\"",
            "\"operationName\":\"$op\"",
            "operationName:\\\"$op\\\""
        )
        val qidRx = Regex("queryId\\s*[:=]\\s*\"([A-Za-z0-9_-]{10,40})\"")
        val qidRx2 = Regex("\"queryId\"\\s*:\\s*\"([A-Za-z0-9_-]{10,40})\"")
        for (needle in needles) {
            var from = 0
            var guard = 0
            while (guard < 50) {
                guard++
                val idx = jsBody.indexOf(needle, from)
                if (idx < 0) break
                from = idx + needle.length
                val start = (idx - 900).coerceAtLeast(0)
                val end = (idx + 1800).coerceAtMost(jsBody.length)
                val window = jsBody.substring(start, end)
                val matches = ArrayList<MatchResult>()
                matches.addAll(qidRx.findAll(window).toList())
                matches.addAll(qidRx2.findAll(window).toList())
                if (matches.isEmpty()) continue
                val center = idx - start
                val best = matches.minByOrNull { kotlin.math.abs(it.range.first - center) }
                val qid = best?.groupValues?.get(1) ?: ""
                if (qid.isNotEmpty()) {
                    return Scrape(qid, extractFeatures(window))
                }
            }
        }
        return Scrape("", "")
    }

    private fun findArrayBody(window: String, key: String): String {
        val markers = listOf("$key:[", "\"$key\":[", "$key: [")
        for (mk in markers) {
            val i = window.indexOf(mk)
            if (i >= 0) {
                val start = i + mk.length
                val end = window.indexOf(']', start)
                if (end > start) return window.substring(start, end)
            }
        }
        return ""
    }

    private fun extractFeatures(window: String): String {
        val features = JSONObject()
        val nameRx = Regex("\"([a-zA-Z0-9_]+)\"")
        for (key in listOf("featureSwitches", "enabledFeatures")) {
            val arr = findArrayBody(window, key)
            if (arr.isNotEmpty()) {
                for (m in nameRx.findAll(arr)) features.put(m.groupValues[1], true)
            }
        }
        val def = JSONObject(DEFAULT_FEATURES)
        val keys = def.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (!features.has(k)) features.put(k, def.optBoolean(k, true))
        }
        if (features.length() == 0) return DEFAULT_FEATURES
        features.put("graphql_timeline_v2_bookmark_timeline", true)
        return features.toString()
    }

    private fun parseTimeline(body: String): Map<String, Any?> {
        val out = HashMap<String, Any?>()
        val items = ArrayList<Map<String, Any?>>()
        var nextCursor = ""
        out["items"] = items
        out["nextCursor"] = ""
        out["error"] = ""
        val root = try { JSONObject(body) } catch (e: Exception) {
            out["error"] = "响应解析失败"
            return out
        }
        val errs = root.optJSONArray("errors")
        if (errs != null && errs.length() > 0) {
            val e0 = errs.optJSONObject(0)
            out["error"] = if (e0 != null) js(e0, "message").ifEmpty { "接口返回错误" } else "接口返回错误"
            return out
        }
        val data = root.optJSONObject("data")
        if (data == null) {
            out["error"] = "接口未返回数据"
            return out
        }
        val instructions = ArrayList<JSONObject>()
        collectInstructions(data, instructions, 0)
        for (ins in instructions) {
            val entries = ins.optJSONArray("entries") ?: ins.optJSONArray("items") ?: continue
            for (i in 0 until entries.length()) {
                val entry = entries.optJSONObject(i) ?: continue
                val entryId = js(entry, "entryId")
                val content = entry.optJSONObject("content")
                if (entryId.startsWith("cursor-bottom") || entryId.contains("cursor-showmore")) {
                    val v = js(content, "value")
                    if (v.isNotEmpty()) nextCursor = v
                    continue
                }
                if (entryId.startsWith("cursor-top")) continue
                for (c in candidateContents(content)) {
                    val tweet = findTweet(c)
                    if (tweet != null) items.addAll(mediaOfTweet(tweet))
                }
                // TimelineTimelineModule: content.items[].item.itemContent
                val modItems = content?.optJSONArray("items")
                if (modItems != null) {
                    for (mi in 0 until modItems.length()) {
                        val mo = modItems.optJSONObject(mi) ?: continue
                        val item = mo.optJSONObject("item") ?: continue
                        for (c in candidateContents(item.optJSONObject("itemContent"))) {
                            val tweet = findTweet(c)
                            if (tweet != null) items.addAll(mediaOfTweet(tweet))
                        }
                    }
                }
            }
        }
        out["nextCursor"] = nextCursor
        return out
    }

    private fun collectInstructions(obj: Any?, out: MutableList<JSONObject>, depth: Int) {
        if (depth > 8 || obj == null) return
        if (obj is JSONObject) {
            val ins = obj.optJSONArray("instructions")
            if (ins != null) {
                for (i in 0 until ins.length()) {
                    val o = ins.optJSONObject(i)
                    if (o != null) out.add(o)
                }
            }
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k == "instructions") continue
                val v = obj.opt(k)
                if (v is JSONObject || v is org.json.JSONArray) collectInstructions(v, out, depth + 1)
            }
        } else if (obj is org.json.JSONArray) {
            for (i in 0 until obj.length()) {
                val v = obj.opt(i)
                if (v is JSONObject || v is org.json.JSONArray) collectInstructions(v, out, depth + 1)
            }
        }
    }

    private fun candidateContents(content: JSONObject?): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        if (content == null) return out
        out.add(content)
        val ic = content.optJSONObject("itemContent")
        if (ic != null) {
            out.add(ic)
            val innerIc = ic.optJSONObject("itemContent")
            if (innerIc != null) out.add(innerIc)
        }
        return out
    }

    private fun findTweet(content: JSONObject?): JSONObject? {
        if (content == null) return null
        val tr = content.optJSONObject("tweet_results") ?: return null
        val result = tr.optJSONObject("result") ?: return null
        var tweet = result
        if (js(result, "__typename") == "TweetWithVisibilityResults") {
            val inner = result.optJSONObject("tweet")
            if (inner != null) tweet = inner
        }
        if (tweet.optJSONObject("legacy") == null) {
            val inner2 = tweet.optJSONObject("tweet")
            if (inner2 != null && inner2.optJSONObject("legacy") != null) tweet = inner2
        }
        if (tweet.optJSONObject("legacy") == null) return null
        return tweet
    }

    private fun mediaOfTweet(tweet: JSONObject): List<Map<String, Any?>> {
        val list = ArrayList<Map<String, Any?>>()
        val legacy = tweet.optJSONObject("legacy") ?: return list
        var text = js(legacy, "full_text")
        val note = tweet.optJSONObject("note_tweet")?.optJSONObject("note_tweet_results")?.optJSONObject("result")
        val noteText = js(note, "text")
        if (noteText.isNotEmpty() && noteText.length > text.length) text = noteText
        text = text.trim()
        if (text.length > 400) text = text.substring(0, 400) + "…"
        var sn = ""
        try {
            sn = js(tweet.optJSONObject("core")?.optJSONObject("user_results")?.optJSONObject("result")?.optJSONObject("legacy"), "screen_name")
        } catch (_: Exception) { }
        if (sn.isEmpty()) {
            try { sn = js(legacy.optJSONObject("user"), "screen_name") } catch (_: Exception) { }
        }
        val tid = js(tweet, "rest_id")
        val entities = legacy.optJSONObject("extended_entities") ?: legacy.optJSONObject("entities")
        val media = entities?.optJSONArray("media") ?: return list
        for (i in 0 until media.length()) {
            val m = media.optJSONObject(i) ?: continue
            val mtype = js(m, "type").ifEmpty { "photo" }
            val mediaUrl = js(m, "media_url_https")
            val item = HashMap<String, Any?>()
            item["title"] = if (text.isNotEmpty()) text else if (sn.isNotEmpty()) "@$sn" else "X 媒体"
            item["id"] = tid
            item["author"] = sn
            item["pageUrl"] = if (sn.isNotEmpty() && tid.isNotEmpty()) "https://x.com/$sn/status/$tid" else ""
            item["mediaKey"] = js(m, "media_key")
            if (mtype == "video" || mtype == "animated_gif") {
                val variants = m.optJSONObject("video_info")?.optJSONArray("variants")
                var best = ""
                var bestRate = -1
                if (variants != null) {
                    for (j in 0 until variants.length()) {
                        val v = variants.optJSONObject(j) ?: continue
                        val ct = js(v, "content_type")
                        val u = js(v, "url")
                        if (!ct.contains("mp4") || u.isEmpty()) continue
                        val rate = v.optInt("bitrate", 0)
                        if (rate > bestRate) {
                            bestRate = rate
                            best = u
                        }
                    }
                }
                if (best.isEmpty()) continue
                item["url"] = best
                item["type"] = "video"
                item["thumb"] = if (mediaUrl.isNotEmpty()) "$mediaUrl?name=small" else ""
                list.add(item)
            } else if (mtype == "photo") {
                if (mediaUrl.isEmpty()) continue
                item["url"] = "$mediaUrl?name=large"
                item["type"] = "image"
                item["thumb"] = "$mediaUrl?name=small"
                list.add(item)
            }
        }
        return list
    }
}

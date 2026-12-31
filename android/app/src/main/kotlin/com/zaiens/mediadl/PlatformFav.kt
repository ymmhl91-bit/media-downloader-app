package com.zaiens.mediadl

import android.content.Context
import android.webkit.CookieManager
import org.json.JSONArray
import org.json.JSONObject

/**
 * 平台登录态与收藏列表（优先 Bilibili；其他平台保留登录/会话检测）。
 * Cookie 存于系统 WebView CookieManager（持久化，覆盖安装不丢）。
 */
object PlatformFav {
    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    fun loginUrl(platform: String): String = when (platform) {
        "bilibili" -> "https://passport.bilibili.com/login"
        "douyin" -> "https://www.douyin.com/user/self"
        "tiktok" -> "https://www.tiktok.com/login"
        else -> "https://www.bilibili.com"
    }

    fun cookieSites(platform: String): List<String> = when (platform) {
        "bilibili" -> listOf("https://bilibili.com", "https://www.bilibili.com", "https://api.bilibili.com", "https://passport.bilibili.com")
        "douyin" -> listOf("https://www.douyin.com", "https://www.iesdouyin.com")
        "tiktok" -> listOf("https://www.tiktok.com")
        else -> emptyList()
    }

    private fun cookieMap(ctx: Context, platform: String): Map<String, String> {
        val h = PlatformResolver.cookieHeader(ctx, cookieSites(platform))
        val out = LinkedHashMap<String, String>()
        for (part in h.split(";")) {
            val kv = part.trim()
            val i = kv.indexOf('=')
            if (i > 0) out[kv.substring(0, i).trim()] = kv.substring(i + 1).trim()
        }
        return out
    }

    private fun header(ctx: Context, platform: String): Map<String, String> {
        val h = LinkedHashMap<String, String>()
        h["User-Agent"] = UA
        h["Referer"] = if (platform == "bilibili") "https://www.bilibili.com/" else "https://www.douyin.com/"
        val ck = cookieMap(ctx, platform)
        if (ck.isNotEmpty()) h["Cookie"] = ck.entries.joinToString("; ") { "${it.key}=${it.value}" }
        return h
    }

    fun session(ctx: Context, platform: String): Map<String, Any?> {
        return when (platform) {
            "bilibili" -> biliSession(ctx)
            "douyin" -> douyinSession(ctx)
            "tiktok" -> tiktokSession(ctx)
            else -> mapOf("loggedIn" to false, "platform" to platform, "note" to "该平台暂不支持登录态检测")
        }
    }

    private fun biliSession(ctx: Context): Map<String, Any?> {
        return try {
            val r = PlatformResolver.fetch(ctx, "https://api.bilibili.com/x/web-interface/nav", header(ctx, "bilibili"))
            val j = JSONObject(r.body)
            val d = j.optJSONObject("data") ?: JSONObject()
            val isLogin = j.optInt("code") == 0 && d.optBoolean("isLogin", false)
            if (!isLogin) return mapOf("platform" to "bilibili", "loggedIn" to false, "note" to "未登录 B 站，请在下方完成登录后重试")
            mapOf(
                "platform" to "bilibili",
                "loggedIn" to true,
                "uid" to d.optString("mid"),
                "name" to d.optString("uname"),
                "avatarUrl" to d.optString("face"),
                "level" to d.optInt("level", 0),
                "note" to "已登录 B 站"
            )
        } catch (e: Exception) {
            mapOf("platform" to "bilibili", "loggedIn" to false, "note" to "B站登录态检查失败：${e.message}")
        }
    }

    private fun rawCookie(site: String): String {
        return try {
            val latch = java.util.concurrent.CountDownLatch(1)
            val holder = ArrayList<String>()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                try {
                    val c = CookieManager.getInstance().getCookie(site) ?: ""
                    if (c.isNotEmpty()) holder.add(c)
                } catch (_: Exception) { }
                latch.countDown()
            }
            latch.await(2, java.util.concurrent.TimeUnit.SECONDS)
            if (holder.isEmpty()) "" else holder[0]
        } catch (_: Exception) { "" }
    }

    private fun douyinSession(ctx: Context): Map<String, Any?> {
        val ck = LinkedHashMap<String, String>()
        ck.putAll(cookieMap(ctx, "douyin"))
        // 兑底：直接读 .douyin.com 根域 Cookie（桌面站登录后 sessionid/sessionid_ss 常挂根域）
        if (!ck.containsKey("sessionid") && !ck.containsKey("sessionid_ss")) {
            for (site in listOf("https://www.douyin.com/", "https://www.douyin.com/user/self")) {
                val raw = rawCookie(site)
                for (part in raw.split(";")) {
                    val kv = part.trim()
                    val i = kv.indexOf('=')
                    if (i > 0) {
                        val k = kv.substring(0, i).trim()
                        if (k.isNotEmpty() && !ck.containsKey(k)) ck[k] = kv.substring(i + 1).trim()
                    }
                }
            }
        }
        val has = ck.containsKey("sessionid") || ck.containsKey("sessionid_ss")
        return mapOf("platform" to "douyin", "loggedIn" to has, "note" to if (has) "已登录抖音（网页会话）" else "未登录抖音")
    }

    private fun tiktokSession(ctx: Context): Map<String, Any?> {
        val ck = cookieMap(ctx, "tiktok")
        val has = ck.containsKey("sessionid") || ck.containsKey("sid_tt")
        return mapOf("platform" to "tiktok", "loggedIn" to has, "note" to if (has) "已登录 TikTok（网页会话）" else "未登录 TikTok")
    }

    /** kind: fav | toview | folders */
    fun favList(ctx: Context, platform: String, kind: String, folderId: String, page: Int): Map<String, Any?> {
        return when (platform) {
            "bilibili" -> biliFavList(ctx, kind, folderId, page)
            else -> mapOf("items" to emptyList<Any>(), "hasMore" to false, "note" to "暂仅支持 B 站收藏夹与稍后再看")
        }
    }

    private fun biliFavList(ctx: Context, kind: String, folderId: String, page: Int): Map<String, Any?> {
        try {
            val sess = biliSession(ctx)
            if (sess["loggedIn"] != true) {
                return mapOf("items" to emptyList<Any>(), "hasMore" to false, "loggedIn" to false, "note" to "请先登录 B 站")
            }
            val h = header(ctx, "bilibili")
            if (kind == "folders") {
                val mid = sess["uid"].toString()
                val r = PlatformResolver.fetch(ctx, "https://api.bilibili.com/x/v3/fav/folder/created/list-all?up_mid=$mid", h)
                val j = JSONObject(r.body)
                val list = j.optJSONObject("data")?.optJSONArray("list") ?: JSONArray()
                val out = ArrayList<Map<String, Any?>>()
                for (i in 0 until list.length()) {
                    val f = list.getJSONObject(i)
                    out.add(mapOf(
                        "id" to f.optString("id"),
                        "title" to f.optString("title"),
                        "count" to f.optInt("media_count", 0),
                        "cover" to f.optString("cover")
                    ))
                }
                return mapOf("folders" to out, "loggedIn" to true)
            }
            val items = ArrayList<Map<String, Any?>>()
            var hasMore = false
            if (kind == "toview") {
                val r = PlatformResolver.fetch(ctx, "https://api.bilibili.com/x/v2/history/toview/web", h)
                val j = JSONObject(r.body)
                val list = j.optJSONObject("data")?.optJSONArray("list") ?: JSONArray()
                for (i in 0 until list.length()) {
                    val m = list.getJSONObject(i)
                    items.add(mapOf(
                        "id" to m.optString("bvid"),
                        "kind" to "video",
                        "cover" to m.optString("pic"),
                        "title" to m.optString("title"),
                        "author" to (m.optJSONObject("owner")?.optString("name") ?: ""),
                        "duration" to m.optInt("duration", 0) * 1000,
                        "pageUrl" to "https://www.bilibili.com/video/${m.optString("bvid")}"
                    ))
                }
            } else {
                val fid = folderId.ifEmpty { "0" }
                val pn = page.coerceAtLeast(1)
                val r = PlatformResolver.fetch(ctx, "https://api.bilibili.com/x/v3/fav/resource/list?media_id=$fid&pn=$pn&ps=20&platform=web", h)
                val j = JSONObject(r.body)
                val d = j.optJSONObject("data") ?: JSONObject()
                hasMore = d.optBoolean("has_more", false)
                val medias = d.optJSONArray("medias") ?: JSONArray()
                for (i in 0 until medias.length()) {
                    val m = medias.getJSONObject(i)
                    val bvid = m.optString("bvid")
                    if (bvid.isEmpty()) continue
                    val cover = m.optString("cover").let { if (it.startsWith("http://")) it.replace("http://", "https://") else it }
                    items.add(mapOf(
                        "id" to bvid,
                        "kind" to "video",
                        "cover" to cover,
                        "title" to m.optString("title"),
                        "author" to (m.optJSONObject("upper")?.optString("name") ?: ""),
                        "duration" to m.optInt("duration", 0) * 1000,
                        "pageUrl" to "https://www.bilibili.com/video/$bvid"
                    ))
                }
            }
            return mapOf("items" to items, "hasMore" to hasMore, "loggedIn" to true, "page" to page)
        } catch (e: Exception) {
            return mapOf("items" to emptyList<Any>(), "hasMore" to false, "note" to "B站收藏拉取失败：${e.message}")
        }
    }

    fun logout(ctx: Context, platform: String) {
        try {
            val cm = CookieManager.getInstance()
            for (site in cookieSites(platform)) {
                val raw = cm.getCookie(site) ?: continue
                for (part in raw.split(";")) {
                    val k = part.trim().substringBefore('=')
                    if (k.isNotEmpty()) cm.setCookie(site, "$k=; Max-Age=0; path=/")
                }
            }
            cm.flush()
        } catch (_: Exception) { }
    }
}

package com.zaiens.mediadl

import android.content.Context
import android.webkit.CookieManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 多平台视频解析（抖音/TikTok/Bilibili/YouTube/Vimeo 直链；抽象成统一返回结构）。
 * 只做公开内容解析与直链提取，不接触账号密码。网络统一走 XWeb.proxyOf 的代理配置。
 */
object PlatformResolver {
    const val UA_DESKTOP = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    const val UA_IOS = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
    private const val UA_ANDROID_YT = "com.google.android.youtube/19.29.37 (Linux; U; Android 11) gzip"

    class Resp(val code: Int, val body: String)

    fun readAll(input: InputStream): ByteArray {
        val bo = ByteArrayOutputStream()
        val buf = ByteArray(65536)
        var n: Int
        while (input.read(buf).also { n = it } > 0) bo.write(buf, 0, n)
        try { input.close() } catch (_: Exception) { }
        return bo.toByteArray()
    }

    fun fetch(ctx: Context, urlStr: String, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 20000, postBody: String? = null, follow: Boolean = true): Resp {
        var conn: HttpURLConnection? = null
        try {
            val p: Proxy? = XWeb.proxyOf(ctx)
            val c = if (p != null) URL(urlStr).openConnection(p) else URL(urlStr).openConnection()
            val hc = c as HttpURLConnection
            conn = hc
            hc.connectTimeout = 15000
            hc.readTimeout = timeoutMs
            hc.instanceFollowRedirects = follow
            for ((k, v) in headers) {
                try { hc.setRequestProperty(k, v) } catch (_: Exception) { }
            }
            if (postBody != null) {
                hc.requestMethod = "POST"
                hc.doOutput = true
                hc.setRequestProperty("Content-Type", "application/json")
                hc.outputStream.use { it.write(postBody.toByteArray(Charsets.UTF_8)) }
            }
            val code = hc.responseCode
            val st: InputStream? = if (code in 200..299) hc.inputStream else hc.errorStream
            val body = if (st != null) String(readAll(st), Charsets.UTF_8) else ""
            return Resp(code, body)
        } finally {
            try { conn?.disconnect() } catch (_: Exception) { }
        }
    }

    fun cookieHeader(ctx: Context, sites: List<String>): String {
        val out = LinkedHashMap<String, String>()
        try {
            val latch = CountDownLatch(1)
            val holder = ArrayList<String>()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                try {
                    val cm = CookieManager.getInstance()
                    for (s in sites) {
                        val c = cm.getCookie(s) ?: ""
                        if (c.isNotEmpty()) holder.add(c)
                    }
                } catch (_: Exception) { }
                latch.countDown()
            }
            latch.await(3, TimeUnit.SECONDS)
            for (raw in holder) {
                for (part in raw.split(";")) {
                    val kv = part.trim()
                    val i = kv.indexOf('=')
                    if (i > 0) {
                        val k = kv.substring(0, i).trim()
                        if (k.isNotEmpty() && !out.containsKey(k)) out[k] = kv.substring(i + 1).trim()
                    }
                }
            }
        } catch (_: Exception) { }
        return out.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun redirectUrl(ctx: Context, urlStr: String, headers: Map<String, String>): String {
        var cur = urlStr
        for (i in 0 until 5) {
            try {
                val p = XWeb.proxyOf(ctx)
                val c = if (p != null) URL(cur).openConnection(p) else URL(cur).openConnection()
                val hc = c as HttpURLConnection
                hc.instanceFollowRedirects = false
                hc.connectTimeout = 12000
                hc.readTimeout = 12000
                for ((k, v) in headers) { try { hc.setRequestProperty(k, v) } catch (_: Exception) { } }
                val code = hc.responseCode
                val loc = hc.getHeaderField("Location")
                hc.disconnect()
                if (code in 300..399 && !loc.isNullOrEmpty()) {
                    cur = if (loc.startsWith("http")) loc else URL(URL(cur), loc).toString()
                } else break
            } catch (_: Exception) { break }
        }
        return cur
    }

    private fun num(v: Any?): Double = when (v) {
        null -> 0.0
        is Number -> v.toDouble()
        is String -> v.toString().toDoubleOrNull() ?: 0.0
        else -> 0.0
    }

    private fun fixUrl(u: String?): String {
        if (u == null) return ""
        return u.replace("\\u0026", "&").replace("\\/", "/")
    }

    // ---------- Bilibili ----------
    fun resolveBili(ctx: Context, url: String, qn: Int = 0): Map<String, Any?> {
        val bvid = Regex("(BV[0-9A-Za-z]{10})").find(url)?.groupValues?.get(1)
        val av = Regex("/av(\\d+)").find(url)?.groupValues?.get(1)
        val apiHeaders = mapOf(
            "User-Agent" to UA_DESKTOP,
            "Referer" to "https://www.bilibili.com"
        )
        val viewUrl = when {
            bvid != null -> "https://api.bilibili.com/x/web-interface/view?bvid=$bvid"
            av != null -> "https://api.bilibili.com/x/web-interface/view?aid=$av"
            else -> throw Exception("无法识别 B 站视频号（BV/av）")
        }
        val vr = fetch(ctx, viewUrl, apiHeaders)
        if (vr.code != 200) throw Exception("B站接口 HTTP ${vr.code}")
        val vj = JSONObject(vr.body)
        if (vj.optInt("code", -1) != 0) throw Exception("B站解析失败：${vj.optString("message")}")
        val d = vj.getJSONObject("data")
        val realBvid = d.optString("bvid")
        val cid = d.optLong("cid")
        val title = d.optString("title")
        val pic = d.optString("pic").let { if (it.startsWith("http://")) it.replace("http://", "https://") else it }
        val desc = d.optString("desc")
        val dur = d.optInt("duration")
        val owner = d.optJSONObject("owner")?.optString("name") ?: ""
        val ck = cookieHeader(ctx, listOf("https://bilibili.com", "https://www.bilibili.com", "https://api.bilibili.com"))
        val headers = LinkedHashMap<String, String>(apiHeaders)
        if (ck.isNotEmpty()) headers["Cookie"] = ck
        val cookieQn = if (ck.contains("SESSDATA")) 80 else 64
        val targetQn = if (qn > 0) qn else cookieQn
        val playUrl = "https://api.bilibili.com/x/player/playurl?bvid=$realBvid&cid=$cid&qn=$targetQn&fnval=1&platform=html5&high_quality=1"
        val pr = fetch(ctx, playUrl, headers)
        val pj = JSONObject(pr.body)
        if (pj.optInt("code", -1) != 0) throw Exception("B站 playurl 失败：${pj.optString("message")}")
        val pd = pj.getJSONObject("data")
        val durl = pd.optJSONArray("durl")
        val streamHeaders = mapOf("Referer" to "https://www.bilibili.com", "User-Agent" to UA_DESKTOP)
        val streams = JSONArray()
        if (durl != null && durl.length() > 0) {
            val item = durl.getJSONObject(0)
            val first = item.optString("url")
            val size = item.optLong("size")
            val actualQn = pd.optInt("quality")
            val descs = pd.optJSONArray("accept_description")
            val qns = pd.optJSONArray("accept_quality")
            if (durl.length() > 1) {
                // 分段视频：按顺序逐段拼接下载，后端负责串联
                val segs = JSONArray()
                for (i in 0 until durl.length()) {
                    val dj = durl.getJSONObject(i)
                    segs.put(JSONObject().put("url", dj.optString("url")).put("size", dj.optLong("size")))
                }
                streams.put(JSONObject()
                    .put("label", labelOfQn(actualQn))
                    .put("url", first)
                    .put("segments", segs)
                    .put("size", size)
                    .put("headers", JSONObject(streamHeaders))
                    .put("qn", actualQn))
            } else {
                streams.put(JSONObject()
                    .put("label", labelOfQn(actualQn))
                    .put("url", first)
                    .put("size", size)
                    .put("headers", JSONObject(streamHeaders))
                    .put("qn", actualQn))
            }
            if (qns != null && descs != null) {
                for (i in 0 until minOf(qns.length(), descs.length())) {
                    val q = qns.optInt(i)
                    if (q == actualQn) continue
                    streams.put(JSONObject()
                        .put("label", descs.optString(i))
                        .put("url", first)
                        .put("size", size)
                        .put("headers", JSONObject(streamHeaders))
                        .put("qn", q)
                        .put("needsReResolve", true))
                }
            }
        }
        val out = JSONObject()
        out.put("platform", "bilibili")
        out.put("title", title)
        out.put("author", owner)
        out.put("cover", pic)
        out.put("duration", dur * 1000)
        out.put("desc", desc)
        out.put("pageUrl", "https://www.bilibili.com/video/$realBvid")
        out.put("streams", streams)
        val qArr = pd.optJSONArray("accept_quality")
        val qList = JSONArray()
        if (qArr != null) {
            val ds = pd.optJSONArray("accept_description")
            for (i in 0 until qArr.length()) {
                val qv = qArr.optInt(i)
                qList.put(JSONObject().put("qn", qv).put("label", ds?.optString(i) ?: labelOfQn(qv)))
            }
        }
        out.put("qualityOptions", qList)
        out.put("isDash", false)
        out.put("note", if (ck.contains("SESSDATA")) "已登录 B 站，可使用较高清晰度" else "未登录仅提供 720P/360P 的 mp4 混合流（1080P 需登录）")
        return mapFromJson(out)
    }

    private fun labelOfQn(qn: Int): String = when (qn) {
        112 -> "1080P+" ; 80 -> "1080P" ; 64 -> "720P" ; 32 -> "480P" ; 16 -> "360P" ; 6 -> "240P" ; else -> "Q$qn"
    }

    // ---------- 抖音 ----------
    fun resolveDouyin(ctx: Context, url: String): Map<String, Any?> {
        var full = url
        if (url.contains("v.douyin.com") || url.contains("iesdouyin.com/share/")) {
            full = redirectUrl(ctx, url, mapOf("User-Agent" to UA_IOS))
        }
        val id = Regex("/(?:video|note)/(\\d{15,})").find(full)?.groupValues?.get(1)
            ?: Regex("modal_id=(\\d{15,})").find(full)?.groupValues?.get(1)
            ?: Regex("(\\d{19})").find(full)?.groupValues?.get(1)
            ?: throw Exception("无法从链接提取抖音视频 ID")
        val shareUrl = "https://www.iesdouyin.com/share/video/$id/"
        val rr = fetch(ctx, shareUrl, mapOf("User-Agent" to UA_IOS))
        if (rr.code != 200) throw Exception("抖音页面 HTTP ${rr.code}")
        val html = rr.body
        val idx = html.indexOf("window._ROUTER_DATA")
        if (idx < 0) throw Exception("抖音页面结构变化，未找到数据")
        val start = html.indexOf('{', idx)
        var depth = 0
        var end = -1
        for (k in start until html.length) {
            val ch = html[k]
            if (ch == '{') depth++
            else if (ch == '}') { depth--; if (depth == 0) { end = k + 1; break } }
        }
        if (end <= 0) throw Exception("抖音数据解析失败")
        val root = JSONObject(html.substring(start, end))
        val loader = root.optJSONObject("loaderData") ?: throw Exception("抖音数据为空")
        var vi: JSONObject? = null
        val keys = loader.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val o = loader.optJSONObject(k)
            if (o != null && o.has("videoInfoRes")) { vi = o.optJSONObject("videoInfoRes"); break }
        }
        if (vi == null) throw Exception("抖音视频数据缺失")
        val items = vi.optJSONArray("item_list")
        if (items == null || items.length() == 0) {
            val fl = vi.optJSONArray("filter_list")
            val reason = if (fl != null && fl.length() > 0) fl.getJSONObject(0).optString("notice", fl.getJSONObject(0).optString("filter_reason")) else ""
            throw Exception("抖音视频不可见：$reason")
        }
        val it = items.getJSONObject(0)
        val video = it.optJSONObject("video") ?: throw Exception("抖音无视频数据")
        val title = it.optString("desc")
        val author = it.optJSONObject("author")?.optString("nickname") ?: ""
        val durMs = video.optLong("duration", 0L)
        val cover = firstUrl(video.optJSONObject("cover") ?: video.optJSONObject("origin_cover"))
        val playAddr = video.optJSONObject("play_addr")
        val uri = playAddr?.optString("uri") ?: ""
        val streams = JSONArray()
        val playHd = "https://aweme.snssdk.com/aweme/v1/play/?video_id=$uri&ratio=1080p&line=0"
        val play720 = "https://aweme.snssdk.com/aweme/v1/play/?video_id=$uri&ratio=720p&line=0"
        if (uri.isNotEmpty()) {
            streams.put(JSONObject().put("label", "无水印 1080P").put("url", playHd).put("headers", JSONObject(mapOf("User-Agent" to UA_IOS))))
            streams.put(JSONObject().put("label", "无水印 720P").put("url", play720).put("headers", JSONObject(mapOf("User-Agent" to UA_IOS))))
        }
        val wm = firstUrl(playAddr)
        if (wm.isNotEmpty()) {
            streams.put(JSONObject().put("label", "原链（含水印）").put("url", wm).put("headers", JSONObject(mapOf("User-Agent" to UA_IOS))))
        }
        if (streams.length() == 0) throw Exception("抖音未解析到播放地址")
        val out = JSONObject()
        out.put("platform", "douyin")
        out.put("title", title.ifEmpty { "抖音视频 $id" })
        out.put("author", author)
        out.put("cover", cover)
        out.put("duration", durMs)
        out.put("pageUrl", "https://www.douyin.com/video/$id")
        out.put("streams", streams)
        out.put("note", "优先选无水印 1080P；若该清晰度不可用会自动尝试 720P")
        return mapFromJson(out)
    }

    private fun firstUrl(o: JSONObject?): String {
        if (o == null) return ""
        val arr = o.optJSONArray("url_list") ?: return ""
        for (i in 0 until arr.length()) {
            val u = arr.optString(i)
            if (u.isNotEmpty()) return u
        }
        return ""
    }

    // ---------- TikTok ----------
    fun resolveTikTok(ctx: Context, url: String): Map<String, Any?> {
        val full = if (url.contains("vt.tiktok.com") || url.contains("vm.tiktok.com")) {
            redirectUrl(ctx, url, mapOf("User-Agent" to UA_DESKTOP))
        } else url
        val id = Regex("/video/(\\d{10,})").find(full)?.groupValues?.get(1)
            ?: Regex("/(\\d{15,})").find(full)?.groupValues?.get(1)
        val api = "https://www.tikwm.com/api/?url=" + URLEncoder.encode(full, "UTF-8")
        val r = fetch(ctx, api, mapOf("User-Agent" to UA_DESKTOP))
        if (r.code != 200) throw Exception("TikTok 解析接口 HTTP ${r.code}")
        val j = JSONObject(r.body)
        if (j.optInt("code", -1) != 0) throw Exception("TikTok 解析失败：${j.optString("msg")}")
        val d = j.getJSONObject("data")
        val author = d.optJSONObject("author")?.optString("nickname") ?: ""
        val title = d.optString("title")
        val cover = d.optString("cover")
        val dur = (num(d.opt("duration")) * 1000).toLong()
        val streams = JSONArray()
        val hd = d.optString("hdplay")
        val play = d.optString("play")
        val wm = d.optString("wmplay")
        if (hd.isNotEmpty()) streams.put(JSONObject().put("label", "无水印 HD").put("url", hd))
        if (play.isNotEmpty()) streams.put(JSONObject().put("label", "无水印").put("url", play))
        if (wm.isNotEmpty()) streams.put(JSONObject().put("label", "带水印").put("url", wm))
        if (streams.length() == 0) throw Exception("TikTok 未解析到播放地址")
        val out = JSONObject()
        out.put("platform", "tiktok")
        out.put("title", title.ifEmpty { "TikTok $id" })
        out.put("author", author)
        out.put("cover", cover)
        out.put("duration", dur)
        out.put("pageUrl", full)
        out.put("streams", streams)
        out.put("note", "由公开解析接口 tikwm 解析无水印地址")
        return mapFromJson(out)
    }

    // ---------- YouTube ----------
    fun resolveYouTube(ctx: Context, url: String): Map<String, Any?> {
        val id = Regex("(?:v=|youtu\\.be/|/shorts/|/embed/|/live/)([A-Za-z0-9_-]{11})").find(url)?.groupValues?.get(1)
            ?: throw Exception("无法识别 YouTube 视频 ID")
        val clients = listOf(
            JSONObject().put("clientName", "ANDROID_VR").put("clientVersion", "1.60.19").put("androidSdkVersion", 32)
                .put("hl", "en").put("deviceMake", "Oculus").put("deviceModel", "Quest 3")
                .put("osName", "Android").put("osVersion", "12"),
            JSONObject().put("clientName", "WEB").put("clientVersion", "2.20241201.00.00").put("hl", "en")
        )
        var lastErr = ""
        for (client in clients) {
            try {
                val body = JSONObject()
                    .put("context", JSONObject().put("client", client))
                    .put("videoId", id)
                    .toString()
                val r = fetch(ctx,
                    "https://www.youtube.com/youtubei/v1/player?key=AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8",
                    mapOf("Content-Type" to "application/json", "User-Agent" to UA_ANDROID_YT),
                    25000, body)
                if (r.code != 200) { lastErr = "${client.optString("clientName")} HTTP ${r.code}"; continue }
                val j = JSONObject(r.body)
                val status = j.optJSONObject("playabilityStatus")?.optString("status") ?: ""
                val fm = j.optJSONObject("streamingData")
                if (status != "OK" || fm == null) {
                    lastErr = "${client.optString("clientName")} ${status}: ${j.optJSONObject("playabilityStatus")?.optString("reason")}"
                    continue
                }
                val vd = j.optJSONObject("videoDetails")
                val title = vd?.optString("title") ?: "YouTube $id"
                val author = vd?.optString("author") ?: ""
                val durMs = (vd?.optString("lengthSeconds")?.toLongOrNull() ?: 0L) * 1000L
                var cover = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
                val thumbs = vd?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                if (thumbs != null && thumbs.length() > 0) {
                    cover = thumbs.getJSONObject(thumbs.length() - 1).optString("url", cover)
                }
                val streams = JSONArray()
                val formats = fm.optJSONArray("formats")
                if (formats != null) {
                    for (i in 0 until formats.length()) {
                        val f = formats.getJSONObject(i)
                        val u = f.optString("url")
                        if (u.isEmpty()) continue
                        val label = f.optString("qualityLabel", "") + (if (f.optString("mimeType").contains("mp4")) " mp4" else "")
                        streams.put(JSONObject().put("label", "${label.ifEmpty { "默认" }}（音视频合一）")
                            .put("url", u).put("size", num(f.opt("contentLength")).toLong())
                            .put("headers", JSONObject(mapOf("User-Agent" to UA_DESKTOP))))
                    }
                }
                val adap = fm.optJSONArray("adaptiveFormats")
                if (adap != null) {
                    val seen = HashSet<String>()
                    for (i in 0 until adap.length()) {
                        val f = adap.getJSONObject(i)
                        val u = f.optString("url")
                        if (u.isEmpty()) continue
                        val mt = f.optString("mimeType")
                        if (!mt.startsWith("video/")) continue
                        val q = f.optString("qualityLabel", "")
                        if (!seen.add(q)) continue
                        streams.put(JSONObject().put("label", "$q 视频轨（需合并）")
                            .put("url", u).put("size", num(f.opt("contentLength")).toLong())
                            .put("headers", JSONObject(mapOf("User-Agent" to UA_DESKTOP)))
                            .put("isVideoOnly", true))
                    }
                }
                if (streams.length() == 0) { lastErr = "无可用流"; continue }
                val out = JSONObject()
                out.put("platform", "youtube")
                out.put("title", title)
                out.put("author", author)
                out.put("cover", cover)
                out.put("duration", durMs)
                out.put("pageUrl", "https://www.youtube.com/watch?v=$id")
                out.put("streams", streams)
                out.put("note", "优先选择带「音视频合一」的流（当前可用客户端 ${client.optString("clientName")}）；分离轨需合并")
                return mapFromJson(out)
            } catch (e: Exception) {
                lastErr = "${client.optString("clientName")} ${e.message}"
            }
        }
        throw Exception("YouTube 解析失败（可能被签名/PO Token 限制）：$lastErr")
    }

    // ---------- Vimeo ----------
    fun resolveVimeo(ctx: Context, url: String): Map<String, Any?> {
        val id = Regex("vimeo\\.com/(?:video/)?(\\d+)").find(url)?.groupValues?.get(1)
            ?: Regex("/video/(\\d+)").find(url)?.groupValues?.get(1)
            ?: throw Exception("无法识别 Vimeo 视频 ID")
        val r = fetch(ctx, "https://player.vimeo.com/video/$id/config", mapOf("User-Agent" to UA_DESKTOP, "Referer" to "https://vimeo.com/$id"))
        if (r.code != 200) throw Exception("Vimeo 接口 HTTP ${r.code}")
        val j = JSONObject(r.body)
        val v = j.optJSONObject("video") ?: throw Exception("Vimeo 数据缺失")
        val title = v.optString("title")
        val durMs = (num(v.opt("duration")) * 1000).toLong()
        val cover = v.optString("thumbnail_url")
        val owner = v.optJSONObject("owner")?.optString("name") ?: ""
        val streams = JSONArray()
        val files = j.optJSONObject("request")?.optJSONObject("files")
        val hls = files?.optJSONObject("hls")
        if (hls != null) {
            val def = hls.optString("default_cdn")
            val cdns = hls.optJSONObject("cdns")
            val cdn = cdns?.optJSONObject(def) ?: cdns?.optJSONObject(cdns.keys().next())
            val m3u8 = cdn?.optString("avc_url").orEmpty().ifEmpty { cdn?.optString("url").orEmpty() }
            if (m3u8.isNotEmpty()) {
                streams.put(JSONObject().put("label", "HLS 自适应（选最高清晰度）").put("url", m3u8)
                    .put("headers", JSONObject(mapOf("User-Agent" to UA_DESKTOP, "Referer" to "https://vimeo.com/"))))
            }
        }
        if (streams.length() == 0) throw Exception("Vimeo 未解析到可下载流")
        val out = JSONObject()
        out.put("platform", "vimeo")
        out.put("title", title)
        out.put("author", owner)
        out.put("cover", cover)
        out.put("duration", durMs)
        out.put("pageUrl", "https://vimeo.com/$id")
        out.put("streams", streams)
        out.put("note", "Vimeo 免费视频为 HLS 分片流，自动拉取最高清晰度")
        return mapFromJson(out)
    }

    // ---------- 通用入口 ----------
    private fun mapFromJson(o: JSONObject): Map<String, Any?> {
        val m = HashMap<String, Any?>()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = o.opt(k)
            m[k] = when (v) {
                null, JSONObject.NULL -> null
                is JSONObject -> mapFromJson(v)
                is JSONArray -> {
                    val list = ArrayList<Any?>()
                    for (i in 0 until v.length()) {
                        val e = v.opt(i)
                        list.add(when (e) {
                            is JSONObject -> mapFromJson(e)
                            is JSONArray -> {
                                val l2 = ArrayList<Any?>()
                                for (j in 0 until e.length()) {
                                    val e2 = e.opt(j)
                                    l2.add(if (e2 is JSONObject) mapFromJson(e2) else e2)
                                }
                                l2
                            }
                            else -> e
                        })
                    }
                    list
                }
                else -> v
            }
        }
        return m
    }

    fun resolve(ctx: Context, url: String, qn: Int = 0): Map<String, Any?> {
        var u = url.trim()
        // 从分享文案中提取 URL
        val m = Regex("https?://[^\\s<>\"']+").find(u)
        if (m != null) u = m.value
        val lower = u.lowercase()
        return when {
            lower.contains("douyin.com") || lower.contains("iesdouyin.com") -> resolveDouyin(ctx, u)
            lower.contains("tiktok.com") -> resolveTikTok(ctx, u)
            lower.contains("bilibili.com") || lower.contains("b23.tv") -> {
                val real = if (lower.contains("b23.tv")) redirectUrl(ctx, u, mapOf("User-Agent" to UA_DESKTOP)) else u
                resolveBili(ctx, real, qn)
            }
            lower.contains("youtube.com") || lower.contains("youtu.be") -> resolveYouTube(ctx, u)
            lower.contains("vimeo.com") -> resolveVimeo(ctx, u)
            else -> throw Exception("暂不支持该平台链接：$u")
        }
    }

    fun supports(): List<String> = listOf("抖音", "TikTok", "Bilibili", "YouTube", "Vimeo")
}

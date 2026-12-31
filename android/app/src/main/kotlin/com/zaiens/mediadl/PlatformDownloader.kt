package com.zaiens.mediadl

import android.net.Uri
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 带自定义 Header（Referer/UA/Cookie）的平台媒体下载器：
 * 支持直链 mp4、B站分段 durl 串联、HLS(m3u8) 选定最高码率后拼接分片。
 * 文件保存复用 MainActivity 的 openDownloadStream（尊重用户选的目录/相册）。
 */
object PlatformDownloader {
    private fun open(url: String, headers: Map<String, String>, proxy: java.net.Proxy?): HttpURLConnection {
        val c = if (proxy != null) URL(url).openConnection(proxy) else URL(url).openConnection()
        val hc = c as HttpURLConnection
        hc.connectTimeout = 20000
        hc.readTimeout = 120000
        hc.instanceFollowRedirects = true
        for ((k, v) in headers) {
            try { hc.setRequestProperty(k, v) } catch (_: Exception) { }
        }
        hc.setRequestProperty("Accept", "*/*")
        return hc
    }

    private fun fetchText(url: String, headers: Map<String, String>, proxy: java.net.Proxy?): String {
        val c = open(url, headers, proxy)
        try {
            val code = c.responseCode
            if (code !in 200..299) throw Exception("HTTP $code")
            return String(PlatformResolver.readAll(c.inputStream), Charsets.UTF_8)
        } finally {
            try { c.disconnect() } catch (_: Exception) { }
        }
    }

    private fun pipe(url: String, headers: Map<String, String>, proxy: java.net.Proxy?, out: OutputStream, rep: ProgressReporter? = null) {
        val c = open(url, headers, proxy)
        try {
            val code = c.responseCode
            if (code !in 200..299) throw Exception("HTTP $code（${url.take(80)}）")
            rep?.addTotal(c.contentLengthLong)
            val input = c.inputStream
            val buf = ByteArray(65536)
            var n: Int
            while (input.read(buf).also { n = it } > 0) {
                out.write(buf, 0, n)
                rep?.addBytes(n.toLong())
            }
            input.close()
        } finally {
            try { c.disconnect() } catch (_: Exception) { }
        }
    }

    private fun pickVariant(masterUrl: String, playlist: String): String {
        val lines = playlist.lines()
        var best: String? = null
        var bestScore = -1L
        for (i in lines.indices) {
            val l = lines[i].trim()
            if (l.startsWith("#EXT-X-STREAM-INF")) {
                val next = lines.getOrNull(i + 1)?.trim().orEmpty()
                if (next.isEmpty() || next.startsWith("#")) continue
                val bw = Regex("BANDWIDTH=(\\d+)").find(l)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val res = Regex("RESOLUTION=(\\d+)x(\\d+)").find(l)
                val score = res?.let { (it.groupValues[1].toLongOrNull() ?: 0L) * (it.groupValues[2].toLongOrNull() ?: 0L) } ?: 0L
                val s = if (score > 0) score else bw
                if (s > bestScore) { bestScore = s; best = next }
            }
        }
        val rel = best ?: return masterUrl
        return if (rel.startsWith("http")) rel else URL(URL(masterUrl), rel).toString()
    }

    fun download(activity: MainActivity, url: String, name: String, headers: Map<String, String>, segments: List<String>, rep: ProgressReporter? = null): Map<String, Any?> {
        if (url.contains(".m3u8") || url.contains("playlist.m3u8")) {
            return downloadHls(activity, url, name, headers, rep)
        }
        val proxy = XWeb.proxyOf(activity)
        var uri: Uri? = null
        var os: OutputStream? = null
        try {
            var targetName = name
            if (!targetName.contains('.')) targetName = "$targetName.mp4"
            val (u, out) = activity.openDownloadStreamInternal(targetName)
            uri = u; os = out
            val list = if (segments.isNotEmpty()) segments else listOf(url)
            var idx = 0
            for (s in list) {
                idx++
                if (list.size > 1) rep?.setStage("分片 $idx/${list.size}")
                pipe(s, headers, proxy, os, rep)
            }
            if (list.size > 1) rep?.setStage("分片拼接")
            os.flush(); os.close()
            return mapOf("ok" to true, "uri" to u.toString(), "name" to targetName)
        } catch (e: Exception) {
            try { os?.close() } catch (_: Exception) { }
            try { uri?.let { activity.contentResolver.delete(it, null, null) } } catch (_: Exception) { }
            throw e
        }
    }

    private fun downloadHls(activity: MainActivity, url: String, name: String, headers: Map<String, String>, rep: ProgressReporter? = null): Map<String, Any?> {
        val proxy = XWeb.proxyOf(activity)
        rep?.setStage("解析 HLS 列表")
        val master = fetchText(url, headers, proxy)
        val mediaUrl = if (master.contains("#EXT-X-STREAM-INF")) pickVariant(url, master) else url
        val playlist = if (mediaUrl == url) master else fetchText(mediaUrl, headers, proxy)
        val base = mediaUrl.substringBeforeLast('/') + "/"
        val segs = playlist.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { if (it.startsWith("http")) it else base + it }
        if (segs.isEmpty()) throw Exception("HLS 分片为空")
        val targetName = if (name.endsWith(".ts")) name else "$name.ts"
        var uri: Uri? = null
        var os: OutputStream? = null
        try {
            val (u, out) = activity.openDownloadStreamInternal(targetName)
            uri = u; os = out
            var idx = 0
            for (s in segs) {
                idx++
                rep?.setStage("分片 $idx/${segs.size}")
                pipe(s, headers, proxy, os, rep)
            }
            rep?.setStage("分片拼接")
            os.flush(); os.close()
            return mapOf("ok" to true, "uri" to u.toString(), "name" to targetName, "segments" to segs.size)
        } catch (e: Exception) {
            try { os?.close() } catch (_: Exception) { }
            try { uri?.let { activity.contentResolver.delete(it, null, null) } } catch (_: Exception) { }
            throw e
        }
    }
}

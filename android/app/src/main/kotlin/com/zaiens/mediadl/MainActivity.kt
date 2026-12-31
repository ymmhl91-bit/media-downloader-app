package com.zaiens.mediadl

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.database.Cursor
import android.util.Log
import android.util.Size
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.net.ConnectivityManager
import android.net.ProxyInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.FileProvider
import io.flutter.embedding.android.FlutterActivity
import io.flutter.plugin.common.MethodChannel
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

class MainActivity : FlutterActivity() {
    private val channelName = "com.zaiens.mediadl/native"
    private val pool = Executors.newCachedThreadPool()
    private val thumbPool = Executors.newFixedThreadPool(3)
    private val prefs: SharedPreferences by lazy { getSharedPreferences("media_dl", Context.MODE_PRIVATE) }
    private var pendingDirResult: MethodChannel.Result? = null
    private var channel: MethodChannel? = null
    private var progressChannel: MethodChannel? = null

    companion object {
        const val REQ_PICK_DIR = 4812
        const val REQ_X_LOGIN = 4813
        const val REQ_PLATFORM_LOGIN = 4814
    }
    private var pendingLoginResult: MethodChannel.Result? = null
    private var pendingPlatformLoginResult: MethodChannel.Result? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        flutterEngine?.dartExecutor?.binaryMessenger?.let { messenger ->
            progressChannel = MethodChannel(messenger, "com.zaiens.mediadl/progress")
            MethodChannel(messenger, channelName).also { ch ->
                channel = ch
                ch.setMethodCallHandler { call, result ->
                    when (call.method) {
                        "httpGet" -> {
                            val url = call.argument<String>("url") ?: ""
                            pool.execute {
                                try {
                                    val bytes = httpGetBytes(url)
                                    runOnUiThread { result.success(bytes) }
                                } catch (e: Exception) {
                                    runOnUiThread { result.error("HTTP_ERROR", e.message, null) }
                                }
                            }
                        }
                        "download" -> {
                            val url = call.argument<String>("url") ?: ""
                            val name = call.argument<String>("name") ?: defaultName(url)
                            val taskId = call.argument<String>("taskId")
                            pool.execute {
                                val rep = ProgressReporter(taskId) { emitDownloadProgress(it) }
                                try {
                                    val uriStr = saveMedia(url, name, rep)
                                    rep.finish(uriStr)
                                    runOnUiThread { result.success(mapOf("ok" to true, "uri" to uriStr, "name" to name)) }
                                } catch (e: Exception) {
                                    rep.fail(e.message ?: "下载失败")
                                    runOnUiThread { result.error("DOWNLOAD_ERROR", e.message, null) }
                                }
                            }
                        }
                        "readClipboard" -> {
                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clip = cm.primaryClip
                            val text = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(this)?.toString() ?: "" else ""
                            result.success(text)
                        }
                        "clearClipboard" -> {
                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("clear", ""))
                            result.success(true)
                        }
                        "listDownloads" -> {
                            pool.execute {
                                val items = queryDownloads()
                                runOnUiThread { result.success(items) }
                            }
                        }
                        "renameFile" -> {
                            val uriStr = call.argument<String>("uri") ?: ""
                            val newName = call.argument<String>("name") ?: ""
                            pool.execute {
                                try {
                                    val uri = Uri.parse(uriStr)
                                    val ok: Boolean = if (uri.scheme == "file") {
                                        val f = File(uri.path ?: "")
                                        val target = File(f.parentFile, newName)
                                        f.renameTo(target)
                                    } else {
                                        DocumentsContract.renameDocument(contentResolver, uri, newName) != null
                                    }
                                    runOnUiThread { result.success(ok) }
                                } catch (e: Exception) {
                                    runOnUiThread { result.error("RENAME_ERROR", e.message, null) }
                                }
                            }
                        }
                        "getThumbnail" -> {
                            val uriStr = call.argument<String>("uri") ?: ""
                            val maxDim = call.argument<Int>("maxDim") ?: 480
                            val forceVideo = call.argument<Boolean>("isVideo") ?: false
                            thumbPool.execute {
                                try {
                                    val bytes = makeThumbnail(Uri.parse(uriStr), maxDim, forceVideo)
                                    runOnUiThread { result.success(bytes) }
                                } catch (e: Exception) {
                                    runOnUiThread { result.success(null) }
                                }
                            }
                        }
                        "convertGif" -> {
                            val uriStr = call.argument<String>("uri") ?: ""
                            val outName = call.argument<String>("outName") ?: "output.gif"
                            val startSec = (call.argument<Number>("startSec") ?: 0.0).toDouble()
                            val endSec = (call.argument<Number>("endSec") ?: 0.0).toDouble()
                            val fps = (call.argument<Number>("fps") ?: 10).toInt().coerceIn(1, 30)
                            val width = (call.argument<Number>("width") ?: 360).toInt().coerceIn(64, 1080)
                            val loop = call.argument<Boolean>("loop") ?: true
                            pool.execute {
                                try {
                                    val uri = Uri.parse(uriStr)
                                    val (targetUri, os) = openDownloadStream(outName)
                                    try {
                                        convertVideoToGif(uri, startSec, endSec, fps, width, loop, os) { pct ->
                                            runOnUiThread { channel?.invokeMethod("onConvertProgress", mapOf("percent" to pct)) }
                                        }
                                        os.close()
                                        runOnUiThread { result.success(mapOf("ok" to true, "uri" to targetUri.toString(), "name" to outName)) }
                                    } catch (e: Exception) {
                                        try { os.close(); contentResolver.delete(targetUri, null, null) } catch (_: Exception) {}
                                        throw e
                                    }
                                } catch (e: Exception) {
                                    runOnUiThread { result.error("CONVERT_ERROR", e.message, null) }
                                }
                            }
                        }
                        "deleteDownloads" -> {
                            val uris = call.argument<List<String>>("uris") ?: emptyList()
                            pool.execute {
                                var count = 0
                                for (u in uris) {
                                    try {
                                        val uri = Uri.parse(u)
                                        if (uri.scheme == "file") {
                                            if (File(uri.path ?: "").delete()) count++
                                        } else {
                                            count += contentResolver.delete(uri, null, null)
                                        }
                                    } catch (_: Exception) { }
                                }
                                runOnUiThread { result.success(count) }
                            }
                        }
                        "openFile" -> {
                            val uriStr = call.argument<String>("uri") ?: ""
                            try {
                                val uri = Uri.parse(uriStr)
                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(uri, contentResolver.getType(uri) ?: "*/*")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                startActivity(Intent.createChooser(intent, "打开方式"))
                                result.success(true)
                            } catch (e: Exception) { result.error("OPEN_ERROR", e.message, null) }
                        }
                        "shareFiles" -> {
                            val uris = call.argument<List<String>>("uris") ?: emptyList()
                            try {
                                val parts = ArrayList<Uri>(uris.map { Uri.parse(it) })
                                val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                                    type = "*/*"
                                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, parts)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                startActivity(Intent.createChooser(intent, "分享文件"))
                                result.success(true)
                            } catch (e: Exception) { result.error("SHARE_ERROR", e.message, null) }
                        }
                        "pickDirectory" -> {
                            pendingDirResult?.error("CANCELLED", "已有目录选择进行中", null)
                            pendingDirResult = result
                            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                            startActivityForResult(intent, REQ_PICK_DIR)
                        }
                        "xLogin" -> {
                            pendingLoginResult?.error("CANCELLED", "已有登录页正在打开", null)
                            pendingLoginResult = result
                            try {
                                startActivityForResult(Intent(this@MainActivity, XLoginActivity::class.java), REQ_X_LOGIN)
                            } catch (e: Exception) {
                                pendingLoginResult = null
                                result.error("LOGIN_ERROR", e.message, null)
                            }
                        }
                        "xSession" -> {
                            pool.execute {
                                try {
                                    val s = XWeb.session(this@MainActivity)
                                    runOnUiThread { result.success(s) }
                                } catch (e: Exception) {
                                    runOnUiThread { result.error("X_SESSION_ERROR", e.message, null) }
                                }
                            }
                        }
                        "xLogout" -> {
                            pool.execute {
                                try {
                                    XWeb.logout(this@MainActivity)
                                    runOnUiThread { result.success(true) }
                                } catch (e: Exception) {
                                    runOnUiThread { result.error("X_LOGOUT_ERROR", e.message, null) }
                                }
                            }
                        }
                        "xTimeline" -> {
                            val kind = call.argument<String>("kind") ?: "bookmarks"
                            val cursor = call.argument<String>("cursor") ?: ""
                            val count = (call.argument<Number>("count") ?: 20).toInt().coerceIn(5, 40)
                            pool.execute {
                                try {
                                    val r = XWeb.timeline(this@MainActivity, kind, cursor, count)
                                    runOnUiThread { result.success(r) }
                                } catch (e: Exception) {
                                    runOnUiThread { result.error("X_TIMELINE_ERROR", e.message, null) }
                                }
                            }
                        }
                        "resolvePlatform" -> {
                            val url = call.argument<String>("url") ?: ""
                            val qn = (call.argument<Number>("qn") ?: 0).toInt()
                            pool.execute {
                                try {
                                    val r = PlatformResolver.resolve(this@MainActivity, url, qn)
                                    runOnUiThread { result.success(r) }
                                } catch (e: Exception) {
                                    runOnUiThread { result.error("PLATFORM_RESOLVE_ERROR", e.message ?: "解析失败", null) }
                                }
                            }
                        }
                        "platformDownload" -> {
                            val url = call.argument<String>("url") ?: ""
                            val name = call.argument<String>("name") ?: defaultName(url)
                            val hdr = HashMap<String, String>()
                            (call.argument<Map<String, Any?>>("headers") ?: emptyMap()).forEach { (k, v) ->
                                if (v != null) hdr[k] = v.toString()
                            }
                            val segs = call.argument<List<String>>("segments") ?: emptyList()
                            val taskId = call.argument<String>("taskId")
                            pool.execute {
                                val rep = ProgressReporter(taskId) { emitDownloadProgress(it) }
                                try {
                                    val r = PlatformDownloader.download(this@MainActivity, url, name, hdr, segs, rep)
                                    val uriStr = r["uri"]?.toString() ?: ""
                                    rep.finish(uriStr)
                                    runOnUiThread { result.success(r) }
                                } catch (e: Exception) {
                                    rep.fail(e.message ?: "下载失败")
                                    runOnUiThread { result.error("PLATFORM_DOWNLOAD_ERROR", e.message ?: "下载失败", null) }
                                }
                            }
                        }
                        "platformLogin" -> {
                            val platform = call.argument<String>("platform") ?: "bilibili"
                            pendingPlatformLoginResult?.error("CANCELLED", "已有登录页正在打开", null)
                            pendingPlatformLoginResult = result
                            try {
                                val it = Intent(this@MainActivity, PlatformLoginActivity::class.java)
                                it.putExtra(PlatformLoginActivity.EXTRA_PLATFORM, platform)
                                startActivityForResult(it, REQ_PLATFORM_LOGIN)
                            } catch (e: Exception) {
                                pendingPlatformLoginResult = null
                                result.error("LOGIN_ERROR", e.message, null)
                            }
                        }
                        "platformSession" -> {
                            val platform = call.argument<String>("platform") ?: "bilibili"
                            pool.execute {
                                try {
                                    val r = PlatformFav.session(this@MainActivity, platform)
                                    runOnUiThread { result.success(r) }
                                } catch (e: Exception) {
                                    runOnUiThread { result.error("PLATFORM_SESSION_ERROR", e.message, null) }
                                }
                            }
                        }
                        "platformFavList" -> {
                            val platform = call.argument<String>("platform") ?: "bilibili"
                            val kind = call.argument<String>("kind") ?: "fav"
                            val folderId = call.argument<String>("folderId") ?: ""
                            val page = (call.argument<Number>("page") ?: 1).toInt()
                            pool.execute {
                                try {
                                    val r = PlatformFav.favList(this@MainActivity, platform, kind, folderId, page)
                                    runOnUiThread { result.success(r) }
                                } catch (e: Exception) {
                                    runOnUiThread { result.error("PLATFORM_FAV_ERROR", e.message, null) }
                                }
                            }
                        }
                        "platformLogout" -> {
                            val platform = call.argument<String>("platform") ?: "bilibili"
                            pool.execute {
                                try {
                                    PlatformFav.logout(this@MainActivity, platform)
                                    runOnUiThread { result.success(true) }
                                } catch (e: Exception) {
                                    runOnUiThread { result.error("PLATFORM_LOGOUT_ERROR", e.message, null) }
                                }
                            }
                        }
                        else -> result.notImplemented()
                    }
                }
            }
        }
    }

    /** 供平台下载器复用：按当前保存目录/MediaStore 打开输出流。 */
    fun openDownloadStreamInternal(name: String): Pair<Uri, OutputStream> = openDownloadStream(name)

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PLATFORM_LOGIN) {
            val r = pendingPlatformLoginResult
            pendingPlatformLoginResult = null
            val platform = data?.getStringExtra("platform") ?: ""
            r?.success(mapOf("ok" to (resultCode == Activity.RESULT_OK), "platform" to platform))
            return
        }
        if (requestCode == REQ_X_LOGIN) {
            val r = pendingLoginResult
            pendingLoginResult = null
            val loggedIn = data?.getBooleanExtra("loggedIn", false) ?: false
            r?.success(mapOf("loggedIn" to loggedIn, "ok" to (resultCode == Activity.RESULT_OK)))
            return
        }
        if (requestCode == REQ_PICK_DIR) {
            val r = pendingDirResult
            pendingDirResult = null
            val uri = data?.data
            if (resultCode == Activity.RESULT_OK && uri != null) {
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                } catch (_: Exception) { }
                prefs.edit().putString("download_tree_uri", uri.toString()).apply()
                r?.success(mapOf("uri" to uri.toString(), "label" to uri.lastPathSegment))
            } else {
                r?.success(null)
            }
        }
    }

    private fun proxy(): Proxy? {
        var cfg = prefs.getString("proxy_url", "")?.trim().orEmpty()
        if (cfg.isEmpty()) {
            try {
                val fp = getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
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
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val pi: ProxyInfo? = cm.defaultProxy
            if (pi != null && pi.host != null) return Proxy(Proxy.Type.HTTP, InetSocketAddress(pi.host, pi.port))
        } catch (_: Exception) { }
        return null
    }

    private fun openConnection(urlStr: String): java.net.HttpURLConnection {
        val p = proxy()
        val c = if (p != null) URL(urlStr).openConnection(p) else URL(urlStr).openConnection()
        val conn = c as java.net.HttpURLConnection
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
        conn.setRequestProperty("Accept", "*/*")
        conn.setRequestProperty("Connection", "close")
        conn.connectTimeout = 20000
        conn.readTimeout = 90000
        conn.instanceFollowRedirects = true
        return conn
    }

    private fun httpGetBytes(urlStr: String): ByteArray {
        var last: Exception? = null
        for (attempt in 0 until 3) {
            var c: java.net.HttpURLConnection? = null
            try {
                c = openConnection(urlStr)
                val code = c.responseCode
                if (code !in 200..299) throw Exception("HTTP $code")
                val input: InputStream = c.inputStream
                val bo = ByteArrayOutputStream()
                val buf = ByteArray(65536)
                var n: Int
                while (input.read(buf).also { n = it } > 0) bo.write(buf, 0, n)
                input.close()
                return bo.toByteArray()
            } catch (e: Exception) { last = e } finally { c?.disconnect() }
        }
        throw last ?: Exception("网络请求失败")
    }

    private fun defaultName(url: String): String {
        val clean = url.split("?")[0]
        val base = clean.substringAfterLast('/')
        val ext = if (clean.endsWith(".m3u8")) ".ts" else if (base.contains(".")) "" else ".jpg"
        return "${System.currentTimeMillis()}_${base}${ext}"
    }

    private fun mimeOf(name: String): String {
        val n = name.lowercase()
        return when {
            n.endsWith(".mp4") -> "video/mp4"
            n.endsWith(".ts") -> "video/mp2t"
            n.endsWith(".gif") -> "image/gif"
            n.endsWith(".png") -> "image/png"
            n.endsWith(".webp") -> "image/webp"
            else -> "image/jpeg"
        }
    }

    private fun openDownloadStream(name: String): Pair<Uri, OutputStream> {
        val tree = prefs.getString("download_tree_uri", "") ?: ""
        if (tree.isNotEmpty()) {
            try {
                val treeUri = Uri.parse(tree)
                val dirUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
                val created = DocumentsContract.createDocument(contentResolver, dirUri, mimeOf(name), name)
                if (created != null) {
                    val os = contentResolver.openOutputStream(created)
                    if (os != null) return Pair(created, os)
                }
            } catch (_: Exception) { }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mimeOf(name))
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                ?: throw Exception("无法创建 MediaStore 文件")
            val os = contentResolver.openOutputStream(uri) ?: throw Exception("无法打开输出流")
            return Pair(uri, os)
        } else {
            val f = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), name)
            return Pair(Uri.fromFile(f), FileOutputStream(f))
        }
    }

    /** 原生→Dart 下载进度事件（仅带 taskId 的调用会产生事件）。 */
    private fun emitDownloadProgress(map: Map<String, Any?>) {
        runOnUiThread {
            try {
                progressChannel?.invokeMethod("onDownloadProgress", map)
            } catch (_: Exception) { }
        }
    }

    private fun saveMedia(url: String, name: String, rep: ProgressReporter? = null): String {
        return if (url.contains(".m3u8")) saveHls(url, name, rep) else {
            val (uri, os) = openDownloadStream(name)
            try {
                val c = openConnection(url)
                if (c.responseCode !in 200..299) throw Exception("HTTP ${c.responseCode}")
                rep?.addTotal(c.contentLengthLong)
                rep?.setStage("downloading")
                val input = c.inputStream
                val buf = ByteArray(65536)
                var n: Int
                while (input.read(buf).also { n = it } > 0) {
                    os.write(buf, 0, n)
                    rep?.addBytes(n.toLong())
                }
                input.close()
                c.disconnect()
                os.close()
                uri.toString()
            } catch (e: Exception) {
                try { os.close(); contentResolver.delete(uri, null, null) } catch (_: Exception) {}
                throw e
            }
        }
    }

    private fun saveHls(masterUrl: String, name: String, rep: ProgressReporter? = null): String {
        val master = String(httpGetBytes(masterUrl), Charsets.UTF_8)
        val lines = master.lines()
        val variants = mutableListOf<Pair<String, Long>>()
        for (i in lines.indices) {
            val l = lines[i].trim()
            if (l.startsWith("#EXT-X-STREAM-INF")) {
                val next = lines.getOrNull(i + 1)?.trim().orEmpty()
                if (next.isNotEmpty() && !next.startsWith("#")) {
                    val bw = Regex("BANDWIDTH=(\\d+)").find(l)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    val res = Regex("RESOLUTION=(\\d+)x(\\d+)").find(l)
                    val score = res?.let { (it.groupValues[1].toLongOrNull() ?: 0L) * (it.groupValues[2].toLongOrNull() ?: 0L) } ?: 0L
                    variants.add(Pair(next, if (score > 0) score else bw))
                }
            }
        }
        val variant = variants.maxByOrNull { it.second }?.first ?: masterUrl
        val variantUrl = if (variant.startsWith("http")) variant else URL(URL(masterUrl), variant).toString()
        val playlist = String(httpGetBytes(variantUrl), Charsets.UTF_8)
        val base = variantUrl.substringBeforeLast('/') + "/"
        val segs = playlist.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { seg ->
            val clean = seg.replace(Regex("&?session_id=[^&]*"), "")
            if (clean.startsWith("http")) clean else base + clean
        }
        if (segs.isEmpty()) throw Exception("HLS 分片为空")
        val (uri, os) = openDownloadStream(name)
        try {
            var idx = 0
            for (s in segs) {
                idx++
                rep?.setStage("分片 $idx/${segs.size}")
                val c = openConnection(s)
                if (c.responseCode !in 200..299) throw Exception("分片 HTTP ${c.responseCode}")
                rep?.addTotal(c.contentLengthLong)
                val input = c.inputStream
                val buf = ByteArray(65536)
                var n: Int
                while (input.read(buf).also { n = it } > 0) {
                    os.write(buf, 0, n)
                    rep?.addBytes(n.toLong())
                }
                input.close()
                c.disconnect()
            }
            rep?.setStage("分片拼接")
            os.close()
            return uri.toString()
        } catch (e: Exception) {
            try { os.close(); contentResolver.delete(uri, null, null) } catch (_: Exception) {}
            throw e
        }
    }

    private fun queryDownloads(): List<Map<String, Any>> {
        val out = mutableListOf<Map<String, Any>>()
        val tree = prefs.getString("download_tree_uri", "") ?: ""
        val proj = arrayOf("_display_name", "mime_type", "_size", "date_modified", "_data", "_id")
        if (tree.isNotEmpty()) {
            try {
                val treeUri = Uri.parse(tree)
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
                val tproj = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                contentResolver.query(children, tproj, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val name = c.getString(1) ?: continue
                        val mime = c.getString(2) ?: ""
                        if (!isMedia(name, mime)) continue
                        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, c.getString(0)).toString()
                        out.add(mapOf("name" to name, "mime" to mime, "size" to c.getLong(3), "modified" to c.getLong(4), "uri" to uri))
                    }
                }
                return out.sortedByDescending { it["modified"] as Long }
            } catch (_: Exception) { }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val mproj = arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME, MediaStore.Downloads.MIME_TYPE, MediaStore.Downloads.SIZE, MediaStore.Downloads.DATE_MODIFIED)
            val baseUri = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            contentResolver.query(baseUri, mproj, null, null, null)?.use { c ->
                while (c.moveToNext() && out.size < 500) {
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2) ?: ""
                    if (!isMedia(name, mime)) continue
                    val id = c.getLong(0)
                    out.add(mapOf("name" to name, "mime" to mime, "size" to c.getLong(3), "modified" to c.getLong(4) * 1000L, "uri" to Uri.withAppendedPath(baseUri, id.toString()).toString()))
                }
            }
        } else {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            for (f in dir.listFiles() ?: emptyArray()) {
                if (f.isFile && isMedia(f.name, "")) out.add(mapOf("name" to f.name, "mime" to mimeOf(f.name), "size" to f.length(), "modified" to f.lastModified(), "uri" to Uri.fromFile(f).toString()))
            }
        }
        return out.sortedByDescending { it["modified"] as Long }
    }

    private fun isMedia(name: String, mime: String): Boolean {
        val n = name.lowercase()
        return mime.startsWith("image/") || mime.startsWith("video/") || n.endsWith(".mp4") || n.endsWith(".ts") || n.endsWith(".gif") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp") || n.endsWith(".webm") || n.endsWith(".mov")
    }

    private fun makeThumbnail(uri: Uri, maxDim: Int, forceVideo: Boolean = false): ByteArray? {
        val uriMime = try { contentResolver.getType(uri).orEmpty().lowercase() } catch (_: Exception) { "" }
        val uriText = uri.toString().lowercase()
        val isVideoUri = forceVideo || uriMime.startsWith("video/") || uriText.contains(".mp4") || uriText.contains(".mov") || uriText.contains(".webm") || uriText.contains(".ts")

        // 图片/GIF 优先使用系统缩略图；视频不能使用该结果，因为部分系统返回的是通用视频图标而不是首帧。
        if (!isVideoUri && Build.VERSION.SDK_INT >= 29) {
            try {
                val sysBmp = contentResolver.loadThumbnail(uri, Size(maxDim, maxDim), null)
                if (sysBmp != null) {
                    val baos = ByteArrayOutputStream()
                    sysBmp.compress(Bitmap.CompressFormat.JPEG, 85, baos)
                    sysBmp.recycle()
                    if (baos.size() > 0) return baos.toByteArray()
                }
            } catch (e: Exception) {
                Log.w("MediaDLThumb", "loadThumbnail failed for $uri: ${e.message}")
            }
        }

        // 2) 直接从文件描述符抽视频首帧
        if (isVideoUri) {
            try {
                contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    val mmr = MediaMetadataRetriever()
                    try {
                        mmr.setDataSource(pfd.fileDescriptor)
                        val raw = mmr.getFrameAtTime(100_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        if (raw != null) return bitmapBytes(raw, maxDim)
                    } finally { try { mmr.release() } catch (_: Exception) {} }
                }
            } catch (e: Exception) { Log.w("MediaDLThumb", "video fd first-frame failed: ${e.message}") }
        }

        // 3) 文件描述符抽视频首帧
        try {
            contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val mmr = MediaMetadataRetriever()
                try {
                    mmr.setDataSource(pfd.fileDescriptor)
                    val raw = mmr.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST)
                    if (raw != null) {
                        val scale = minOf(1f, maxDim.toFloat() / maxOf(raw.width, raw.height).coerceAtLeast(1))
                        val w = (raw.width * scale).toInt().coerceAtLeast(1)
                        val h = (raw.height * scale).toInt().coerceAtLeast(1)
                        val scaled = if (w != raw.width || h != raw.height) Bitmap.createScaledBitmap(raw, w, h, true) else raw
                        val baos = ByteArrayOutputStream()
                        scaled.compress(Bitmap.CompressFormat.JPEG, 82, baos)
                        scaled.recycle()
                        if (baos.size() > 0) return baos.toByteArray() else Unit
                    } else Unit
                } catch (e: Exception) {
                    Log.w("MediaDLThumb", "mmr fd decode failed for $uri: ${e.message}")
                } finally { try { mmr.release() } catch (_: Exception) {} }
            }
        } catch (e: Exception) {
            Log.w("MediaDLThumb", "openFileDescriptor failed for $uri: ${e.message}")
        }

        // 3) 某些 MediaStore 视频不支持 fd 解码，复制到缓存后用真实路径再抽首帧
        try {
            val tmp = File(cacheDir, "thumb_${System.currentTimeMillis()}.media")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(tmp).use { output -> input.copyTo(output) } }
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(tmp.absolutePath)
                val raw = mmr.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST)
                if (raw != null) {
                    val scale = minOf(1f, maxDim.toFloat() / maxOf(raw.width, raw.height).coerceAtLeast(1))
                    val w = (raw.width * scale).toInt().coerceAtLeast(1)
                    val h = (raw.height * scale).toInt().coerceAtLeast(1)
                    val scaled = if (w != raw.width || h != raw.height) Bitmap.createScaledBitmap(raw, w, h, true) else raw
                    val baos = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 82, baos)
                    scaled.recycle()
                    tmp.delete()
                    if (baos.size() > 0) return baos.toByteArray()
                }
            } finally { try { mmr.release() } catch (_: Exception) {}; tmp.delete() }
        } catch (e: Exception) {
            Log.w("MediaDLThumb", "cache video decode failed for $uri: ${e.message}")
        }

        // 4) 普通图片降采样解码
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) { Log.w("MediaDLThumb", "decodeBounds failed for $uri"); return null }
            var sample = 1
            while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxDim * 2 && sample < 64) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            if (bmp == null) return null
            val scale = minOf(1f, maxDim.toFloat() / maxOf(bmp.width, bmp.height).coerceAtLeast(1))
            val w = (bmp.width * scale).toInt().coerceAtLeast(1)
            val h = (bmp.height * scale).toInt().coerceAtLeast(1)
            val scaled = if (w != bmp.width || h != bmp.height) Bitmap.createScaledBitmap(bmp, w, h, true) else bmp
            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 82, baos)
            scaled.recycle()
            baos.toByteArray()
        } catch (e: Exception) {
            Log.e("MediaDLThumb", "image decode failed for $uri: ${e.message}")
            null
        }
    }

    private fun bitmapBytes(raw: Bitmap, maxDim: Int): ByteArray? {
        val scale = minOf(1f, maxDim.toFloat() / maxOf(raw.width, raw.height).coerceAtLeast(1))
        val w = (raw.width * scale).toInt().coerceAtLeast(1)
        val h = (raw.height * scale).toInt().coerceAtLeast(1)
        val scaled = if (w != raw.width || h != raw.height) Bitmap.createScaledBitmap(raw, w, h, true) else raw
        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, baos)
        scaled.recycle()
        return if (baos.size() > 0) baos.toByteArray() else null
    }

    private fun convertVideoToGif(uri: Uri, startSec: Double, endSec: Double, fps: Int, width: Int, loop: Boolean, out: OutputStream, onProgress: (Int) -> Unit) {
        val mmr = MediaMetadataRetriever()
        var enc: GifEncoder? = null
        try {
            mmr.setDataSource(this, uri)
            val durMs = (mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 5000L).coerceAtLeast(500L)
            val startMs = (startSec.coerceAtLeast(0.0) * 1000).toLong().coerceIn(0, durMs - 1)
            var endMs = if (endSec > 0) (endSec * 1000).toLong().coerceAtMost(durMs) else durMs
            if (endMs <= startMs) endMs = (startMs + 1500).coerceAtMost(durMs)
            val stepMs = (1000.0 / fps).toLong().coerceAtLeast(20L)
            val times = ArrayList<Long>()
            var t = startMs
            while (t < endMs && times.size < 300) { times.add(t); t += stepMs }
            if (times.isEmpty()) throw Exception("所选时间段内没有可提取的画面")
            val stepDur = if (times.size > 1) (times.last() - times.first()) / (times.size - 1) else stepMs
            val delayCs = (stepDur / 10.0).toInt().coerceAtLeast(2)
            for (i in times.indices) {
                onProgress(i * 100 / times.size)
                val frame = mmr.getFrameAtTime(times[i] * 1000L, MediaMetadataRetriever.OPTION_CLOSEST) ?: continue
                val outW = width.coerceAtLeast(16)
                val outH = (((frame.height * (outW.toFloat() / frame.width))).toInt() / 2 * 2).coerceAtLeast(16)
                val scaled = Bitmap.createScaledBitmap(frame, outW, outH, true)
                if (scaled != frame) frame.recycle()
                if (enc == null) enc = GifEncoder(out, scaled.width, scaled.height, delayCs, loop)
                enc!!.addFrame(scaled)
                scaled.recycle()
            }
            val encoder = enc ?: throw Exception("未能解码出任何视频帧")
            encoder.finish()
            out.flush()
            onProgress(100)
        } finally {
            try { mmr.release() } catch (_: Exception) {}
            try { out.flush() } catch (_: Exception) {}
        }
    }
}

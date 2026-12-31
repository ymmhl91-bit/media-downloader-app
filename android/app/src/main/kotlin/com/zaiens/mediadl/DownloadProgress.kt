package com.zaiens.mediadl

/**
 * 原生 → Dart 的下载进度上报器（只对带 taskId 的调用生效，无 taskId 时全部 no-op，保持旧行为兼容）。
 * 通过 MainActivity 的独立进度通道 "com.zaiens.mediadl/progress" 推送 onDownloadProgress 事件，
 * 与 "com.zaiens.mediadl/native" 分离，避免与 Dart 侧 setMethodCallHandler 互相覆盖。
 */
class ProgressReporter(
    private val taskId: String?,
    private val emit: (Map<String, Any?>) -> Unit,
) {
    var received: Long = 0L
        private set
    var total: Long = -1L
        private set
    var stage: String = "downloading"
        private set
    private var lastEmitMs = 0L
    private var lastEmitBytes = 0L

    private fun send(done: Boolean = false, error: String? = null, uri: String? = null) {
        if (taskId.isNullOrEmpty()) return
        val m = HashMap<String, Any?>()
        m["id"] = taskId
        m["received"] = received
        m["total"] = total
        m["stage"] = stage
        m["done"] = done
        if (error != null) m["error"] = error
        if (uri != null) m["uri"] = uri
        try { emit(m) } catch (_: Exception) { }
    }

    /** 已知总大小（Content-Length）；多段/分片时累加。未知保持 -1。 */
    fun addTotal(bytes: Long) {
        if (bytes <= 0) return
        total = if (total < 0) bytes else total + bytes
    }

    fun setStage(s: String, force: Boolean = true) {
        stage = s
        if (force) send()
    }

    /** 每写入一段字节调用；约 128KB 或 300ms 节流一次。 */
    fun addBytes(n: Long) {
        if (n <= 0) return
        received += n
        val now = System.currentTimeMillis()
        if (received - lastEmitBytes >= 131072L || now - lastEmitMs >= 300L) {
            lastEmitBytes = received
            lastEmitMs = now
            send()
        }
    }

    fun finish(uri: String) {
        if (total > 0 && received > total) total = received
        stage = "done"
        send(done = true, uri = uri)
    }

    fun fail(msg: String) {
        stage = "error"
        send(done = true, error = msg)
    }
}

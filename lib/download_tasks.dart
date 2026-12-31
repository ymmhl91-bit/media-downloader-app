
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

import 'platform_service.dart';

/// 原生下载进度事件使用的独立 MethodChannel。
///
/// 注意：它必须与 `com.zaiens.mediadl/native` 分开。
/// 现有 `DownloadedPage` 会用 `channel.setMethodCallHandler(_onNativeCall)` 接管
/// `com.zaiens.mediadl/native` 并在 dispose 时置为 null，若进度事件走同一通道
/// 会互相覆盖而丢事件。此通道仅由 [DownloadTaskManager] 独占持有。
const MethodChannel downloadProgressChannel =
    MethodChannel('com.zaiens.mediadl/progress');

/// 下载任务状态。
enum DownloadTaskStatus { pending, resolving, downloading, merging, done, error }

extension DownloadTaskStatusX on DownloadTaskStatus {
  String get label {
    switch (this) {
      case DownloadTaskStatus.pending:
        return '等待中';
      case DownloadTaskStatus.resolving:
        return '解析视频流…';
      case DownloadTaskStatus.downloading:
        return '下载中';
      case DownloadTaskStatus.merging:
        return '合并中';
      case DownloadTaskStatus.done:
        return '已完成';
      case DownloadTaskStatus.error:
        return '失败';
    }
  }

  bool get isActive =>
      this == DownloadTaskStatus.pending ||
      this == DownloadTaskStatus.resolving ||
      this == DownloadTaskStatus.downloading ||
      this == DownloadTaskStatus.merging;

  bool get isTerminal => this == DownloadTaskStatus.done || this == DownloadTaskStatus.error;
}

/// 单个下载任务的纯数据模型（无 Widget 依赖，可直接被「已下载」页渲染）。
class DownloadTaskItem {
  DownloadTaskItem({
    required this.id,
    required this.title,
    this.badge = '',
    this.status = DownloadTaskStatus.pending,
    this.receivedBytes = 0,
    this.totalBytes = -1,
    this.stage = '',
    this.error,
    this.uri,
    DateTime? startedAt,
    this.estimatedSegments = 0,
    this.finishedSegments = 0,
    this.retry,
  }) : startedAt = startedAt ?? DateTime.now();

  final String id;
  final String title;
  final String badge;
  DownloadTaskStatus status;

  /// 已下载字节数（原生进度回调累加；解析阶段为 0）。
  int receivedBytes;

  /// 总字节数；-1 表示未知（无 Content-Length）。
  int totalBytes;

  /// 原生给出的阶段文案，如「分片 2/5」「分片拼接」「解析 HLS 列表」；可为空。
  String stage;

  String? error;
  String? uri;
  DateTime? finishedAt;
  Future<void> Function()? retry;
  final DateTime startedAt;

  /// HLS 分片总数（从 stage "分片 i/N" 解析得到，用于估算进度）。
  int estimatedSegments;
  int finishedSegments;

  /// 0.0~1.0 的确定进度；null 表示总大小未知，UI 应显示不定进度条。
  double? get progress {
    if (status == DownloadTaskStatus.done) return 1.0;
    if (totalBytes > 0) {
      return (receivedBytes / totalBytes).clamp(0.0, 1.0).toDouble();
    }
    if (estimatedSegments > 0) {
      return (finishedSegments / estimatedSegments).clamp(0.0, 1.0).toDouble();
    }
    return null;
  }

  /// 确定进度时为 0..100 的百分比字符串；未知返回 null。
  String? get percentText {
    final p = progress;
    if (p == null) return null;
    return '${(p * 100).round()}%';
  }

  String get sizeText {
    final r = formatBytes(receivedBytes);
    if (totalBytes > 0) return '$r / ${formatBytes(totalBytes)}';
    if (receivedBytes > 0) return r;
    return '';
  }

  String get statusLine {
    final parts = <String>[];
    final base = stage.isNotEmpty ? stage : status.label;
    parts.add(base);
    if (status == DownloadTaskStatus.downloading && sizeText.isNotEmpty) {
      parts.add(sizeText);
    }
    final pct = percentText;
    if (pct != null && status != DownloadTaskStatus.done && status != DownloadTaskStatus.resolving) {
      parts.add(pct);
    }
    return parts.join(' · ');
  }

  @override
  String toString() => 'DownloadTaskItem($id, $title, ${status.name}, $receivedBytes/$totalBytes)';
}

/// 把字节数格式化为 "12.3 MB"；<=0 返回空串。
String formatBytes(int n) {
  if (n <= 0) return '';
  const units = ['B', 'KB', 'MB', 'GB'];
  double v = n.toDouble();
  int i = 0;
  while (v >= 1024 && i < units.length - 1) {
    v /= 1024;
    i++;
  }
  if (i == 0) return '${v.round()} B';
  return '${v.toStringAsFixed(i >= 2 ? 1 : 0)} ${units[i]}';
}

/// 下载任务管理器（纯逻辑单例，不依赖 Widget 树）。
///
/// 用法：
/// - 收藏页/主页在用户点下载时调用 [startPlatformTask] 或 [startNormalTask]，
///   立即得到 taskId 且立刻返回（不阻塞 UI），任务在后台跑；
/// - 「已下载」页监听本单例（ChangeNotifier）渲染非终态任务卡片进度；
/// - 下载完成/失败后 [onTaskFinished] 里的回调会被触发，已下载页可挂 [loadFiles] 刷新。
class DownloadTaskManager extends ChangeNotifier {
  DownloadTaskManager._() {
    ensureHandler();
  }

  static final DownloadTaskManager instance = DownloadTaskManager._();

  final List<DownloadTaskItem> _tasks = <DownloadTaskItem>[];
  final Map<String, DownloadTaskItem> _byId = <String, DownloadTaskItem>{};
  int _seq = 0;
  bool _handlerBound = false;

  /// 任务进入终态（done/error）后触发的静态回调列表，已下载页可挂载刷新文件列表。
  final List<void Function(DownloadTaskItem task)> onTaskFinishedCallbacks =
      <void Function(DownloadTaskItem task)>[];

  /// 按开始时间倒序（最新在前）的全部任务快照。
  List<DownloadTaskItem> get tasks {
    final list = List<DownloadTaskItem>.from(_tasks);
    list.sort((a, b) => b.startedAt.compareTo(a.startedAt));
    return list;
  }

  /// 仍处于活动状态（pending/resolving/downloading/merging）的任务（最新在前）。
  List<DownloadTaskItem> get activeTasks =>
      tasks.where((t) => t.status.isActive).toList(growable: false);

  /// 最近完成的任务（最新在前），供已下载页在文件列表上方显示一小段历史。
  List<DownloadTaskItem> get recentTasks =>
      tasks.where((t) => t.status.isTerminal).take(3).toList(growable: false);

  /// 已下载页最常见写法：[visibleTasks] 返回活动任务 + 最近完成的几条。
  List<DownloadTaskItem> get visibleTasks {
    final out = <DownloadTaskItem>[];
    out.addAll(activeTasks);
    for (final t in tasks) {
      if (t.status.isTerminal) out.add(t);
      if (out.length >= 12) break;
    }
    return out;
  }

  int get activeCount => _tasks.where((t) => t.status.isActive).length;

  bool get hasActive => _tasks.any((t) => t.status.isActive);

  DownloadTaskItem? getTask(String id) => _byId[id];

  /// 清掉已结束的任务记录。
  void clearFinished() {
    final keep = _tasks.where((t) => t.status.isActive).toList();
    _tasks
      ..clear()
      ..addAll(keep);
    _byId.removeWhere((_, v) => v.status.isTerminal);
    notifyListeners();
  }

  /// 移除单条（任意状态）。
  void removeTask(String id) {
    _byId.remove(id);
    _tasks.removeWhere((t) => t.id == id);
    notifyListeners();
  }

  /// 确保进度监听已注册（幂等）。构造/首次调用都会注册。
  void ensureHandler() {
    if (_handlerBound) return;
    _handlerBound = true;
    downloadProgressChannel.setMethodCallHandler(_onNativeProgress);
  }

  Future<dynamic> _onNativeProgress(MethodCall call) async {
    if (call.method != 'onDownloadProgress') return null;
    final args = call.arguments;
    if (args is! Map) return null;
    final id = args['id']?.toString() ?? '';
    if (id.isEmpty) return null;
    final task = _byId[id];
    if (task == null) return null;
    if (task.status.isTerminal) return null;

    final received = args['received'];
    if (received is num) task.receivedBytes = received.toInt();
    final total = args['total'];
    if (total is num) task.totalBytes = total.toInt();
    final stage = args['stage']?.toString() ?? '';
    if (stage.isNotEmpty) {
      task.stage = stage;
      // 解析 "分片 i/N" 便于 HLS 未知总大小时估算进度
      final m = RegExp(r'分片\s*(\d+)/(\d+)').firstMatch(stage);
      if (m != null) {
        final i = int.tryParse(m.group(1)!) ?? 0;
        final n = int.tryParse(m.group(2)!) ?? 0;
        if (n > 0) {
          task.estimatedSegments = n;
          final doneSeg = i - 1 < 0 ? 0 : (i - 1 > n ? n : i - 1);
          task.finishedSegments = doneSeg;
        }
      }
    }
    // 原生在 done=true 时带 uri（成功）或 error（失败）；
    // invokeMethod 的返回值也会到达 _runXxxTask，故 _finish 需幂等。
    if (args['done'] == true) {
      final err = args['error']?.toString();
      final uri = args['uri']?.toString();
      if (err != null && err.isNotEmpty) {
        _finish(task, error: err);
      } else {
        _finish(task, uri: uri);
      }
      return null;
    }
    if (stage == '分片拼接' || stage == '解析 HLS 列表') {
      task.status = DownloadTaskStatus.merging;
    } else if (task.status != DownloadTaskStatus.resolving) {
      task.status = DownloadTaskStatus.downloading;
    }
    notifyListeners();
    return null;
  }

  String _newId() {
    _seq++;
    return '${DateTime.now().millisecondsSinceEpoch}_$_seq';
  }

  DownloadTaskItem _enqueue(String id, String title, String badge) {
    final t = DownloadTaskItem(id: id, title: title, badge: badge);
    _tasks.add(t);
    _byId[id] = t;
    notifyListeners();
    return t;
  }

  void _finish(DownloadTaskItem t, {String? uri, String? error}) {
    if (t.status.isTerminal) return;
    t.finishedAt = DateTime.now();
    if (error != null) {
      t.status = DownloadTaskStatus.error;
      t.error = error;
      t.stage = '';
      notifyListeners();
    } else {
      t.status = DownloadTaskStatus.done;
      t.uri = uri;
      t.stage = '';
      if (t.totalBytes > 0 && t.receivedBytes < t.totalBytes) t.receivedBytes = t.totalBytes;
      notifyListeners();
    }
    final snapshot = t;
    for (final cb in List<void Function(DownloadTaskItem)>.from(onTaskFinishedCallbacks)) {
      try {
        cb(snapshot);
      } catch (_) {}
    }
  }

  /// 收藏页「B站/平台收藏」点下载：后台解析 → 选首个非仅视频流 → 带 taskId 下载。
  /// 立即返回 taskId，不阻塞 UI。解析与下载失败都会写入任务 error。
  String startPlatformTask({
    required String title,
    String badge = '',
    String pageUrl = '',
    String url = '',
    Map<String, String> headers = const {},
    List<String> segments = const [],
    bool resolveFirst = true,
  }) {
    ensureHandler();
    final id = _newId();
    _enqueue(id, title, badge);
    // ignore: discarded_futures
    _runPlatformTask(id, pageUrl: pageUrl, url: url, headers: headers, segments: segments, resolveFirst: resolveFirst);
    return id;
  }

  Future<void> _runPlatformTask(
    String id, {
    required String pageUrl,
    required String url,
    required Map<String, String> headers,
    required List<String> segments,
    required bool resolveFirst,
  }) async {
    final t = _byId[id];
    if (t == null) return;
    t.retry = () async { startPlatformTask(title: titleSafe(t), badge: t.badge, pageUrl: pageUrl, url: url, headers: headers, segments: segments, resolveFirst: resolveFirst); };
    try {
      var targetUrl = url;
      var targetHeaders = headers;
      var targetSegments = segments;
      var targetName = _autoName(t.badge, t.title);

      if (resolveFirst && pageUrl.trim().isNotEmpty) {
        t.status = DownloadTaskStatus.resolving;
        t.stage = '解析视频流…';
        notifyListeners();
        final media = await resolvePlatform(pageUrl);
        if (media.streams.isEmpty) {
          _finish(t, error: '未解析到可用视频流${media.note.isNotEmpty ? '：${media.note}' : ''}');
          return;
        }
        final pick = media.streams.firstWhere(
          (s) => !s.isVideoOnly,
          orElse: () => media.streams.first,
        );
        targetUrl = pick.url;
        targetHeaders = pick.headers;
        targetSegments = pick.segments;
        targetName = platformFileName(media, pick);
        if (t.title.isEmpty || t.title == '正在解析…') {
          t.title = media.title.isEmpty ? t.title : media.title;
        }
      }

      if (targetUrl.isEmpty) {
        _finish(t, error: '解析结果为空');
        return;
      }

      t.status = DownloadTaskStatus.downloading;
      t.stage = targetSegments.isNotEmpty ? '分片 1/${targetSegments.length}' : '';
      t.totalBytes = -1;
      notifyListeners();

      final res = await platformChannel.invokeMethod<Map>('platformDownload', {
        'url': targetUrl,
        'name': targetName,
        'headers': targetHeaders,
        'segments': targetSegments,
        'taskId': id,
      });
      final uri = res?['uri']?.toString();
      _finish(t, uri: uri);
    } catch (e) {
      _finish(t, error: _shortError(e));
    }
  }

  /// 主页/X 收藏等普通下载走 Kotlin `download`（带 taskId 拿进度）。
  String startNormalTask({
    required String url,
    required String name,
    String title = '',
    String badge = '',
  }) {
    ensureHandler();
    final id = _newId();
    _enqueue(id, title.isEmpty ? name : title, badge);
    // ignore: discarded_futures
    _runNormalTask(id, url: url, name: name);
    return id;
  }

  Future<void> _runNormalTask(String id, {required String url, required String name}) async {
    final t = _byId[id];
    if (t == null) return;
    t.retry = () async { startNormalTask(url: url, name: name, title: t.title, badge: t.badge); };
    try {
      t.status = DownloadTaskStatus.downloading;
      t.totalBytes = -1;
      t.stage = '';
      notifyListeners();
      final res = await platformChannel.invokeMethod<Map>('download', {
        'url': url,
        'name': name,
        'taskId': id,
      });
      _finish(t, uri: res?['uri']?.toString());
    } catch (e) {
      _finish(t, error: _shortError(e));
    }
  }

  /// 已有平台解析结果（主页点单个流下载）也走 [startPlatformTask] 的直链模式。
  String startPlatformStreamTask({
    required String title,
    String badge = '',
    required String url,
    Map<String, String> headers = const {},
    List<String> segments = const [],
  }) {
    return startPlatformTask(
      title: title,
      badge: badge,
      url: url,
      headers: headers,
      segments: segments,
      resolveFirst: false,
    );
  }

  String _autoName(String badge, String title) {
    final base = '${badge.isEmpty ? '' : '${badge}_'}$title'.replaceAll(RegExp(r'[\\/:*?"<>|\s]+'), '_');
    final cut = base.length > 48 ? base.substring(0, 48) : base;
    final ts = DateTime.now().millisecondsSinceEpoch % 1000000;
    return '${cut}_$ts.mp4';
  }

  String _shortError(Object e) {
    final s = e.toString();
    final idx = s.indexOf('PlatformException');
    final cleaned = idx >= 0 ? s.substring(idx) : s;
    return cleaned.length > 200 ? '${cleaned.substring(0, 200)}…' : cleaned;
  }
}

String titleSafe(DownloadTaskItem t) => t.title.isEmpty ? '任务' : t.title;

/// 便捷入口：确保默认单例已注册原生进度监听。
void bindDownloadTaskProgress() {
  DownloadTaskManager.instance.ensureHandler();
}

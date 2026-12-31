import 'dart:typed_data';

import 'package:flutter/services.dart';

const platformChannel = MethodChannel('com.zaiens.mediadl/native');

class PlatformInfo {
  const PlatformInfo(this.id, this.name, this.hint, this.color);
  final String id;
  final String name;
  final String hint;
  final int color;
}

/// 已支持解析的平台清单（与原生 PlatformResolver 一致）。
const supportedPlatforms = <PlatformInfo>[
  PlatformInfo('douyin', '抖音', '分享文案可直贴，无水印', 0xFFFE2C55),
  PlatformInfo('tiktok', 'TikTok', '无水印（公开解析接口）', 0xFF25F4EE),
  PlatformInfo('bilibili', 'Bilibili', 'BV/av/b23短链，MP4混合流', 0xFF00A1D6),
  PlatformInfo('youtube', 'YouTube', 'InnerTube 解析，含合一流', 0xFFFF0000),
  PlatformInfo('vimeo', 'Vimeo', 'HLS 自动选最高清晰度', 0xFF1AB7EA),
];

class PlatformStream {
  PlatformStream(this.raw);
  final Map raw;
  String get label => raw['label']?.toString() ?? '';
  String get url => raw['url']?.toString() ?? '';
  int get size => (raw['size'] is num) ? (raw['size'] as num).toInt() : 0;
  bool get isVideoOnly => raw['isVideoOnly'] == true;
  int get qn => (raw['qn'] is num) ? (raw['qn'] as num).toInt() : 0;
  bool get needsReResolve => raw['needsReResolve'] == true;
  Map<String, String> get headers {
    final h = raw['headers'];
    final out = <String, String>{};
    if (h is Map) {
      h.forEach((k, v) => out['$k'] = '$v');
    }
    return out;
  }

  List<String> get segments {
    final s = raw['segments'];
    if (s is List) {
      return s.map((e) => (e is Map ? e['url']?.toString() ?? '' : e?.toString() ?? '')).where((e) => e.isNotEmpty).toList();
    }
    return const [];
  }
}

class PlatformQuality {
  PlatformQuality(this.raw);
  final Map raw;
  int get qn => (raw['qn'] is num) ? (raw['qn'] as num).toInt() : 0;
  String get label => raw['label']?.toString() ?? 'Q$qn';
}

class PlatformMedia {
  PlatformMedia(this.raw);
  final Map raw;
  String get platform => raw['platform']?.toString() ?? '';
  String get title => raw['title']?.toString() ?? '';
  String get author => raw['author']?.toString() ?? '';
  String get cover => raw['cover']?.toString() ?? '';
  String get pageUrl => raw['pageUrl']?.toString() ?? '';
  String get note => raw['note']?.toString() ?? '';
  int get durationMs => (raw['duration'] is num) ? (raw['duration'] as num).toInt() : 0;

  List<PlatformStream> get streams {
    final l = raw['streams'];
    if (l is List) {
      return l.whereType<Map>().map((e) => PlatformStream(Map<String, dynamic>.from(e))).where((e) => e.url.isNotEmpty).toList();
    }
    return const [];
  }

  List<PlatformQuality> get qualities {
    final l = raw['qualityOptions'];
    if (l is List) {
      return l.whereType<Map>().map((e) => PlatformQuality(Map<String, dynamic>.from(e))).toList();
    }
    return const [];
  }

  String get platformName {
    for (final p in supportedPlatforms) {
      if (p.id == platform) return p.name;
    }
    return platform;
  }

  String get durationText {
    if (durationMs <= 0) return '';
    final s = (durationMs / 1000).round();
    final m = s ~/ 60;
    final r = s % 60;
    return '$m:${r.toString().padLeft(2, '0')}';
  }
}

bool isPlatformUrl(String url) {
  final u = url.toLowerCase();
  return u.contains('douyin.com') ||
      u.contains('iesdouyin.com') ||
      u.contains('tiktok.com') ||
      u.contains('bilibili.com') ||
      u.contains('b23.tv') ||
      u.contains('youtube.com') ||
      u.contains('youtu.be') ||
      u.contains('vimeo.com');
}

/// 从任意分享文案中提取第一个 http(s) 链接。
String extractFirstUrl(String text) {
  final m = RegExp('https?://[^\\s<>"]+').firstMatch(text);
  return m?.group(0) ?? text.trim();
}

Future<PlatformMedia> resolvePlatform(String text, {int qn = 0}) async {
  final url = extractFirstUrl(text);
  final res = await platformChannel.invokeMethod<Map>('resolvePlatform', {'url': url, 'qn': qn});
  if (res == null) throw Exception('解析结果为空');
  return PlatformMedia(Map<String, dynamic>.from(res));
}

Future<Map> downloadPlatformStream(PlatformMedia media, PlatformStream stream, String name) async {
  final res = await platformChannel.invokeMethod<Map>('platformDownload', {
    'url': stream.url,
    'name': name,
    'headers': stream.headers,
    'segments': stream.segments,
  });
  return res == null ? <String, dynamic>{} : Map<String, dynamic>.from(res);
}

String platformFileName(PlatformMedia media, PlatformStream stream) {
  final base = '${media.platformName}_${media.title}'.replaceAll(RegExp(r'[\\/:*?"<>|\s]+'), '_');
  final cut = base.length > 48 ? base.substring(0, 48) : base;
  final ts = DateTime.now().millisecondsSinceEpoch % 1000000;
  return '${cut}_$ts.mp4';
}

Future<Uint8List?> fetchPlatformBytes(String url) async {
  try {
    return await platformChannel.invokeMethod<Uint8List>('httpGet', {'url': url});
  } catch (_) {
    return null;
  }
}

// ---------- 平台登录态与收藏 ----------

Future<Map<String, dynamic>> platformSession(String platform) async {
  try {
    final res = await platformChannel.invokeMethod<Map>('platformSession', {'platform': platform});
    return res == null ? <String, dynamic>{'loggedIn': false} : Map<String, dynamic>.from(res);
  } catch (e) {
    return <String, dynamic>{'loggedIn': false, 'note': '检测失败：$e'};
  }
}

Future<bool> platformLogin(String platform) async {
  final res = await platformChannel.invokeMethod<Map>('platformLogin', {'platform': platform});
  return res?['ok'] == true;
}

Future<void> platformLogout(String platform) async {
  await platformChannel.invokeMethod('platformLogout', {'platform': platform});
}

Future<Map<String, dynamic>> platformFavList(String platform, {String kind = 'fav', String folderId = '', int page = 1}) async {
  try {
    final res = await platformChannel.invokeMethod<Map>('platformFavList', {
      'platform': platform,
      'kind': kind,
      'folderId': folderId,
      'page': page,
    });
    return res == null ? <String, dynamic>{'items': []} : Map<String, dynamic>.from(res);
  } catch (e) {
    return <String, dynamic>{'items': [], 'note': '拉取失败：$e'};
  }
}

String prettyBytes(int n) {
  if (n <= 0) return '';
  if (n < 1024) return '$n B';
  if (n < 1024 * 1024) return '${(n / 1024).toStringAsFixed(0)} KB';
  if (n < 1024 * 1024 * 1024) return '${(n / 1024 / 1024).toStringAsFixed(1)} MB';
  return '${(n / 1024 / 1024 / 1024).toStringAsFixed(2)} GB';
}

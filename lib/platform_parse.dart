import 'platform_service.dart';

/// 平台解析结果到通用媒体条目的转换（供主界面下载 Tab 使用，不涉及 UI 组件）。
class PlatformParsedItem {
  PlatformParsedItem({
    required this.url,
    required this.thumb,
    required this.title,
    required this.label,
    required this.platformName,
    required this.headers,
    required this.segments,
    required this.size,
    required this.isVideoOnly,
  });

  final String url;
  final String thumb;
  String title;
  final String label;
  final String platformName;
  final Map<String, String> headers;
  final List<String> segments;
  final int size;
  final bool isVideoOnly;
}

/// 解析一个平台链接（抖音/TikTok/B站/YouTube/Vimeo），返回可下载的流列表。
/// 第一个元素代表视频主标题/封面，每个流一个条目。
Future<List<PlatformParsedItem>> parsePlatformUrl(String url) async {
  final media = await resolvePlatform(url);
  final cover = media.cover;
  return media.streams.map((s) {
    return PlatformParsedItem(
      url: s.url,
      thumb: cover,
      title: '${media.title} · ${s.label}',
      label: s.label,
      platformName: media.platformName,
      headers: s.headers,
      segments: s.segments,
      size: s.size,
      isVideoOnly: s.isVideoOnly,
    );
  }).toList();
}

/// 主界面下载 Tab 展示用的流筛选：优先音视频合一的流（最多 4 条），
/// 再补最多 2 条仅视频轨（按体积降序），避免一次解析刷出几十张卡片。
List<PlatformParsedItem> pickPreferredStreams(List<PlatformParsedItem> all) {
  final muxed = all.where((e) => !e.isVideoOnly).take(4).toList();
  final videoOnly = all.where((e) => e.isVideoOnly).toList()
    ..sort((a, b) => b.size.compareTo(a.size));
  return [...muxed, ...videoOnly.take(2)];
}

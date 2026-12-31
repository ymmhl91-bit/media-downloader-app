import 'dart:async';
import 'dart:convert';
import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:url_launcher/url_launcher.dart';

import 'favorites_page.dart';
import 'platform_parse.dart';
import 'platform_service.dart';
import 'theme.dart';
import 'ui/app_widgets.dart';
import 'ui/media_cards.dart';
import 'ui/platform_grid.dart';

void main() => runApp(const MediaDownloaderApp());

const channel = MethodChannel('com.zaiens.mediadl/native');
final thumbCache = <String, Uint8List>{};

Future<Uint8List> nativeGetBytes(String url) async {
  final res = await channel.invokeMethod<Uint8List>('httpGet', {'url': url});
  if (res == null) throw Exception('响应为空');
  return res;
}

class MediaItem {
  MediaItem({required this.url, required this.type, required this.thumb, required this.title, this.viaPlatform = false, this.headers = const {}, this.segments = const []});
  final String url;
  final String type; // image, gif, video
  final String thumb;
  final String title;
  /// 来自抖音/TikTok/B站/YouTube/Vimeo 解析：下载时走 platformDownload（带 Referer/UA/Cookie 与分段）
  final bool viaPlatform;
  final Map<String, String> headers;
  final List<String> segments;
  String status = '待下载';
  String? localUri;
  bool downloading = false;

  bool get isVideo => type == 'video' || url.contains('playlist.m3u8');
  String get typeLabel => type == 'video' ? '视频' : (type == 'gif' ? 'GIF' : '图片');
}

class DownloadedEntry {
  DownloadedEntry(this.map);
  final Map map;
  String get name => map['name']?.toString() ?? '';
  String get uri => map['uri']?.toString() ?? '';
  String get mime => map['mime']?.toString() ?? '';
  int get size => (map['size'] is num) ? (map['size'] as num).toInt() : 0;
  bool get isVideo => mime.startsWith('video/') || RegExp(r'\.(mp4|ts|mov|webm)$', caseSensitive: false).hasMatch(name);
  bool get isGif => name.toLowerCase().endsWith('.gif');
}

class MediaDownloaderApp extends StatelessWidget {
  const MediaDownloaderApp({super.key});
  @override
  Widget build(BuildContext context) => MaterialApp(
    title: '媒体下载器',
    debugShowCheckedModeBanner: false,
    theme: buildAppTheme(),
    home: const HomeShell(),
  );
}

class HomeShell extends StatefulWidget {
  const HomeShell({super.key});
  @override State<HomeShell> createState() => _HomeShellState();
}
class _HomeShellState extends State<HomeShell> with WidgetsBindingObserver {
  int index = 0;
  bool floatingNav = false;
  final downloadKey = GlobalKey<_DownloadPageState>();
  final downloadedKey = GlobalKey<_DownloadedPageState>();
  final favoritesKey = GlobalKey();
  String lastAutoClip = '';

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    SharedPreferences.getInstance().then((prefs) {
      if (mounted) setState(() => floatingNav = prefs.getBool('floating_nav') ?? false);
    });
  }
  @override
  void dispose() { WidgetsBinding.instance.removeObserver(this); super.dispose(); }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) checkAutoClipboard();
  }

  Future<void> checkAutoClipboard() async {
    final p = await SharedPreferences.getInstance();
    if (!(p.getBool('auto_clipboard') ?? false)) return;
    await Future.delayed(const Duration(milliseconds: 300));
    try {
      final text = (await channel.invokeMethod<String>('readClipboard'))?.trim() ?? '';
      if (text.isEmpty || text == lastAutoClip) return;
      final urls = extractUrls(text);
      if (urls.isNotEmpty) {
        lastAutoClip = text;
        setState(() => index = 0);
        downloadKey.currentState?.setInputText(text);
        unawaited(downloadKey.currentState?.parseUrls() ?? Future.value());
      }
    } catch (_) {}
  }

  void onNavChanged(bool v) {
    setState(() => floatingNav = v);
    SharedPreferences.getInstance().then((p) => p.setBool('floating_nav', v));
  }

  Widget buildBar() {
    final destinations = [
      NavigationDestination(icon: Icon(Icons.download_outlined), selectedIcon: Icon(Icons.download), label: '下载'),
      NavigationDestination(icon: Icon(Icons.folder_outlined), selectedIcon: Icon(Icons.folder), label: '已下载'),
      NavigationDestination(icon: Icon(Icons.bookmark_outline), selectedIcon: Icon(Icons.bookmark), label: '收藏'),
      NavigationDestination(icon: Icon(Icons.settings_outlined), selectedIcon: Icon(Icons.settings), label: '设置'),
    ];
    if (floatingNav) {
      return SafeArea(
        child: Padding(
          padding: const EdgeInsets.fromLTRB(16, 0, 16, 12),
          child: Material(
            elevation: 20,
            shadowColor: Colors.black.withOpacity(0.45),
            color: AppColors.bgElevated,
            borderRadius: BorderRadius.circular(AppRadius.xl),
            child: ClipRRect(
              borderRadius: BorderRadius.circular(AppRadius.xl),
              child: NavigationBar(
                backgroundColor: AppColors.bgElevated,
                elevation: 0,
                height: 64,
                selectedIndex: index,
                onDestinationSelected: (v) => setState(() => index = v),
                destinations: destinations,
              ),
            ),
          ),
        ),
      );
    }
    return NavigationBar(selectedIndex: index, onDestinationSelected: (v) => setState(() => index = v), destinations: destinations);
  }

  @override
  Widget build(BuildContext context) {
    final pages = [
      DownloadPage(key: downloadKey, onClearClipboard: () => lastAutoClip = '', onPlatformDownloaded: () => downloadedKey.currentState?.loadFiles()),
      DownloadedPage(key: downloadedKey),
      FavoritesPage(key: favoritesKey, onDownloaded: () => downloadedKey.currentState?.loadFiles()),
      SettingsPage(
        onAutoClipboardEnabled: checkAutoClipboard,
        floatingNav: floatingNav,
        onFloatingNavChanged: onNavChanged,
      ),
    ];
    return Scaffold(
      extendBody: floatingNav,
      body: SafeArea(child: IndexedStack(index: index, children: pages)),
      bottomNavigationBar: buildBar(),
    );
  }
}

List<String> extractUrls(String text) {
  final matches = RegExp(r'https?://[^\s<>]+').allMatches(text).map((m) => m.group(0)!).toList();
  final out = <String>[];
  for (final u in matches) {
    if (!out.contains(u)) out.add(u);
  }
  return out;
}

Future<List<MediaItem>> parseMediaUrl(String url) async {
  final out = <MediaItem>[];
  final tw = RegExp(r'(?:twitter\.com|x\.com)/([^/]+)/status/(\d+)').firstMatch(url);
  if (tw != null) {
    final user = tw.group(1), id = tw.group(2);
    final apis = [
      'https://api.fxtwitter.com/$user/status/$id',
      'https://api.fxtwitter.com/i/status/$id',
      'https://api.vxtwitter.com/$user/status/$id',
    ];
    Map? tweet;
    Object? lastError;
    for (final api in apis) {
      try {
        final bytes = await nativeGetBytes(api);
        final json = jsonDecode(utf8.decode(bytes)) as Map;
        if (json['tweet'] is Map) { tweet = json['tweet'] as Map; break; }
      } catch (e) { lastError = e; }
    }
    if (tweet == null) throw Exception('Twitter 解析失败，请检查网络或代理（$lastError）');
    final title = tweet['text']?.toString() ?? '';
    void collect(Map? media) {
      if (media == null) return;
      final all = media['all'];
      if (all is List) {
        for (final m in all) {
          if (m is! Map) continue;
          var u = (m['url'] ?? m['media_url_https'] ?? '').toString();
          if (u.isEmpty) continue;
          u = u.replaceAll('name=small', 'name=large').replaceAll('name=medium', 'name=large');
          var type = m['type']?.toString() ?? 'photo';
          type = type == 'video' ? 'video' : (type == 'gif' ? 'gif' : 'image');
          var thumb = m['thumbnail_url']?.toString() ?? '';
          if (thumb.isEmpty && type == 'image') thumb = u;
          out.add(MediaItem(url: u, type: type, thumb: thumb, title: title.isEmpty ? u : title));
        }
      }
    }
    collect(tweet['media'] as Map?);
    final quote = tweet['quote'];
    if (quote is Map) collect(quote['media'] as Map?);
    if (out.isEmpty) throw Exception('该推文未解析到媒体内容');
    return out;
  }

  if (url.contains('bsky.app') || url.contains('bsky.social')) {
    final m = RegExp(r'/profile/([^/]+)/post/(\w+)').firstMatch(url);
    if (m != null) {
      final handle = m.group(1)!, rkey = m.group(2)!;
      final rj = await nativeGetBytes('https://public.api.bsky.app/xrpc/com.atproto.identity.resolveHandle?handle=$handle');
      final did = (jsonDecode(utf8.decode(rj)) as Map)['did']?.toString() ?? '';
      final uri = Uri.encodeComponent('at://$did/app.bsky.feed.post/$rkey');
      final pj = await nativeGetBytes('https://public.api.bsky.app/xrpc/app.bsky.feed.getPosts?uris=$uri');
      final posts = (jsonDecode(utf8.decode(pj)) as Map)['posts'] as List?;
      if (posts != null && posts.isNotEmpty) {
        final post = posts.first as Map;
        final rec = post['record'] as Map?;
        final title = rec?['text']?.toString() ?? url;
        final emb = (rec?['embed'] ?? post['embed']) as Map?;
        final et = emb?['\$type']?.toString() ?? '';
        if (et.contains('images')) {
          for (final im in (emb!['images'] as List? ?? [])) {
            if (im is Map) {
              final img = (im['fullsize'] ?? im['thumb'])?.toString();
              if (img != null && img.isNotEmpty) {
                out.add(MediaItem(url: img, type: 'image', thumb: (im['thumb'] ?? img).toString(), title: title));
              }
            }
          }
        } else if (et.contains('video')) {
          final pl = emb?['playlist']?.toString() ?? '';
          final th = emb?['thumbnail']?.toString() ?? '';
          if (pl.isNotEmpty) out.add(MediaItem(url: pl, type: 'video', thumb: th, title: title));
        }
      }
      if (out.isNotEmpty) return out;
      throw Exception('Bluesky 未解析到媒体');
    }
  }

  if (RegExp(r'\.(gif|jpe?g|png|webp|mp4)(\?.*)?$', caseSensitive: false).hasMatch(url)) {
    final isGif = RegExp(r'\.gif(\?|$)', caseSensitive: false).hasMatch(url);
    final isVid = RegExp(r'\.mp4(\?|$)', caseSensitive: false).hasMatch(url);
    return [MediaItem(url: url, type: isGif ? 'gif' : (isVid ? 'video' : 'image'), thumb: url, title: url)];
  }
  throw Exception('不支持的链接格式');
}

class DownloadPage extends StatefulWidget {
  const DownloadPage({super.key, this.onClearClipboard, this.onPlatformDownloaded});
  final VoidCallback? onClearClipboard;
  final VoidCallback? onPlatformDownloaded;
  @override State<DownloadPage> createState() => _DownloadPageState();
}
class _DownloadPageState extends State<DownloadPage> {
  final controller = TextEditingController();
  final items = <MediaItem>[];
  final selected = <int>{};
  bool manage = false;
  bool busy = false;
  String logText = '';

  List<String> get recognized => extractUrls(controller.text);

  void setInputText(String text) {
    controller.text = text;
    controller.selection = TextSelection.collapsed(offset: text.length);
    if (mounted) setState(() {});
  }

  Future<void> paste() async {
    try {
      final text = await channel.invokeMethod<String>('readClipboard') ?? '';
      if (text.trim().isEmpty) { toast('剪切板为空'); return; }
      final cur = controller.text.trimRight();
      setInputText(cur.isEmpty ? text : '$cur\n$text');
      toast('已粘贴');
    } catch (_) { toast('读取剪切板失败'); }
  }

  Future<void> clearAll() async {
    controller.clear();
    lastClipReset();
    try { await channel.invokeMethod('clearClipboard'); } catch (_) {}
    setState(() {});
    toast('已清空输入框和剪切板');
  }
  void lastClipReset() => widget.onClearClipboard?.call();

  void toast(String msg) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(msg), duration: const Duration(seconds: 2)));
  }

  Future<void> parseUrls() async {
    final urls = recognized;
    if (urls.isEmpty) { toast('请先输入链接'); return; }
    if (busy) return;
    setState(() { busy = true; items.clear(); selected.clear(); manage = false; logText = '正在解析 ${urls.length} 个链接…'; });
    final result = <MediaItem>[];
    final errs = <String>[];
    await Future.wait(urls.map((u) async {
      try {
        if (isPlatformUrl(u)) {
          final parsed = pickPreferredStreams(await parsePlatformUrl(u));
          if (parsed.isEmpty) throw Exception('未解析到可用视频流');
          for (final p in parsed) {
            result.add(MediaItem(
              url: p.url,
              type: 'video',
              thumb: p.thumb,
              title: '${p.platformName} · ${p.title}',
              viaPlatform: true,
              headers: p.headers,
              segments: p.segments,
            ));
          }
          return;
        }
        result.addAll(await parseMediaUrl(u));
      } catch (e) {
        errs.add('$u：${e.toString().replaceFirst(RegExp(r'^PlatformException\([^)]*\): ?'), '')}');
      }
    }));
    // 去重 URL
    final seen = <String>{};
    final unique = result.where((e) => seen.add(e.url)).toList();
    if (!mounted) return;
    setState(() {
      items.addAll(unique);
      busy = false;
      logText = errs.isEmpty ? '解析完成：${unique.length} 个媒体' : '${errs.length} 条失败：${errs.first}';
    });
  }

  String nameOf(MediaItem it) {
    final clean = it.url.split('?').first;
    var fn = clean.split('/').last;
    if (it.url.contains('m3u8')) fn = '$fn.ts';
    else if (!fn.contains('.')) fn = '$fn${it.isVideo ? '.mp4' : '.jpg'}';
    return '${DateTime.now().millisecondsSinceEpoch % 100000}_${it.title.hashCode.abs() % 10000}_$fn'.replaceAll(RegExp(r'[^a-zA-Z0-9_.-]'), '_');
  }

  Future<void> downloadOne(int index) async {
    final it = items[index];
    if (it.downloading) return;
    setState(() { it.downloading = true; it.status = '下载中…'; });
    try {
      final Map? res = it.viaPlatform
          ? await platformChannel.invokeMethod<Map>('platformDownload', {
              'url': it.url,
              'name': nameOf(it).replaceAll(RegExp(r'\.(jpg|png|webp|gif)$'), '.mp4'),
              'headers': it.headers,
              'segments': it.segments,
            })
          : await channel.invokeMethod<Map>('download', {'url': it.url, 'name': nameOf(it)});
      if (!mounted) return;
      setState(() { it.status = '已完成'; it.localUri = res?['uri']?.toString(); it.downloading = false; });
      if (it.viaPlatform) widget.onPlatformDownloaded?.call();
    } catch (e) {
      if (!mounted) return;
      setState(() { it.status = '下载失败'; it.downloading = false; });
      toast('下载失败：$e');
    }
  }

  Future<void> downloadBatch() async {
    final targets = manage ? selected.toList() : List.generate(items.length, (i) => i);
    if (targets.isEmpty) { toast('没有选中的媒体'); return; }
    for (final i in targets) {
      await downloadOne(i);
    }
  }

  void previewItem(MediaItem it) async {
    if (it.isVideo) {
      final ok = await launchUrl(Uri.parse(it.url), mode: LaunchMode.externalApplication);
      if (!ok) toast('无法打开视频预览，建议先下载');
      return;
    }
    showDialog(context: context, builder: (_) => Dialog(child: SizedBox(width: double.infinity, child: Column(mainAxisSize: MainAxisSize.min, children: [
      Flexible(child: FutureBuilder<Uint8List>(
        future: thumbCache[it.url] != null ? Future.value(thumbCache[it.url]) : nativeGetBytes(it.url).then((b) { thumbCache[it.url] = b; return b; }),
        builder: (_, snap) => snap.hasData ? InteractiveViewer(child: Image.memory(snap.data!)) : const Padding(padding: EdgeInsets.all(40), child: CircularProgressIndicator()),
      )),
      TextButton(onPressed: () => Navigator.pop(context), child: const Text('关闭')),
    ]))));
  }

  void itemMenu(int i) {
    showModalBottomSheet(context: context, builder: (c) => Wrap(children: [
      ListTile(leading: const Icon(Icons.play_circle), title: const Text('预览'), onTap: () { Navigator.pop(c); previewItem(items[i]); }),
      ListTile(leading: const Icon(Icons.download), title: const Text('下载此媒体'), onTap: () { Navigator.pop(c); downloadOne(i); }),
      ListTile(leading: const Icon(Icons.copy), title: const Text('复制链接'), onTap: () { Navigator.pop(c); Clipboard.setData(ClipboardData(text: items[i].url)); toast('已复制'); }),
      ListTile(leading: const Icon(Icons.delete), title: const Text('移除'), onTap: () { Navigator.pop(c); setState(() { items.removeAt(i); selected.clear(); }); }),
    ]));
  }

  void toggleSelect(int i) {
    setState(() {
      if (selected.contains(i)) { selected.remove(i); } else { selected.add(i); }
    });
  }

  List<PlatformEntry> get platformEntries => [
    PlatformEntry(id: 'x', name: 'X / Twitter', subtitle: '推文图片 · 视频 · GIF', icon: Icons.close, accent: const Color(0xFFE7E9EA), onTap: () => toast('把 X 推文链接粘贴到上方输入框即可解析')),
    PlatformEntry(id: 'bluesky', name: 'Bluesky', subtitle: '图片 · 视频直链解析', icon: Icons.cloud_outlined, accent: AppColors.accent, onTap: () => toast('把 Bluesky 帖子链接粘贴到上方输入框即可解析')),
    PlatformEntry(id: 'direct', name: '直链媒体', subtitle: 'MP4 · GIF · JPG · PNG · WebP', icon: Icons.link, accent: AppColors.primary, onTap: () => toast('把媒体直链粘贴到上方输入框即可解析')),
    PlatformEntry(id: 'douyin', name: '抖音', subtitle: '分享文案可直贴 · 无水印', icon: Icons.music_note, accent: const Color(0xFFFE2C55), onTap: () => toast('把抖音分享文案或链接粘贴到上方输入框即可解析')),
    PlatformEntry(id: 'tiktok', name: 'TikTok', subtitle: '无水印 · 链接解析', icon: Icons.public, accent: const Color(0xFF25F4EE), onTap: () => toast('把 TikTok 链接粘贴到上方输入框即可解析')),
    PlatformEntry(id: 'bilibili', name: 'Bilibili', subtitle: 'BV / av / b23短链 · 收藏夹', icon: Icons.live_tv, accent: const Color(0xFF00A1D6), onTap: () => toast('把 B 站链接粘贴到上方输入框即可解析')),
    PlatformEntry(id: 'youtube', name: 'YouTube', subtitle: 'watch / youtu.be / shorts', icon: Icons.play_circle_outline, accent: const Color(0xFFFF0000), onTap: () => toast('把 YouTube 链接粘贴到上方输入框即可解析')),
    PlatformEntry(id: 'vimeo', name: 'Vimeo', subtitle: 'HLS 自动选最高清晰度', icon: Icons.videocam_outlined, accent: const Color(0xFF1AB7EA), onTap: () => toast('把 Vimeo 链接粘贴到上方输入框即可解析')),
  ];

  @override
  Widget build(BuildContext context) {
    final list = List.generate(items.length, (i) => i);
    return ListView(
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 120),
      children: [
        GradientHeader(
          title: '媒体下载器',
          subtitle: '粘贴链接 · 一键解析 · 保存到本地相册',
          trailing: Row(mainAxisSize: MainAxisSize.min, children: [
            RoundIconAction(icon: Icons.content_paste, tooltip: '粘贴', onTap: paste),
          ]),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              AppSearchField(
                controller: controller,
                label: '粘贴媒体链接',
                hint: '支持 Twitter/X、Bluesky、抖音、TikTok、Bilibili、YouTube、Vimeo、图片/GIF 直链，可多行粘贴',
                trailingIcon: Icons.link,
                onChanged: (_) => setState(() {}),
              ),
              const SizedBox(height: AppSpacing.sm),
              Row(children: [
                PillTag(label: '已识别 ${recognized.length} 个链接', color: AppColors.accent, icon: Icons.link),
                const Spacer(),
                TextButton(onPressed: clearAll, child: const Text('全删')),
              ]),
              const SizedBox(height: AppSpacing.xs),
              Row(children: [
                Expanded(child: FilledButton.icon(onPressed: busy ? null : parseUrls, icon: const Icon(Icons.auto_awesome, size: 18), label: const Text('解析链接'))),
                const SizedBox(width: AppSpacing.sm),
                Expanded(child: OutlinedButton.icon(
                  onPressed: items.isEmpty ? null : downloadBatch,
                  icon: const Icon(Icons.download, size: 18),
                  label: Text(manage ? '下载所选(${selected.length})' : '全部下载', maxLines: 1, overflow: TextOverflow.ellipsis),
                )),
              ]),
              if (busy) const Padding(padding: EdgeInsets.only(top: 10), child: LinearProgressIndicator()),
              if (logText.isNotEmpty)
                Padding(
                  padding: const EdgeInsets.only(top: 8),
                  child: Text(logText, style: TextStyle(fontSize: 12, color: logText.contains('失败') ? AppColors.warning : AppColors.success)),
                ),
            ],
          ),
        ),
        const SizedBox(height: AppSpacing.lg),
        SurfaceCard(
          padding: const EdgeInsets.all(AppSpacing.md),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const SectionHeader(title: '支持平台'),
              PlatformGrid(entries: platformEntries),
            ],
          ),
        ),
        const SizedBox(height: AppSpacing.lg),
        if (items.isNotEmpty) ...[
          SectionHeader(
            title: '解析结果',
            count: items.length,
            action: Row(mainAxisSize: MainAxisSize.min, children: [
              TextButton(onPressed: () => setState(() { manage = !manage; if (!manage) selected.clear(); }), child: Text(manage ? '完成' : '多选')),
              if (manage) ...[
                TextButton(onPressed: () => setState(() { selected.clear(); selected.addAll(List.generate(items.length, (i) => i)); }), child: const Text('全选')),
                TextButton(onPressed: () => setState(() { final s = <int>{}; for (var i = 0; i < items.length; i++) { if (!selected.contains(i)) s.add(i); } selected..clear()..addAll(s); }), child: const Text('反选')),
                TextButton(onPressed: selected.isEmpty ? null : () => setState(() { items.removeWhere((it) => selected.contains(items.indexOf(it))); selected.clear(); }), child: const Text('移除所选')),
              ],
            ]),
          ),
        ],
        if (items.isEmpty)
          const Padding(
            padding: EdgeInsets.only(top: 24),
            child: EmptyStateView(
              icon: Icons.perm_media_outlined,
              title: '还没有解析结果',
              description: '在上方粘贴链接后点击「解析链接」，媒体预览卡片会显示在这里',
            ),
          )
        else
          ...list.map((i) {

            final it = items[i];
            return Padding(
              padding: const EdgeInsets.only(bottom: 10),
              child: Row(
                children: [
                  if (manage)
                    Padding(
                      padding: const EdgeInsets.only(right: 4),
                      child: Checkbox(value: selected.contains(i), onChanged: (_) => toggleSelect(i)),
                    ),
                  Expanded(
                    child: MediaCard(
                      url: it.url,
                      thumb: it.thumb,
                      typeLabel: it.typeLabel,
                      title: it.title,
                      status: it.status,
                      downloading: it.downloading,
                      onTap: () { if (manage) { toggleSelect(i); } else { previewItem(it); } },
                      onLongPress: () => itemMenu(i),
                      onDownload: it.downloading ? null : () => downloadOne(i),
                      onMenu: () => itemMenu(i),
                    ),
                  ),
                ],
              ),
            );
          }),
      ],
    );
  }
}

class ThumbView extends StatelessWidget {
  const ThumbView({super.key, required this.url});
  final String url;
  @override Widget build(BuildContext context) {
    if (url.isEmpty) return Container(color: AppColors.cardHigh, child: const Icon(Icons.image, color: AppColors.textMuted));
    return FutureBuilder<Uint8List>(
      future: thumbCache[url] != null ? Future.value(thumbCache[url]) : nativeGetBytes(url).then((b) { thumbCache[url] = b; return b; }),
      builder: (_, snap) {
        if (snap.hasData) return Image.memory(snap.data!, fit: BoxFit.cover, errorBuilder: (_, __, ___) => const Icon(Icons.broken_image, color: AppColors.textMuted));
        return const Center(child: CircularProgressIndicator(strokeWidth: 2));
      },
    );
  }
}

class DownloadedPage extends StatefulWidget {
  const DownloadedPage({super.key});
  @override State<DownloadedPage> createState() => _DownloadedPageState();
}
class _DownloadedPageState extends State<DownloadedPage> {
  bool manage = false;
  bool gridMode = false;
  bool showArchive = false;
  int filter = 0;
  final selected = <String>{};
  List<DownloadedEntry> entries = [];
  bool loading = false;
  String dirLabel = '系统「下载」(Download)';
  double convertPct = -1;
  String convertStage = '';
  final _convertProgressNotifier = ValueNotifier<List<dynamic>>([0.0, '准备中…']);

  @override void initState() {
    super.initState();
    SharedPreferences.getInstance().then((p) { if (mounted) setState(() => gridMode = p.getBool('downloaded_grid') ?? false); });
    channel.setMethodCallHandler(_onNativeCall);
    loadFiles();
  }
  @override void dispose() { channel.setMethodCallHandler(null); super.dispose(); }

  Future<dynamic> _onNativeCall(MethodCall call) async {
    if (call.method == 'onConvertProgress') {
      final args = call.arguments as Map;
      if (mounted) setState(() { convertPct = (args['percent'] as num).toDouble(); convertStage = '编码 ${convertPct.round()}%'; _convertProgressNotifier.value = [convertPct, convertStage]; });
    }
  }

  List<String> get archivedUris {
    return List<String>.from(sharedArchivedCache);
  }
  static List<String> sharedArchivedCache = [];

  Future<void> loadArchived() async {
    final p = await SharedPreferences.getInstance();
    sharedArchivedCache = p.getStringList('archived_uris') ?? [];
  }

  Future<void> loadFiles() async {
    if (!mounted) return;
    await loadArchived();
    setState(() => loading = true);
    try {
      final list = await channel.invokeMethod<List>('listDownloads');
      final prefs = await SharedPreferences.getInstance();
      final tree = prefs.getString('download_tree_uri') ?? '';
      if (!mounted) return;
      setState(() {
        entries = (list ?? []).map((e) => DownloadedEntry(Map<String, dynamic>.from(e as Map))).toList();
        dirLabel = tree.isEmpty ? '系统「下载」(Download)' : '自定义目录';
        loading = false;
      });
    } catch (_) { if (mounted) setState(() => loading = false); }
  }

  List<DownloadedEntry> get shown {
    final base = entries.where((e) => filter == 0 || (filter == 1 && e.isVideo) || (filter == 2 && !e.isVideo));
    if (showArchive) return base.where((e) => archivedUris.contains(e.uri)).toList();
    return base.where((e) => !archivedUris.contains(e.uri)).toList();
  }

  Future<void> setGrid(bool v) async {
    setState(() => gridMode = v);
    final p = await SharedPreferences.getInstance();
    await p.setBool('downloaded_grid', v);
  }

  String fmtSize(int s) => s > 1048576 ? '${(s / 1048576).toStringAsFixed(1)} MB' : '${(s / 1024).toStringAsFixed(0)} KB';
  void snack(String m) { if (mounted) ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(m))); }

  Future<void> deleteOne(DownloadedEntry e) async {
    final ok = await showDialog<bool>(context: context, builder: (c) => AlertDialog(title: const Text('删除文件'), content: Text('确定删除 ${e.name} 吗？删除后无法恢复。'), actions: [TextButton(onPressed: () => Navigator.pop(c, false), child: const Text('取消')), TextButton(onPressed: () => Navigator.pop(c, true), child: const Text('删除', style: TextStyle(color: AppColors.danger)))]));
    if (ok != true) return;
    await channel.invokeMethod('deleteDownloads', {'uris': [e.uri]});
    await loadFiles();
    snack('已删除');
  }

  Future<void> renameOne(DownloadedEntry e) async {
    final ctrl = TextEditingController(text: e.name);
    final ok = await showDialog<bool>(context: context, builder: (c) => AlertDialog(title: const Text('重命名文件'), content: TextField(controller: ctrl, autofocus: true, decoration: const InputDecoration(border: OutlineInputBorder(), labelText: '新文件名（保留扩展名）')), actions: [TextButton(onPressed: () => Navigator.pop(c, false), child: const Text('取消')), TextButton(onPressed: () => Navigator.pop(c, true), child: const Text('确定'))]));
    if (ok != true) return;
    final name = ctrl.text.trim();
    if (name.isEmpty || name == e.name) return;
    final done = await channel.invokeMethod<bool>('renameFile', {'uri': e.uri, 'name': name});
    await loadFiles();
    snack(done == true ? '已改名为 $name' : '改名失败：系统或目录不支持');
  }

  Future<void> archiveOne(DownloadedEntry e) async {
    final list = List<String>.from(archivedUris);
    if (list.contains(e.uri)) { list.remove(e.uri); snack('已恢复显示'); } else { list.add(e.uri); snack('已归档（点右上角归档箱恢复）'); }
    final p = await SharedPreferences.getInstance();
    await p.setStringList('archived_uris', list);
    setState(() { sharedArchivedCache = list; selected.clear(); });
  }

  Future<void> showTools(DownloadedEntry e) async {
    final isArchived = archivedUris.contains(e.uri);
    await showModalBottomSheet(context: context, builder: (c) => SafeArea(child: Wrap(children: [
      ListTile(leading: const Icon(Icons.visibility), title: const Text('预览'), onTap: () { Navigator.pop(c); openEntry(e); }),
      ListTile(leading: const Icon(Icons.drive_file_rename_outline), title: const Text('改名'), onTap: () { Navigator.pop(c); renameOne(e); }),
      ListTile(leading: Icon(isArchived ? Icons.unarchive : Icons.archive), title: Text(isArchived ? '恢复（取消归档）' : '归档'), subtitle: isArchived ? null : const Text('从列表隐藏，可在归档箱中恢复'), onTap: () { Navigator.pop(c); archiveOne(e); }),
      if (e.isVideo) ListTile(leading: const Icon(Icons.transform), title: const Text('转换'), subtitle: const Text('支持转为 GIF 动图'), onTap: () { Navigator.pop(c); openConvertDialog(e); }),
      ListTile(leading: const Icon(Icons.delete, color: AppColors.danger), title: const Text('删除', style: TextStyle(color: AppColors.danger)), onTap: () { Navigator.pop(c); deleteOne(e); }),
    ])));
  }

  void openEntry(DownloadedEntry e) async {
    if (e.isVideo || e.isGif) {
      await channel.invokeMethod('openFile', {'uri': e.uri});
      return;
    }
    showDialog(context: context, builder: (_) => Dialog(child: Column(mainAxisSize: MainAxisSize.min, children: [
      Flexible(child: LocalThumb(uri: e.uri, maxDim: 1400, fit: BoxFit.contain)),
      Padding(padding: const EdgeInsets.all(8), child: Text(e.name, maxLines: 1, overflow: TextOverflow.ellipsis)),
      TextButton(onPressed: () => Navigator.pop(context), child: const Text('关闭')),
    ])));
  }

  Future<void> openConvertDialog(DownloadedEntry e) async {
    await showModalBottomSheet(context: context, isScrollControlled: true, builder: (c) {
      return SafeArea(child: Padding(padding: EdgeInsets.only(bottom: MediaQuery.of(c).viewInsets.bottom, left: 16, right: 16, top: 12), child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
        const Text('格式转换', style: TextStyle(fontSize: 18, fontWeight: FontWeight.bold)),
        const SizedBox(height: 4),
        Text('源文件：${e.name}', maxLines: 1, overflow: TextOverflow.ellipsis, style: const TextStyle(color: AppColors.textSecondary, fontSize: 12)),
        const SizedBox(height: 10),
        ListTile(leading: const Icon(Icons.gif_box), title: const Text('转换为 GIF 动图'), subtitle: const Text('本地抽帧 + 自适应调色板编码，无需联网'), trailing: const Icon(Icons.chevron_right), onTap: () { Navigator.pop(c); openGifParams(e); }),
        ListTile(leading: const Icon(Icons.more_horiz), title: const Text('更多格式（后续更新）'), enabled: false),
        const SizedBox(height: 12),
      ])));
    });
  }

  Future<void> openGifParams(DownloadedEntry e) async {
    final startCtrl = TextEditingController(text: '0');
    final endCtrl = TextEditingController(text: '0');
    final fpsCtrl = TextEditingController(text: '10');
    final widthCtrl = TextEditingController(text: '360');
    bool loop = true;
    await showDialog(context: context, builder: (c) => StatefulBuilder(builder: (c, setD) => AlertDialog(
      title: const Text('GIF 转换参数'),
      content: SingleChildScrollView(child: Column(mainAxisSize: MainAxisSize.min, children: [
        const Text('结束秒数填 0 表示到视频末尾，最多前 20 秒。', style: TextStyle(fontSize: 12, color: AppColors.textSecondary)),
        const SizedBox(height: 10),
        Row(children: [Expanded(child: TextField(controller: startCtrl, keyboardType: TextInputType.number, decoration: const InputDecoration(labelText: '开始(秒)', border: OutlineInputBorder(), isDense: true))), const SizedBox(width: 8), Expanded(child: TextField(controller: endCtrl, keyboardType: TextInputType.number, decoration: const InputDecoration(labelText: '结束(秒,0=末尾)', border: OutlineInputBorder(), isDense: true)))]),
        const SizedBox(height: 8),
        Row(children: [Expanded(child: TextField(controller: fpsCtrl, keyboardType: TextInputType.number, decoration: const InputDecoration(labelText: '帧率 1-30', border: OutlineInputBorder(), isDense: true))), const SizedBox(width: 8), Expanded(child: TextField(controller: widthCtrl, keyboardType: TextInputType.number, decoration: const InputDecoration(labelText: '宽度 px', border: OutlineInputBorder(), isDense: true)))]),
        SwitchListTile(contentPadding: EdgeInsets.zero, title: const Text('无限循环'), value: loop, onChanged: (v) => setD(() => loop = v)),
      ])),
      actions: [
        TextButton(onPressed: () => Navigator.pop(c), child: const Text('取消')),
        TextButton(onPressed: () {
          Navigator.pop(c);
          runGifConvert(e, startSec: 0, endSec: 20, fps: 10, width: 360, loop: true);
        }, child: const Text('⚡ 一键转换')),
        FilledButton(onPressed: () {
          final s = double.tryParse(startCtrl.text.trim()) ?? 0;
          final en = double.tryParse(endCtrl.text.trim()) ?? 0;
          final f = int.tryParse(fpsCtrl.text.trim()) ?? 10;
          final w = int.tryParse(widthCtrl.text.trim()) ?? 360;
          Navigator.pop(c);
          runGifConvert(e, startSec: s, endSec: en, fps: f, width: w, loop: loop);
        }, child: const Text('自定义转换')),
      ],
    )));
  }

  Future<void> runGifConvert(DownloadedEntry e, {required double startSec, required double endSec, required int fps, required int width, required bool loop}) async {
    final base = e.name.contains('.') ? e.name.substring(0, e.name.lastIndexOf('.')) : e.name;
    final outName = '${base}_${DateTime.now().millisecondsSinceEpoch % 100000}.gif';
    setState(() { convertPct = 0; convertStage = '准备中…'; });
    showDialog(context: context, barrierDismissible: false, builder: (_) => _ConvertProgressDialog(pctListenable: _convertProgressNotifier));
    try {
      await channel.invokeMethod<Map>('convertGif', {
        'uri': e.uri, 'outName': outName, 'startSec': startSec, 'endSec': endSec, 'fps': fps, 'width': width, 'loop': loop,
      });
      if (mounted) Navigator.pop(context);
      setState(() { convertPct = -1; convertStage = ''; });
      await loadFiles();
      snack('转换完成，已保存 $outName');
    } catch (err) {
      if (mounted) Navigator.pop(context);
      setState(() { convertPct = -1; convertStage = ''; });
      snack('转换失败：$err');
    }
  }

  Widget itemMenuBtn(DownloadedEntry e) => RoundIconAction(icon: Icons.more_vert, tooltip: '工具', onTap: () => showTools(e));

  Widget buildListTile(DownloadedEntry e) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 10),
      child: SurfaceCard(
        padding: const EdgeInsets.all(AppSpacing.sm),
        onTap: () { if (manage) { toggleSel(e); } else { openEntry(e); } },
        child: Row(children: [
          if (manage) Checkbox(value: selected.contains(e.uri), onChanged: (_) => toggleSel(e)),
          ClipRRect(
            borderRadius: BorderRadius.circular(AppRadius.md),
            child: SizedBox(
              width: 68,
              height: 68,
              child: Stack(fit: StackFit.expand, children: [
                LocalThumb(uri: e.uri, maxDim: 200, isVideo: e.isVideo, fit: BoxFit.cover),
                if (e.isVideo) const Center(child: Icon(Icons.play_circle_fill, color: Colors.white70, size: 26)),
              ]),
            ),
          ),
          const SizedBox(width: AppSpacing.sm),
          Expanded(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            Text(e.name, maxLines: 2, overflow: TextOverflow.ellipsis, style: const TextStyle(fontSize: 13, color: AppColors.textPrimary, height: 1.3)),
            const SizedBox(height: 5),
            Row(children: [
              PillTag(label: e.isVideo ? '视频' : (e.isGif ? 'GIF' : '图片'), color: e.isVideo ? AppColors.primary : AppColors.accent),
              const SizedBox(width: 6),
              Icon(e.isVideo ? Icons.movie : Icons.image, size: 12, color: AppColors.textMuted),
              const SizedBox(width: 3),
              Text(fmtSize(e.size), style: const TextStyle(fontSize: 11, color: AppColors.textSecondary)),
            ]),
          ])),
          itemMenuBtn(e),
        ]),
      ),
    );
  }

  Widget buildGridTile(DownloadedEntry e) {
    return GridMediaTile(
      uri: e.uri,
      name: e.name,
      sizeLabel: fmtSize(e.size),
      isVideo: e.isVideo,
      isGif: e.isGif,
      selected: manage && selected.contains(e.uri),
      onTap: () { if (manage) { toggleSel(e); } else { openEntry(e); } },
      onCheck: () => toggleSel(e),
      onMenu: () => showTools(e),
    );
  }

  void toggleSel(DownloadedEntry e) => setState(() { if (selected.contains(e.uri)) { selected.remove(e.uri); } else { selected.add(e.uri); } });

  Future<void> deleteSelected() async {
    final ok = await showDialog<bool>(context: context, builder: (c) => AlertDialog(title: const Text('批量删除'), content: Text('确定删除选中的 ${selected.length} 个文件吗？'), actions: [TextButton(onPressed: () => Navigator.pop(c, false), child: const Text('取消')), TextButton(onPressed: () => Navigator.pop(c, true), child: const Text('删除', style: TextStyle(color: AppColors.danger)))]));
    if (ok != true) return;
    await channel.invokeMethod('deleteDownloads', {'uris': selected.toList()});
    selected.clear();
    setState(() => manage = false);
    await loadFiles();
  }

  @override Widget build(BuildContext context) {
    final list = shown;
    return Padding(padding: const EdgeInsets.fromLTRB(16, 12, 16, 0), child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      Row(children: [
        Expanded(child: Text(showArchive ? '归档箱' : '已下载', style: Theme.of(context).textTheme.headlineSmall)),
        RoundIconAction(
          icon: showArchive ? Icons.unarchive : Icons.archive_outlined,
          tooltip: showArchive ? '返回已下载列表' : '归档箱（恢复已隐藏文件）',
          active: showArchive,
          onTap: () => setState(() { showArchive = !showArchive; manage = false; selected.clear(); }),
        ),
        const SizedBox(width: 8),
        RoundIconAction(
          icon: gridMode ? Icons.view_list : Icons.grid_view,
          tooltip: gridMode ? '切换为列表布局' : '切换为双列网格布局',
          active: gridMode,
          onTap: () => setGrid(!gridMode),
        ),
        const SizedBox(width: 8),
        RoundIconAction(icon: Icons.refresh, tooltip: '刷新', onTap: loadFiles),
      ]),
      const SizedBox(height: 8),
      Row(children: [
        Expanded(child: Text('当前目录：$dirLabel  ·  ${list.length} 个文件', maxLines: 1, overflow: TextOverflow.ellipsis, style: const TextStyle(fontSize: 12, color: AppColors.textSecondary))),
        TextButton(onPressed: () => setState(() { manage = !manage; if (!manage) selected.clear(); }), child: Text(manage ? '完成' : '管理')),
      ]),
      const SizedBox(height: 6),
      SegmentedPills(options: const ['全部', '视频', '图片/GIF'], value: filter, onChanged: (i) => setState(() => filter = i)),
      if (manage)
        Padding(padding: const EdgeInsets.only(top: 8), child: Row(children: [
          PillTag(label: '已选 ${selected.length} 项', color: AppColors.primary),
          const Spacer(),
          TextButton(onPressed: selected.isEmpty ? null : () => channel.invokeMethod('shareFiles', {'uris': selected.toList()}), child: const Text('分享')),
          TextButton(onPressed: selected.isEmpty ? null : deleteSelected, child: const Text('删除', style: TextStyle(color: AppColors.danger))),
        ])),
      const SizedBox(height: 8),
      Expanded(child: loading
          ? const Center(child: CircularProgressIndicator())
          : list.isEmpty
              ? EmptyStateView(
                  icon: showArchive ? Icons.inventory_2_outlined : Icons.folder_open_outlined,
                  title: showArchive ? '归档箱为空' : '暂无媒体文件',
                  description: showArchive ? '被归档的文件会出现在这里，可随时恢复显示' : '在下载页解析并下载媒体后，文件会显示在这里',
                )
              : RefreshIndicator(
                  onRefresh: loadFiles,
                  child: gridMode
                      ? GridView.builder(
                          padding: const EdgeInsets.only(bottom: 110),
                          gridDelegate: const SliverGridDelegateWithFixedCrossAxisCount(crossAxisCount: 2, crossAxisSpacing: 10, mainAxisSpacing: 10, childAspectRatio: 0.82),
                          itemCount: list.length,
                          itemBuilder: (_, i) => buildGridTile(list[i]),
                        )
                      : ListView.builder(
                          padding: const EdgeInsets.only(bottom: 110),
                          itemCount: list.length,
                          itemBuilder: (_, i) => buildListTile(list[i]),
                        ),
                )),
    ]));
  }
}

class LocalThumb extends StatefulWidget {
  const LocalThumb({super.key, required this.uri, this.maxDim = 320, this.isVideo = false, this.fit = BoxFit.cover});
  final String uri;
  final int maxDim;
  final bool isVideo;
  final BoxFit fit;
  @override State<LocalThumb> createState() => _LocalThumbState();
}
class _LocalThumbState extends State<LocalThumb> {
  late Future<Uint8List?> fut;
  static final cache = <String, Uint8List?>{};
  @override void initState() { super.initState(); fut = loadWithRetry(); }
  @override void didUpdateWidget(covariant LocalThumb old) { super.didUpdateWidget(old); if (old.uri != widget.uri) fut = loadWithRetry(); }
  Future<Uint8List?> loadWithRetry() async {
    var r = await load();
    if (r == null || r.isEmpty) {
      await Future.delayed(const Duration(milliseconds: 1200));
      r = await load();
    }
    return r;
  }
  Future<Uint8List?> load() async {
    final key = '${widget.uri}_${widget.maxDim}';
    final cached = cache[key];
    if (cached != null) return cached;
    try {
      final b = await channel.invokeMethod<Uint8List>('getThumbnail', {'uri': widget.uri, 'maxDim': widget.maxDim, 'isVideo': widget.isVideo});
      if (b != null && b.isNotEmpty) cache[key] = b;
      return b;
    } catch (_) { return null; }
  }
  @override Widget build(BuildContext context) => FutureBuilder<Uint8List?>(future: fut, builder: (_, snap) {
    if (snap.hasData && snap.data != null) return Image.memory(snap.data!, fit: widget.fit, gaplessPlayback: true, errorBuilder: (_, __, ___) => placeholder());
    return placeholder();
  });
  Widget placeholder() => Container(color: AppColors.cardHigh, alignment: Alignment.center, child: Icon(widget.isVideo ? Icons.movie : Icons.image, color: AppColors.textMuted));
}

class SettingsPage extends StatefulWidget {
  const SettingsPage({super.key, this.onAutoClipboardEnabled, this.floatingNav = false, this.onFloatingNavChanged});
  final VoidCallback? onAutoClipboardEnabled;
  final bool floatingNav;
  final ValueChanged<bool>? onFloatingNavChanged;
  @override State<SettingsPage> createState() => _SettingsPageState();
}
class _SettingsPageState extends State<SettingsPage> {
  bool autoClipboard = false;
  final proxy = TextEditingController();
  String dirInfo = '系统「下载」(Download)';
  bool checkingUpdate = false;
  String updateMessage = '点击检查 GitHub 最新发行版';
  String? updateUrl;
  String? updateVersion;

  @override void initState() {
    super.initState();
    SharedPreferences.getInstance().then((p) { if (mounted) setState(() { autoClipboard = p.getBool('auto_clipboard') ?? false; proxy.text = p.getString('proxy_url') ?? ''; if ((p.getString('download_tree_uri') ?? '').isNotEmpty) dirInfo = '已选择自定义 SAF 目录'; }); });
    WidgetsBinding.instance.addPostFrameCallback((_) => checkForUpdate());
  }

  Future<void> checkForUpdate() async {
    if (checkingUpdate) return;
    setState(() { checkingUpdate = true; updateMessage = '正在检查 GitHub 最新发行版…'; updateUrl = null; });
    try {
      final bytes = await nativeGetBytes('https://api.github.com/repos/ymmhl91-bit/media-downloader-app/releases/latest');
      final data = jsonDecode(utf8.decode(bytes)) as Map;
      final tag = data['tag_name']?.toString() ?? '';
      final html = data['html_url']?.toString() ?? 'https://github.com/ymmhl91-bit/media-downloader-app/releases';
      if (tag.isEmpty) throw Exception('仓库暂无已发布 Release');
      updateVersion = tag;
      updateUrl = html;
      setState(() { updateMessage = '发现最新发行版：$tag'; checkingUpdate = false; });
    } catch (e) {
      setState(() { updateMessage = '检查失败：${e.toString().replaceFirst('Exception: ', '')}'; checkingUpdate = false; });
    }
  }

  Future<void> openUpdate() async {
    final url = updateUrl ?? 'https://github.com/ymmhl91-bit/media-downloader-app/releases';
    await launchUrl(Uri.parse(url), mode: LaunchMode.externalApplication);
  }

  Widget _groupLabel(String t) => Padding(
    padding: const EdgeInsets.only(left: 4, bottom: 8, top: 4),
    child: Text(t, style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w700, color: AppColors.textSecondary, letterSpacing: 0.6)),
  );

  @override
  Widget build(BuildContext context) => ListView(padding: const EdgeInsets.fromLTRB(16, 12, 16, 120), children: [
    GradientHeader(
      title: '设置',
      subtitle: '剪贴板 · 代理 · 目录 · 更新',
      gradient: const [Color(0xFF1E3A5F), Color(0xFF141B29)],
      trailing: const PillTag(label: 'v1.5.4', color: AppColors.accent),
    ),
    const SizedBox(height: AppSpacing.lg),
    _groupLabel('下载与剪贴板'),
    SurfaceCard(
      padding: EdgeInsets.zero,
      child: SwitchListTile(
        title: const Text('自动检测剪贴板'),
        subtitle: const Text('开启后回到本应用时自动读取剪贴板并解析链接。\n说明：Android 10+ 只允许前台应用读取剪贴板，无需额外危险权限弹窗，但系统可能显示“应用读取了剪贴板”提示。'),
        value: autoClipboard,
        onChanged: (v) async {
          final p = await SharedPreferences.getInstance();
          await p.setBool('auto_clipboard', v);
          setState(() => autoClipboard = v);
          if (v) {
            try {
              final clip = await channel.invokeMethod<String>('readClipboard') ?? '';
              if (clip.trim().isNotEmpty && mounted) {
                ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content: Text('剪贴板读取正常，回到下载页自动解析')));
                widget.onAutoClipboardEnabled?.call();
              }
            } catch (e) {
              if (mounted) ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text('剪贴板读取失败：$e')));
            }
          }
        },
      ),
    ),
    const SizedBox(height: AppSpacing.md),
    SurfaceCard(
      padding: const EdgeInsets.all(AppSpacing.md),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        const Row(children: [
          Icon(Icons.wifi_tethering, size: 16, color: AppColors.accent),
          SizedBox(width: 6),
          Text('网络代理（可选）', style: TextStyle(fontWeight: FontWeight.w700, fontSize: 13)),
        ]),
        const SizedBox(height: 10),
        TextField(controller: proxy, decoration: const InputDecoration(hintText: '例如 127.0.0.1:7890 或 http://... / socks5://...', isDense: true), onChanged: (v) async => (await SharedPreferences.getInstance()).setString('proxy_url', v.trim())),
      ]),
    ),
    const SizedBox(height: AppSpacing.lg),
    _groupLabel('存储'),
    SurfaceCard(
      padding: EdgeInsets.zero,
      child: ListTile(
        leading: const Icon(Icons.folder_open),
        title: const Text('下载保存目录'),
        subtitle: Text(dirInfo),
        trailing: const Icon(Icons.chevron_right),
        onTap: () async {
          try {
            final res = await channel.invokeMethod<Map>('pickDirectory');
            if (res != null && mounted) setState(() => dirInfo = res['label']?.toString() ?? '自定义目录');
          } catch (_) {}
        },
      ),
    ),
    const SizedBox(height: AppSpacing.lg),
    _groupLabel('外观与更新'),
    SurfaceCard(
      padding: EdgeInsets.zero,
      child: SwitchListTile(
        title: const Text('悬浮底栏效果'),
        subtitle: const Text('底部导航变为圆角悬浮样式'),
        value: widget.floatingNav,
        onChanged: (v) => widget.onFloatingNavChanged?.call(v),
      ),
    ),
    const SizedBox(height: AppSpacing.md),
    SurfaceCard(
      padding: EdgeInsets.zero,
      child: ListTile(
        leading: Icon(updateUrl == null ? Icons.system_update_alt : Icons.new_releases, color: updateUrl == null ? null : AppColors.success),
        title: const Text('检查仓库更新'),
        subtitle: Text(updateMessage),
        trailing: checkingUpdate ? const SizedBox(width: 22, height: 22, child: CircularProgressIndicator(strokeWidth: 2)) : IconButton(icon: Icon(updateUrl == null ? Icons.refresh : Icons.open_in_new), onPressed: updateUrl == null ? checkForUpdate : openUpdate),
        onTap: checkingUpdate ? null : (updateUrl == null ? checkForUpdate : openUpdate),
      ),
    ),
    const SizedBox(height: AppSpacing.lg),
    SurfaceCard(
      padding: EdgeInsets.zero,
      child: const ListTile(
        leading: Icon(Icons.info_outline),
        title: Text('关于'),
        subtitle: Text('媒体下载器 v1.5.4\nFlutter UI + Kotlin 原生桥接'),
      ),
    ),
  ]);
}


class _ConvertProgressDialog extends StatelessWidget {
  const _ConvertProgressDialog({required this.pctListenable});
  final ValueNotifier<List<dynamic>> pctListenable;
  @override Widget build(BuildContext context) => ValueListenableBuilder<List<dynamic>>(
    valueListenable: pctListenable,
    builder: (_, v, __) {
      final pct = (v[0] as num).toDouble();
      return AlertDialog(
        title: const Text('正在转换格式'),
        content: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text(v[1].toString()),
          const SizedBox(height: 12),
          LinearProgressIndicator(value: pct >= 0 ? pct / 100 : null),
        ]),
      );
    },
  );
}

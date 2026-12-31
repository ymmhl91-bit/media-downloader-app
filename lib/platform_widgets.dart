import 'dart:typed_data';

import 'package:flutter/material.dart';

import 'platform_service.dart';
import 'theme.dart';
import 'ui/app_widgets.dart';
import 'ui/media_cards.dart';

/// 平台收藏嵌入组件：无 Scaffold，直接放进「收藏」页的某块区域。
/// platform: bilibili / douyin / tiktok
class PlatformFavEmbed extends StatefulWidget {
  const PlatformFavEmbed({super.key, required this.platform, this.onDownloaded});
  final String platform;
  final VoidCallback? onDownloaded;

  @override
  State<PlatformFavEmbed> createState() => _PlatformFavEmbedState();
}

class _PlatformFavEmbedState extends State<PlatformFavEmbed> {
  String kind = 'fav';
  bool loadingSession = true;
  bool loadingList = false;
  bool loggingIn = false;
  bool logoutBusy = false;
  Map<String, dynamic> session = {};
  List<Map<String, dynamic>> items = [];
  List<Map<String, dynamic>> folders = [];
  String folderId = '';
  String note = '';
  String error = '';
  int page = 1;
  bool hasMore = false;
  final _downloading = <String>{};

  String get platform => widget.platform;

  @override
  void initState() {
    super.initState();
    refresh();
  }

  @override
  void didUpdateWidget(covariant PlatformFavEmbed oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.platform != widget.platform) {
      settings();
      refresh();
    }
  }

  void settings() {
    kind = 'fav';
    items = [];
    folders = [];
    folderId = '';
    page = 1;
    hasMore = false;
    note = '';
    error = '';
  }

  bool get loggedIn => session['loggedIn'] == true;
  bool get isBili => platform == 'bilibili';

  void toast(String m) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(m), duration: const Duration(seconds: 2)));
  }

  String errText(Object e) => e.toString().replaceFirst(RegExp(r'^PlatformException\([^)]*\): ?'), '');

  Future<void> refresh() async {
    setState(() { loadingSession = true; error = ''; });
    final s = await platformSession(platform);
    if (!mounted) return;
    setState(() {
      session = s;
      loadingSession = false;
      note = s['note']?.toString() ?? '';
    });
    if (s['loggedIn'] == true && isBili) {
      await loadFolders();
      await loadList(reset: true);
    } else {
      if (mounted) setState(() { items = []; folders = []; });
    }
  }

  Future<void> login() async {
    if (loggingIn) return;
    setState(() => loggingIn = true);
    try {
      final ok = await platformLogin(platform);
      if (!mounted) return;
      setState(() => loggingIn = false);
      if (ok) {
        await refresh();
      } else {
        toast('登录未完成');
      }
    } catch (e) {
      if (!mounted) return;
      setState(() => loggingIn = false);
      toast('无法打开登录页：${errText(e)}');
    }
  }

  Future<void> logout() async {
    final ok = await showDialog<bool>(
      context: context,
      builder: (c) => AlertDialog(
        title: const Text('退出登录'),
        content: Text('将清除 App 内保存的 ${_platformName(platform)} 网页登录 Cookie，不会影响你其他浏览器里的账号。'),
        actions: [
          TextButton(onPressed: () => Navigator.pop(c, false), child: const Text('取消')),
          TextButton(onPressed: () => Navigator.pop(c, true), child: const Text('退出登录', style: TextStyle(color: AppColors.danger))),
        ],
      ),
    );
    if (ok != true) return;
    setState(() => logoutBusy = true);
    try {
      await platformLogout(platform);
    } catch (_) {}
    if (!mounted) return;
    setState(() {
      logoutBusy = false;
      session = {'loggedIn': false};
      items = [];
      folders = [];
      error = '';
      hasMore = false;
    });
    toast('已退出登录');
  }

  Future<void> loadFolders() async {
    final res = await platformFavList(platform, kind: 'folders');
    if (!mounted) return;
    final f = (res['folders'] as List? ?? []).whereType<Map>().map((e) => Map<String, dynamic>.from(e)).toList();
    setState(() {
      folders = f;
      if (folderId.isEmpty && f.isNotEmpty) folderId = f.first['id']?.toString() ?? '';
    });
  }

  Future<void> loadList({bool reset = false}) async {
    if (loadingList) return;
    setState(() {
      loadingList = true;
      error = '';
      if (reset) {
        items = [];
        page = 1;
      }
    });
    final res = await platformFavList(platform, kind: kind, folderId: kind == 'fav' ? folderId : '', page: reset ? 1 : page);
    if (!mounted) return;
    final list = (res['items'] as List? ?? []).whereType<Map>().map((e) => Map<String, dynamic>.from(e)).toList();
    setState(() {
      items.addAll(list);
      hasMore = res['hasMore'] == true;
      page = page + 1;
      final n = res['note']?.toString() ?? '';
      if (n.isNotEmpty) note = n;
      loadingList = false;
    });
  }

  Future<void> switchKind(String k) async {
    if (kind == k) return;
    setState(() { kind = k; items = []; hasMore = false; });
    await loadList(reset: true);
  }

  Future<void> downloadFav(Map<String, dynamic> it) async {
    final id = it['id']?.toString() ?? it['pageUrl']?.toString() ?? '';
    if (_downloading.contains(id)) return;
    setState(() => _downloading.add(id));
    toast('正在解析并下载…');
    try {
      final m = await resolvePlatform(it['pageUrl']?.toString() ?? '');
      if (m.streams.isEmpty) {
        toast('未解析到可用流');
        return;
      }
      final pick = m.streams.firstWhere((s) => !s.isVideoOnly, orElse: () => m.streams.first);
      final name = platformFileName(m, pick);
      await downloadPlatformStream(m, pick, name);
      widget.onDownloaded?.call();
      toast('已下载：${m.title}');
    } catch (e) {
      toast('下载失败：${errText(e)}');
    } finally {
      if (mounted) setState(() => _downloading.remove(id));
    }
  }

  @override
  Widget build(BuildContext context) {
    if (loadingSession) {
      return const Center(child: Padding(padding: EdgeInsets.all(24), child: CircularProgressIndicator()));
    }
    if (!loggedIn) return _loginView();
    return ListView(
      padding: const EdgeInsets.only(top: 4, bottom: 24),
      children: [
        _sessionCard(),
        if (!isBili) _loginNoteCard(),
        if (isBili) ..._biliBody(),
      ],
    );
  }

  Widget _loginView() {
    final name = _platformName(platform);
    return SingleChildScrollView(
      padding: const EdgeInsets.only(top: 8, bottom: 24),
      child: EmptyStateView(
        icon: platform == 'bilibili' ? Icons.live_tv_outlined : Icons.music_video_outlined,
        title: '登录 $name 查看收藏',
        description: platform == 'bilibili'
            ? '登录后可在这里查看并下载你的 B 站收藏夹与稍后再看。\n账号密码或扫码由你本人在网页登录页完成，App 不会代填或保存密码。'
            : '登录后在 App 内保持 $name 网页会话。\n$name 的收藏列表接口受平台签名限制，当前仅展示登录状态。',
        action: Column(mainAxisSize: MainAxisSize.min, children: [
          if (note.isNotEmpty && note != '未登录')
            Padding(
              padding: const EdgeInsets.only(bottom: 12),
              child: Text(note, textAlign: TextAlign.center, style: const TextStyle(fontSize: 12, color: AppColors.warning)),
            ),
          FilledButton.icon(
            onPressed: loggingIn ? null : login,
            icon: loggingIn
                ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2, color: Colors.white))
                : const Icon(Icons.login, size: 18),
            label: Text(loggingIn ? '正在打开登录页…' : '登录 $name 网页版'),
          ),
        ]),
      ),
    );
  }

  Widget _sessionCard() {
    final name = session['name']?.toString() ?? '';
    final avatar = session['avatarUrl']?.toString() ?? '';
    return SurfaceCard(
      padding: const EdgeInsets.all(AppSpacing.md),
      margin: const EdgeInsets.only(bottom: AppSpacing.sm),
      child: Row(children: [
        Container(
          padding: const EdgeInsets.all(2),
          decoration: const BoxDecoration(
            shape: BoxShape.circle,
            gradient: LinearGradient(colors: [AppColors.primary, AppColors.accent]),
          ),
          child: ClipRRect(
            borderRadius: BorderRadius.circular(22),
            child: SizedBox(
              width: 44,
              height: 44,
              child: avatar.isEmpty
                  ? Container(color: AppColors.cardHigh, child: const Icon(Icons.person, color: AppColors.textMuted, size: 22))
                  : _EmbedImage(url: avatar, fit: BoxFit.cover),
            ),
          ),
        ),
        const SizedBox(width: AppSpacing.md),
        Expanded(
          child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            Text(name.isNotEmpty ? name : '${_platformName(platform)} 用户', maxLines: 1, overflow: TextOverflow.ellipsis,
                style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 14, color: AppColors.textPrimary)),
            const SizedBox(height: 2),
            Text(session['note']?.toString() ?? '已登录', maxLines: 2, overflow: TextOverflow.ellipsis,
                style: const TextStyle(fontSize: 11, color: AppColors.textSecondary)),
          ]),
        ),
        PillTag(label: '${_platformName(platform)} 已登录', color: AppColors.success, icon: Icons.verified_user_outlined),
        const SizedBox(width: 4),
        RoundIconAction(icon: Icons.logout, tooltip: '退出登录', onTap: logoutBusy ? null : logout),
      ]),
    );
  }

  Widget _loginNoteCard() {
    return SurfaceCard(
      padding: const EdgeInsets.all(AppSpacing.md),
      margin: const EdgeInsets.only(bottom: AppSpacing.sm),
      child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
        const Icon(Icons.info_outline, size: 18, color: AppColors.warning),
        const SizedBox(width: 8),
        Expanded(
          child: Text(
            '${_platformName(platform)} 收藏列表接口受平台 a_bogus / msToken 签名限制，当前仅保持网页登录会话，暂不支持拉取列表；公开视频链接可直接粘贴到「下载」页解析下载。',
            style: const TextStyle(fontSize: 12, color: AppColors.textSecondary, height: 1.5),
          ),
        ),
      ]),
    );
  }

  List<Widget> _biliBody() {
    return [
      Row(children: [
        Expanded(
          child: SegmentedPills(
            options: const ['收藏夹', '稍后再看'],
            value: kind == 'toview' ? 1 : 0,
            onChanged: (i) => switchKind(i == 1 ? 'toview' : 'fav'),
          ),
        ),
        const SizedBox(width: AppSpacing.sm),
        PillTag(label: '${items.length} 个视频', color: AppColors.accent),
        const SizedBox(width: 4),
        RoundIconAction(icon: Icons.refresh, tooltip: '刷新', onTap: loadingList ? null : () => loadList(reset: true)),
      ]),
      if (kind == 'fav' && folders.isNotEmpty)
        Padding(
          padding: const EdgeInsets.only(top: 8),
          child: Wrap(spacing: 6, runSpacing: 4, children: folders.map((f) {
            final fid = f['id']?.toString() ?? '';
            final selected = folderId == fid;
            return ChoiceChip(
              label: Text('${f['title'] ?? ''} (${f['count'] ?? 0})', style: const TextStyle(fontSize: 11)),
              selected: selected,
              onSelected: (_) {
                setState(() => folderId = fid);
                loadList(reset: true);
              },
            );
          }).toList()),
        ),
      const SizedBox(height: 8),
      if (error.isNotEmpty)
        Padding(
          padding: const EdgeInsets.only(bottom: 8),
          child: Text(error, style: const TextStyle(fontSize: 12, color: AppColors.warning)),
        ),
      if (loadingList && items.isEmpty)
        const Padding(padding: EdgeInsets.symmetric(vertical: 24), child: Center(child: CircularProgressIndicator()))
      else if (items.isEmpty)
        const Padding(padding: EdgeInsets.symmetric(vertical: 24), child: Center(child: Text('暂无收藏内容', style: TextStyle(color: AppColors.textMuted))))
      else
        ...items.map(_favCard),
      if (hasMore)
        Padding(
          padding: const EdgeInsets.only(top: 4, bottom: 24),
          child: Center(
            child: TextButton(
              onPressed: loadingList ? null : () => loadList(),
              child: Text(loadingList ? '加载中…' : '加载更多'),
            ),
          ),
        ),
    ];
  }

  Widget _favCard(Map<String, dynamic> it) {
    final key = it['id']?.toString() ?? it['pageUrl']?.toString() ?? '';
    final down = _downloading.contains(key);
    final cover = it['cover']?.toString() ?? '';
    final title = it['title']?.toString() ?? '';
    final author = it['author']?.toString() ?? '';
    final durMs = (it['duration'] is num) ? (it['duration'] as num).toInt() : 0;
    final dur = durMs > 0 ? '${durMs ~/ 60000}:${((durMs ~/ 1000) % 60).toString().padLeft(2, '0')}' : '';
    return Padding(
      padding: const EdgeInsets.only(bottom: 10),
      child: MediaCard(
        url: it['pageUrl']?.toString() ?? '',
        thumb: cover,
        typeLabel: dur.isEmpty ? 'B站视频' : 'B站视频 · $dur',
        title: title,
        author: author,
        status: down ? '下载中…' : null,
        downloading: down,
        onTap: down ? () {} : () => downloadFav(it),
        onDownload: down ? null : () => downloadFav(it),
        onMenu: down ? null : () => downloadFav(it),
      ),
    );
  }
}

String _platformName(String p) {
  switch (p) {
    case 'bilibili':
      return '哔哩哔哩';
    case 'douyin':
      return '抖音';
    case 'tiktok':
      return 'TikTok';
    case 'x':
      return 'X';
    default:
      return p;
  }
}

class _EmbedImage extends StatefulWidget {
  const _EmbedImage({required this.url, this.fit = BoxFit.cover});
  final String url;
  final BoxFit fit;
  @override
  State<_EmbedImage> createState() => _EmbedImageState();
}

class _EmbedImageState extends State<_EmbedImage> {
  late Future<Uint8List?> fut;
  @override
  void initState() {
    super.initState();
    fut = fetchPlatformBytes(widget.url);
  }

  @override
  void didUpdateWidget(covariant _EmbedImage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.url != widget.url) fut = fetchPlatformBytes(widget.url);
  }

  @override
  Widget build(BuildContext context) => FutureBuilder<Uint8List?>(
        future: fut,
        builder: (_, snap) {
          final b = snap.data;
          if (b != null && b.isNotEmpty) return Image.memory(b, fit: widget.fit, gaplessPlayback: true);
          return Container(color: AppColors.cardHigh, child: const Icon(Icons.movie_creation_outlined, color: AppColors.textMuted, size: 24));
        },
      );
}

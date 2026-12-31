import 'dart:async';
import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:url_launcher/url_launcher.dart';

import 'main.dart';
import 'platform_widgets.dart';
import 'theme.dart';
import 'ui/app_widgets.dart';
import 'ui/media_cards.dart';

class FavItem {
  FavItem(this.raw);
  final Map raw;
  String get url => raw['url']?.toString() ?? '';
  String get type => raw['type']?.toString() ?? 'image';
  String get thumb => raw['thumb']?.toString() ?? '';
  String get title => raw['title']?.toString() ?? '';
  String get author => raw['author']?.toString() ?? '';
  String get pageUrl => raw['pageUrl']?.toString() ?? '';
  bool get isVideo => type == 'video';
  String get typeLabel => type == 'video' ? '视频' : (type == 'gif' ? 'GIF' : '图片');
  String status = '待下载';
  bool downloading = false;
}

class FavoritesPage extends StatefulWidget {
  const FavoritesPage({super.key, this.onDownloaded});
  final VoidCallback? onDownloaded;
  @override
  State<FavoritesPage> createState() => _FavoritesPageState();
}

class _FavoritesPageState extends State<FavoritesPage> {
  final scroll = ScrollController();
  Map session = {};
  bool loadingSession = true;
  bool loading = false;
  bool loadingMore = false;
  String kind = 'bookmarks';
  List<FavItem> items = [];
  String cursor = '';
  String nextCursor = '';
  String error = '';
  bool needRelogin = false;
  bool hasMore = false;
  bool loggingIn = false;
  String platform = 'x'; // x | bilibili | douyin | tiktok

  @override
  void initState() {
    super.initState();
    scroll.addListener(() {
      if (!loading && !loadingMore && hasMore && scroll.position.pixels > scroll.position.maxScrollExtent - 400) {
        loadMore();
      }
    });
    refreshAll();
  }

  @override
  void dispose() {
    scroll.dispose();
    super.dispose();
  }

  bool get loggedIn => session['loggedIn'] == true;
  String get screenName => session['screenName']?.toString() ?? '';
  String get displayName => session['name']?.toString() ?? '';
  String get avatarUrl => session['avatarUrl']?.toString() ?? '';
  String get sessionNote => session['note']?.toString() ?? '';

  void toast(String m) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(m), duration: const Duration(seconds: 2)));
  }

  Future<void> refreshAll() async {
    if (mounted) setState(() { loadingSession = true; });
    await refreshSession();
    if (loggedIn) {
      await load(reset: true);
    } else {
      if (mounted) setState(() { items = []; error = ''; needRelogin = false; loading = false; loadingSession = false; });
    }
  }

  Future<void> refreshSession() async {
    try {
      final res = await channel.invokeMethod<Map>('xSession');
      if (res != null) {
        session = Map<String, dynamic>.from(res);
      }
    } catch (e) {
      session = {'loggedIn': false, 'note': '登录态检查失败：$e'};
    }
    if (mounted) setState(() => loadingSession = false);
  }

  Future<void> load({bool reset = false}) async {
    if (loading || loadingMore) return;
    if (mounted) {
      setState(() {
        if (reset) {
          loading = true;
          items = [];
          cursor = '';
          error = '';
          needRelogin = false;
          hasMore = false;
        } else {
          loadingMore = true;
        }
      });
    }
    try {
      final res = await channel.invokeMethod<Map>('xTimeline', {
        'kind': kind,
        'cursor': reset ? '' : cursor,
        'count': 20,
      });
      final map = res == null ? <String, dynamic>{} : Map<String, dynamic>.from(res);
      final list = (map['items'] as List? ?? []).map((e) => FavItem(Map<String, dynamic>.from(e as Map))).toList();
      final ok = map['ok'] == true;
      final err = map['error']?.toString() ?? '';
      final nc = map['nextCursor']?.toString() ?? '';
      if (!mounted) return;
      setState(() {
        loading = false;
        loadingMore = false;
        if (ok) {
          items.addAll(list);
          cursor = nc;
          hasMore = nc.isNotEmpty;
          error = '';
          needRelogin = false;
        } else {
          error = err.isEmpty ? '加载失败' : err;
          needRelogin = map['needRelogin'] == true;
          hasMore = false;
        }
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        loading = false;
        loadingMore = false;
        error = '加载失败：$e';
      });
    }
  }

  Future<void> loadMore() async {
    if (loadingMore || loading || cursor.isEmpty || !hasMore) return;
    await load();
  }

  Future<void> switchKind(String k) async {
    if (kind == k) return;
    setState(() => kind = k);
    await load(reset: true);
  }

  Future<void> login() async {
    if (loggingIn) return;
    setState(() => loggingIn = true);
    try {
      await channel.invokeMethod<Map>('xLogin');
      await refreshSession();
      if (!mounted) return;
      setState(() => loggingIn = false);
      if (loggedIn) {
        await load(reset: true);
      } else {
        toast(sessionNote.isEmpty ? '尚未检测到登录状态，如需验证请重新打开登录页' : sessionNote);
      }
    } catch (e) {
      if (!mounted) return;
      setState(() => loggingIn = false);
      toast('登录页打开失败：$e');
    }
  }

  Future<void> logout() async {
    final ok = await showDialog<bool>(
      context: context,
      builder: (c) => AlertDialog(
        title: const Text('退出登录'),
        content: const Text('将清除 App 内保存的 X 登录 Cookie，不会影响你其他浏览器里的账号。'),
        actions: [
          TextButton(onPressed: () => Navigator.pop(c, false), child: const Text('取消')),
          TextButton(onPressed: () => Navigator.pop(c, true), child: const Text('退出登录', style: TextStyle(color: AppColors.danger))),
        ],
      ),
    );
    if (ok != true) return;
    try {
      await channel.invokeMethod('xLogout');
    } catch (_) {}
    if (!mounted) return;
    setState(() {
      session = {'loggedIn': false};
      items = [];
      error = '';
      cursor = '';
      hasMore = false;
    });
    toast('已退出登录');
  }

  String fileNameOf(FavItem it) {
    final clean = it.url.split('?').first;
    var fn = clean.split('/').last;
    if (fn.isEmpty || !fn.contains('.')) fn = '${it.idOf}_$fn${it.isVideo ? '.mp4' : '.jpg'}';
    final safeTitle = it.title.hashCode.abs() % 100000;
    final base = '${DateTime.now().millisecondsSinceEpoch % 100000000}_${safeTitle}_${fn.hashCode.abs() % 10000}.${fn.split('.').last}'.replaceAll(RegExp(r'[^a-zA-Z0-9_.-]'), '_');
    return base;
  }

  Future<void> downloadOne(FavItem it) async {
    if (it.downloading) return;
    setState(() {
      it.downloading = true;
      it.status = '下载中…';
    });
    try {
      await channel.invokeMethod<Map>('download', {'url': it.url, 'name': fileNameOf(it)});
      if (!mounted) return;
      setState(() {
        it.status = '已下载';
        it.downloading = false;
      });
      widget.onDownloaded?.call();
      toast('已保存，可在「已下载」页查看');
    } catch (e) {
      if (!mounted) return;
      setState(() {
        it.status = '下载失败';
        it.downloading = false;
      });
      toast('下载失败：$e');
    }
  }

  void previewItem(FavItem it) {
    showDialog(
      context: context,
      builder: (_) => Dialog(
        child: Column(mainAxisSize: MainAxisSize.min, children: [
          Flexible(
            child: InteractiveViewer(
              child: FutureBuilder<Uint8List>(
                future: thumbCache[it.thumb] != null ? Future.value(thumbCache[it.thumb]) : nativeGetBytes(it.thumb).then((b) { thumbCache[it.thumb] = b; return b; }),
                builder: (_, snap) => snap.hasData ? Image.memory(snap.data!, fit: BoxFit.contain) : const Padding(padding: EdgeInsets.all(40), child: CircularProgressIndicator()),
              ),
            ),
          ),
          if (it.title.isNotEmpty) Padding(padding: const EdgeInsets.fromLTRB(12, 8, 12, 0), child: Text(it.title, maxLines: 3, overflow: TextOverflow.ellipsis, style: const TextStyle(fontSize: 12))),
          Row(mainAxisAlignment: MainAxisAlignment.spaceEvenly, children: [
            TextButton(onPressed: () => Navigator.pop(context), child: const Text('关闭')),
            TextButton(onPressed: () { Navigator.pop(context); downloadOne(it); }, child: const Text('下载')),
            if (it.pageUrl.isNotEmpty) TextButton(onPressed: () => launchUrl(Uri.parse(it.pageUrl), mode: LaunchMode.externalApplication), child: const Text('打开原推文')),
            if (it.isVideo) TextButton(onPressed: () => launchUrl(Uri.parse(it.url), mode: LaunchMode.externalApplication), child: const Text('播放')),
          ]),
        ]),
      ),
    );
  }

  Widget buildSessionCard() {
    return SurfaceCard(
      padding: const EdgeInsets.all(AppSpacing.md),
      margin: const EdgeInsets.only(bottom: AppSpacing.sm),
      child: Row(children: [
        Container(
          padding: const EdgeInsets.all(2),
          decoration: BoxDecoration(
            shape: BoxShape.circle,
            gradient: const LinearGradient(colors: [AppColors.primary, AppColors.accent]),
          ),
          child: ClipRRect(
            borderRadius: BorderRadius.circular(22),
            child: SizedBox(
              width: 44,
              height: 44,
              child: avatarUrl.isEmpty
                  ? Container(color: AppColors.cardHigh, child: const Icon(Icons.person, color: AppColors.textMuted, size: 22))
                  : ThumbView(url: avatarUrl),
            ),
          ),
        ),
        const SizedBox(width: AppSpacing.md),
        Expanded(
          child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            Text(displayName.isNotEmpty ? displayName : (screenName.isNotEmpty ? '@$screenName' : 'X 账号'), maxLines: 1, overflow: TextOverflow.ellipsis, style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 14, color: AppColors.textPrimary)),
            const SizedBox(height: 2),
            Text(screenName.isNotEmpty ? '@$screenName' : '已登录', style: const TextStyle(fontSize: 11, color: AppColors.textSecondary), maxLines: 1, overflow: TextOverflow.ellipsis),
          ]),
        ),
        PillTag(label: 'X 已登录', color: AppColors.success, icon: Icons.verified_user_outlined),
        const SizedBox(width: 4),
        RoundIconAction(icon: Icons.logout, tooltip: '退出登录', onTap: logout),
      ]),
    );
  }

  Widget buildLoginPrompt() {
    return EmptyStateView(
      icon: Icons.bookmark_outline,
      title: '登录 X / Twitter 网页版',
      description: '登录后可在这里查看并下载你账号里收藏的书签与喜欢的媒体。\n账号密码由你本人在网页登录页输入，App 不会代填或保存密码。',
      action: Column(mainAxisSize: MainAxisSize.min, children: [
        if (sessionNote.isNotEmpty && sessionNote != '未登录')
          Padding(
            padding: const EdgeInsets.only(bottom: 12),
            child: Text(sessionNote, textAlign: TextAlign.center, style: const TextStyle(fontSize: 12, color: AppColors.warning)),
          ),
        FilledButton.icon(
          onPressed: loggingIn ? null : login,
          icon: loggingIn
              ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2, color: Colors.white))
              : const Icon(Icons.login, size: 18),
          label: Text(loggingIn ? '正在打开登录页…' : '登录 X 网页版'),
        ),
      ]),
    );
  }

  Widget buildErrorCard() {
    return SurfaceCard(
      padding: const EdgeInsets.all(AppSpacing.md),
      margin: const EdgeInsets.only(bottom: AppSpacing.sm),
      color: const Color(0xFF2A1B1B),
      borderColor: AppColors.danger.withOpacity(0.4),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        const Row(children: [
          Icon(Icons.error_outline, color: AppColors.warning, size: 18),
          SizedBox(width: 6),
          Text('加载收藏失败', style: TextStyle(fontWeight: FontWeight.w700, color: AppColors.textPrimary)),
        ]),
        const SizedBox(height: 6),
        Text(error, style: const TextStyle(fontSize: 12, color: AppColors.warning)),
        const SizedBox(height: 10),
        Wrap(spacing: 8, children: [
          if (needRelogin) FilledButton.icon(onPressed: loggingIn ? null : login, icon: const Icon(Icons.login, size: 16), label: const Text('去网页登录/验证')),
          OutlinedButton.icon(onPressed: () => load(reset: true), icon: const Icon(Icons.refresh, size: 16), label: const Text('重试')),
        ]),
      ]),
    );
  }

  Widget buildItemCard(FavItem it) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 10),
      child: MediaCard(
        url: it.url,
        thumb: it.thumb,
        typeLabel: it.typeLabel,
        title: it.title,
        author: it.author,
        status: it.status != '待下载' ? it.status : null,
        downloading: it.downloading,
        onTap: () => previewItem(it),
        onLongPress: () => downloadOne(it),
        onDownload: it.downloading ? null : () => downloadOne(it),
        onMenu: () => previewItem(it),
      ),
    );
  }

  Widget buildList() {
    if (loading) {
      return ListView(
        padding: const EdgeInsets.only(top: 4),
        children: [
          Card(
            child: Padding(
              padding: const EdgeInsets.all(AppSpacing.md),
              child: Row(children: [
                const SkeletonBox(width: 74, height: 74, radius: AppRadius.md),
                const SizedBox(width: AppSpacing.sm),
                Expanded(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: const [
                  SkeletonBox(width: 80, height: 14),
                  SizedBox(height: 10),
                  SkeletonBox(height: 12),
                  SizedBox(height: 8),
                  SkeletonBox(width: 160, height: 12),
                ])),
              ]),
            ),
          ),
          const SizedBox(height: 10),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(AppSpacing.md),
              child: Row(children: [
                const SkeletonBox(width: 74, height: 74, radius: AppRadius.md),
                const SizedBox(width: AppSpacing.sm),
                Expanded(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: const [
                  SkeletonBox(width: 70, height: 14),
                  SizedBox(height: 10),
                  SkeletonBox(height: 12),
                ])),
              ]),
            ),
          ),
        ],
      );
    }
    if (error.isNotEmpty && items.isEmpty) return ListView(padding: const EdgeInsets.only(top: 4), children: [buildErrorCard()]);
    if (items.isEmpty) {
      return RefreshIndicator(
        onRefresh: () => load(reset: true),
        child: ListView(
          physics: const AlwaysScrollableScrollPhysics(),
          children: const [
            SizedBox(height: 60),
            EmptyStateView(
              icon: Icons.inbox_outlined,
              title: '这里还没有收藏的媒体',
              description: '登录后在 X 里添加书签或点赞，下拉刷新即可看到',
            ),
          ],
        ),
      );
    }
    return RefreshIndicator(
      onRefresh: () => load(reset: true),
      child: ListView.builder(
        controller: scroll,
        padding: const EdgeInsets.only(bottom: 110),
        itemCount: items.length + 1,
        itemBuilder: (_, i) {
          if (i == items.length) {
            if (loadingMore) return const Padding(padding: EdgeInsets.all(16), child: Center(child: CircularProgressIndicator(strokeWidth: 2)));
            if (hasMore) return Padding(padding: const EdgeInsets.all(8), child: Center(child: TextButton(onPressed: loadMore, child: const Text('加载更多'))));
            if (error.isNotEmpty) return Padding(padding: const EdgeInsets.all(8), child: Center(child: Text(error, style: const TextStyle(fontSize: 12, color: AppColors.warning))));
            return const Padding(padding: EdgeInsets.all(16), child: Center(child: Text('没有更多了', style: TextStyle(fontSize: 12, color: AppColors.textMuted))));
          }
          return buildItemCard(items[i]);
        },
      ),
    );
  }

  Widget buildPlatformSwitcher() {
    return SegmentedPills(
      options: const ['X', 'B站', '抖音', 'TikTok'],
      value: platform == 'x' ? 0 : (platform == 'bilibili' ? 1 : (platform == 'douyin' ? 2 : 3)),
      onChanged: (i) => setState(() => platform = i == 0 ? 'x' : (i == 1 ? 'bilibili' : (i == 2 ? 'douyin' : 'tiktok'))),
    );
  }

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 0),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Row(children: [
          Expanded(child: Text('收藏', style: Theme.of(context).textTheme.headlineSmall)),
          if (platform == 'x' && loggedIn)
            RoundIconAction(icon: Icons.refresh, tooltip: '刷新', onTap: () => load(reset: true)),
        ]),
        const SizedBox(height: 10),
        buildPlatformSwitcher(),
        const SizedBox(height: 10),
        if (platform != 'x')
          Expanded(child: PlatformFavEmbed(key: ValueKey('fav-$platform'), platform: platform, onDownloaded: widget.onDownloaded))
        else if (loadingSession)
          const Expanded(child: Center(child: CircularProgressIndicator()))
        else if (!loggedIn)
          Expanded(child: buildLoginPrompt())
        else ...[
          buildSessionCard(),
          const SizedBox(height: 4),
          Row(children: [
            Expanded(
              child: SegmentedPills(
                options: const ['书签', '喜欢'],
                value: kind == 'likes' ? 1 : 0,
                onChanged: (i) => switchKind(i == 1 ? 'likes' : 'bookmarks'),
              ),
            ),
            const SizedBox(width: AppSpacing.sm),
            PillTag(label: '${items.length} 个媒体', color: AppColors.accent),
          ]),
          const SizedBox(height: 10),
          Expanded(child: buildList()),
        ],
      ]),
    );
  }
}

extension FavItemExtra on FavItem {
  String get idOf => '${raw['id'] ?? ''}';
}

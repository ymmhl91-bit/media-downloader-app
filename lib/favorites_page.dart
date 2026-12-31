import 'dart:async';
import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:url_launcher/url_launcher.dart';

import 'main.dart';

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
          TextButton(onPressed: () => Navigator.pop(c, true), child: const Text('退出登录', style: TextStyle(color: Colors.redAccent))),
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
    return Card(
      color: const Color(0xFF151C28),
      margin: const EdgeInsets.only(bottom: 10),
      child: Padding(
        padding: const EdgeInsets.all(10),
        child: Row(children: [
          ClipRRect(
            borderRadius: BorderRadius.circular(20),
            child: SizedBox(width: 40, height: 40, child: avatarUrl.isEmpty ? const Icon(Icons.person, color: Colors.grey) : ThumbView(url: avatarUrl)),
          ),
          const SizedBox(width: 10),
          Expanded(
            child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
              Text(displayName.isNotEmpty ? displayName : (screenName.isNotEmpty ? '@$screenName' : 'X 账号'), maxLines: 1, overflow: TextOverflow.ellipsis, style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 14)),
              Text(screenName.isNotEmpty ? '@$screenName' : '已登录', style: const TextStyle(fontSize: 11, color: Colors.grey), maxLines: 1, overflow: TextOverflow.ellipsis),
            ]),
          ),
          TextButton(onPressed: logout, child: const Text('退出登录', style: TextStyle(fontSize: 12, color: Colors.redAccent))),
        ]),
      ),
    );
  }

  Widget buildLoginPrompt() {
    return Center(
      child: Padding(
        padding: const EdgeInsets.all(24),
        child: Column(mainAxisSize: MainAxisSize.min, children: [
          const Icon(Icons.bookmark_outline, size: 64, color: Colors.grey),
          const SizedBox(height: 14),
          const Text('登录 X / Twitter 网页版', style: TextStyle(fontSize: 17, fontWeight: FontWeight.bold)),
          const SizedBox(height: 8),
          const Text('登录后可在这里查看并下载你账号里收藏的书签与喜欢的媒体。\n账号密码由你本人在网页登录页输入，App 不会代填或保存密码。', textAlign: TextAlign.center, style: TextStyle(fontSize: 12, color: Colors.grey)),
          if (sessionNote.isNotEmpty && sessionNote != '未登录') Padding(padding: const EdgeInsets.only(top: 8), child: Text(sessionNote, textAlign: TextAlign.center, style: const TextStyle(fontSize: 12, color: Colors.orangeAccent))),
          const SizedBox(height: 16),
          FilledButton.icon(
            onPressed: loggingIn ? null : login,
            icon: loggingIn ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2)) : const Icon(Icons.login),
            label: Text(loggingIn ? '正在打开登录页…' : '登录 X 网页版'),
          ),
        ]),
      ),
    );
  }

  Widget buildErrorCard() {
    return Card(
      color: const Color(0xFF2A1B1B),
      margin: const EdgeInsets.only(bottom: 10),
      child: Padding(
        padding: const EdgeInsets.all(12),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Row(children: [const Icon(Icons.error_outline, color: Colors.orangeAccent, size: 18), const SizedBox(width: 6), const Text('加载收藏失败', style: TextStyle(fontWeight: FontWeight.bold))]),
          const SizedBox(height: 6),
          Text(error, style: const TextStyle(fontSize: 12, color: Colors.orangeAccent)),
          const SizedBox(height: 8),
          Wrap(spacing: 8, children: [
            if (needRelogin) FilledButton.icon(onPressed: loggingIn ? null : login, icon: const Icon(Icons.login, size: 16), label: const Text('去网页登录/验证')),
            OutlinedButton.icon(onPressed: () => load(reset: true), icon: const Icon(Icons.refresh, size: 16), label: const Text('重试')),
          ]),
        ]),
      ),
    );
  }

  Widget buildItemCard(FavItem it) {
    return Card(
      color: const Color(0xFF151C28),
      margin: const EdgeInsets.only(bottom: 10),
      child: InkWell(
        borderRadius: BorderRadius.circular(12),
        onTap: () => previewItem(it),
        onLongPress: () => downloadOne(it),
        child: Padding(
          padding: const EdgeInsets.all(10),
          child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
            ClipRRect(
              borderRadius: BorderRadius.circular(8),
              child: SizedBox(
                width: 76,
                height: 76,
                child: Stack(fit: StackFit.expand, children: [
                  ThumbView(url: it.thumb.isEmpty ? it.url : it.thumb),
                  if (it.isVideo) const Center(child: Icon(Icons.play_circle_fill, color: Colors.white70, size: 30)),
                ]),
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                Row(children: [
                  Chip(label: Text(it.typeLabel, style: const TextStyle(fontSize: 11)), visualDensity: VisualDensity.compact, padding: EdgeInsets.zero, materialTapTargetSize: MaterialTapTargetSize.shrinkWrap),
                  if (it.author.isNotEmpty) Padding(padding: const EdgeInsets.only(left: 6), child: Text('@${it.author}', style: const TextStyle(fontSize: 11, color: Colors.grey), maxLines: 1, overflow: TextOverflow.ellipsis)),
                  const Spacer(),
                  if (it.status != '待下载') Text(it.status, style: TextStyle(fontSize: 11, color: it.status == '已下载' ? Colors.greenAccent : Colors.orangeAccent)),
                ]),
                const SizedBox(height: 2),
                Text(it.title, maxLines: 3, overflow: TextOverflow.ellipsis, style: const TextStyle(fontSize: 13)),
                if (it.downloading) const Padding(padding: EdgeInsets.only(top: 6), child: LinearProgressIndicator()),
              ]),
            ),
            IconButton(
              tooltip: '下载',
              onPressed: it.downloading ? null : () => downloadOne(it),
              icon: Icon(it.status == '已下载' ? Icons.check_circle : Icons.download, color: it.status == '已下载' ? Colors.greenAccent : Colors.lightBlueAccent),
            ),
          ]),
        ),
      ),
    );
  }

  Widget buildList() {
    if (loading) return const Center(child: CircularProgressIndicator());
    if (error.isNotEmpty && items.isEmpty) return ListView(padding: const EdgeInsets.only(top: 4), children: [buildErrorCard()]);
    if (items.isEmpty) {
      return RefreshIndicator(
        onRefresh: () => load(reset: true),
        child: ListView(children: const [
          SizedBox(height: 120),
          Center(child: Icon(Icons.inbox_outlined, color: Colors.grey, size: 56)),
          SizedBox(height: 10),
          Center(child: Text('这里还没有收藏的媒体', style: TextStyle(color: Colors.grey))),
          SizedBox(height: 6),
          Center(child: Text('登录后在 X 里添加书签或点赞，下拉刷新即可看到', style: TextStyle(color: Colors.grey, fontSize: 12))),
        ]),
      );
    }
    return RefreshIndicator(
      onRefresh: () => load(reset: true),
      child: ListView.builder(
        controller: scroll,
        padding: const EdgeInsets.only(bottom: 96),
        itemCount: items.length + 1,
        itemBuilder: (_, i) {
          if (i == items.length) {
            if (loadingMore) return const Padding(padding: EdgeInsets.all(16), child: Center(child: CircularProgressIndicator(strokeWidth: 2)));
            if (hasMore) return Padding(padding: const EdgeInsets.all(8), child: Center(child: TextButton(onPressed: loadMore, child: const Text('加载更多'))));
            if (error.isNotEmpty) return Padding(padding: const EdgeInsets.all(8), child: Center(child: Text(error, style: const TextStyle(fontSize: 12, color: Colors.orangeAccent))));
            return const Padding(padding: EdgeInsets.all(16), child: Center(child: Text('没有更多了', style: TextStyle(fontSize: 12, color: Colors.grey))));
          }
          return buildItemCard(items[i]);
        },
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 0),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Row(children: [
          Expanded(child: Text('收藏', style: Theme.of(context).textTheme.headlineSmall?.copyWith(fontWeight: FontWeight.bold))),
          if (loggedIn) IconButton(tooltip: '刷新', onPressed: () => load(reset: true), icon: const Icon(Icons.refresh)),
        ]),
        if (loadingSession)
          const Expanded(child: Center(child: CircularProgressIndicator()))
        else if (!loggedIn)
          Expanded(child: buildLoginPrompt())
        else ...[
          buildSessionCard(),
          Row(children: [
            ChoiceChip(label: const Text('书签'), selected: kind == 'bookmarks', onSelected: (_) => switchKind('bookmarks')),
            const SizedBox(width: 8),
            ChoiceChip(label: const Text('喜欢'), selected: kind == 'likes', onSelected: (_) => switchKind('likes')),
            const Spacer(),
            Text('${items.length} 个媒体', style: const TextStyle(fontSize: 12, color: Colors.grey)),
          ]),
          const SizedBox(height: 8),
          Expanded(child: buildList()),
        ],
      ]),
    );
  }
}

extension FavItemExtra on FavItem {
  String get idOf => '${raw['id'] ?? ''}';
}

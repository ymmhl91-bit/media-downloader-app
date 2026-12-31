import 'dart:typed_data';

import 'package:flutter/material.dart';

import 'platform_service.dart';

/// 多平台解析下载页（抖音/TikTok/Bilibili/YouTube/Vimeo）+ 平台收藏入口。
class PlatformPage extends StatefulWidget {
  const PlatformPage({super.key, this.initialText = '', this.onDownloaded});
  final String initialText;
  final VoidCallback? onDownloaded;

  @override
  State<PlatformPage> createState() => _PlatformPageState();
}

class _PlatformPageState extends State<PlatformPage> {
  final controller = TextEditingController();
  final scroll = ScrollController();
  bool busy = false;
  String logText = '';
  String error = '';
  PlatformMedia? media;
  final _downloading = <int>{};
  final _done = <int>{};
  final _failed = <int>{};

  @override
  void initState() {
    super.initState();
    if (widget.initialText.isNotEmpty) {
      controller.text = widget.initialText;
      if (isPlatformUrl(extractFirstUrl(widget.initialText))) {
        WidgetsBinding.instance.addPostFrameCallback((_) => parse());
      }
    }
  }

  @override
  void dispose() {
    controller.dispose();
    scroll.dispose();
    super.dispose();
  }

  void toast(String m) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(m), duration: const Duration(seconds: 2)));
  }

  Future<void> paste() async {
    try {
      final t = await platformChannel.invokeMethod<String>('readClipboard') ?? '';
      if (t.trim().isEmpty) { toast('剪贴板为空'); return; }
      controller.text = t.trim();
      setState(() {});
    } catch (_) { toast('读取剪贴板失败'); }
  }

  Future<void> parse() async {
    final text = controller.text.trim();
    if (text.isEmpty) { toast('请先粘贴链接或分享文案'); return; }
    if (busy) return;
    setState(() {
      busy = true;
      error = '';
      media = null;
      logText = '正在解析…';
      _downloading.clear(); _done.clear(); _failed.clear();
    });
    try {
      final m = await resolvePlatform(text);
      if (!mounted) return;
      setState(() {
        media = m;
        busy = false;
        logText = m.streams.isEmpty ? '未解析到可用视频流' : '解析成功，共 ${m.streams.length} 个清晰度/流';
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        busy = false;
        error = e.toString().replaceFirst(RegExp(r'^PlatformException\([^)]*\): ?'), '');
        logText = '解析失败';
      });
    }
  }

  Future<void> download(int i) async {
    final m = media;
    if (m == null || _downloading.contains(i)) return;
    final s = m.streams[i];
    setState(() {
      _downloading.add(i);
      _failed.remove(i);
      logText = '正在下载：${s.label}…';
    });
    try {
      final name = platformFileName(m, s);
      final res = await downloadPlatformStream(m, s, name);
      if (!mounted) return;
      setState(() {
        _downloading.remove(i);
        _done.add(i);
        logText = '下载完成：${res['name'] ?? name}';
      });
      widget.onDownloaded?.call();
      toast('已保存到下载目录');
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _downloading.remove(i);
        _failed.add(i);
        logText = '下载失败：${e.toString().replaceFirst(RegExp(r'^PlatformException\([^)]*\): ?'), '')}';
      });
      toast('下载失败');
    }
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('多平台解析下载'),
        actions: [
          TextButton.icon(
            onPressed: () async {
              await Navigator.of(context).push(MaterialPageRoute(builder: (_) => const PlatformFavPage()));
            },
            icon: const Icon(Icons.bookmark_outline, size: 18),
            label: const Text('平台收藏'),
          ),
        ],
      ),
      body: ListView(
        controller: scroll,
        padding: const EdgeInsets.fromLTRB(16, 8, 16, 24),
        children: [
          Wrap(
            spacing: 8,
            runSpacing: 6,
            children: supportedPlatforms.map((p) => Chip(
              avatar: CircleAvatar(backgroundColor: Color(p.color), radius: 7),
              label: Text('${p.name} · ${p.hint}', style: const TextStyle(fontSize: 11)),
              visualDensity: VisualDensity.compact,
              materialTapTargetSize: MaterialTapTargetSize.shrinkWrap,
            )).toList(),
          ),
          const SizedBox(height: 10),
          TextField(
            controller: controller,
            maxLines: 4,
            onChanged: (_) => setState(() {}),
            decoration: const InputDecoration(
              labelText: '粘贴视频链接或分享文案',
              hintText: '例：复制打开抖音… https://v.douyin.com/xxx/ ', 
              border: OutlineInputBorder(),
              isDense: true,
            ),
          ),
          const SizedBox(height: 8),
          Row(children: [
            Text('已识别 ${isPlatformUrl(extractFirstUrl(controller.text)) ? 1 : 0} 个平台链接', style: const TextStyle(color: Colors.grey, fontSize: 12)),
            const Spacer(),
            TextButton.icon(onPressed: paste, icon: const Icon(Icons.content_paste, size: 18), label: const Text('粘贴')),
            const SizedBox(width: 6),
            FilledButton.icon(onPressed: busy ? null : parse, icon: const Icon(Icons.search, size: 18), label: const Text('解析')),
          ]),
          if (busy) const Padding(padding: EdgeInsets.only(top: 8), child: LinearProgressIndicator()),
          if (logText.isNotEmpty)
            Padding(
              padding: const EdgeInsets.only(top: 8),
              child: Text(logText, style: TextStyle(fontSize: 12, color: error.isNotEmpty || logText.contains('失败') ? Colors.orangeAccent : Colors.greenAccent)),
            ),
          if (error.isNotEmpty)
            Padding(
              padding: const EdgeInsets.only(top: 8),
              child: Container(
                padding: const EdgeInsets.all(10),
                decoration: BoxDecoration(color: Colors.orange.withOpacity(0.12), borderRadius: BorderRadius.circular(10)),
                child: Text(error, style: const TextStyle(color: Colors.orangeAccent, fontSize: 12)),
              ),
            ),
          if (media != null) ...buildMedia(context, media!),
        ],
      ),
    );
  }

  List<Widget> buildMedia(BuildContext context, PlatformMedia m) {
    return [
      const SizedBox(height: 12),
      Card(
        color: const Color(0xFF151C28),
        margin: EdgeInsets.zero,
        child: Padding(
          padding: const EdgeInsets.all(10),
          child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
            ClipRRect(
              borderRadius: BorderRadius.circular(8),
              child: SizedBox(width: 120, height: 80, child: _Cover(url: m.cover)),
            ),
            const SizedBox(width: 10),
            Expanded(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
              Row(children: [
                Chip(label: Text(m.platformName, style: const TextStyle(fontSize: 11)), visualDensity: VisualDensity.compact, padding: EdgeInsets.zero, materialTapTargetSize: MaterialTapTargetSize.shrinkWrap),
                if (m.durationText.isNotEmpty) Padding(padding: const EdgeInsets.only(left: 6), child: Text(m.durationText, style: const TextStyle(fontSize: 11, color: Colors.grey))),
              ]),
              Text(m.title, maxLines: 3, overflow: TextOverflow.ellipsis, style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w600)),
              if (m.author.isNotEmpty) Padding(padding: const EdgeInsets.only(top: 4), child: Text('作者：${m.author}', style: const TextStyle(fontSize: 12, color: Colors.grey))),
            ])),
          ]),
        ),
      ),
      if (m.note.isNotEmpty)
        Padding(padding: const EdgeInsets.only(top: 8), child: Text('说明：${m.note}', style: const TextStyle(fontSize: 11, color: Colors.grey))),
      const SizedBox(height: 10),
      ...List.generate(m.streams.length, (i) {
        final s = m.streams[i];
        final dl = _downloading.contains(i);
        final done = _done.contains(i);
        final failed = _failed.contains(i);
        final sizeTxt = prettyBytes(s.size);
        return Card(
          color: const Color(0xFF151C28),
          margin: const EdgeInsets.only(bottom: 8),
          child: ListTile(
            dense: true,
            title: Text(s.label, style: const TextStyle(fontSize: 13)),
            subtitle: Text([
              if (sizeTxt.isNotEmpty) sizeTxt,
              if (s.isVideoOnly) '仅视频轨（无音频）',
              if (dl) '下载中…',
              if (done) '已下载',
              if (failed) '下载失败',
            ].join(' · '), style: TextStyle(fontSize: 11, color: done ? Colors.greenAccent : (failed ? Colors.redAccent : Colors.grey))),
            trailing: dl
                ? const SizedBox(width: 22, height: 22, child: CircularProgressIndicator(strokeWidth: 2))
                : IconButton(
                    onPressed: () => download(i),
                    icon: Icon(done ? Icons.check_circle : Icons.download, color: done ? Colors.greenAccent : Colors.lightBlueAccent),
                  ),
          ),
        );
      }),
    ];
  }
}

class _Cover extends StatefulWidget {
  const _Cover({required this.url});
  final String url;
  @override
  State<_Cover> createState() => _CoverState();
}

class _CoverState extends State<_Cover> {
  late Future<Uint8List?> fut;
  @override
  void initState() {
    super.initState();
    fut = fetchPlatformBytes(widget.url);
  }

  @override
  Widget build(BuildContext context) => FutureBuilder<Uint8List?>(
    future: fut,
    builder: (_, snap) {
      final b = snap.data;
      if (b != null && b.isNotEmpty) return Image.memory(b, fit: BoxFit.cover, gaplessPlayback: true);
      return Container(color: const Color(0xFF1F2937), child: const Icon(Icons.movie_creation_outlined, color: Colors.grey, size: 28));
    },
  );
}

/// 平台账号与收藏页（优先 B 站收藏夹/稍后再看）。
class PlatformFavPage extends StatefulWidget {
  const PlatformFavPage({super.key});
  @override
  State<PlatformFavPage> createState() => _PlatformFavPageState();
}

class _PlatformFavPageState extends State<PlatformFavPage> {
  String platform = 'bilibili';
  String kind = 'fav';
  bool loadingSession = true;
  bool loadingList = false;
  Map<String, dynamic> session = {};
  List<Map<String, dynamic>> items = [];
  List<Map<String, dynamic>> folders = [];
  String folderId = '';
  String note = '';
  int page = 1;
  bool hasMore = false;

  @override
  void initState() {
    super.initState();
    refresh();
  }

  bool get loggedIn => session['loggedIn'] == true;

  void toast(String m) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(m), duration: const Duration(seconds: 2)));
  }

  Future<void> refresh() async {
    setState(() { loadingSession = true; });
    final s = await platformSession(platform);
    if (!mounted) return;
    setState(() { session = s; loadingSession = false; });
    if (s['loggedIn'] == true) {
      await loadFolders();
      await loadList(reset: true);
    } else {
      setState(() { items = []; folders = []; note = s['note']?.toString() ?? ''; });
    }
  }

  Future<void> login() async {
    try {
      final ok = await platformLogin(platform);
      if (!mounted) return;
      if (ok) { await refresh(); } else { toast('登录未完成'); }
    } catch (e) {
      toast('无法打开登录页：$e');
    }
  }

  Future<void> logout() async {
    await platformLogout(platform);
    if (!mounted) return;
    setState(() { session = {}; items = []; folders = []; note = ''; });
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
      if (reset) { items = []; page = 1; }
    });
    final res = await platformFavList(platform, kind: kind, folderId: kind == 'fav' ? folderId : '', page: reset ? 1 : page);
    if (!mounted) return;
    final list = (res['items'] as List? ?? []).whereType<Map>().map((e) => Map<String, dynamic>.from(e)).toList();
    setState(() {
      items.addAll(list);
      hasMore = res['hasMore'] == true;
      page = page + 1;
      note = res['note']?.toString() ?? note;
      loadingList = false;
    });
  }

  Future<void> switchKind(String k) async {
    setState(() { kind = k; items = []; hasMore = false; });
    await loadList(reset: true);
  }

  Future<void> downloadFav(Map<String, dynamic> it) async {
    toast('正在解析并下载…');
    try {
      final m = await resolvePlatform(it['pageUrl']?.toString() ?? '');
      if (m.streams.isEmpty) { toast('未解析到可用流'); return; }
      // 优先音视频合一（非 isVideoOnly）的第一个流
      final pick = m.streams.firstWhere((s) => !s.isVideoOnly, orElse: () => m.streams.first);
      final name = platformFileName(m, pick);
      await downloadPlatformStream(m, pick, name);
      toast('已下载：${m.title}');
    } catch (e) {
      toast('下载失败：${e.toString().replaceFirst(RegExp(r'^PlatformException\([^)]*\): ?'), '')}');
    }
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('平台收藏'), actions: [
        IconButton(onPressed: loadingSession ? null : refresh, icon: const Icon(Icons.refresh)),
      ]),
      body: ListView(padding: const EdgeInsets.fromLTRB(16, 8, 16, 24), children: [
        Row(children: [
          const Text('平台：', style: TextStyle(fontSize: 12, color: Colors.grey)),
          const SizedBox(width: 6),
          DropdownButton<String>(
            value: platform,
            items: const [
              DropdownMenuItem(value: 'bilibili', child: Text('哔哩哔哩')),
              DropdownMenuItem(value: 'douyin', child: Text('抖音（仅登录态）')),
            ],
            onChanged: (v) { if (v == null) return; setState(() { platform = v; folderId = ''; kind = 'fav'; }); refresh(); },
          ),
        ]),
        const SizedBox(height: 8),
        if (loadingSession) const LinearProgressIndicator(),
        if (!loadingSession && !loggedIn) _loginCard(),
        if (!loadingSession && loggedIn) _sessionCard(),
        if (note.isNotEmpty) Padding(padding: const EdgeInsets.only(top: 8), child: Text(note, style: const TextStyle(fontSize: 12, color: Colors.orangeAccent))),
        if (loggedIn && platform == 'bilibili') ..._biliList(context),
      ]),
    );
  }

  Widget _loginCard() => Card(
    color: const Color(0xFF151C28),
    child: Padding(padding: const EdgeInsets.all(14), child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      Text('未登录${platform == 'bilibili' ? '哔哩哔哩' : '抖音'}', style: const TextStyle(fontWeight: FontWeight.w600)),
      const SizedBox(height: 6),
      Text(platform == 'bilibili' ? '登录后可在 App 内查看 B 站收藏夹与稍后再看，并直接解析下载。' : '登录后在 WebView 内保持会话，收藏接口受平台签名限制暂仅展示登录态。', style: const TextStyle(fontSize: 12, color: Colors.grey)),
      const SizedBox(height: 10),
      FilledButton.icon(onPressed: login, icon: const Icon(Icons.login, size: 18), label: const Text('打开网页登录')),
    ])),
  );

  Widget _sessionCard() => Card(
    color: const Color(0xFF151C28),
    child: Padding(padding: const EdgeInsets.all(12), child: Row(children: [
      const CircleAvatar(radius: 20, child: Icon(Icons.person)),
      const SizedBox(width: 10),
      Expanded(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(session['name']?.toString().isNotEmpty == true ? session['name'].toString() : (platform == 'bilibili' ? 'B 站用户' : '已登录'), style: const TextStyle(fontWeight: FontWeight.w600)),
        Text(session['note']?.toString() ?? '', style: const TextStyle(fontSize: 11, color: Colors.greenAccent)),
      ])),
      TextButton(onPressed: logout, child: const Text('退出')),
    ])),
  );

  List<Widget> _biliList(BuildContext context) {
    return [
      const SizedBox(height: 10),
      Wrap(spacing: 8, children: [
        ChoiceChip(label: const Text('收藏夹'), selected: kind == 'fav', onSelected: (_) => switchKind('fav')),
        ChoiceChip(label: const Text('稍后再看'), selected: kind == 'toview', onSelected: (_) => switchKind('toview')),
      ]),
      if (kind == 'fav' && folders.isNotEmpty)
        Padding(padding: const EdgeInsets.only(top: 6), child: Wrap(spacing: 6, runSpacing: 4, children: folders.map((f) => ChoiceChip(
          label: Text('${f['title']} (${f['count']})', style: const TextStyle(fontSize: 11)),
          selected: folderId == f['id']?.toString(),
          onSelected: (_) { setState(() { folderId = f['id']?.toString() ?? ''; }); loadList(reset: true); },
        )).toList())),
      const SizedBox(height: 8),
      if (loadingList && items.isEmpty) const Padding(padding: EdgeInsets.symmetric(vertical: 20), child: Center(child: CircularProgressIndicator())),
      if (!loadingList && items.isEmpty) const Padding(padding: EdgeInsets.symmetric(vertical: 20), child: Center(child: Text('暂无收藏内容', style: TextStyle(color: Colors.grey)))),
      ...items.map((it) => Card(
        color: const Color(0xFF151C28),
        margin: const EdgeInsets.only(bottom: 8),
        child: Padding(padding: const EdgeInsets.all(8), child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
          ClipRRect(borderRadius: BorderRadius.circular(6), child: SizedBox(width: 108, height: 68, child: _Cover(url: it['cover']?.toString() ?? ''))),
          const SizedBox(width: 10),
          Expanded(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            Text(it['title']?.toString() ?? '', maxLines: 2, overflow: TextOverflow.ellipsis, style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w600)),
            const SizedBox(height: 4),
            Text('UP：${it['author'] ?? ''}', maxLines: 1, overflow: TextOverflow.ellipsis, style: const TextStyle(fontSize: 11, color: Colors.grey)),
          ])),
          IconButton(onPressed: () => downloadFav(it), icon: const Icon(Icons.download, color: Colors.lightBlueAccent)),
        ])),
      )),
      if (hasMore)
        Padding(padding: const EdgeInsets.only(top: 6), child: Center(child: TextButton(onPressed: loadingList ? null : () => loadList(), child: Text(loadingList ? '加载中…' : '加载更多')))),
    ];
  }
}

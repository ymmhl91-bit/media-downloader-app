import 'dart:async';
import 'dart:io';
import 'package:flutter/material.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:http/http.dart' as http;

void main() => runApp(const MediaDownloaderApp());

class MediaDownloaderApp extends StatelessWidget {
  const MediaDownloaderApp({super.key});
  @override
  Widget build(BuildContext context) => MaterialApp(
    title: '媒体下载器',
    debugShowCheckedModeBanner: false,
    theme: ThemeData(useMaterial3: true, colorSchemeSeed: Colors.indigo, brightness: Brightness.dark),
    home: const HomeShell(),
  );
}

class HomeShell extends StatefulWidget {
  const HomeShell({super.key});
  @override State<HomeShell> createState() => _HomeShellState();
}
class _HomeShellState extends State<HomeShell> {
  int index = 0;
  final pages = const [DownloadPage(), DownloadedPage(), SettingsPage()];
  @override
  Widget build(BuildContext context) => Scaffold(
    body: SafeArea(child: pages[index]),
    bottomNavigationBar: NavigationBar(selectedIndex: index, onDestinationSelected: (v) => setState(() => index = v), destinations: const [
      NavigationDestination(icon: Icon(Icons.download), label: '下载'),
      NavigationDestination(icon: Icon(Icons.folder), label: '已下载'),
      NavigationDestination(icon: Icon(Icons.settings), label: '设置'),
    ]),
  );
}

class DownloadPage extends StatefulWidget {
  const DownloadPage({super.key});
  @override State<DownloadPage> createState() => _DownloadPageState();
}
class _DownloadPageState extends State<DownloadPage> {
  final controller = TextEditingController();
  final items = <MediaItem>[];
  bool busy = false;
  Future<void> parse() async {
    final urls = controller.text.split(RegExp(r'[\s,，]+')).where((e) => e.startsWith('http')).toSet();
    if (urls.isEmpty) return;
    setState(() => busy = true);
    for (final url in urls) {
      items.add(MediaItem(url: url, title: url, state: '待下载'));
    }
    setState(() => busy = false);
  }
  Future<void> download(MediaItem item) async {
    setState(() => item.state = '下载中');
    try {
      final response = await http.get(Uri.parse(item.url));
      if (response.statusCode != 200) throw Exception('HTTP ${response.statusCode}');
      final dir = Directory('/sdcard/Download');
      if (!await dir.exists()) await dir.create(recursive: true);
      final name = 'media_${DateTime.now().millisecondsSinceEpoch}.bin';
      await File('${dir.path}/$name').writeAsBytes(response.bodyBytes);
      setState(() { item.state = '已完成'; item.localPath = '${dir.path}/$name'; });
    } catch (_) { setState(() => item.state = '失败'); }
  }
  @override Widget build(BuildContext context) => Padding(padding: const EdgeInsets.all(16), child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
    Text('媒体下载器', style: Theme.of(context).textTheme.headlineMedium),
    const SizedBox(height: 16),
    TextField(controller: controller, maxLines: 5, decoration: const InputDecoration(labelText: '粘贴媒体链接', hintText: '支持多个链接，每行一个', border: OutlineInputBorder())),
    const SizedBox(height: 12),
    Row(children: [Expanded(child: FilledButton.icon(onPressed: busy ? null : parse, icon: const Icon(Icons.search), label: const Text('解析链接'))), const SizedBox(width: 8), OutlinedButton(onPressed: () => controller.clear(), child: const Text('清空'))]),
    const SizedBox(height: 16),
    Expanded(child: items.isEmpty ? const Center(child: Text('暂无解析结果')) : ListView.builder(itemCount: items.length, itemBuilder: (_, i) { final item = items[i]; return Card(child: ListTile(title: Text(item.title, maxLines: 2, overflow: TextOverflow.ellipsis), subtitle: Text(item.state), trailing: item.state == '待下载' ? IconButton(icon: const Icon(Icons.download), onPressed: () => download(item)) : null)); })),
  ]));
}

class DownloadedPage extends StatefulWidget { const DownloadedPage({super.key}); @override State<DownloadedPage> createState() => _DownloadedPageState(); }
class _DownloadedPageState extends State<DownloadedPage> {
  bool manage = false; final selected = <String>{};
  @override Widget build(BuildContext context) => Padding(padding: const EdgeInsets.all(16), child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
    Row(mainAxisAlignment: MainAxisAlignment.spaceBetween, children: [Text('已下载', style: Theme.of(context).textTheme.headlineMedium), TextButton(onPressed: () => setState(() { manage = !manage; if (!manage) selected.clear(); }), child: Text(manage ? '完成' : '管理'))]),
    if (manage) Row(children: [Text('已选 ${selected.length} 个'), const Spacer(), TextButton(onPressed: () => setState(() => selected.clear()), child: const Text('清空选择')), TextButton(onPressed: selected.isEmpty ? null : () => setState(() => selected.clear()), child: const Text('删除'))]),
    const Expanded(child: Center(child: Text('下载完成的文件会显示在这里'))),
  ]));
}

class SettingsPage extends StatefulWidget { const SettingsPage({super.key}); @override State<SettingsPage> createState() => _SettingsPageState(); }
class _SettingsPageState extends State<SettingsPage> { bool autoClipboard = false; final proxy = TextEditingController();
  @override void initState() { super.initState(); SharedPreferences.getInstance().then((p) { if (mounted) setState(() { autoClipboard = p.getBool('auto_clipboard') ?? false; proxy.text = p.getString('proxy_url') ?? ''; }); }); }
  @override Widget build(BuildContext context) => ListView(padding: const EdgeInsets.all(16), children: [Text('设置', style: Theme.of(context).textTheme.headlineMedium), const SizedBox(height: 16), SwitchListTile(title: const Text('自动检测剪贴板'), subtitle: const Text('打开应用时自动识别链接'), value: autoClipboard, onChanged: (v) async { final p = await SharedPreferences.getInstance(); await p.setBool('auto_clipboard', v); setState(() => autoClipboard = v); }), TextField(controller: proxy, decoration: const InputDecoration(labelText: 'HTTP/SOCKS 代理地址', border: OutlineInputBorder()), onChanged: (v) async => (await SharedPreferences.getInstance()).setString('proxy_url', v)), const SizedBox(height: 24), const ListTile(title: Text('关于'), subtitle: Text('媒体下载器 Flutter + Kotlin 重写版'))]); }

class MediaItem { MediaItem({required this.url, required this.title, required this.state}); final String url; final String title; String state; String? localPath; }

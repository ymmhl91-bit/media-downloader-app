import 'package:flutter/material.dart';

import 'download_tasks.dart';
import 'theme.dart';
import 'ui/app_widgets.dart';

/// 在已下载页、主页和收藏页共用的下载任务队列展示。
/// compact=true 时只显示活动任务（或最近一条未清除任务），适合放在主页/收藏页上方；
/// compact=false 时显示完整任务列表（活动 + 最近任务），带「清除已完成」和失败重试。
class DownloadQueuePanel extends StatelessWidget {
  const DownloadQueuePanel({
    super.key,
    this.compact = false,
  });

  final bool compact;

  Color _statusColor(DownloadTaskItem t) {
    if (t.status == DownloadTaskStatus.error) return AppColors.danger;
    if (t.status == DownloadTaskStatus.done) return AppColors.success;
    if (t.status == DownloadTaskStatus.resolving) return AppColors.primary;
    return AppColors.accent;
  }

  String _statusBadge(DownloadTaskItem t) {
    switch (t.status) {
      case DownloadTaskStatus.done:
        return '已完成';
      case DownloadTaskStatus.error:
        return '失败';
      default:
        return t.status.label;
    }
  }

  @override
  Widget build(BuildContext context) {
    return ListenableBuilder(
      listenable: DownloadTaskManager.instance,
      builder: (context, _) {
        final mgr = DownloadTaskManager.instance;
        var list = compact ? mgr.visibleTasks.where((t) => t.status.isActive).toList() : mgr.visibleTasks;
        if (compact && list.isEmpty) {
          final errs = mgr.tasks.where((t) => t.status == DownloadTaskStatus.error).take(1).toList();
          list = errs;
        }
        if (list.isEmpty) return const SizedBox.shrink();
        final shown = compact ? list.take(3).toList() : list.take(8).toList();
        return Padding(
          padding: const EdgeInsets.only(bottom: AppSpacing.sm),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              if (!compact && mgr.tasks.isNotEmpty)
                Padding(
                  padding: const EdgeInsets.only(bottom: 6),
                  child: Row(children: [
                    Expanded(child: Text('下载任务 · ${mgr.activeCount} 个进行中', maxLines: 1, overflow: TextOverflow.ellipsis, style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w700, color: AppColors.textPrimary))),
                    if (mgr.tasks.any((t) => t.status.isTerminal))
                      TextButton(
                        onPressed: mgr.clearFinished,
                        style: TextButton.styleFrom(padding: const EdgeInsets.symmetric(horizontal: 8), minimumSize: const Size(0, 32)),
                        child: const Text('清除已完成', style: TextStyle(fontSize: 12)),
                      ),
                  ]),
                ),
              for (final t in shown)
                Padding(
                  padding: const EdgeInsets.only(bottom: 8),
                  child: SurfaceCard(
                    padding: const EdgeInsets.all(AppSpacing.md),
                    onTap: compact && t.status.isActive ? () => switchMainTab?.call(1) : null,
                    borderColor: _statusColor(t).withOpacity(0.4),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(children: [
                          if (t.badge.isNotEmpty) ...[
                            PillTag(label: t.badge, color: AppColors.accent),
                            const SizedBox(width: 6),
                          ],
                          Expanded(
                            child: Text(t.title, maxLines: 1, overflow: TextOverflow.ellipsis, style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w600, color: AppColors.textPrimary)),
                          ),
                          const SizedBox(width: 6),
                          PillTag(label: _statusBadge(t), color: _statusColor(t)),
                          if (t.status.isTerminal)
                            InkWell(
                              onTap: () => mgr.removeTask(t.id),
                              child: const Padding(padding: EdgeInsets.all(4), child: Icon(Icons.close, size: 16, color: AppColors.textMuted)),
                            ),
                        ]),
                        if (t.status.isActive) ...[
                          const SizedBox(height: 8),
                          ClipRRect(
                            borderRadius: BorderRadius.circular(6),
                            child: LinearProgressIndicator(
                              value: t.progress,
                              minHeight: 5,
                              backgroundColor: AppColors.cardHigh,
                              color: _statusColor(t),
                            ),
                          ),
                        ],
                        const SizedBox(height: 6),
                        Text(
                          t.status == DownloadTaskStatus.error ? '下载失败：${t.error ?? '未知错误'}' : (t.status == DownloadTaskStatus.done ? '已保存到下载目录 · 点击查看文件' : t.statusLine),
                          maxLines: 2,
                          overflow: TextOverflow.ellipsis,
                          style: TextStyle(fontSize: 11.5, color: t.status == DownloadTaskStatus.error ? AppColors.warning : AppColors.textSecondary),
                        ),
                        if (t.status == DownloadTaskStatus.error && t.retry != null)
                          Padding(
                            padding: const EdgeInsets.only(top: 4),
                            child: TextButton.icon(
                              onPressed: () { mgr.removeTask(t.id); t.retry?.call(); },
                              icon: const Icon(Icons.refresh, size: 15),
                              label: const Text('重试此任务', style: TextStyle(fontSize: 12)),
                              style: TextButton.styleFrom(padding: const EdgeInsets.symmetric(horizontal: 6), minimumSize: const Size(0, 30)),
                            ),
                          ),
                        if (compact && t.status.isActive)
                          const Padding(padding: EdgeInsets.only(top: 4), child: Text('点卡片查看「已下载」进度详情 ›', style: TextStyle(fontSize: 10.5, color: AppColors.textMuted))),
                      ],
                    ),
                  ),
                ),
            ],
          ),
        );
      },
    );
  }
}

/// 全局 Tab 切换回调（由 HomeShell 注册），用于从下载任务条一键跳到「已下载」。
void Function(int)? switchMainTab;

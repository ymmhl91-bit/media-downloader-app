import 'package:flutter/material.dart';

import '../theme.dart';
import '../main.dart';
import 'app_widgets.dart';

/// 通用媒体卡片：下载页、收藏页共用，保证视觉一致。
/// [status] 非空时按颜色展示状态文案。
class MediaCard extends StatelessWidget {
  const MediaCard({
    super.key,
    required this.url,
    required this.thumb,
    required this.typeLabel,
    required this.title,
    required this.onTap,
    this.status,
    this.downloading = false,
    this.onDownload,
    this.onMenu,
    this.onLongPress,
    this.author,
  });

  final String url;
  final String thumb;
  final String typeLabel;
  final String title;
  final VoidCallback onTap;
  final String? status;
  final bool downloading;
  final VoidCallback? onDownload;
  final VoidCallback? onMenu;
  final VoidCallback? onLongPress;
  final String? author;

  Color statusColor(String? s) {
    if (s == null || s.isEmpty) return AppColors.textSecondary;
    if (s.contains('完成') || s.contains('已下载')) return AppColors.success;
    if (s.contains('失败')) return AppColors.danger;
    return AppColors.warning;
  }

  bool isFinished(String? s) =>
      s != null && (s.contains('完成') || s.contains('已下载'));

  @override
  Widget build(BuildContext context) {
    final s = status;
    return SurfaceCard(
      onTap: onTap,
      onLongPress: onLongPress ?? onMenu,
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          ClipRRect(
            borderRadius: BorderRadius.circular(AppRadius.md),
            child: SizedBox(
              width: 74,
              height: 74,
              child: ThumbView(url: thumb.isEmpty ? url : thumb),
            ),
          ),
          const SizedBox(width: AppSpacing.sm),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    PillTag(label: typeLabel, color: AppColors.accent),
                    if (author != null && author!.isNotEmpty) ...[
                      const SizedBox(width: 6),
                      Text('@$author', maxLines: 1, overflow: TextOverflow.ellipsis, style: const TextStyle(fontSize: 11, color: AppColors.textSecondary)),
                    ],
                    const Spacer(),
                    if (s != null && s.isNotEmpty)
                      Text(s, style: TextStyle(fontSize: 11, fontWeight: FontWeight.w600, color: statusColor(s))),
                  ],
                ),
                const SizedBox(height: 4),
                Text(title, maxLines: 2, overflow: TextOverflow.ellipsis, style: const TextStyle(fontSize: 13, color: AppColors.textPrimary, height: 1.3)),
                if (downloading)
                  const Padding(padding: EdgeInsets.only(top: 6), child: LinearProgressIndicator(height: 3, minHeight: 3)),
              ],
            ),
          ),
          if (onDownload != null)
            RoundIconAction(
              icon: isFinished(s) ? Icons.check_circle : Icons.download,
              color: isFinished(s) ? AppColors.success : AppColors.accent,
              active: isFinished(s),
              onTap: onDownload,
              tooltip: '下载',
            ),
          if (onMenu != null)
            Padding(
              padding: const EdgeInsets.only(left: AppSpacing.xs),
              child: RoundIconAction(icon: Icons.more_vert, onTap: onMenu, tooltip: '更多'),
            ),
        ],
      ),
    );
  }
}

/// 已下载网格卡片：缩略图 + 名称 + 类型/大小角标。
class GridMediaTile extends StatelessWidget {
  const GridMediaTile({
    super.key,
    required this.uri,
    required this.name,
    required this.sizeLabel,
    required this.isVideo,
    required this.isGif,
    required this.onTap,
    this.selected = false,
    this.onCheck,
    this.onMenu,
  });

  final String uri;
  final String name;
  final String sizeLabel;
  final bool isVideo;
  final bool isGif;
  final VoidCallback onTap;
  final bool selected;
  final VoidCallback? onCheck;
  final VoidCallback? onMenu;

  @override
  Widget build(BuildContext context) {
    return SurfaceCard(
      padding: const EdgeInsets.all(AppSpacing.sm),
      radius: AppRadius.lg,
      onTap: onTap,
      child: Stack(
        children: [
          Column(
            children: [
              Expanded(
                child: ClipRRect(
                  borderRadius: BorderRadius.circular(AppRadius.md),
                  child: Stack(
                    fit: StackFit.expand,
                    children: [
                      LocalThumb(uri: uri, maxDim: 360, isVideo: isVideo, fit: BoxFit.cover),
                      if (isVideo)
                        const Center(child: Icon(Icons.play_circle_fill, color: Colors.white70, size: 34)),
                      if (isGif)
                        const Positioned(
                          left: 6,
                          top: 6,
                          child: PillTag(label: 'GIF', color: AppColors.accent),
                        ),
                    ],
                  ),
                ),
              ),
              const SizedBox(height: 6),
              Text(name, maxLines: 1, overflow: TextOverflow.ellipsis, style: const TextStyle(fontSize: 11.5, color: AppColors.textPrimary)),
              const SizedBox(height: 2),
              Row(
                children: [
                  Icon(isVideo ? Icons.movie : Icons.image, size: 11, color: AppColors.textMuted),
                  const SizedBox(width: 3),
                  Flexible(child: Text(sizeLabel, maxLines: 1, overflow: TextOverflow.ellipsis, style: const TextStyle(fontSize: 10, color: AppColors.textMuted))),
                ],
              ),
            ],
          ),
          if (selected)
            const Positioned(
              top: 4,
              left: 4,
              child: Container(
                padding: const EdgeInsets.all(2),
                decoration: const BoxDecoration(color: AppColors.primary, borderRadius: BorderRadius.all(Radius.circular(8))),
                child: const Icon(Icons.check, size: 13, color: Colors.white),
              ),
            ),
          if (onMenu != null)
            Positioned(
              top: -2,
              right: -2,
              child: Container(
                width: 26,
                height: 26,
                decoration: BoxDecoration(color: AppColors.cardHigh, borderRadius: const BorderRadius.all(Radius.circular(7)), border: Border.all(color: AppColors.stroke)),
                child: InkWell(
                  borderRadius: const BorderRadius.all(Radius.circular(7)),
                  onTap: onMenu,
                  child: const Icon(Icons.more_vert, size: 14, color: AppColors.textSecondary),
                ),
              ),
            ),
          if (onCheck != null && selected)
            Positioned(
              top: 0,
              left: 0,
              child: InkWell(
                onTap: onCheck,
                borderRadius: BorderRadius.circular(8),
                child: Container(
                  width: 26,
                  height: 26,
                  decoration: BoxDecoration(color: AppColors.primary, borderRadius: const BorderRadius.all(Radius.circular(8))),
                  child: const Icon(Icons.check, size: 13, color: Colors.white),
                ),
              ),
            ),
        ],
      ),
    );
  }
}

import 'package:flutter/material.dart';

import '../theme.dart';
import 'app_widgets.dart';

/// 平台入口描述：平台队可扩展此列表，无需改 UI 结构。
class PlatformEntry {
  const PlatformEntry({
    required this.id,
    required this.name,
    required this.subtitle,
    required this.icon,
    required this.accent,
    this.enabled = true,
    this.onTap,
  });

  final String id;
  final String name;
  final String subtitle;
  final IconData icon;
  final Color accent;
  final bool enabled;
  final VoidCallback? onTap;
}

/// 平台入口宫格：2 列圆角卡片，可横向扩展为多平台。
class PlatformGrid extends StatelessWidget {
  const PlatformGrid({super.key, required this.entries, this.columns = 2});
  final List<PlatformEntry> entries;
  final int columns;

  @override
  Widget build(BuildContext context) {
    return LayoutBuilder(builder: (context, constraints) {
      const gap = AppSpacing.sm;
      final w = (constraints.maxWidth - gap * (columns - 1)) / columns;
      return Wrap(
        spacing: gap,
        runSpacing: gap,
        children: entries.map((e) => SizedBox(width: w, child: PlatformCard(entry: e))).toList(),
      );
    });
  }
}

class PlatformCard extends StatelessWidget {
  const PlatformCard({super.key, required this.entry});
  final PlatformEntry entry;

  @override
  Widget build(BuildContext context) {
    final e = entry;
    return SurfaceCard(
      padding: const EdgeInsets.all(AppSpacing.md),
      onTap: e.enabled ? e.onTap : null,
      borderColor: e.enabled ? e.accent.withOpacity(0.35) : AppColors.stroke,
      child: Row(
        children: [
          Container(
            width: 40,
            height: 40,
            decoration: BoxDecoration(
              color: e.accent.withOpacity(e.enabled ? 0.18 : 0.08),
              borderRadius: BorderRadius.circular(AppRadius.md),
              border: Border.all(color: e.accent.withOpacity(e.enabled ? 0.45 : 0.2)),
            ),
            child: Icon(e.icon, size: 20, color: e.enabled ? e.accent : AppColors.textMuted),
          ),
          const SizedBox(width: AppSpacing.sm),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  e.name,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(
                    fontSize: 13,
                    fontWeight: FontWeight.w700,
                    color: e.enabled ? AppColors.textPrimary : AppColors.textMuted,
                  ),
                ),
                const SizedBox(height: 2),
                Text(
                  e.subtitle,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: const TextStyle(fontSize: 10.5, color: AppColors.textSecondary),
                ),
              ],
            ),
          ),
          if (!e.enabled)
            const PillTag(label: '即将支持', color: AppColors.textMuted)
          else
            const Icon(Icons.chevron_right, size: 18, color: AppColors.textMuted),
        ],
      ),
    );
  }
}

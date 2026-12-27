package com.zaiens.mediadl;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class DownloadedPage {
    private final MainActivity activity;
    private final SharedPreferences prefs;
    private LinearLayout listBox;
    private TextView dirLabel, countLabel;
    private Button filterAll, filterVideo, filterImage;
    private int filterMode = 0; // 0 全部, 1 视频, 2 图片/GIF
    private final List<Entry> allEntries = new ArrayList<>();

    private static class Entry {
        String name, uriStr, mime;
        long size, modified;
        boolean isVideo() {
            String n = name.toLowerCase(Locale.US);
            return (mime != null && mime.startsWith("video/")) || n.endsWith(".mp4") || n.endsWith(".ts")
                || n.endsWith(".mov") || n.endsWith(".webm");
        }
        boolean isGif() { return name.toLowerCase(Locale.US).endsWith(".gif"); }
    }

    public DownloadedPage(MainActivity activity) {
        this.activity = activity;
        this.prefs = activity.getSharedPreferences("media_dl", Activity.MODE_PRIVATE);
    }

    public View build() {
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0B0F17);
        root.setPadding(dp(16), dp(16), dp(16), dp(16));

        LinearLayout top = new LinearLayout(activity);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(activity);
        title.setText("已下载");
        title.setTextSize(24);
        title.setTextColor(0xFFE5E7EB);
        title.setTypeface(title.getTypeface(), 1);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        top.addView(title, tlp);

        Button refresh = outlineButton("刷新");
        refresh.setOnClickListener(v -> loadList());
        top.addView(refresh);
        root.addView(top);

        dirLabel = new TextView(activity);
        dirLabel.setTextSize(12);
        dirLabel.setTextColor(0xFF8B94A7);
        dirLabel.setPadding(0, dp(4), 0, dp(6));
        root.addView(dirLabel);

        LinearLayout filterBar = new LinearLayout(activity);
        filterBar.setOrientation(LinearLayout.HORIZONTAL);
        filterBar.setGravity(Gravity.CENTER_VERTICAL);
        filterBar.setPadding(0, 0, 0, dp(8));
        filterAll = makeFilterBtn("全部", 0);
        filterVideo = makeFilterBtn("视频", 1);
        filterImage = makeFilterBtn("图片/GIF", 2);
        filterBar.addView(filterAll);
        filterBar.addView(filterVideo);
        filterBar.addView(filterImage);
        countLabel = new TextView(activity);
        countLabel.setTextSize(11);
        countLabel.setTextColor(0xFF6B7280);
        countLabel.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        filterBar.addView(countLabel, clp);
        root.addView(filterBar);

        TextView tip = new TextView(activity);
        tip.setText("点击内置播放/看图 · 长按外部打开 · MP4 支持转 GIF");
        tip.setTextSize(11);
        tip.setTextColor(0xFF5A657A);
        tip.setPadding(0, 0, 0, dp(8));
        root.addView(tip);

        ScrollView sc = new ScrollView(activity);
        sc.setVerticalScrollBarEnabled(false);
        listBox = new LinearLayout(activity);
        listBox.setOrientation(LinearLayout.VERTICAL);
        sc.addView(listBox);
        root.addView(sc, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    private Button makeFilterBtn(String text, int mode) {
        Button b = outlineButton(text);
        b.setOnClickListener(v -> { filterMode = mode; styleFilters(); renderFiltered(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, dp(6), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void styleFilters() {
        styleFilterBtn(filterAll, filterMode == 0);
        styleFilterBtn(filterVideo, filterMode == 1);
        styleFilterBtn(filterImage, filterMode == 2);
    }

    private void styleFilterBtn(Button b, boolean active) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(active ? 0xFF1E3A5F : 0x00000000);
        bg.setCornerRadius(dp(10));
        bg.setStroke(dp(1), active ? 0xFF3B82F6 : 0xFF374151);
        b.setBackground(bg);
        b.setTextColor(active ? 0xFF60A5FA : 0xFF9AA3B2);
    }

    public void refresh() {
        styleFilters();
        String tree = prefs.getString("download_tree_uri", "");
        String label = prefs.getString("download_dir_label", "");
        dirLabel.setText("当前目录：" + (tree == null || tree.isEmpty()
            ? "系统「下载」(Download)"
            : (label == null || label.isEmpty() ? tree : label)));
        loadList();
    }

    private void loadList() {
        listBox.removeAllViews();
        final List<Entry> items = new ArrayList<>();
        final String tree = prefs.getString("download_tree_uri", "");

        Thread t = new Thread(() -> {
            try {
                if (tree != null && !tree.isEmpty()) {
                    queryTree(Uri.parse(tree), items);
                } else {
                    querySystemDownloads(items);
                }
            } catch (Exception e) {
                activity.runOnUiThread(() ->
                    Toast.makeText(activity, "读取目录失败: " + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
            java.util.Collections.sort(items, (a, b) -> Long.compare(b.modified, a.modified));
            activity.runOnUiThread(() -> {
                allEntries.clear();
                allEntries.addAll(items);
                renderFiltered();
            });
        });
        t.start();
    }

    private void queryTree(Uri treeUri, List<Entry> out) {
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri,
            DocumentsContract.getTreeDocumentId(treeUri));
        String[] proj = {
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        };
        try (Cursor c = activity.getContentResolver().query(childrenUri, proj, null, null, null)) {
            if (c == null) return;
            int iId = c.getColumnIndex(proj[0]);
            int iName = c.getColumnIndex(proj[1]);
            int iMime = c.getColumnIndex(proj[2]);
            int iSize = c.getColumnIndex(proj[3]);
            int iMod = c.getColumnIndex(proj[4]);
            while (c.moveToNext()) {
                String name = c.getString(iName);
                String mime = c.getString(iMime);
                if (name == null || DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) continue;
                if (!isMedia(name, mime)) continue;
                String docId = c.getString(iId);
                Entry e = new Entry();
                e.name = name;
                e.mime = mime;
                e.size = iSize >= 0 ? c.getLong(iSize) : 0;
                e.modified = iMod >= 0 ? c.getLong(iMod) : 0;
                e.uriStr = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId).toString();
                out.add(e);
            }
        }
    }

    private void querySystemDownloads(List<Entry> out) {
        if (Build.VERSION.SDK_INT >= 29) {
            String[] proj = {
                MediaStore.Downloads._ID,
                MediaStore.Downloads.DISPLAY_NAME,
                MediaStore.Downloads.MIME_TYPE,
                MediaStore.Downloads.SIZE,
                MediaStore.Downloads.DATE_MODIFIED
            };
            Uri base = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            try (Cursor c = activity.getContentResolver().query(base, proj, null, null, null)) {
                if (c == null) return;
                int iId = c.getColumnIndex(proj[0]);
                int iName = c.getColumnIndex(proj[1]);
                int iMime = c.getColumnIndex(proj[2]);
                int iSize = c.getColumnIndex(proj[3]);
                int iMod = c.getColumnIndex(proj[4]);
                while (c.moveToNext() && out.size() < 500) {
                    String name = c.getString(iName);
                    String mime = c.getString(iMime);
                    if (!isMedia(name, mime)) continue;
                    Entry e = new Entry();
                    e.name = name;
                    e.mime = mime;
                    e.size = iSize >= 0 ? c.getLong(iSize) : 0;
                    e.modified = iMod >= 0 ? c.getLong(iMod) * 1000L : 0;
                    long id = c.getLong(iId);
                    e.uriStr = Uri.withAppendedPath(base, String.valueOf(id)).toString();
                    out.add(e);
                }
            }
        } else {
            File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            File[] files = dir.listFiles();
            if (files == null) return;
            for (File f : files) {
                if (!f.isFile() || !isMedia(f.getName(), null)) continue;
                Entry e = new Entry();
                e.name = f.getName();
                e.size = f.length();
                e.modified = f.lastModified();
                e.uriStr = Uri.fromFile(f).toString();
                out.add(e);
            }
        }
    }

    private boolean isMedia(String name, String mime) {
        if (name == null) return false;
        if (mime != null && (mime.startsWith("video/") || mime.startsWith("image/"))) return true;
        String n = name.toLowerCase(Locale.US);
        return n.endsWith(".mp4") || n.endsWith(".ts") || n.endsWith(".gif")
            || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png")
            || n.endsWith(".webp") || n.endsWith(".mov") || n.endsWith(".webm");
    }

    private void renderFiltered() {
        List<Entry> shown = new ArrayList<>();
        for (Entry e : allEntries) {
            if (filterMode == 1 && !e.isVideo()) continue;
            if (filterMode == 2 && e.isVideo()) continue;
            shown.add(e);
        }
        countLabel.setText(shown.size() + " 个文件");
        render(shown);
    }

    private void render(List<Entry> items) {
        listBox.removeAllViews();
        if (items.isEmpty()) {
            TextView empty = new TextView(activity);
            empty.setText("暂无匹配的媒体文件。\n到「下载」页解析并下载后会显示在这里。");
            empty.setTextSize(14);
            empty.setTextColor(0xFF8B94A7);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(40), 0, dp(20));
            listBox.addView(empty);
            return;
        }
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        for (Entry e : items) {
            LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xFF131A26);
            bg.setCornerRadius(dp(10));
            bg.setStroke(dp(1), 0xFF1F2937);
            card.setBackground(bg);
            card.setPadding(dp(12), dp(10), dp(10), dp(10));

            String n = e.name.toLowerCase(Locale.US);
            TextView icon = new TextView(activity);
            icon.setText(e.isVideo() ? "🎬" : e.isGif() ? "✨" : "🖼️");
            icon.setTextSize(20);
            card.addView(icon);

            LinearLayout mid = new LinearLayout(activity);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.setPadding(dp(10), 0, dp(6), 0);
            TextView name = new TextView(activity);
            name.setText(e.name);
            name.setTextSize(13);
            name.setTextColor(0xFFE5E7EB);
            name.setMaxLines(2);
            mid.addView(name);

            TextView info = new TextView(activity);
            String timeStr = e.modified > 0 ? "  ·  " + sdf.format(new Date(e.modified)) : "";
            info.setText(formatSize(e.size) + timeStr);
            info.setTextSize(11);
            info.setTextColor(0xFF8B94A7);
            info.setPadding(0, dp(3), 0, 0);
            mid.addView(info);
            card.addView(mid, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            // 视频显示转 GIF 按钮
            if (e.isVideo()) {
                Button gifBtn = outlineButton("转GIF");
                gifBtn.setTextColor(0xFF60A5FA);
                gifBtn.setOnClickListener(v -> GifTasks.showModeDialog(activity, Uri.parse(e.uriStr), e.name));
                LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                glp.setMargins(0, 0, dp(6), 0);
                card.addView(gifBtn, glp);
            }

            Button play = outlineButton(e.isVideo() ? "播放" : "查看");
            play.setTextColor(0xFF4ADE80);
            play.setOnClickListener(v -> openBuiltin(e));
            card.addView(play);

            card.setOnClickListener(v -> openBuiltin(e));
            card.setOnLongClickListener(v -> { openExternal(e); return true; });

            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            clp.setMargins(0, 0, 0, dp(8));
            listBox.addView(card, clp);
        }
    }

    /** 内置播放器 / 图片缩放查看 / 本地 GIF 动图播放 */
    private void openBuiltin(Entry e) {
        Uri uri = Uri.parse(e.uriStr);
        if (e.isVideo()) {
            MediaViewer.playVideo(activity, uri, e.name, true,
                () -> GifTasks.showModeDialog(activity, uri, e.name));
        } else if (e.isGif()) {
            Thread t = new Thread(() -> {
                try {
                    File tmp = StorageHelper.copyToCache(activity, uri, ".gif");
                    activity.runOnUiThread(() -> MediaViewer.showGif(activity, tmp, e.name));
                } catch (Exception ex) {
                    activity.runOnUiThread(() -> { Toast.makeText(activity, "GIF 加载失败", Toast.LENGTH_SHORT).show(); openExternal(e); });
                }
            });
            t.start();
        } else {
            Thread t = new Thread(() -> {
                Bitmap bmp = decodeSampled(uri, 2560);
                activity.runOnUiThread(() -> {
                    if (bmp != null) MediaViewer.showImage(activity, bmp, e.name);
                    else { Toast.makeText(activity, "图片解码失败，改用系统应用", Toast.LENGTH_SHORT).show(); openExternal(e); }
                });
            });
            t.start();
        }
    }

    private Bitmap decodeSampled(Uri uri, int maxDim) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            int sample = 1;
            int w = bounds.outWidth, h = bounds.outHeight;
            while (Math.max(w / sample, h / sample) > maxDim && sample < 32) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
                return BitmapFactory.decodeStream(in, null, opts);
            }
        } catch (Exception ex) {
            return null;
        }
    }

    private void openExternal(Entry e) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            String mime = e.mime != null && !e.mime.isEmpty() ? e.mime : StorageHelper.mimeOf(e.name);
            intent.setDataAndType(Uri.parse(e.uriStr), mime);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (Exception ex) {
            Toast.makeText(activity, "没有可打开该文件的外部应用", Toast.LENGTH_SHORT).show();
        }
    }

    private String formatSize(long size) {
        if (size <= 0) return "未知大小";
        if (size < 1024) return size + " B";
        if (size < 1024 * 1024) return String.format(Locale.US, "%.1f KB", size / 1024.0);
        return String.format(Locale.US, "%.2f MB", size / (1024.0 * 1024.0));
    }

    private Button outlineButton(String text) {
        Button b = new Button(activity);
        b.setText(text);
        b.setTextSize(12);
        b.setTextColor(0xFF9AA3B2);
        b.setAllCaps(false);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x00000000);
        bg.setCornerRadius(dp(10));
        bg.setStroke(dp(1), 0xFF374151);
        b.setBackground(bg);
        b.setPadding(dp(10), 0, dp(10), 0);
        return b;
    }

    private int dp(int v) { return (int)(v * activity.getResources().getDisplayMetrics().density); }
}

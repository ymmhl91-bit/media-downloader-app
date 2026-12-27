package com.zaiens.mediadl;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.ConnectivityManager;
import android.net.ProxyInfo;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private EditText input;
    private TextView status;
    private GridLayout grid;
    private Button btnParse, btnDownload;
    private SharedPreferences prefs;
    private final ExecutorService pool = Executors.newFixedThreadPool(3);
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Map<String, Bitmap> thumbCache = new LinkedHashMap<>();
    private final Map<String, ProgressBar> progressBars = new LinkedHashMap<>();
    private final List<MediaItem> parsedItems = new ArrayList<>();
    private String lastAutoClip = "";
    private boolean parsing = false;
    private ClipboardManager cm;
    private FrameLayout pageContainer;
    private View downloadPage, downloadedView, settingsView;
    private Button tabDownload, tabDownloaded, tabSettings;
    private SettingsPage settingsPage;
    private DownloadedPage downloadedPage;

    private static class MediaItem {
        String url, type, thumb, title;
        MediaItem(String u, String t, String th, String ti) { url = u; type = t; thumb = th; title = ti; }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("media_dl", MODE_PRIVATE);
        cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);

        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(0xFF0B0F17);

        pageContainer = new FrameLayout(this);
        LinearLayout.LayoutParams pcLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        screen.addView(pageContainer, pcLp);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        root.setPadding(p, dp(20), p, dp(8));

        TextView title = new TextView(this);
        title.setTextSize(26);
        title.setTypeface(title.getTypeface(), 1);
        SpannableString ts = new SpannableString("媒体批量下载");
        ts.setSpan(new ForegroundColorSpan(0xFF3B82F6), 2, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        title.setText(ts);
        title.setPadding(0, 0, 0, dp(2));
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("支持 Twitter/X · Bluesky · 图片/GIF — 一次粘贴多个链接，自动识别拆分");
        sub.setTextSize(12);
        sub.setTextColor(0xFF8B94A7);
        sub.setPadding(0, dp(4), 0, dp(16));
        root.addView(sub);

        input = new EditText(this);
        input.setHint("每行一个链接，或直接粘贴一大段（自动识别其中所有链接）\n例如：\nhttps://x.com/xxx/status/123\nhttps://bsky.app/profile/xxx/post/abc\nhttps://example.com/pic.jpg");
        input.setHintTextColor(0xFF5A657A);
        input.setTextColor(0xFFE5E7EB);
        input.setTextSize(14);
        input.setMinLines(4);
        input.setGravity(Gravity.TOP);
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable ibg = new GradientDrawable();
        ibg.setColor(0xFF131A26);
        ibg.setCornerRadius(dp(14));
        ibg.setStroke(dp(1), 0xFF1F2937);
        input.setBackground(ibg);
        root.addView(input);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, dp(14), 0, dp(4));

        btnParse = new Button(this);
        btnParse.setText("解析链接");
        btnParse.setTextSize(15);
        btnParse.setTextColor(0xFFFFFFFF);
        btnParse.setTypeface(btnParse.getTypeface(), 1);
        btnParse.setAllCaps(false);
        GradientDrawable bgb = new GradientDrawable();
        bgb.setColor(0xFF3B82F6);
        bgb.setCornerRadius(dp(14));
        btnParse.setBackground(bgb);
        btnParse.setPadding(dp(18), dp(10), dp(18), dp(10));
        btnParse.setOnClickListener(v -> startParse(false));
        bar.addView(btnParse);

        btnDownload = new Button(this);
        btnDownload.setText("下载");
        btnDownload.setTextSize(15);
        btnDownload.setTextColor(0xFFFFFFFF);
        btnDownload.setTypeface(btnDownload.getTypeface(), 1);
        btnDownload.setAllCaps(false);
        GradientDrawable dbg = new GradientDrawable();
        dbg.setColor(0xFF16A34A);
        dbg.setCornerRadius(dp(14));
        btnDownload.setBackground(dbg);
        btnDownload.setPadding(dp(18), dp(10), dp(18), dp(10));
        btnDownload.setEnabled(false);
        btnDownload.setOnClickListener(v -> startDownload());
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.setMargins(dp(8), 0, 0, 0);
        bar.addView(btnDownload, dlp);
        root.addView(bar);

        TextView hint = new TextView(this);
        hint.setText("支持换行 / 空格 / 逗号分隔，自动去重");
        hint.setTextSize(11);
        hint.setTextColor(0xFF5A657A);
        hint.setPadding(dp(2), 0, 0, dp(12));
        root.addView(hint);

        status = new TextView(this);
        status.setTextSize(13);
        status.setTextColor(0xFF8B94A7);
        status.setPadding(dp(2), dp(4), 0, dp(10));
        root.addView(status);

        ScrollView sc = new ScrollView(this);
        sc.setVerticalScrollBarEnabled(false);
        grid = new GridLayout(this);
        grid.setColumnCount(2);
        grid.setUseDefaultMargins(true);
        grid.setPadding(0, dp(2), 0, dp(6));
        sc.addView(grid);
        root.addView(sc, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        downloadPage = root;
        pageContainer.addView(downloadPage);

        downloadedPage = new DownloadedPage(this);
        downloadedView = downloadedPage.build();
        pageContainer.addView(downloadedView);

        settingsPage = new SettingsPage(this);
        settingsView = settingsPage.build();
        pageContainer.addView(settingsView);

        screen.addView(buildBottomBar());
        setContentView(screen);
        switchTab(0);
    }

    private LinearLayout buildBottomBar() {
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(0xFF111722);
        nav.setPadding(dp(8), dp(6), dp(8), dp(6));
        nav.setElevation(dp(8));

        tabDownload = makeTab("⬇️\n下载", v -> switchTab(0));
        tabDownloaded = makeTab("📁\n已下载", v -> switchTab(1));
        tabSettings = makeTab("⚙️\n设置", v -> switchTab(2));
        nav.addView(tabDownload);
        nav.addView(tabDownloaded);
        nav.addView(tabSettings);
        return nav;
    }

    private Button makeTab(String label, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(12);
        b.setAllCaps(false);
        b.setPadding(0, dp(4), 0, dp(4));
        b.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(4), 0, dp(4), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void switchTab(int index) {
        if (downloadPage != null) downloadPage.setVisibility(index == 0 ? View.VISIBLE : View.GONE);
        if (downloadedView != null) {
            downloadedView.setVisibility(index == 1 ? View.VISIBLE : View.GONE);
            if (index == 1) downloadedPage.refresh();
        }
        if (settingsView != null) {
            settingsView.setVisibility(index == 2 ? View.VISIBLE : View.GONE);
            if (index == 2) settingsPage.refresh();
        }
        styleTab(tabDownload, index == 0);
        styleTab(tabDownloaded, index == 1);
        styleTab(tabSettings, index == 2);
    }

    private void styleTab(Button b, boolean active) {
        if (b == null) return;
        b.setTextColor(active ? 0xFF60A5FA : 0xFF8B94A7);
        b.setTypeface(b.getTypeface(), active ? 1 : 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(active ? 0xFF1E293B : 0x00000000);
        bg.setCornerRadius(dp(10));
        b.setBackground(bg);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (settingsPage != null) settingsPage.handleActivityResult(requestCode, resultCode, data);
    }

    private final ClipboardManager.OnPrimaryClipChangedListener clipListener = new ClipboardManager.OnPrimaryClipChangedListener() {
        @Override
        public void onPrimaryClipChanged() {
            if (prefs != null && prefs.getBoolean("auto_clipboard", false)) {
                ui.postDelayed(() -> checkClipboardAndParse(), 300);
            }
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        if (cm != null) {
            try { cm.addPrimaryClipChangedListener(clipListener); } catch (Exception ignored) { }
        }
        if (prefs != null && prefs.getBoolean("auto_clipboard", false)) {
            checkClipboardAndParse();
        }
        if (downloadedView != null && downloadedView.getVisibility() == View.VISIBLE) {
            downloadedPage.refresh();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (cm != null) {
            try { cm.removePrimaryClipChangedListener(clipListener); } catch (Exception ignored) { }
        }
    }

    private void checkClipboardAndParse() {
        if (prefs == null || !prefs.getBoolean("auto_clipboard", false)) return;
        if (parsing || cm == null) return;
        String text = "";
        try {
            android.content.ClipData clip = cm.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0) {
                CharSequence cs = clip.getItemAt(0).getText();
                if (cs != null) text = cs.toString();
            }
        } catch (Exception ignored) { return; }
        if (!splitUrls(text).isEmpty() && !text.equals(lastAutoClip)) {
            lastAutoClip = text;
            input.setText(text);
            input.setSelection(input.getText().length());
            startParse(true);
        }
    }

    private int dp(int v) { return (int)(v * getResources().getDisplayMetrics().density); }

    private void log(String s, int color) { ui.post(() -> { status.setText(s); status.setTextColor(color); }); }

    private void log(String s) { log(s, 0xFF8B94A7); }

    private List<String> splitUrls(String raw) {
        List<String> urls = new ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("https?://").matcher(raw);
        List<String> segs = new ArrayList<>();
        int last = -1;
        while (m.find()) {
            if (last >= 0) {
                String seg = raw.substring(last, m.start());
                seg = cleanUrl(seg);
                if (!seg.isEmpty()) segs.add(seg);
            }
            last = m.start();
        }
        if (last >= 0) {
            String seg = cleanUrl(raw.substring(last));
            if (!seg.isEmpty()) segs.add(seg);
        }
        Set<String> seen = new HashSet<>();
        for (String s : segs) if (seen.add(s)) urls.add(s);
        return urls;
    }

    private String cleanUrl(String seg) {
        int end = seg.length();
        while (end > 0) {
            char c = seg.charAt(end - 1);
            if (isUrlChar(c)) break;
            end--;
        }
        return seg.substring(0, end);
    }

    private boolean isUrlChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
            || "-._~:/?#[]@!$&'()*+,;=%".indexOf(c) >= 0;
    }

    private void startParse(boolean auto) {
        if (parsing) return;
        List<String> urls = splitUrls(input.getText().toString());
        if (urls.isEmpty()) {
            if (!auto) log("请输入链接", 0xFFF87171);
            return;
        }
        parsing = true;
        grid.removeAllViews();
        progressBars.clear();
        parsedItems.clear();
        btnParse.setEnabled(false);
        btnDownload.setEnabled(false);
        log(auto ? "剪切板检测到 " + urls.size() + " 个链接，自动解析中..." : "已识别 " + urls.size() + " 个链接，解析中...");
        pool.execute(() -> {
            List<MediaItem> all = new ArrayList<>();
            List<String> errors = new ArrayList<>();
            for (int i = 0; i < urls.size(); i++) {
                log("解析链接 " + (i + 1) + "/" + urls.size() + " → " + urls.get(i));
                try {
                    List<MediaItem> r = parse(urls.get(i));
                    if (!r.isEmpty()) all.addAll(r);
                    else errors.add(urls.get(i) + " 未解析到媒体");
                } catch (Exception e) {
                    errors.add(urls.get(i) + " " + e.getMessage());
                }
            }
            final List<MediaItem> result = new ArrayList<>(all);
            final String errMsg = String.join("\n", errors);
            final int okCount = urls.size() - errors.size();
            ui.post(() -> {
                parsing = false;
                btnParse.setEnabled(true);
                for (int i = 0; i < result.size(); i++) {
                    parsedItems.add(result.get(i));
                    addCard(result.get(i), i);
                }
                if (result.isEmpty()) {
                    btnDownload.setEnabled(false);
                    log("❌ 未解析到媒体：\n" + errMsg, 0xFFF87171);
                } else {
                    btnDownload.setEnabled(true);
                    log("✅ 解析到 " + result.size() + " 个媒体（来自 " + okCount + " 个链接），点击「下载」开始保存"
                        + (errors.isEmpty() ? "" : "（另有 " + errors.size() + " 个链接解析失败）"), 0xFF4ADE80);
                }
            });
        });
    }

    private void startDownload() {
        if (parsedItems.isEmpty()) {
            log("请先点击「解析链接」解析媒体", 0xFFF87171);
            return;
        }
        final List<MediaItem> flist = new ArrayList<>(parsedItems);
        btnDownload.setEnabled(false);
        btnParse.setEnabled(false);
        log("排队下载 " + flist.size() + " 个媒体...");
        final int[] counter = {0};
        final Object lock = new Object();
        for (int i = 0; i < flist.size(); i++) {
            final MediaItem it = flist.get(i);
            final int id = i;
            final String fn = nameOf(it);
            pool.execute(() -> {
                final ProgressBar pb = progressBars.get("dl_" + id);
                boolean ok = false;
                try {
                    if (it.url.contains("playlist.m3u8")) {
                        downloadHlsToFile(it.url, fn, pct -> ui.post(() -> {
                            if (pb != null) pb.setProgress(pct);
                        }));
                    } else {
                        downloadToFile(it.url, fn, pct -> ui.post(() -> {
                            if (pb != null) pb.setProgress(pct);
                        }));
                    }
                    ok = true;
                    if (pb != null) ui.post(() -> pb.setProgress(100));
                } catch (Exception e) {
                    log("下载失败: " + it.url + " " + e.getMessage(), 0xFFF87171);
                }
                boolean allDone;
                synchronized (lock) {
                    counter[0]++;
                    allDone = (counter[0] == flist.size());
                }
                if (allDone) {
                    final boolean fok = ok;
                    ui.post(() -> {
                        btnParse.setEnabled(true);
                        btnDownload.setEnabled(true);
                        log("✅ 下载完成，已保存到：" + downloadDirLabel()
                            + (fok ? "" : "（部分文件失败，请查看日志）"), 0xFF4ADE80);
                    });
                }
            });
        }
    }

    private String downloadDirLabel() {
        String tree = prefs.getString("download_tree_uri", "");
        if (tree == null || tree.isEmpty()) return "系统「下载」目录 (Download)";
        String label = prefs.getString("download_dir_label", "");
        return label.isEmpty() ? tree : label;
    }
    private void addCard(MediaItem it, int id) {
        FrameLayout wrap = new FrameLayout(this);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF131A26);
        bg.setCornerRadius(dp(10));
        bg.setStroke(dp(1), 0xFF1F2937);
        card.setBackground(bg);

        FrameLayout thumb = new FrameLayout(this);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackgroundColor(0xFF000000);
        GradientDrawable tg = new GradientDrawable();
        tg.setColor(0xFF000000);
        float[] rad = new float[]{dp(10), dp(10), dp(10), dp(10), 0, 0, 0, 0};
        tg.setCornerRadii(rad);
        iv.setBackground(tg);
        iv.setLayoutParams(new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(110)));
        thumb.addView(iv);
        if (it.thumb != null && !it.thumb.isEmpty()) {
            loadThumb(it, iv);
        } else {
            TextView empty = new TextView(this);
            empty.setText(it.type.equals("video") ? "🎬 视频" : it.type.equals("gif") ? "动图加载中…" : "🖼️ 图片");
            empty.setTextSize(13);
            empty.setGravity(Gravity.CENTER);
            empty.setTextColor(0xFF8B94A7);
            empty.setLayoutParams(new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(110)));
            thumb.addView(empty);
        }
        TextView badge = new TextView(this);
        badge.setText(it.type.equals("video") ? "🎬 视频" : it.type.equals("gif") ? "✨ 动图" : "🖼️ 图片");
        badge.setTextSize(10);
        badge.setTypeface(badge.getTypeface(), 1);
        badge.setTextColor(it.type.equals("video") ? 0xFFFFB74D : 0xFF7EC7FF);
        GradientDrawable bd = new GradientDrawable();
        bd.setColor(0xCC0B0F17);
        bd.setCornerRadius(dp(999));
        bd.setStroke(dp(1), it.type.equals("video") ? 0xFFF59E0B : 0xFF3B82F6);
        badge.setBackground(bd);
        badge.setPadding(dp(8), dp(2), dp(8), dp(2));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.TOP | Gravity.RIGHT;
        blp.setMargins(0, dp(6), dp(6), 0);
        thumb.addView(badge, blp);
        card.addView(thumb);

        TextView meta = new TextView(this);
        meta.setText(it.title == null || it.title.isEmpty() ? "未命名媒体" : it.title);
        meta.setTextSize(12);
        meta.setTextColor(0xFFD5DCE8);
        meta.setMaxLines(2);
        meta.setPadding(dp(10), dp(8), dp(10), dp(2));
        card.addView(meta);

        ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setProgress(0);
        pb.setPadding(dp(10), 0, dp(10), 0);
        try {
            android.content.res.ColorStateList tint = android.content.res.ColorStateList.valueOf(0xFF3B82F6);
            pb.setProgressTintList(tint);
            pb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF1F2937));
        } catch (Exception e) { }
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(6));
        plp.setMargins(dp(10), dp(4), dp(10), dp(6));
        card.addView(pb, plp);
        progressBars.put("dl_" + id, pb);

        wrap.addView(card);
        grid.addView(wrap);
    }

    private void loadThumb(MediaItem it, ImageView iv) {
        Bitmap hit = thumbCache.get(it.url);
        if (hit != null) { iv.setImageBitmap(hit); return; }
        pool.execute(() -> {
            try {
                byte[] b = httpGetBytes(it.thumb);
                final Bitmap bm = BitmapFactory.decodeByteArray(b, 0, b.length);
                if (bm != null) {
                    thumbCache.put(it.url, bm);
                    ui.post(() -> iv.setImageBitmap(bm));
                }
            } catch (Exception e) { /* 缩略图失败忽略 */ }
        });
    }

    private String nameOf(MediaItem it) {
        String base = it.url.split("\\?")[0];
        int i = base.lastIndexOf('/');
        String fn = i >= 0 ? base.substring(i + 1) : "media";
        if (it.url.contains("playlist.m3u8")) fn += ".ts";
        else if (it.type.equals("gif") && base.endsWith(".mp4")) { /* 已是 mp4 */ }
        else if (!fn.contains(".")) fn += (it.type.equals("video") ? ".mp4" : ".jpg");
        return System.currentTimeMillis() % 10000 + "_" + fn;
    }

    private List<MediaItem> parse(String url) throws Exception {
        List<MediaItem> out = new ArrayList<>();
        if (url.matches(".*(?:twitter\\.com|x\\.com)/.*/status/\\d+.*")) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?:twitter\\.com|x\\.com)/([^/]+)/status/(\\d+)").matcher(url);
            if (m.find()) {
                String user = m.group(1), statusId = m.group(2);
                String[][] apis = {
                    {"https://api.fxtwitter.com/" + user + "/status/" + statusId, "fxtwitter"},
                    {"https://api.fxtwitter.com/i/status/" + statusId, "fxtwitter-i"},
                    {"https://api.vxtwitter.com/" + user + "/status/" + statusId, "vxtwitter"}
                };
                Exception lastErr = null;
                JSONObject t = null;
                for (String[] api : apis) {
                    for (int attempt = 0; attempt < 2 && t == null; attempt++) {
                        try {
                            JSONObject d = new JSONObject(new String(httpGetBytes(api[0]), "UTF-8"));
                            t = d.optJSONObject("tweet");
                            if (t != null) break;
                        } catch (Exception e) {
                            lastErr = e;
                        }
                    }
                    if (t != null) break;
                }
                if (t == null) {
                    throw new Exception("解析接口连接失败（请确认代理已开启或切换代理）"
                        + (lastErr != null ? ": " + lastErr.getMessage() : ""));
                }
                {
                    String title = t.optString("text", "");
                    JSONObject media = t.optJSONObject("media");
                    if (media != null) addMedia(out, media.optJSONArray("all"), title);
                    JSONObject q = t.optJSONObject("quote");
                    if (q != null) {
                        JSONObject qm = q.optJSONObject("media");
                        if (qm != null) addMedia(out, qm.optJSONArray("all"), title);
                    }
                }
            }
        } else if (url.contains("bsky.app") || url.contains("bsky.social")) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("/profile/([^/]+)/post/(\\w+)").matcher(url);
            if (m.find()) {
                String handle = m.group(1), rkey = m.group(2);
                String rj = new String(httpGetBytes(
                    "https://public.api.bsky.app/xrpc/com.atproto.identity.resolveHandle?handle=" + handle), "UTF-8");
                String did = new JSONObject(rj).optString("did");
                String uri = "at://" + did + "/app.bsky.feed.post/" + rkey;
                String pj = new String(httpGetBytes(
                    "https://public.api.bsky.app/xrpc/app.bsky.feed.getPosts?uris=" + URLEncoder.encode(uri, "UTF-8")), "UTF-8");
                JSONArray posts = new JSONObject(pj).optJSONArray("posts");
                if (posts != null && posts.length() > 0) {
                    JSONObject post = posts.getJSONObject(0);
                    JSONObject rec = post.optJSONObject("record");
                    String title = rec != null ? rec.optString("text", "") : "";
                    JSONObject emb = rec != null ? rec.optJSONObject("embed") : null;
                    if (emb != null) {
                        String et = emb.optString("$type");
                        if (et.equals("app.bsky.embed.images")) {
                            JSONArray imgs = emb.optJSONArray("images");
                            for (int i = 0; i < imgs.length(); i++) {
                                JSONObject blob = imgs.getJSONObject(i).optJSONObject("image");
                                String cid = blob.optJSONObject("ref").optString("$link");
                                String ext = blob.optString("mimeType", "image/jpeg").replace("image/", "");
                                String u = "https://cdn.bsky.app/img/feed_fullsize/plain/" + did + "/" + cid + "@" + ext;
                                out.add(new MediaItem(u, "image", u, title));
                            }
                        } else if (et.equals("app.bsky.embed.video")) {
                            JSONObject blob = emb.optJSONObject("video");
                            String cid = blob.optJSONObject("ref").optString("$link");
                            String enc = URLEncoder.encode(did, "UTF-8");
                            String u = "https://video.bsky.app/watch/" + enc + "/" + cid + "/playlist.m3u8";
                            String th = "https://video.bsky.app/watch/" + enc + "/" + cid + "/thumbnail.jpg";
                            out.add(new MediaItem(u, "video", th, title));
                        }
                    }
                }
            }
        } else if (url.matches(".*\\.(gif|jpe?g|png|webp)(\\?.*)?$")) {
            out.add(new MediaItem(url, url.split("\\?")[0].endsWith(".gif") ? "gif" : "image", url, url));
        }
        return out;
    }

    private void addMedia(List<MediaItem> out, JSONArray all, String title) {
        if (all == null) return;
        for (int i = 0; i < all.length(); i++) {
            JSONObject m = all.optJSONObject(i);
            String u = m.optString("url", "");
            if (u.isEmpty()) u = m.optString("media_url_https", "");
            if (u.isEmpty()) continue;
            u = u.replace("name=small", "name=large").replace("name=medium", "name=large").replace("name=orig", "name=large");
            String type = m.optString("type", "photo");
            if (type.equals("video")) type = "video";
            else if (type.equals("gif")) type = "gif";
            else type = "image";
            String thumb = m.optString("thumbnail_url", "");
            if (thumb.isEmpty() && type.equals("image")) thumb = u;
            out.add(new MediaItem(u, type, thumb, title));
        }
    }

    private HttpURLConnection openConnection(String urlStr) throws Exception {
        HttpURLConnection c;
        Proxy p = getProxy();
        if (p != null) {
            c = (HttpURLConnection) new URL(urlStr).openConnection(p);
        } else {
            c = (HttpURLConnection) new URL(urlStr).openConnection();
        }
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36");
        c.setRequestProperty("Accept", "*/*");
        c.setRequestProperty("Connection", "close");
        c.setConnectTimeout(15000);
        c.setInstanceFollowRedirects(true);
        return c;
    }

    private byte[] httpGetBytes(String urlStr) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            HttpURLConnection c = null;
            try {
                c = openConnection(urlStr);
                c.setReadTimeout(60000);
                int code = c.getResponseCode();
                if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
                InputStream in = c.getInputStream();
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                in.close();
                return bo.toByteArray();
            } catch (Exception e) {
                last = e;
            } finally {
                if (c != null) c.disconnect();
            }
        }
        throw last;
    }

    private String httpGetString(String urlStr) throws Exception {
        return new String(httpGetBytes(urlStr), "UTF-8");
    }

    private interface ProgressCb {
        void onProgress(int pct);
    }

    private void downloadToFile(String urlStr, String name, ProgressCb cb) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            HttpURLConnection c = null;
            OutputStream os = null;
            try {
                c = openConnection(urlStr);
                c.setReadTimeout(180000);
                int code = c.getResponseCode();
                if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
                int total = c.getContentLength();
                os = openDownloadStream(name);
                InputStream in = c.getInputStream();
                byte[] buf = new byte[65536];
                int n;
                long read = 0;
                while ((n = in.read(buf)) > 0) {
                    os.write(buf, 0, n);
                    read += n;
                    if (cb != null && total > 0) {
                        cb.onProgress((int) Math.min(100, read * 100 / total));
                    }
                }
                in.close();
                os.close();
                return;
            } catch (Exception e) {
                last = e;
                if (os != null) try { os.close(); } catch (Exception ignored) { }
            } finally {
                if (c != null) c.disconnect();
            }
        }
        throw last;
    }

    private void downloadHlsToFile(String masterUrl, String name, ProgressCb cb) throws Exception {
        String master = httpGetString(masterUrl);
        List<String[]> variants = new ArrayList<>();
        String[] lines = master.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i].trim();
            if (l.startsWith("#EXT-X-STREAM-INF")) {
                if (i + 1 < lines.length) {
                    long bw = 0;
                    long res = 0;
                    java.util.regex.Matcher bm = java.util.regex.Pattern.compile("BANDWIDTH=(\\d+)").matcher(l);
                    if (bm.find()) bw = Long.parseLong(bm.group(1));
                    java.util.regex.Matcher rm = java.util.regex.Pattern.compile("RESOLUTION=(\\d+)x(\\d+)").matcher(l);
                    if (rm.find()) res = Long.parseLong(rm.group(1)) * Long.parseLong(rm.group(2));
                    variants.add(new String[]{lines[i + 1].trim(), String.valueOf(bw), String.valueOf(res)});
                }
            }
        }
        String variantUrl = null;
        if (!variants.isEmpty()) {
            long best = -1;
            for (String[] v : variants) {
                long score = Long.parseLong(v[2]);   // 优先按分辨率选
                if (score <= 0) score = Long.parseLong(v[1]);  // 无分辨率则按码率
                if (score > best) { best = score; variantUrl = v[0]; }
            }
        } else {
            variantUrl = masterUrl;
        }
        if (variantUrl == null) throw new Exception("HLS: 无可用清晰度");
        if (!variantUrl.startsWith("http")) {
            int slash = masterUrl.lastIndexOf('/');
            variantUrl = masterUrl.substring(0, slash + 1) + variantUrl;
        }
        String vplay = httpGetString(variantUrl);
        int q = variantUrl.indexOf('?');
        String base = variantUrl.substring(0, (q > 0 ? q : variantUrl.length()));
        base = base.substring(0, base.lastIndexOf('/') + 1);
        List<String> segs = new ArrayList<>();
        for (String l : vplay.split("\n")) {
            String s = l.trim();
            if (s.isEmpty() || s.startsWith("#")) continue;
            if (s.contains("session_id=")) {
                s = s.replaceAll("&?session_id=[^&]*", "");
            }
            if (!s.isEmpty()) segs.add(s);
        }
        if (segs.isEmpty()) throw new Exception("HLS: 视频流中没有分片");
        OutputStream os = openDownloadStream(name);
        try {
            for (int si = 0; si < segs.size(); si++) {
                String seg = segs.get(si);
                String segUrl = seg.startsWith("http") ? seg : base + seg;
                HttpURLConnection c;
                Proxy p = getProxy();
                if (p != null) {
                    c = (HttpURLConnection) new URL(segUrl).openConnection(p);
                } else {
                    c = (HttpURLConnection) new URL(segUrl).openConnection();
                }
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Android)");
                c.setConnectTimeout(15000);
                c.setReadTimeout(180000);
                c.setInstanceFollowRedirects(true);
                InputStream in = c.getInputStream();
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                in.close();
                if (cb != null) {
                    cb.onProgress((int) ((si + 1L) * 100 / segs.size()));
                }
            }
        } finally {
            os.close();
        }
    }

    private Proxy getProxy() {
        String cfg = prefs != null ? prefs.getString("proxy_url", "") : "";
        if (cfg != null && !cfg.trim().isEmpty()) {
            try {
                String s = cfg.trim();
                if (!s.contains("://")) s = "http://" + s;
                URI u = URI.create(s);
                String host = u.getHost();
                int port = u.getPort();
                if (host != null && port > 0) {
                    String scheme = (u.getScheme() == null ? "" : u.getScheme()).toLowerCase();
                    if (scheme.startsWith("socks")) {
                        return new Proxy(Proxy.Type.SOCKS, new InetSocketAddress(host, port));
                    }
                    return new Proxy(Proxy.Type.HTTP, new InetSocketAddress(host, port));
                }
            } catch (Exception e) { }
        }
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null && Build.VERSION.SDK_INT >= 23) {
                ProxyInfo pi = cm.getDefaultProxy();
                if (pi != null && pi.getHost() != null) {
                    return new Proxy(Proxy.Type.HTTP, new InetSocketAddress(pi.getHost(), pi.getPort()));
                }
            }
        } catch (Exception e) { }
        try {
            String host = System.getProperty("http.proxyHost");
            String port = System.getProperty("http.proxyPort");
            if (host != null && !host.isEmpty() && port != null && !port.isEmpty()) {
                return new Proxy(Proxy.Type.HTTP, new InetSocketAddress(host, Integer.parseInt(port)));
            }
        } catch (Exception e) { }
        return null;
    }

    private OutputStream openDownloadStream(String name) throws Exception {
        String tree = prefs.getString("download_tree_uri", "");
        if (tree != null && !tree.isEmpty()) {
            try {
                Uri treeUri = Uri.parse(tree);
                Uri dirUri = DocumentsContract.buildDocumentUriUsingTree(treeUri,
                    DocumentsContract.getTreeDocumentId(treeUri));
                String mime = mimeOf(name);
                Uri created = DocumentsContract.createDocument(getContentResolver(), dirUri, mime, name);
                if (created != null) {
                    OutputStream os = getContentResolver().openOutputStream(created);
                    if (os != null) return os;
                }
                throw new Exception("无法写入所选目录");
            } catch (Exception e) {
                log("自定义目录写入失败，改存默认下载目录: " + e.getMessage(), 0xFFF87171);
            }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
            cv.put(MediaStore.Downloads.MIME_TYPE, mimeOf(name));
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri != null) {
                return getContentResolver().openOutputStream(uri);
            }
            throw new Exception("无法创建下载文件");
        } else {
            if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
            }
            File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            File f = new File(dir, name);
            return new FileOutputStream(f);
        }
    }

    private String mimeOf(String name) {
        if (name.endsWith(".ts")) return "video/mp2t";
        if (name.endsWith(".mp4")) return "video/mp4";
        if (name.endsWith(".gif")) return "image/gif";
        if (name.endsWith(".png")) return "image/png";
        if (name.endsWith(".webp")) return "image/webp";
        return "image/jpeg";
    }
}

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
    private TextView selectionLabel, urlCountLabel;
    private LinearLayout selectionBar;
    private Button selAllBtn;
    private final Set<Integer> selectedIds = new HashSet<>();
    private boolean selectionMode = false;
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
        FrameLayout inputWrap = new FrameLayout(this);
        input.setPadding(dp(14), dp(12), dp(96), dp(46));
        input.setBackground(ibg);
        inputWrap.addView(input, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout quickBar = new LinearLayout(this);
        quickBar.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable qbg = new GradientDrawable();
        qbg.setColor(0xFF1B2433);
        qbg.setCornerRadius(dp(10));
        quickBar.setBackground(qbg);
        quickBar.setPadding(dp(2), 0, dp(2), 0);

        Button btnPaste = new Button(this);
        btnPaste.setText("📋 粘贴");
        btnPaste.setTextSize(12);
        btnPaste.setTextColor(0xFF93C5FD);
        btnPaste.setAllCaps(false);
        btnPaste.setBackgroundColor(0x00000000);
        btnPaste.setPadding(dp(8), 0, dp(8), 0);
        btnPaste.setOnClickListener(v -> pasteFromClipboard());
        quickBar.addView(btnPaste);

        Button btnClear = new Button(this);
        btnClear.setText("🗑 全删");
        btnClear.setTextSize(12);
        btnClear.setTextColor(0xFFFCA5A5);
        btnClear.setAllCaps(false);
        btnClear.setBackgroundColor(0x00000000);
        btnClear.setPadding(dp(8), 0, dp(8), 0);
        btnClear.setOnClickListener(v -> clearInputAndClipboard());
        quickBar.addView(btnClear);

        FrameLayout.LayoutParams qlp = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.RIGHT);
        qlp.setMargins(0, 0, dp(8), dp(8));
        inputWrap.addView(quickBar, qlp);
        root.addView(inputWrap);

        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                if (urlCountLabel != null) {
                    urlCountLabel.setText("支持换行 / 空格 / 逗号分隔，自动去重 · 已识别 " + splitUrls(s.toString()).size() + " 个链接");
                }
            }
        });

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
        btnDownload.setOnClickListener(v -> {
            if (selectionMode) startDownloadSelected();
            else startDownload();
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.setMargins(dp(8), 0, 0, 0);
        bar.addView(btnDownload, dlp);
        root.addView(bar);

        urlCountLabel = new TextView(this);
        urlCountLabel.setText("支持换行 / 空格 / 逗号分隔，自动去重 · 已识别 0 个链接");
        urlCountLabel.setTextSize(11);
        urlCountLabel.setTextColor(0xFF5A657A);
        urlCountLabel.setPadding(dp(2), 0, 0, dp(10));
        root.addView(urlCountLabel);

        // 多选操作栏（进入多选后显示）
        selectionBar = new LinearLayout(this);
        selectionBar.setOrientation(LinearLayout.VERTICAL);
        selectionBar.setBackgroundColor(0xFF131C2B);
        selectionBar.setPadding(dp(8), dp(6), dp(8), dp(8));
        selectionBar.setVisibility(View.GONE);

        selectionLabel = new TextView(this);
        selectionLabel.setTextColor(0xFF60A5FA);
        selectionLabel.setTextSize(12);
        selectionLabel.setPadding(dp(4), 0, 0, dp(4));
        selectionBar.addView(selectionLabel);

        LinearLayout selBtns = new LinearLayout(this);
        selBtns.setOrientation(LinearLayout.HORIZONTAL);
        selBtns.setGravity(Gravity.CENTER_VERTICAL);

        selAllBtn = smallActionBtn("全选", 0xFF60A5FA);
        selAllBtn.setOnClickListener(v -> {
            if (selectedIds.size() == parsedItems.size()) selectedIds.clear();
            else for (int i = 0; i < parsedItems.size(); i++) selectedIds.add(i);
            rebuildSelectionCards();
            updateSelectionUi();
        });
        selBtns.addView(selAllBtn);

        Button btnInvert = smallActionBtn("反选", 0xFF60A5FA);
        btnInvert.setOnClickListener(v -> {
            Set<Integer> next = new HashSet<>();
            for (int i = 0; i < parsedItems.size(); i++) if (!selectedIds.contains(i)) next.add(i);
            selectedIds.clear();
            selectedIds.addAll(next);
            rebuildSelectionCards();
            updateSelectionUi();
        });
        selBtns.addView(btnInvert);

        Button btnCopySel = smallActionBtn("复制链接", 0xFF4ADE80);
        btnCopySel.setOnClickListener(v -> copySelectedUrls());
        selBtns.addView(btnCopySel);

        Button btnRemoveSel = smallActionBtn("移除", 0xFFF87171);
        btnRemoveSel.setOnClickListener(v -> removeSelected());
        selBtns.addView(btnRemoveSel);

        Button btnDoneSel = smallActionBtn("完成", 0xFFE5E7EB);
        btnDoneSel.setOnClickListener(v -> exitSelectionMode());
        selBtns.addView(btnDoneSel);

        selectionBar.addView(selBtns);
        root.addView(selectionBar);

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
    public void onBackPressed() {
        if (selectionMode) {
            exitSelectionMode();
            return;
        }
        if (downloadedView != null && downloadedView.getVisibility() == View.VISIBLE) {
            switchTab(0);
            return;
        }
        if (settingsView != null && settingsView.getVisibility() == View.VISIBLE) {
            switchTab(0);
            return;
        }
        super.onBackPressed();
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
        selectedIds.clear();
        selectionMode = false;
        if (selectionBar != null) selectionBar.setVisibility(View.GONE);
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
        if (selectionMode) { startDownloadSelected(); return; }
        startDownloadList(new ArrayList<>(parsedItems));
    }

    private void startDownloadSelected() {
        if (selectedIds.isEmpty()) {
            Toast.makeText(this, "请先勾选要下载的媒体", Toast.LENGTH_SHORT).show();
            return;
        }
        List<MediaItem> list = new ArrayList<>();
        for (int i = 0; i < parsedItems.size(); i++) {
            if (selectedIds.contains(i)) list.add(parsedItems.get(i));
        }
        startDownloadList(list);
    }

    private void startDownloadList(final List<MediaItem> flist) {
        if (flist.isEmpty()) {
            log("请先点击「解析链接」解析媒体", 0xFFF87171);
            return;
        }
        btnDownload.setEnabled(false);
        btnParse.setEnabled(false);
        log("排队下载 " + flist.size() + " 个媒体...");
        final int[] counter = {0};
        final boolean[] anyOk = {false};
        final Object lock = new Object();
        for (int i = 0; i < flist.size(); i++) {
            final MediaItem it = flist.get(i);
            // 用原列表中的真实索引定位进度条
            int origIdx = parsedItems.indexOf(it);
            final int id = origIdx >= 0 ? origIdx : i;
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
                    if (ok) anyOk[0] = true;
                    counter[0]++;
                    allDone = (counter[0] == flist.size());
                }
                if (allDone) {
                    ui.post(() -> {
                        btnParse.setEnabled(true);
                        updateSelectionUi();
                        log("✅ 下载完成，已保存到：" + downloadDirLabel()
                            + (anyOk[0] ? "" : "（部分文件失败，请查看日志）"), 0xFF4ADE80);
                        if (downloadedPage != null && downloadedView != null && downloadedView.getVisibility() == View.VISIBLE) {
                            downloadedPage.refresh();
                        }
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
    private void rebuildSelectionCards() {
        grid.removeAllViews();
        progressBars.clear();
        for (int i = 0; i < parsedItems.size(); i++) addCard(parsedItems.get(i), i);
    }

    private void addCard(MediaItem it, int id) {
        FrameLayout wrap = new FrameLayout(this);
        GridLayout.LayoutParams wlp = new GridLayout.LayoutParams();
        wlp.width = 0;
        wlp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
        wlp.setMargins(dp(4), dp(4), dp(4), dp(4));
        wrap.setLayoutParams(wlp);

        boolean selected = selectedIds.contains(id);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(selected ? 0xFF152238 : 0xFF131A26);
        bg.setCornerRadius(dp(10));
        bg.setStroke(selected ? dp(2) : dp(1), selected ? 0xFF3B82F6 : 0xFF1F2937);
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

        // 左上角勾选框（非多选模式下隐藏，长按或双击激活）
        TextView check = new TextView(this);
        check.setText(selected ? "✔" : "○");
        check.setTextSize(15);
        check.setTextColor(selected ? 0xFFFFFFFF : 0xFFE5E7EB);
        GradientDrawable ckBg = new GradientDrawable();
        ckBg.setShape(GradientDrawable.OVAL);
        ckBg.setColor(selected ? 0xFF3B82F6 : 0xAA0B0F17);
        ckBg.setStroke(dp(1), selected ? 0xFF3B82F6 : 0xFFCBD5E1);
        check.setBackground(ckBg);
        check.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams cklp = new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.TOP | Gravity.LEFT);
        cklp.setMargins(dp(6), dp(6), 0, 0);
        check.setVisibility(selectionMode || selected ? View.VISIBLE : View.VISIBLE);
        thumb.addView(check, cklp);
        check.setAlpha(selectionMode || selected ? 1f : 0.55f);
        card.addView(thumb);

        TextView meta = new TextView(this);
        meta.setText(it.title == null || it.title.isEmpty() ? "未命名媒体" : it.title);
        meta.setTextSize(12);
        meta.setTextColor(0xFFD5DCE8);
        meta.setMaxLines(2);
        meta.setPadding(dp(10), dp(8), dp(10), dp(2));
        card.addView(meta);

        // 底部行：提示 + 右下角三个点「⋮」按钮
        LinearLayout bottomRow = new LinearLayout(this);
        bottomRow.setOrientation(LinearLayout.HORIZONTAL);
        bottomRow.setGravity(Gravity.CENTER_VERTICAL);
        bottomRow.setPadding(dp(10), 0, dp(6), dp(2));
        TextView hintTv = new TextView(this);
        hintTv.setText(selectionMode ? (selected ? "已选中" : "点击勾选") : "双击多选 · 单击预览");
        hintTv.setTextSize(10);
        hintTv.setTextColor(selectionMode ? 0xFF60A5FA : 0xFF5A657A);
        bottomRow.addView(hintTv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button moreBtn = new Button(this);
        moreBtn.setText("⋮");
        moreBtn.setTextSize(18);
        moreBtn.setTextColor(0xFFCBD5E1);
        moreBtn.setAllCaps(false);
        moreBtn.setPadding(0, 0, 0, 0);
        moreBtn.setBackgroundColor(0x00000000);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(dp(38), dp(34));
        moreBtn.setLayoutParams(mlp);
        moreBtn.setOnClickListener(v -> {
            if (!selectionMode) {
                selectionMode = true;
                selectionBar.setVisibility(View.VISIBLE);
                selectedIds.add(id);
                rebuildSelectionCards();
                updateSelectionUi();
            } else {
                toggleSelect(id);
            }
        });
        bottomRow.addView(moreBtn);
        card.addView(bottomRow);

        ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setProgress(0);
        try {
            pb.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFF3B82F6));
            pb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF1F2937));
        } catch (Exception e) { }
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(6));
        plp.setMargins(dp(10), dp(4), dp(10), dp(8));
        card.addView(pb, plp);
        progressBars.put("dl_" + id, pb);

        // 手势：单击预览（多选时切换勾选）、双击进入多选、长按进入多选并弹出菜单
        final long[] lastClick = {0L};
        View.OnTouchListener touch = new View.OnTouchListener() {
            @Override public boolean onTouch(View v, android.view.MotionEvent event) {
                if (event.getAction() == android.view.MotionEvent.ACTION_UP) {
                    long now = System.currentTimeMillis();
                    if (now - lastClick[0] < 300) {
                        lastClick[0] = 0L;
                        if (!selectionMode) {
                            selectionMode = true;
                            selectionBar.setVisibility(View.VISIBLE);
                            selectedIds.add(id);
                            rebuildSelectionCards();
                            updateSelectionUi();
                            Toast.makeText(MainActivity.this, "已进入多选模式：双击或点右下角 ⋮ 继续勾选", Toast.LENGTH_SHORT).show();
                        } else {
                            toggleSelect(id);
                        }
                        return true;
                    }
                    lastClick[0] = now;
                    ui.postDelayed(() -> {
                        if (lastClick[0] != 0L) {
                            if (selectionMode) toggleSelect(id);
                            else previewItem(it, id);
                        }
                    }, 310);
                    return true;
                }
                return false;
            }
        };
        card.setOnTouchListener(touch);
        check.setOnClickListener(v -> {
            if (!selectionMode) {
                selectionMode = true;
                selectionBar.setVisibility(View.VISIBLE);
                selectedIds.add(id);
                rebuildSelectionCards();
            } else {
                toggleSelect(id);
                return;
            }
            updateSelectionUi();
        });
        card.setOnLongClickListener(v -> {
            if (!selectionMode) {
                selectionMode = true;
                selectionBar.setVisibility(View.VISIBLE);
                selectedIds.add(id);
                rebuildSelectionCards();
                updateSelectionUi();
            }
            showItemMenu(it, id);
            return true;
        });

        wrap.addView(card);
        grid.addView(wrap);
    }

    private Button smallActionBtn(String text, int color) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(11);
        b.setTextColor(color);
        b.setAllCaps(false);
        b.setPadding(dp(8), dp(2), dp(8), dp(2));
        b.setBackgroundColor(0x00000000);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        b.setLayoutParams(lp);
        return b;
    }

    private void toggleSelect(int id) {
        if (selectedIds.contains(id)) selectedIds.remove(id);
        else selectedIds.add(id);
        rebuildSelectionCards();
        updateSelectionUi();
    }

    private void exitSelectionMode() {
        selectionMode = false;
        selectedIds.clear();
        selectionBar.setVisibility(View.GONE);
        rebuildSelectionCards();
        updateSelectionUi();
    }

    private void updateSelectionUi() {
        if (selectionBar == null) return;
        selectionBar.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        selectionLabel.setText("已选中 " + selectedIds.size() + " / " + parsedItems.size() + " 项（单击卡片可勾选）");
        selAllBtn.setText(selectedIds.size() == parsedItems.size() && !parsedItems.isEmpty() ? "取消全选" : "全选");
        if (selectionMode) {
            btnDownload.setEnabled(!selectedIds.isEmpty());
            btnDownload.setText("下载所选 (" + selectedIds.size() + ")");
        } else {
            btnDownload.setEnabled(!parsedItems.isEmpty());
            btnDownload.setText("下载");
        }
    }

    private void copySelectedUrls() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parsedItems.size(); i++) {
            if (selectedIds.contains(i)) {
                if (sb.length() > 0) sb.append("\n");
                sb.append(parsedItems.get(i).url);
            }
        }
        if (sb.length() == 0) { Toast.makeText(this, "没有选中的链接", Toast.LENGTH_SHORT).show(); return; }
        cm.setPrimaryClip(android.content.ClipData.newPlainText("media_urls", sb.toString()));
        Toast.makeText(this, "已复制 " + selectedIds.size() + " 个链接到剪切板", Toast.LENGTH_SHORT).show();
    }

    private void removeSelected() {
        if (selectedIds.isEmpty()) return;
        List<MediaItem> next = new ArrayList<>();
        for (int i = 0; i < parsedItems.size(); i++) {
            if (!selectedIds.contains(i)) next.add(parsedItems.get(i));
        }
        parsedItems.clear();
        parsedItems.addAll(next);
        selectedIds.clear();
        rebuildSelectionCards();
        if (parsedItems.isEmpty()) exitSelectionMode();
        else updateSelectionUi();
        log("已移除所选媒体，剩余 " + parsedItems.size() + " 项");
    }

    private void showItemMenu(final MediaItem it, final int id) {
        final String[] actions = {"✔ 选中此项并进入多选", "▶ 立即预览", "⬇ 单独下载此项", "🔗 复制此项链接", "✖ 从列表中移除"};
        new AlertDialog.Builder(this)
            .setTitle(it.type.equals("video") ? "🎬 视频" : it.type.equals("gif") ? "✨ 动图" : "🖼️ 图片")
            .setItems(actions, (d, which) -> {
                switch (which) {
                    case 0:
                        selectionMode = true;
                        selectedIds.add(id);
                        rebuildSelectionCards();
                        updateSelectionUi();
                        break;
                    case 1:
                        previewItem(it, id);
                        break;
                    case 2:
                        List<MediaItem> one = new ArrayList<>();
                        one.add(it);
                        startDownloadList(one);
                        break;
                    case 3:
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("url", it.url));
                        Toast.makeText(this, "已复制链接", Toast.LENGTH_SHORT).show();
                        break;
                    case 4:
                        if (id < parsedItems.size()) {
                            parsedItems.remove(id);
                            selectedIds.remove(id);
                            rebuildSelectionCards();
                            btnDownload.setEnabled(!parsedItems.isEmpty() && !selectionMode);
                            log("已移除该媒体，剩余 " + parsedItems.size() + " 项");
                        }
                        break;
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    /** 预览：视频用内置播放器（带代理支持提示），图片用应用内双指缩放查看器 */
    private void previewItem(final MediaItem it, int id) {
        if (it.type.equals("video") || it.type.equals("gif") && it.url.endsWith(".mp4")) {
            Toast.makeText(this, "正在用内置播放器打开（如直连受限，可先在设置里配置代理）", Toast.LENGTH_SHORT).show();
            MediaViewer.playVideo(this, Uri.parse(it.url), it.title, false, null);
        } else if (it.url.contains("playlist.m3u8")) {
            Toast.makeText(this, "m3u8 流在线播放可能受格式限制，推荐下载后播放", Toast.LENGTH_SHORT).show();
            MediaViewer.playVideo(this, Uri.parse(it.url), it.title, false, null);
        } else {
            Bitmap cached = thumbCache.get(it.url);
            Toast.makeText(this, "加载预览图…", Toast.LENGTH_SHORT).show();
            pool.execute(() -> {
                Bitmap full = null;
                try {
                    byte[] b = httpGetBytes(it.url);
                    full = BitmapFactory.decodeByteArray(b, 0, b.length);
                } catch (Exception ignored) { }
                final Bitmap show = full != null ? full : cached;
                ui.post(() -> {
                    if (show != null) MediaViewer.showImage(this, show, it.title);
                    else Toast.makeText(this, "预览加载失败，请检查网络或代理", Toast.LENGTH_SHORT).show();
                });
            });
        }
    }

    private void pasteFromClipboard() {
        try {
            android.content.ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                Toast.makeText(this, "剪切板为空", Toast.LENGTH_SHORT).show();
                return;
            }
            CharSequence cs = clip.getItemAt(0).coerceToText(this);
            if (cs == null || cs.toString().trim().isEmpty()) {
                Toast.makeText(this, "剪切板没有文字内容", Toast.LENGTH_SHORT).show();
                return;
            }
            String text = cs.toString();
            String cur = input.getText().toString();
            if (cur.trim().isEmpty()) input.setText(text);
            else input.setText(cur + (cur.endsWith("\n") ? "" : "\n") + text);
            input.setSelection(input.getText().length());
            Toast.makeText(this, "已粘贴到输入框", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "读取剪切板失败", Toast.LENGTH_SHORT).show();
        }
    }

    private void clearInputAndClipboard() {
        input.setText("");
        lastAutoClip = "";
        // 同步清空剪切板，防止开启自动剪切板时输入框立刻被回填
        try { cm.setPrimaryClip(android.content.ClipData.newPlainText("clear", "")); } catch (Exception ignored) {}
        Toast.makeText(this, "已清空输入框", Toast.LENGTH_SHORT).show();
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

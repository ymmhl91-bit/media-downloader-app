package com.zaiens.mediadl;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public class SettingsPage {
    private static final String REPO_URL = "https://github.com/ymmhl91-bit/media-downloader-app";
    static final int REQ_DIR = 42;

    private final MainActivity activity;
    private final SharedPreferences prefs;
    private Switch autoClip;
    private TextView dirLabel;
    private EditText proxyInput;

    public SettingsPage(MainActivity activity) {
        this.activity = activity;
        this.prefs = activity.getSharedPreferences("media_dl", Activity.MODE_PRIVATE);
    }

    public View build() {
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0B0F17);
        root.setPadding(dp(16), dp(16), dp(16), dp(16));

        TextView title = new TextView(activity);
        title.setText("设置");
        title.setTextSize(24);
        title.setTextColor(0xFFE5E7EB);
        title.setTypeface(title.getTypeface(), 1);
        title.setPadding(0, 0, 0, dp(4));
        root.addView(title);

        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        root.addView(content);

        ScrollView sc = new ScrollView(activity);
        sc.setVerticalScrollBarEnabled(false);
        sc.addView(root);

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(0xFF131A26);
        cardBg.setCornerRadius(dp(12));
        cardBg.setStroke(dp(1), 0xFF1F2937);

        // 剪切板自动解析
        content.addView(sectionLabel("剪切板"));
        autoClip = new Switch(activity);
        autoClip.setText("自动检测剪切板并解析");
        autoClip.setTextColor(0xFFE5E7EB);
        autoClip.setTextSize(15);
        autoClip.setChecked(prefs.getBoolean("auto_clipboard", false));
        autoClip.setPadding(0, dp(4), 0, 0);
        autoClip.setOnCheckedChangeListener((buttonView, isChecked) ->
            prefs.edit().putBoolean("auto_clipboard", isChecked).apply());
        content.addView(autoClip);

        TextView clipTip = new TextView(activity);
        clipTip.setText("开启后，打开或切回应用时会自动读取剪切板中的链接并解析（只解析，不自动下载）。在 Android 10 及以上系统，从后台切回时读取剪切板可能受系统限制。");
        clipTip.setTextSize(12);
        clipTip.setTextColor(0xFF8B94A7);
        clipTip.setLineSpacing(dp(2), 1.15f);
        clipTip.setPadding(0, dp(6), 0, dp(4));
        content.addView(clipTip);

        // 下载目录
        content.addView(sectionLabel("下载目录"));
        dirLabel = new TextView(activity);
        refreshDirLabel();
        dirLabel.setTextSize(14);
        dirLabel.setTextColor(0xFFC7CEDB);
        dirLabel.setPadding(0, 0, 0, dp(10));
        content.addView(dirLabel);

        LinearLayout dirBtns = new LinearLayout(activity);
        dirBtns.setOrientation(LinearLayout.HORIZONTAL);
        Button chooseDir = outlineButton("选择下载目录");
        chooseDir.setOnClickListener(v -> {
            try {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                activity.startActivityForResult(intent, REQ_DIR);
            } catch (Exception e) {
                Toast.makeText(activity, "当前设备不支持目录选择器", Toast.LENGTH_SHORT).show();
            }
        });
        dirBtns.addView(chooseDir);
        Button resetDir = outlineButton("恢复默认");
        resetDir.setOnClickListener(v -> {
            prefs.edit().remove("download_tree_uri").remove("download_dir_label").apply();
            refreshDirLabel();
            Toast.makeText(activity, "已恢复默认下载目录", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(dp(10), 0, 0, 0);
        dirBtns.addView(resetDir, rlp);
        content.addView(dirBtns);

        TextView dirTip = new TextView(activity);
        dirTip.setText("默认保存到系统「下载」(Download) 目录。自定义目录通过系统授权访问，Android 10 及以上无需存储权限。");
        dirTip.setTextSize(12);
        dirTip.setTextColor(0xFF8B94A7);
        dirTip.setLineSpacing(dp(2), 1.15f);
        dirTip.setPadding(0, dp(8), 0, 0);
        content.addView(dirTip);

        // 网络代理
        content.addView(sectionLabel("网络代理"));
        proxyInput = new EditText(activity);
        proxyInput.setHint("留空 = 自动（读手机系统代理，VPN/TUN 模式无需配置）");
        proxyInput.setHintTextColor(0xFF5A657A);
        proxyInput.setText(prefs.getString("proxy_url", ""));
        proxyInput.setTextColor(0xFFE5E7EB);
        proxyInput.setTextSize(14);
        proxyInput.setSingleLine(true);
        proxyInput.setBackground(cardBg.getConstantState().newDrawable());
        proxyInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        content.addView(proxyInput);

        TextView tip = new TextView(activity);
        tip.setText("支持格式：\nhttp://地址:端口（clash 等）\nsocks4:// 或 socks5://（支持 SOCKS 的代理）\n留空 = 自动（读手机系统代理，VPN/TUN 模式无需配置）");
        tip.setTextSize(12);
        tip.setTextColor(0xFF8B94A7);
        tip.setLineSpacing(dp(2), 1.15f);
        tip.setPadding(0, dp(8), 0, dp(8));
        content.addView(tip);

        Button save = new Button(activity);
        save.setText("保存代理设置");
        save.setTextColor(0xFFFFFFFF);
        save.setAllCaps(false);
        GradientDrawable sbg = new GradientDrawable();
        sbg.setColor(0xFF3B82F6);
        sbg.setCornerRadius(dp(12));
        save.setBackground(sbg);
        save.setOnClickListener(v -> {
            String vStr = proxyInput.getText().toString().trim();
            prefs.edit().putString("proxy_url", vStr).apply();
            Toast.makeText(activity, vStr.isEmpty() ? "已设为自动" : "代理已保存: " + vStr, Toast.LENGTH_SHORT).show();
        });
        content.addView(save);

        // 关于（fork 版本）
        content.addView(sectionLabel("关于"));
        LinearLayout aboutCard = new LinearLayout(activity);
        aboutCard.setOrientation(LinearLayout.VERTICAL);
        aboutCard.setBackground(cardBg.getConstantState().newDrawable());
        aboutCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        alp.setMargins(0, dp(4), 0, 0);
        content.addView(aboutCard, alp);

        TextView name = new TextView(activity);
        name.setText("📥 媒体批量下载（Fork 版）");
        name.setTextSize(17);
        name.setTypeface(name.getTypeface(), 1);
        name.setTextColor(0xFFE5E7EB);
        aboutCard.addView(name);

        TextView made = new TextView(activity);
        made.setText("维护：ymmhl91-bit  ·  版本 " + versionName());
        made.setTextSize(13);
        made.setTextColor(0xFF8B94A7);
        made.setPadding(0, dp(6), 0, dp(4));
        aboutCard.addView(made);

        TextView desc = new TextView(activity);
        desc.setText("本版本为基于上游 Zaienscookie/media-downloader-app 的二次开发（fork）维护版，沿用 MIT 开源许可。\n\n"
            + "本版特性：\n"
            + "· 底部导航栏：「下载」「已下载」「设置」三个页面\n"
            + "· 解析与下载分离：先解析预览卡片，再点击下载\n"
            + "· 输入框一键粘贴 / 一键全删，实时链接计数\n"
            + "· 卡片双击或右下角 ⋮ 多选（全选/反选/下载所选/复制链接/移除），单击预览\n"
            + "· 已下载内置播放器（倍速/进度拖动）与图片缩放查看\n"
            + "· MP4 一键或自编辑参数本地转 GIF\n"
            + "· 可选自动检测剪切板并解析、自定义下载目录\n"
            + "· 固定签名，支持覆盖安装升级\n\n"
            + "上游作者与原始项目信息已记录在仓库 README.md 中。");
        desc.setTextSize(13);
        desc.setTextColor(0xFFC7CEDB);
        desc.setLineSpacing(dp(2), 1.15f);
        aboutCard.addView(desc);

        TextView link = new TextView(activity);
        link.setText("🌐 " + REPO_URL);
        link.setTextSize(13);
        link.setTextColor(0xFF3B82F6);
        link.setPadding(0, dp(10), 0, dp(10));
        link.setOnClickListener(v -> openRepo());
        aboutCard.addView(link);

        Button goRepo = outlineButton("去 GitHub 看看");
        goRepo.setOnClickListener(v -> openRepo());
        aboutCard.addView(goRepo);

        return sc;
    }

    public void refresh() {
        if (autoClip != null) autoClip.setChecked(prefs.getBoolean("auto_clipboard", false));
        if (proxyInput != null) proxyInput.setText(prefs.getString("proxy_url", ""));
        refreshDirLabel();
    }

    public void handleActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_DIR) {
            if (resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
                Uri uri = data.getData();
                int flags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                try {
                    activity.getContentResolver().takePersistableUriPermission(uri, flags);
                } catch (Exception ignored) { }
                prefs.edit()
                    .putString("download_tree_uri", uri.toString())
                    .putString("download_dir_label", uri.getLastPathSegment())
                    .apply();
                refreshDirLabel();
                Toast.makeText(activity, "下载目录已更新", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void refreshDirLabel() {
        if (dirLabel == null) return;
        String tree = prefs.getString("download_tree_uri", "");
        if (tree == null || tree.isEmpty()) {
            dirLabel.setText("当前：系统默认（Download 下载目录）");
        } else {
            String label = prefs.getString("download_dir_label", "");
            dirLabel.setText("当前：" + (label.isEmpty() ? tree : label));
        }
    }

    private TextView sectionLabel(String text) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextSize(14);
        tv.setTextColor(0xFF7EC7FF);
        tv.setTypeface(tv.getTypeface(), 1);
        tv.setPadding(0, dp(20), 0, dp(8));
        return tv;
    }

    private Button outlineButton(String text) {
        Button b = new Button(activity);
        b.setText(text);
        b.setTextSize(13);
        b.setTextColor(0xFF9AA3B2);
        b.setAllCaps(false);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x00000000);
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), 0xFF374151);
        b.setBackground(bg);
        return b;
    }

    private String versionName() {
        try {
            return activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    private void openRepo() {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL)));
        } catch (Exception e) {
            Toast.makeText(activity, "无法打开浏览器", Toast.LENGTH_SHORT).show();
        }
    }

    private int dp(int v) { return (int)(v * activity.getResources().getDisplayMetrics().density); }
}

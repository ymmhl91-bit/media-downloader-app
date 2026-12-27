package com.zaiens.mediadl;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public class SettingsActivity extends Activity {
    private static final String REPO_URL = "https://github.com/Zaienscookie/media-downloader-app";
    private static final int REQ_DIR = 42;
    private SharedPreferences prefs;
    private TextView dirLabel;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("media_dl", MODE_PRIVATE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0B0F17);
        root.setPadding(dp(16), dp(20), dp(16), dp(16));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        Button back = outlineButton("← 返回");
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView title = new TextView(this);
        title.setText("设置");
        title.setTextSize(22);
        title.setTextColor(0xFFE5E7EB);
        title.setTypeface(title.getTypeface(), 1);
        title.setPadding(dp(14), 0, 0, 0);
        top.addView(title);
        root.addView(top);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        ScrollView sc = new ScrollView(this);
        sc.setVerticalScrollBarEnabled(false);
        sc.addView(content);
        LinearLayout.LayoutParams scp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        scp.setMargins(0, dp(6), 0, 0);
        root.addView(sc, scp);

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(0xFF131A26);
        cardBg.setCornerRadius(dp(12));
        cardBg.setStroke(dp(1), 0xFF1F2937);

        // 剪切板自动解析
        content.addView(sectionLabel("剪切板"));
        Switch autoClip = new Switch(this);
        autoClip.setText("自动检测剪切板并解析");
        autoClip.setTextColor(0xFFE5E7EB);
        autoClip.setTextSize(15);
        autoClip.setChecked(prefs.getBoolean("auto_clipboard", false));
        autoClip.setPadding(0, dp(4), 0, 0);
        autoClip.setOnCheckedChangeListener((buttonView, isChecked) ->
            prefs.edit().putBoolean("auto_clipboard", isChecked).apply());
        content.addView(autoClip);

        TextView clipTip = new TextView(this);
        clipTip.setText("开启后，打开或切回应用时会自动读取剪切板中的链接并解析（只解析，不自动下载）。在 Android 10 及以上系统，从后台切回时读取剪切板可能受系统限制。");
        clipTip.setTextSize(12);
        clipTip.setTextColor(0xFF8B94A7);
        clipTip.setLineSpacing(dp(2), 1.15f);
        clipTip.setPadding(0, dp(6), 0, dp(4));
        content.addView(clipTip);

        // 下载目录
        content.addView(sectionLabel("下载目录"));
        dirLabel = new TextView(this);
        refreshDirLabel();
        dirLabel.setTextSize(14);
        dirLabel.setTextColor(0xFFC7CEDB);
        dirLabel.setPadding(0, 0, 0, dp(10));
        content.addView(dirLabel);

        LinearLayout dirBtns = new LinearLayout(this);
        dirBtns.setOrientation(LinearLayout.HORIZONTAL);
        Button chooseDir = outlineButton("选择下载目录");
        chooseDir.setOnClickListener(v -> {
            try {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                startActivityForResult(intent, REQ_DIR);
            } catch (Exception e) {
                Toast.makeText(this, "当前设备不支持目录选择器", Toast.LENGTH_SHORT).show();
            }
        });
        dirBtns.addView(chooseDir);
        Button resetDir = outlineButton("恢复默认");
        resetDir.setOnClickListener(v -> {
            prefs.edit().remove("download_tree_uri").remove("download_dir_label").apply();
            refreshDirLabel();
            Toast.makeText(this, "已恢复默认下载目录", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(dp(10), 0, 0, 0);
        dirBtns.addView(resetDir, rlp);
        content.addView(dirBtns);

        TextView dirTip = new TextView(this);
        dirTip.setText("默认保存到系统「下载」(Download) 目录。自定义目录通过系统授权访问，Android 10 及以上无需存储权限。");
        dirTip.setTextSize(12);
        dirTip.setTextColor(0xFF8B94A7);
        dirTip.setLineSpacing(dp(2), 1.15f);
        dirTip.setPadding(0, dp(8), 0, 0);
        content.addView(dirTip);

        // 网络代理
        content.addView(sectionLabel("网络代理"));
        final EditText pe = new EditText(this);
        String cur = prefs.getString("proxy_url", "");
        pe.setHint("留空 = 自动（读手机系统代理，VPN/TUN 模式无需配置）");
        pe.setHintTextColor(0xFF5A657A);
        pe.setText(cur);
        pe.setTextColor(0xFFE5E7EB);
        pe.setTextSize(14);
        pe.setSingleLine(true);
        pe.setBackground(cardBg.getConstantState().newDrawable());
        pe.setPadding(dp(12), dp(10), dp(12), dp(10));
        content.addView(pe);

        TextView tip = new TextView(this);
        tip.setText("支持格式：\nhttp://地址:端口（clash 等）\nsocks4:// 或 socks5://（支持 SOCKS 的代理）\n留空 = 自动（读手机系统代理，VPN/TUN 模式无需配置）");
        tip.setTextSize(12);
        tip.setTextColor(0xFF8B94A7);
        tip.setLineSpacing(dp(2), 1.15f);
        tip.setPadding(0, dp(8), 0, dp(8));
        content.addView(tip);

        Button save = new Button(this);
        save.setText("保存代理设置");
        save.setTextColor(0xFFFFFFFF);
        save.setAllCaps(false);
        GradientDrawable sbg = new GradientDrawable();
        sbg.setColor(0xFF3B82F6);
        sbg.setCornerRadius(dp(12));
        save.setBackground(sbg);
        save.setOnClickListener(v -> {
            String vStr = pe.getText().toString().trim();
            prefs.edit().putString("proxy_url", vStr).apply();
            Toast.makeText(this, vStr.isEmpty() ? "已设为自动" : "代理已保存: " + vStr, Toast.LENGTH_SHORT).show();
        });
        content.addView(save);

        // 关于
        content.addView(sectionLabel("关于"));
        LinearLayout aboutCard = new LinearLayout(this);
        aboutCard.setOrientation(LinearLayout.VERTICAL);
        aboutCard.setBackground(cardBg.getConstantState().newDrawable());
        aboutCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        alp.setMargins(0, dp(4), 0, 0);
        content.addView(aboutCard, alp);

        TextView name = new TextView(this);
        name.setText("📥 媒体批量下载");
        name.setTextSize(17);
        name.setTypeface(name.getTypeface(), 1);
        name.setTextColor(0xFFE5E7EB);
        aboutCard.addView(name);

        TextView made = new TextView(this);
        made.setText("本应用由 Zaienscookie 开发  ·  版本 " + versionName());
        made.setTextSize(13);
        made.setTextColor(0xFF8B94A7);
        made.setPadding(0, dp(6), 0, dp(4));
        aboutCard.addView(made);

        TextView desc = new TextView(this);
        desc.setText("开源项目，支持 Twitter/X · Bluesky · 图片/GIF 批量下载。\n\n如果你发现 Bug、想要新功能或有任何建议，欢迎到 GitHub 提交 Issues 反馈，感谢你的支持！");
        desc.setTextSize(13);
        desc.setTextColor(0xFFC7CEDB);
        desc.setLineSpacing(dp(2), 1.15f);
        aboutCard.addView(desc);

        TextView link = new TextView(this);
        link.setText("🌐 " + REPO_URL);
        link.setTextSize(13);
        link.setTextColor(0xFF3B82F6);
        link.setPadding(0, dp(10), 0, dp(10));
        link.setOnClickListener(v -> openRepo());
        aboutCard.addView(link);

        Button goRepo = outlineButton("去 GitHub 看看");
        goRepo.setOnClickListener(v -> openRepo());
        aboutCard.addView(goRepo);

        setContentView(root);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_DIR) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                Uri uri = data.getData();
                int flags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                try {
                    getContentResolver().takePersistableUriPermission(uri, flags);
                } catch (Exception ignored) { }
                prefs.edit()
                    .putString("download_tree_uri", uri.toString())
                    .putString("download_dir_label", uri.getLastPathSegment())
                    .apply();
                refreshDirLabel();
                Toast.makeText(this, "下载目录已更新", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void refreshDirLabel() {
        String tree = prefs.getString("download_tree_uri", "");
        if (tree == null || tree.isEmpty()) {
            dirLabel.setText("当前：系统默认（Download 下载目录）");
        } else {
            String label = prefs.getString("download_dir_label", "");
            dirLabel.setText("当前：" + (label.isEmpty() ? tree : label));
        }
    }

    private TextView sectionLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(14);
        tv.setTextColor(0xFF7EC7FF);
        tv.setTypeface(tv.getTypeface(), 1);
        tv.setPadding(0, dp(20), 0, dp(8));
        return tv;
    }

    private Button outlineButton(String text) {
        Button b = new Button(this);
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
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    private void openRepo() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL)));
        } catch (Exception e) {
            Toast.makeText(this, "无法打开浏览器", Toast.LENGTH_SHORT).show();
        }
    }

    private int dp(int v) { return (int)(v * getResources().getDisplayMetrics().density); }
}

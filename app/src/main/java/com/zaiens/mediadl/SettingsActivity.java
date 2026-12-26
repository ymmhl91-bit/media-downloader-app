package com.zaiens.mediadl;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public class SettingsActivity extends Activity {
    private static final String REPO_URL = "https://github.com/Zaienscookie/media-downloader-app";
    private SharedPreferences prefs;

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

        TextView proxyTitle = sectionLabel("网络代理");
        root.addView(proxyTitle);

        final EditText pe = new EditText(this);
        String cur = prefs.getString("proxy_url", "");
        pe.setHint("留空 = 自动（读手机系统代理，VPN/TUN 模式无需配置）");
        pe.setHintTextColor(0xFF5A657A);
        pe.setText(cur);
        pe.setTextColor(0xFFE5E7EB);
        pe.setTextSize(14);
        pe.setSingleLine(true);
        GradientDrawable ibg = new GradientDrawable();
        ibg.setColor(0xFF131A26);
        ibg.setCornerRadius(dp(12));
        ibg.setStroke(dp(1), 0xFF1F2937);
        pe.setBackground(ibg);
        pe.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.addView(pe);

        TextView tip = new TextView(this);
        tip.setText("支持格式：\nhttp://地址:端口（clash 等）\nsocks4:// 或 socks5://（支持 SOCKS 的代理）\n留空 = 自动（读手机系统代理，VPN/TUN 模式无需配置）");
        tip.setTextSize(12);
        tip.setTextColor(0xFF8B94A7);
        tip.setLineSpacing(dp(2), 1.15f);
        tip.setPadding(0, dp(8), 0, dp(8));
        root.addView(tip);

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
        root.addView(save);

        root.addView(sectionLabel("关于"));

        LinearLayout aboutCard = new LinearLayout(this);
        aboutCard.setOrientation(LinearLayout.VERTICAL);
        aboutCard.setBackground(ibg.getConstantState().newDrawable());
        aboutCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        alp.setMargins(0, dp(4), 0, 0);
        root.addView(aboutCard, alp);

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

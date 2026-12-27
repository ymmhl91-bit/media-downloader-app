package com.zaiens.mediadl;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Context;
import android.graphics.Color;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.OutputStream;
import java.util.Locale;

public class GifTasks {
    public interface DoneCallback {
        void onSaved(String name);
    }

    /** 弹出「一键转换」与「自定义参数转换」选择框（供已下载页和视频播放器调用）。 */
    public static void showModeDialog(Activity activity, Uri uri, String fileName) {
        String n = fileName.toLowerCase(Locale.US);
        boolean isMp4Like = n.endsWith(".mp4") || n.endsWith(".ts") || n.endsWith(".mov") || n.endsWith(".webm");
        if (!isMp4Like) {
            Toast.makeText(activity, "仅支持将 MP4/视频文件转换为 GIF", Toast.LENGTH_SHORT).show();
            return;
        }
        long durMs = GifConverter.getDurationMs(activity, uri, null);
        new AlertDialog.Builder(activity)
            .setTitle("MP4 转 GIF")
            .setMessage("源文件：" + fileName + "\n时长：" + String.format(Locale.US, "%.1f 秒", durMs / 1000.0)
                + "\n转换在当前下载目录保存为 .gif，画质自动取 256 色自适应调色板。")
            .setPositiveButton("⚡ 一键转换（推荐参数）", (d, w) -> {
                GifConverter.Options opt = new GifConverter.Options();
                opt.startSec = 0;
                opt.endSec = durMs > 20000 ? 20 : 0;
                opt.fps = 10;
                opt.width = 360;
                opt.loop = true;
                runConvert(activity, uri, fileName, opt, null);
            })
            .setNeutralButton("🎛 自编辑参数…", (d, w) -> showCustomDialog(activity, uri, fileName, durMs, null))
            .setNegativeButton("取消", null)
            .show();
    }

    /** 自定义参数编辑弹窗 */
    public static void showCustomDialog(Activity activity, Uri uri, String fileName, long durMs, DoneCallback doneCb) {
        double totalSec = Math.max(1, durMs / 1000.0);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(activity, 20), dp(activity, 8), dp(activity, 20), dp(activity, 4));

        TextView info = new TextView(activity);
        info.setText("视频总长 " + String.format(Locale.US, "%.1f", totalSec) + " 秒；结束秒数填 0 表示到末尾。");
        info.setTextSize(12);
        info.setTextColor(0xFF6B7280);
        box.addView(info);

        final EditText etStart = MediaViewer.makeInput(activity, "开始时间（秒）", "0", true);
        final EditText etEnd = MediaViewer.makeInput(activity, "结束时间（秒，0=结尾）", "0", true);
        final EditText etFps = MediaViewer.makeInput(activity, "帧率 fps（1~30，推荐 10~15）", "12", true);
        final EditText etWidth = MediaViewer.makeInput(activity, "宽度 px（100~1080，推荐 360）", "360", true);
        box.addView(labelled(activity, "开始时间（秒）", etStart));
        box.addView(labelled(activity, "结束时间（秒）", etEnd));
        box.addView(labelled(activity, "帧率 FPS（越高越流畅、文件越大）", etFps));
        box.addView(labelled(activity, "GIF 宽度 px（等比缩放）", etWidth));

        final CheckBox cbLoop = new CheckBox(activity);
        cbLoop.setText("无限循环播放");
        cbLoop.setChecked(true);
        box.addView(cbLoop);

        ScrollView sc = new ScrollView(activity);
        sc.addView(box);

        new AlertDialog.Builder(activity)
            .setTitle("自编辑 GIF 参数")
            .setView(sc)
            .setPositiveButton("开始转换", (d, w) -> {
                try {
                    GifConverter.Options opt = new GifConverter.Options();
                    opt.startSec = Double.parseDouble(etStart.getText().toString().trim());
                    opt.endSec = Double.parseDouble(etEnd.getText().toString().trim());
                    opt.fps = Integer.parseInt(etFps.getText().toString().trim());
                    opt.width = Integer.parseInt(etWidth.getText().toString().trim());
                    opt.loop = cbLoop.isChecked();
                    if (opt.fps < 1 || opt.fps > 30) throw new Exception("帧率需在 1~30 之间");
                    if (opt.width < 100 || opt.width > 1080) throw new Exception("宽度需在 100~1080 之间");
                    if (opt.startSec < 0) opt.startSec = 0;
                    if (opt.endSec > 0 && opt.endSec <= opt.startSec) throw new Exception("结束时间必须大于开始时间");
                    double estFrames = ((opt.endSec > 0 ? Math.min(opt.endSec, totalSec) : totalSec) - opt.startSec) * opt.fps;
                    if (estFrames > 300) {
                        Toast.makeText(activity, "预计帧数超过 300 帧，将截断在前 300 帧", Toast.LENGTH_LONG).show();
                    }
                    runConvert(activity, uri, fileName, opt, doneCb);
                } catch (Exception e) {
                    Toast.makeText(activity, "参数有误：" + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    /** 后台执行转换并显示进度，输出到当前下载目录，完成后可立即预览动图。 */
    public static void runConvert(Activity activity, Uri uri, String fileName, GifConverter.Options opt, DoneCallback doneCb) {
        ProgressDialog pd = new ProgressDialog(activity);
        pd.setTitle("正在转换为 GIF");
        pd.setMessage("准备中…");
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setIndeterminate(false);
        pd.setCancelable(false);
        pd.show();

        final boolean[] cancelled = {false};
        pd.setButton(ProgressDialog.BUTTON_NEGATIVE, "取消", (d, w) -> cancelled[0] = true);

        final String outName = buildOutName(fileName);
        final Handler ui = new Handler(Looper.getMainLooper());

        Thread t = new Thread(() -> {
            String error = null;
            boolean done = false;
            try {
                OutputStream out = StorageHelper.openDownloadStream(activity, outName);
                GifConverter.convert(activity, uri, null, opt, out, new GifConverter.Callback() {
                    @Override public void onProgress(int percent, String stage) {
                        ui.post(() -> {
                            pd.setProgress(percent);
                            pd.setMessage(stage);
                        });
                    }
                    @Override public boolean isCancelled() { return cancelled[0]; }
                });
                done = true;
            } catch (Exception e) {
                error = e.getMessage();
            }
            final boolean fDone = done;
            final String fErr = error;
            ui.post(() -> {
                try { pd.dismiss(); } catch (Exception ignored) {}
                if (fDone) {
                    Toast.makeText(activity, "✅ 已保存 " + outName, Toast.LENGTH_LONG).show();
                    if (doneCb != null) doneCb.onSaved(outName);
                    showSavedGifPreview(activity, outName);
                } else {
                    Toast.makeText(activity, (cancelled[0] ? "已取消转换" : "转换失败：" + fErr), Toast.LENGTH_LONG).show();
                }
            });
        });
        t.start();
    }

    private static void showSavedGifPreview(Activity activity, String name) {
        try {
            Uri uri = StorageHelper.lastWrittenUri;
            if (uri != null) {
                File tmp = StorageHelper.copyToCache(activity, uri, ".gif");
                MediaViewer.showGif(activity, tmp, name);
            } else {
                Toast.makeText(activity, "可到「已下载」页打开该 GIF 查看", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            Toast.makeText(activity, "预览打开失败，可到「已下载」页查看", Toast.LENGTH_SHORT).show();
        }
    }

    private static String buildOutName(String fileName) {
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        return base + "_" + System.currentTimeMillis() % 100000 + ".gif";
    }

    private static LinearLayout labelled(Activity a, String text, EditText et) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(a, 6), 0, dp(a, 4));
        TextView tv = new TextView(a);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(0xFF374151);
        row.addView(tv);
        et.setTextColor(Color.BLACK);
        et.setHintTextColor(0xFF9CA3AF);
        et.setBackgroundColor(0xFFF3F4F6);
        row.addView(et);
        return row;
    }

    private static int dp(Activity a, int v) {
        return (int) (v * a.getResources().getDisplayMetrics().density);
    }
}

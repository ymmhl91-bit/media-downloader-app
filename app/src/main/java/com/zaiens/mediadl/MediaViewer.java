package com.zaiens.mediadl;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Movie;
import android.graphics.drawable.ColorDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import java.io.File;
import java.io.InputStream;
import java.util.Locale;

/** 内置视频播放器（倍速/拖动进度）、图片双指缩放查看器、本地 GIF 动图播放器。 */
public class MediaViewer {
    public interface OnConvertClick {
        void onConvert();
    }

    private static int dp(Activity a, int v) {
        return (int) (v * a.getResources().getDisplayMetrics().density);
    }

    private static Button makeBtn(Activity a, String text, int color) {
        Button b = new Button(a);
        b.setText(text);
        b.setTextSize(12);
        b.setTextColor(color);
        b.setAllCaps(false);
        b.setPadding(dp(a, 10), dp(a, 4), dp(a, 10), dp(a, 4));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xCC1F2937);
        bg.setCornerRadius(dp(a, 10));
        b.setBackground(bg);
        return b;
    }

    private static Dialog fullScreenDialog(Activity a) {
        Dialog d = new Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.getWindow().setBackgroundDrawable(new ColorDrawable(0xFF000000));
        d.getWindow().setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        return d;
    }

    private static String fmtTime(int ms) {
        int s = Math.max(0, ms / 1000);
        return String.format(Locale.US, "%02d:%02d", s / 60, s % 60);
    }

    /** 内置视频播放器：支持本地 SAF/文件 Uri 和在线 http 链接，带进度拖动、播放/暂停、倍速切换，可选转 GIF 入口。 */
    public static void playVideo(Activity activity, Uri uri, String title, boolean showConvertBtn, OnConvertClick convertCb) {
        Dialog dialog = fullScreenDialog(activity);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF000000);

        LinearLayout top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(activity, 10), dp(activity, 8), dp(activity, 10), dp(activity, 4));
        Button close = makeBtn(activity, "✕ 关闭", 0xFFE5E7EB);
        close.setOnClickListener(v -> dialog.dismiss());
        top.addView(close);

        TextView tvTitle = new TextView(activity);
        tvTitle.setText(title == null ? "视频播放" : title);
        tvTitle.setTextColor(0xFFE5E7EB);
        tvTitle.setTextSize(14);
        tvTitle.setMaxLines(1);
        tvTitle.setPadding(dp(activity, 10), 0, 0, 0);
        top.addView(tvTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        if (showConvertBtn && convertCb != null) {
            Button gif = makeBtn(activity, "转 GIF", 0xFF60A5FA);
            gif.setOnClickListener(v -> {
                dialog.dismiss();
                convertCb.onConvert();
            });
            top.addView(gif);
        }
        root.addView(top);

        FrameLayout videoWrap = new FrameLayout(activity);
        final VideoView videoView = new VideoView(activity);
        FrameLayout.LayoutParams vlp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER);
        videoWrap.addView(videoView, vlp);

        ProgressBar loading = new ProgressBar(activity);
        FrameLayout.LayoutParams llp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        videoWrap.addView(loading, llp);
        root.addView(videoWrap, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout bottom = new LinearLayout(activity);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setPadding(dp(activity, 14), dp(activity, 4), dp(activity, 14), dp(activity, 10));

        final SeekBar seekBar = new SeekBar(activity);
        seekBar.setMax(1000);
        bottom.addView(seekBar);

        LinearLayout ctrlRow = new LinearLayout(activity);
        ctrlRow.setGravity(Gravity.CENTER_VERTICAL);
        final Button btnPlay = makeBtn(activity, "⏸ 暂停", 0xFFFFFFFF);
        ctrlRow.addView(btnPlay);

        final TextView timeLabel = new TextView(activity);
        timeLabel.setText("00:00 / 00:00");
        timeLabel.setTextColor(0xFFD1D5DB);
        timeLabel.setTextSize(12);
        timeLabel.setPadding(dp(activity, 12), 0, dp(activity, 8), 0);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        ctrlRow.addView(timeLabel, tlp);

        final MediaPlayer[] currentMp = new MediaPlayer[1];
        final Handler handler = new Handler(Looper.getMainLooper());
        final boolean[] tracking = {false};
        final float[] speeds = {1.0f, 1.5f, 2.0f, 0.5f};
        final int[] speedIdx = {0};
        final Button btnSpeed = makeBtn(activity, "1.0x", 0xFF93C5FD);
        btnSpeed.setOnClickListener(v -> {
            speedIdx[0] = (speedIdx[0] + 1) % speeds.length;
            float sp = speeds[speedIdx[0]];
            btnSpeed.setText(sp + "x");
            MediaPlayer mp = currentMp[0];
            if (mp != null) {
                try {
                    if (android.os.Build.VERSION.SDK_INT >= 23) {
                        mp.setPlaybackParams(mp.getPlaybackParams().setSpeed(sp));
                    } else {
                        Toast.makeText(activity, "当前系统不支持倍速调节（需 Android 6.0+）", Toast.LENGTH_SHORT).show();
                    }
                } catch (Exception e) {
                    Toast.makeText(activity, "倍速设置失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                }
            }
        });
        ctrlRow.addView(btnSpeed);
        bottom.addView(ctrlRow);
        root.addView(bottom);

        Runnable updater = new Runnable() {
            @Override
            public void run() {
                try {
                    if (videoView.isPlaying() || tracking[0]) {
                        int pos = videoView.getCurrentPosition();
                        int dur = videoView.getDuration();
                        if (dur > 0 && !tracking[0]) seekBar.setProgress(pos * 1000 / dur);
                        timeLabel.setText(fmtTime(pos) + " / " + fmtTime(dur));
                    }
                } catch (Exception ignored) {}
                handler.postDelayed(this, 300);
            }
        };

        btnPlay.setOnClickListener(v -> {
            if (videoView.isPlaying()) {
                videoView.pause();
                btnPlay.setText("▶ 播放");
            } else {
                videoView.start();
                btnPlay.setText("⏸ 暂停");
            }
        });
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    int dur = videoView.getDuration();
                    if (dur > 0) videoView.seekTo(dur * progress / 1000);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { tracking[0] = true; }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { tracking[0] = false; }
        });

        videoView.setOnPreparedListener(mp -> {
            currentMp[0] = mp;
            loading.setVisibility(View.GONE);
            videoView.start();
            btnPlay.setText("⏸ 暂停");
            handler.post(updater);
        });
        videoView.setOnCompletionListener(mp -> btnPlay.setText("▶ 重播"));
        videoView.setOnErrorListener((mp, what, extra) -> {
            loading.setVisibility(View.GONE);
            Toast.makeText(activity, "视频解码/播放失败（格式或网络受限）", Toast.LENGTH_LONG).show();
            return true;
        });

        dialog.setOnDismissListener(d -> {
            handler.removeCallbacksAndMessages(null);
            try { videoView.stopPlayback(); } catch (Exception ignored) {}
        });

        dialog.setContentView(root);
        // 将应用内代理配置同步给系统 HttpURLConnection（VideoView 底层使用），支持在线视频走代理
        try {
            String pcfg = activity.getSharedPreferences("media_dl", Activity.MODE_PRIVATE).getString("proxy_url", "");
            if (pcfg != null && !pcfg.trim().isEmpty()) {
                String s = pcfg.trim();
                if (!s.contains("://")) s = "http://" + s;
                java.net.URI u = java.net.URI.create(s);
                if (u.getHost() != null && u.getPort() > 0) {
                    System.setProperty("http.proxyHost", u.getHost());
                    System.setProperty("http.proxyPort", String.valueOf(u.getPort()));
                    System.setProperty("https.proxyHost", u.getHost());
                    System.setProperty("https.proxyPort", String.valueOf(u.getPort()));
                }
            } else {
                System.clearProperty("http.proxyHost");
                System.clearProperty("http.proxyPort");
                System.clearProperty("https.proxyHost");
                System.clearProperty("https.proxyPort");
            }
        } catch (Exception ignored) {}
        try {
            videoView.setVideoURI(uri);
        } catch (Exception e) {
            Toast.makeText(activity, "无法打开视频: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            dialog.dismiss();
            return;
        }
        dialog.show();
        // 仅在 OnPreparedListener 中开始播放。这里提前调用 start() 会在部分
        // Android/厂商播放器上与异步 setVideoURI 竞争，导致本地 MP4 被误报为解码失败。
        videoView.requestFocus();
    }

    /** 图片缩放查看器（双指缩放、单指拖动、双击放大/还原）。 */
    public static void showImage(Activity activity, Bitmap bmp, String title) {
        Dialog dialog = fullScreenDialog(activity);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF000000);

        LinearLayout top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(activity, 10), dp(activity, 8), dp(activity, 10), dp(activity, 4));
        Button close = makeBtn(activity, "✕ 关闭", 0xFFE5E7EB);
        close.setOnClickListener(v -> dialog.dismiss());
        top.addView(close);
        TextView tv = new TextView(activity);
        tv.setText(title == null ? "图片预览" : title);
        tv.setTextColor(0xFFE5E7EB);
        tv.setTextSize(14);
        tv.setPadding(dp(activity, 10), 0, 0, 0);
        top.addView(tv);
        root.addView(top);

        final ZoomImageView ziv = new ZoomImageView(activity);
        ziv.setBitmap(bmp);
        root.addView(ziv, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        dialog.setContentView(root);
        dialog.show();
    }

    /** 本地 GIF 动图循环播放（使用原生 Movie 解码，支持任意大小）。 */
    public static void showGif(Activity activity, File gifFile, String title) {
        Dialog dialog = fullScreenDialog(activity);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF000000);

        LinearLayout top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(activity, 10), dp(activity, 8), dp(activity, 10), dp(activity, 4));
        Button close = makeBtn(activity, "✕ 关闭", 0xFFE5E7EB);
        close.setOnClickListener(v -> dialog.dismiss());
        top.addView(close);
        TextView tv = new TextView(activity);
        tv.setText((title == null ? "动图预览" : title) + "  ·  已循环播放");
        tv.setTextColor(0xFFE5E7EB);
        tv.setTextSize(14);
        top.addView(tv);
        root.addView(top);

        final GifView gv = new GifView(activity);
        if (!gv.load(gifFile)) {
            Toast.makeText(activity, "GIF 解码失败", Toast.LENGTH_SHORT).show();
            return;
        }
        root.addView(gv, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        dialog.setOnDismissListener(d -> gv.stop());
        dialog.setContentView(root);
        dialog.show();
        gv.start();
    }

    static class ZoomImageView extends View {
        private Bitmap bitmap;
        private final Matrix matrix = new Matrix();
        private final Matrix savedMatrix = new Matrix();
        private float scale = 1f;
        private float transX = 0, transY = 0;
        private float lastX, lastY;
        private long lastTap = 0;
        private ScaleGestureDetector scaleDetector;

        ZoomImageView(Activity a) {
            super(a);
            scaleDetector = new ScaleGestureDetector(a, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector detector) {
                    float factor = detector.getScaleFactor();
                    float next = Math.max(0.5f, Math.min(6f, scale * factor));
                    float real = next / scale;
                    transX = detector.getFocusX() - (detector.getFocusX() - transX) * real;
                    transY = detector.getFocusY() - (detector.getFocusY() - transY) * real;
                    scale = next;
                    updateMatrix();
                    invalidate();
                    return true;
                }
            });
        }

        void setBitmap(Bitmap bmp) { this.bitmap = bmp; }

        @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            fitCenter();
        }

        private void fitCenter() {
            if (bitmap == null || getWidth() == 0 || getHeight() == 0) return;
            float sx = (float) getWidth() / bitmap.getWidth();
            float sy = (float) getHeight() / bitmap.getHeight();
            scale = Math.min(sx, sy);
            transX = (getWidth() - bitmap.getWidth() * scale) / 2f;
            transY = (getHeight() - bitmap.getHeight() * scale) / 2f;
            updateMatrix();
        }

        private void updateMatrix() {
            matrix.reset();
            matrix.postScale(scale, scale);
            matrix.postTranslate(transX, transY);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            scaleDetector.onTouchEvent(event);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastX = event.getX();
                    lastY = event.getY();
                    long now = System.currentTimeMillis();
                    if (now - lastTap < 280) {
                        if (scale > 1.5f) fitCenter();
                        else {
                            scale = 2.2f;
                            transX = event.getX() - (event.getX() - transX) * 2.2f;
                            transY = event.getY() - (event.getY() - transY) * 2.2f;
                            updateMatrix();
                        }
                        invalidate();
                    }
                    lastTap = now;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!scaleDetector.isInProgress()) {
                        transX += event.getX() - lastX;
                        transY += event.getY() - lastY;
                        updateMatrix();
                        invalidate();
                    }
                    lastX = event.getX();
                    lastY = event.getY();
                    break;
            }
            return true;
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (bitmap != null) canvas.drawBitmap(bitmap, matrix, null);
        }
    }

    static class GifView extends View {
        private Movie movie;
        private long movieStart = 0;
        private float scaleFactor = 1f;
        private final Handler handler = new Handler(Looper.getMainLooper());
        private boolean running = false;
        private final Runnable frameRunner = new Runnable() {
            @Override public void run() {
                if (running) {
                    invalidate();
                    handler.postDelayed(this, 40);
                }
            }
        };

        GifView(Activity a) { super(a); }

        boolean load(File file) {
            try (InputStream in = new java.io.FileInputStream(file)) {
                movie = Movie.decodeStream(in);
                return movie != null;
            } catch (Exception e) {
                return false;
            }
        }

        void start() {
            running = true;
            movieStart = 0;
            handler.post(frameRunner);
        }

        void stop() {
            running = false;
            handler.removeCallbacksAndMessages(null);
        }

        @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (movie != null && movie.width() > 0 && movie.height() > 0) {
                scaleFactor = Math.min((float) w / movie.width(), (float) h / movie.height());
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (movie == null) return;
            if (movieStart == 0) movieStart = System.currentTimeMillis();
            int dur = movie.duration();
            int rel = dur > 0 ? (int) ((System.currentTimeMillis() - movieStart) % dur) : 0;
            movie.setTime(rel);
            canvas.save();
            canvas.translate((getWidth() - movie.width() * scaleFactor) / 2f,
                (getHeight() - movie.height() * scaleFactor) / 2f);
            canvas.scale(scaleFactor, scaleFactor);
            movie.draw(canvas, 0, 0);
            canvas.restore();
        }
    }

    /** 通用输入弹窗小工具 */
    public static EditText makeInput(Activity a, String hint, String value, boolean numberOnly) {
        EditText et = new EditText(a);
        et.setHint(hint);
        et.setText(value);
        et.setTextColor(0xFFE5E7EB);
        et.setHintTextColor(0xFF5A657A);
        et.setTextSize(14);
        if (numberOnly) et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xFF1A2232);
        bg.setCornerRadius(dp(a, 8));
        et.setBackground(bg);
        et.setPadding(dp(a, 10), dp(a, 6), dp(a, 10), dp(a, 6));
        return et;
    }
}

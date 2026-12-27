package com.zaiens.mediadl;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

public class GifConverter {
    public static class Options {
        public double startSec = 0;
        public double endSec = 5;      // <=0 表示到视频末尾（上限由 maxDurSec 控制）
        public int fps = 10;
        public int width = 360;        // 输出宽度，等比缩放
        public boolean loop = true;
        public int maxFrames = 300;    // 安全上限，防止超大文件耗尽资源
    }

    public interface Callback {
        void onProgress(int percent, String stage);
        boolean isCancelled();
    }

    /** 读取视频时长（毫秒），失败返回 0。 */
    public static long getDurationMs(Context ctx, Uri uri, String localPath) {
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            if (localPath != null) mmr.setDataSource(localPath);
            else mmr.setDataSource(ctx, uri);
            String d = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            return d == null ? 0 : Long.parseLong(d);
        } catch (Exception e) {
            return 0;
        } finally {
            try { mmr.release(); } catch (Exception ignored) {}
        }
    }

    /** 输出到 OutputStream（由调用方负责创建/关闭文件流），返回帧数。 */
    public static int convert(Context ctx, Uri uri, String localPath, Options opt, OutputStream out, Callback cb) throws Exception {
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        GifEncoder enc = null;
        try {
            if (localPath != null) mmr.setDataSource(localPath);
            else mmr.setDataSource(ctx, uri);
            String d = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            long durMs = d == null ? 5000 : Long.parseLong(d);
            if (durMs <= 0) durMs = 5000;

            int startMs = (int) Math.max(0, Math.round(opt.startSec * 1000));
            if (startMs >= durMs) startMs = 0;
            long endMs = opt.endSec > 0 ? Math.round(opt.endSec * 1000) : durMs;
            endMs = Math.min(endMs, durMs);
            if (endMs <= startMs) endMs = Math.min(durMs, startMs + 2000);

            int fps = Math.max(1, Math.min(30, opt.fps));
            long stepMs = Math.max(20, Math.round(1000.0 / fps));
            List<Long> times = new ArrayList<>();
            for (long t = startMs; t < endMs && times.size() < opt.maxFrames; t += stepMs) {
                times.add(t);
            }
            if (times.isEmpty()) throw new Exception("所选时间段内没有可提取的画面");

            long stepDur = times.size() > 1 ? (times.get(times.size() - 1) - times.get(0)) / (times.size() - 1) : stepMs;
            int delayCs = Math.max(2, (int) Math.round(stepDur / 10.0));

            boolean optionExact = Build.VERSION.SDK_INT >= 27;
            for (int i = 0; i < times.size(); i++) {
                if (cb != null) {
                    if (cb.isCancelled()) throw new InterruptedException("已取消转换");
                    cb.onProgress(i * 100 / times.size(), "抽帧与编码 " + (i + 1) + "/" + times.size());
                }
                long timeUs = times.get(i) * 1000L;
                Bitmap frame = null;
                if (optionExact) {
                    // Android 8.1+ 使用精确帧接口
                    frame = mmr.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST);
                } else {
                    frame = mmr.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST);
                }
                if (frame == null) continue;

                int outW = Math.max(16, opt.width);
                int outH = Math.max(16, Math.round(frame.getHeight() * (outW / (float) frame.getWidth())));
                outH = (outH / 2) * 2; // 偶数尺寸兼容性更好
                Bitmap scaled = Bitmap.createScaledBitmap(frame, outW, outH, true);
                if (scaled != frame) frame.recycle();

                if (enc == null) {
                    enc = new GifEncoder(out, scaled.getWidth(), scaled.getHeight(), delayCs, opt.loop);
                }
                enc.addFrame(scaled);
                scaled.recycle();
            }
            if (enc == null) throw new Exception("未能解码出任何视频帧");
            enc.finish();
            return times.size();
        } finally {
            try { mmr.release(); } catch (Exception ignored) {}
            try { out.flush(); } catch (Exception ignored) {}
        }
    }
}

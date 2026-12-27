package com.zaiens.mediadl;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

public class StorageHelper {
    public static Uri lastWrittenUri = null;

    public static OutputStream openDownloadStream(Activity activity, String name) throws Exception {
        lastWrittenUri = null;
        SharedPreferences prefs = activity.getSharedPreferences("media_dl", Context.MODE_PRIVATE);
        String tree = prefs.getString("download_tree_uri", "");
        if (tree != null && !tree.isEmpty()) {
            try {
                Uri treeUri = Uri.parse(tree);
                Uri dirUri = DocumentsContract.buildDocumentUriUsingTree(treeUri,
                    DocumentsContract.getTreeDocumentId(treeUri));
                Uri created = DocumentsContract.createDocument(activity.getContentResolver(), dirUri, mimeOf(name), name);
                if (created != null) {
                    OutputStream os = activity.getContentResolver().openOutputStream(created);
                    if (os != null) { lastWrittenUri = created; return os; }
                }
            } catch (Exception ignored) { }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
            cv.put(MediaStore.Downloads.MIME_TYPE, mimeOf(name));
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            Uri uri = activity.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri != null) {
                OutputStream os = activity.getContentResolver().openOutputStream(uri);
                if (os != null) { lastWrittenUri = uri; return os; }
            }
            throw new Exception("无法创建下载文件");
        } else {
            if (activity.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                activity.requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
            }
            File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            return new FileOutputStream(new File(dir, name));
        }
    }

    public static String mimeOf(String name) {
        String n = name.toLowerCase(java.util.Locale.US);
        if (n.endsWith(".ts")) return "video/mp2t";
        if (n.endsWith(".mp4")) return "video/mp4";
        if (n.endsWith(".gif")) return "image/gif";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        return "image/jpeg";
    }

    /** 将 Uri 对应的文件复制到缓存临时文件（供 Movie 播放本地 SAF GIF 使用）。 */
    public static File copyToCache(Activity activity, Uri uri, String suffix) throws Exception {
        File out = new File(activity.getCacheDir(), "tmp_view_" + System.currentTimeMillis() + suffix);
        try (java.io.InputStream in = activity.getContentResolver().openInputStream(uri);
             java.io.OutputStream os = new FileOutputStream(out)) {
            if (in == null) throw new Exception("无法读取文件流");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        }
        return out;
    }
}

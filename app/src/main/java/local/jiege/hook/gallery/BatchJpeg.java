package local.jiege.hook.gallery;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore.Images.Media;
import android.system.Os;
import android.widget.Toast;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import local.jiege.hook.common.Log;

/** One MediaStore query per group, never open or decode individual images on the menu thread. */
final class BatchJpeg {
    private static final String TAG = "BatchJpeg";
    private static final String CHANNEL = "omnicam_jpeg";
    private static final AtomicBoolean busy = new AtomicBoolean();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static List<Uri> filter(ContentResolver resolver, List<Uri> images) {
        Map<Long, Uri> ids = new LinkedHashMap<>();
        List<Uri> result = new ArrayList<>();
        for (Uri uri : images) {
            if ("media".equals(uri.getAuthority())) ids.put(ContentUris.parseId(uri), uri);
            else {
                String type = resolver.getType(uri);
                if ("image/heif".equals(type) || "image/heic".equals(type)) result.add(uri);
            }
        }
        List<Long> keys = new ArrayList<>(ids.keySet());
        for (int from = 0; from < keys.size(); from += 500) {
            StringBuilder where = new StringBuilder("_id IN (");
            for (int i = from; i < Math.min(from + 500, keys.size()); i++) {
                if (i != from) where.append(',');
                where.append(keys.get(i));
            }
            where.append(") AND (mime_type IN ('image/heic','image/heif') OR _display_name LIKE '%.heic' OR _display_name LIKE '%.heif')");
            try (Cursor c = resolver.query(Media.EXTERNAL_CONTENT_URI, new String[]{Media._ID}, where.toString(), null, null)) {
                if (c != null) while (c.moveToNext()) result.add(ids.get(c.getLong(0)));
            }
        }
        return result;
    }

    static boolean start(Context context, List<Uri> selected) {
        Context app = context.getApplicationContext();
        if (selected.isEmpty()) return false;
        if (!busy.compareAndSet(false, true)) {
            Toast.makeText(context, "正在转换上一批照片", Toast.LENGTH_SHORT).show();
            return false;
        }
        List<Uri> batch = new ArrayList<>(selected);
        int total = batch.size();
        AtomicInteger done = new AtomicInteger(), failed = new AtomicInteger();
        long began = android.os.SystemClock.elapsedRealtime();
        progress(app, 0, total, 0);
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(2, total));
        for (Uri uri : batch) pool.execute(() -> {
            try {
                convert(app, uri);
            } catch (Exception | OutOfMemoryError e) {
                failed.incrementAndGet();
                Log.e(TAG, "conversion failed " + uri, e);
                android.util.Log.e(TAG, "conversion failed " + uri, e);
            } finally {
                MAIN.post(() -> {
                    int count = done.incrementAndGet();
                    if (count == total) {
                        busy.set(false);
                        android.util.Log.i(TAG, "converted " + (total - failed.get()) + "/" + total + " in "
                                + (android.os.SystemClock.elapsedRealtime() - began) + " ms");
                    }
                    progress(app, count, total, failed.get());
                });
            }
        });
        pool.shutdown();
        return true;
    }

    private static void progress(Context context, int done, int total, int failed) {
        boolean finished = done == total;
        String text = finished ? "已转换 " + (total - failed) + " 张" + (failed == 0 ? "" : "，" + failed + " 张未转换")
                : "正在转换 " + done + "/" + total;
        if (finished) Toast.makeText(context, text, Toast.LENGTH_SHORT).show();
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (done == 0) manager.createNotificationChannel(new NotificationChannel(CHANNEL, "转为JPEG", NotificationManager.IMPORTANCE_LOW));
        manager.notify(TAG, 1, new Notification.Builder(context, CHANNEL).setSmallIcon(context.getApplicationInfo().icon)
                .setContentTitle("转为JPEG").setContentText(text).setOngoing(!finished).setOnlyAlertOnce(true)
                .setProgress(finished ? 0 : total, finished ? 0 : done, false).build());
    }

    private static File file(ContentResolver resolver, Uri uri) throws IOException {
        try (Cursor c = resolver.query(uri, new String[]{Media.DATA}, null, null, null)) {
            if (c == null || !c.moveToFirst() || c.isNull(0)) throw new IOException("No local image " + uri);
            return new File(c.getString(0));
        }
    }

    private static void rename(ContentResolver resolver, Uri uri, String name, String type) throws IOException {
        ContentValues values = new ContentValues();
        values.put(Media.DISPLAY_NAME, name);
        values.put(Media.MIME_TYPE, type);
        if (resolver.update(uri, values, null, null) != 1) throw new IOException("MediaStore rename failed");
    }

    private static void convert(Context app, Uri uri) throws Exception {
        ContentResolver resolver = app.getContentResolver();
        File source = file(resolver, uri);
        String oldName = source.getName();
        String name = oldName.substring(0, oldName.lastIndexOf('.')) + ".jpg";
        File target = new File(source.getParentFile(), name);
        if (target.exists()) throw new IOException("JPEG already exists: " + name);
        String mime = resolver.getType(uri);
        File stage = File.createTempFile(".omnicam-", ".jpg", source.getParentFile());
        try {
            HeifJpeg.convert(source, stage);
            if (target.exists()) throw new IOException("JPEG already exists: " + name);
            // Let MediaStore move the original row first. Until the final same-directory
            // rename succeeds the original bytes are still present and can be renamed back.
            rename(resolver, uri, name, "image/jpeg");
            try {
                target = file(resolver, uri);
                if (!target.exists() || source.equals(target)) throw new IOException("Image not renamed");
                Os.rename(stage.getPath(), target.getPath());
            } catch (Exception e) {
                rename(resolver, uri, oldName, mime);
                throw e;
            }
            MediaScannerConnection.scanFile(app, new String[]{target.getPath()}, new String[]{"image/jpeg"}, null);
        } finally {
            if (stage.exists() && !stage.delete()) Log.i(TAG, "temporary file " + stage);
        }
    }
}

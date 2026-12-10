package com.flipyear.album;

import android.Manifest;
import android.app.Activity;
import android.content.ContentUris;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.webkit.WebResourceResponse;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** 系统照片与视频的本地索引及按需封面，不读取定位、不上传原始媒体。 */
final class MediaLibrary {
    interface Callback { void script(String code); }
    private final Activity activity;
    private final Callback callback;
    private volatile long generation;
    private boolean scanning;
    private String queuedCheckpoint;
    private static final String PARTIAL = "android.permission.READ_MEDIA_VISUAL_USER_SELECTED";

    MediaLibrary(Activity owner, Callback sink) { activity = owner; callback = sink; }

    private boolean granted(String permission) { return activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED; }

    String typeAccess(boolean video) {
        return MediaPolicy.access(Build.VERSION.SDK_INT, granted(Manifest.permission.READ_MEDIA_IMAGES),
            granted(Manifest.permission.READ_MEDIA_VIDEO), granted(PARTIAL), granted(Manifest.permission.READ_EXTERNAL_STORAGE), video);
    }

    String access() { return MediaPolicy.combined(typeAccess(false), typeAccess(true)); }
    String accessFingerprint() { return typeAccess(false) + "/" + typeAccess(true); }
    JSONObject accessDetails() {
        JSONObject result = new JSONObject();
        try { result.put("images", typeAccess(false)); result.put("videos", typeAccess(true)); }
        catch (Exception ignored) { }
        return result;
    }

    void requestScan() {
        if ("full".equals(access())) { scan(); return; }
        if (Build.VERSION.SDK_INT >= 34) activity.requestPermissions(new String[] {Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, PARTIAL}, 103);
        else if (Build.VERSION.SDK_INT >= 33) activity.requestPermissions(new String[] {Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO}, 103);
        else activity.requestPermissions(new String[] {Manifest.permission.READ_EXTERNAL_STORAGE}, 103);
    }

    void permissionResult() {
        if ("denied".equals(access())) {
            long rejected = cancelScan();
            callback.script("window.finishGalleryImport?.('denied','未获得照片权限，仍可手动制作相册。',null," + rejected + ")");
        } else {
            long invalidated = cancelScan();
            callback.script("window.onGalleryPermissionChanged?.(" + invalidated + ",false)");
            scan();
        }
    }

    synchronized long cancelScan() {
        queuedCheckpoint = null;
        return ++generation;
    }

    void scan() { scan(""); }

    synchronized void scan(String knownCheckpoint) {
        String checkpoint = knownCheckpoint != null && knownCheckpoint.matches("[a-zA-Z0-9_-]{43}") ? knownCheckpoint : "";
        if (scanning) {
            // A manual or permission-driven request takes priority over an automatic refresh.
            if (!"".equals(queuedCheckpoint)) queuedCheckpoint = checkpoint;
            return;
        }
        scanning = true;
        final long token = ++generation;
        new Thread(() -> runScan(token, checkpoint), "flipyear-media-index").start();
    }

    private String currentCheckpoint(String fingerprint) {
        if (Build.VERSION.SDK_INT < 30 || !"full/full".equals(fingerprint)) return "";
        try {
            ArrayList<String> volumes = new ArrayList<>(MediaStore.getExternalVolumeNames(activity));
            if (volumes.isEmpty()) return "";
            Collections.sort(volumes);
            JSONArray snapshot = new JSONArray().put("flipyear-index-v1").put(Build.FINGERPRINT).put(TimeZone.getDefault().getID());
            for (String volume : volumes) {
                String version = MediaStore.getVersion(activity, volume);
                if (version == null) return "";
                snapshot.put(new JSONArray().put(volume).put(version).put(MediaStore.getGeneration(activity, volume)));
            }
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(snapshot.toString().getBytes(StandardCharsets.UTF_8));
            return android.util.Base64.encodeToString(hash, android.util.Base64.URL_SAFE | android.util.Base64.NO_PADDING | android.util.Base64.NO_WRAP);
        } catch (Exception ignored) {
            return "";
        }
    }

    private void runScan(long token, String knownCheckpoint) {
        String fingerprint = accessFingerprint();
        String start = currentCheckpoint(fingerprint), completed = "", error = null;
        boolean unchanged = !start.isEmpty() && start.equals(knownCheckpoint) && fingerprint.equals(accessFingerprint());
        try {
            if (!unchanged && token == generation) {
                callback.script("window.beginGalleryImport?.(" + token + ")");
                if (!"denied".equals(typeAccess(false))) scanCollection(false, token);
                if (token == generation && !"denied".equals(typeAccess(true))) scanCollection(true, token);
                if (token == generation && !start.isEmpty() && start.equals(currentCheckpoint(accessFingerprint()))) completed = start;
            } else if (unchanged) {
                completed = start;
            }
            if (!fingerprint.equals(accessFingerprint())) error = "照片授权已变化，请重新扫描。";
        } catch (Exception e) {
            android.util.Log.e("FlipYear", "系统相册索引失败", e);
            error = "读取中断，请检查照片权限后重新扫描。";
        } finally {
            synchronized (this) {
                if (token == generation) {
                    String code = "window.finishGalleryImport?.(" + JSONObject.quote(access()) + "," +
                        (error == null ? "null" : JSONObject.quote(error)) + "," + accessDetails() + "," + token + "," +
                        JSONObject.quote(error == null ? completed : "") + "," + (unchanged && error == null) + ")";
                    callback.script(code);
                }
                scanning = false;
                String next = queuedCheckpoint;
                queuedCheckpoint = null;
                if (next != null) scan(next);
            }
        }
    }

    private void scanCollection(boolean video, long token) throws Exception {
        Uri collection = video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        String[] projection = {"_id", "datetaken", "date_added", "date_modified", "_display_name", "bucket_display_name", video ? "duration" : "width"};
        try (Cursor c = activity.getContentResolver().query(collection, projection, null, null, "datetaken DESC, _id DESC")) {
            if (c == null) throw new java.io.IOException("无法读取系统影像索引");
            JSONArray batch = new JSONArray();
            SimpleDateFormat formatter = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            while (token == generation && c.moveToNext()) {
                long id = c.getLong(0), taken = c.getLong(1), added = c.getLong(2), changed = c.getLong(3);
                JSONObject p = new JSONObject();
                p.put("id", video ? "device-video-" + id : "device-" + id);
                p.put("kind", video ? "video" : "photo");
                p.put("src", "https://flipyear.local/media/" + (video ? "video/" : "") + id + "?v=" + Math.max(0, changed));
                p.put("durationMs", video ? Math.max(0, c.getLong(6)) : 0);
                p.put("date", taken > 0 || added > 0 ? formatter.format(new Date(taken > 0 ? taken : added * 1000L)) : "");
                p.put("dateSource", taken > 0 ? "taken" : added > 0 ? "added" : "unknown");
                p.put("filename", c.getString(4)); p.put("bucket", c.getString(5)); p.put("caption", "");
                batch.put(p);
                if (batch.length() >= 200) { sendBatch(batch, token); batch = new JSONArray(); }
            }
            if (batch.length() > 0) sendBatch(batch, token);
        }
    }

    private void sendBatch(JSONArray batch, long token) {
        if (token == generation) callback.script("window.receiveGalleryBatch?.(" + batch + "," + token + ")");
    }

    JSONArray selectedMetadata(Uri[] uris) {
        JSONArray result = new JSONArray();
        if (uris == null) return result;
        for (Uri uri : uris) {
            JSONObject p = new JSONObject();
            try { p.put("date", selectedPhotoDate(uri, null)); } catch (Exception ignored) { }
            result.put(p);
        }
        return result;
    }

    String selectedPhotoDate(Uri uri, File localCopy) {
        try (Cursor c = activity.getContentResolver().query(uri, new String[] {MediaStore.Images.Media.DATE_TAKEN}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getLong(0) > 0)
                return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(c.getLong(0)));
        } catch (Exception ignored) { }
        try (InputStream stream = localCopy == null ? activity.getContentResolver().openInputStream(uri) : new FileInputStream(localCopy)) {
            String original = new ExifInterface(stream).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL);
            if (original != null && original.matches("\\d{4}:\\d{2}:\\d{2}.*")) return original.substring(0, 10).replace(':', '-');
        } catch (Exception ignored) { }
        return "";
    }

    WebResourceResponse image(Uri request) {
        try {
            String idPart = request.getLastPathSegment();
            if (idPart == null || !idPart.matches("[0-9]{1,20}")) return missingImage();
            long id = Long.parseLong(idPart);
            boolean video = request.getPath() != null && request.getPath().matches("/media/video/[0-9]{1,20}");
            if (!video && (request.getPath() == null || !request.getPath().matches("/media/[0-9]{1,20}"))) return missingImage();
            Uri source = ContentUris.withAppendedId(video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
            // 每次请求先让系统验证 URI 访问权，避免缓存绕过部分授权或源文件删除。
            try (InputStream check = activity.getContentResolver().openInputStream(source)) {
                if (check == null) return missingImage();
            }
            String size = request.getQueryParameter("size");
            boolean full = !video && "full".equals(size);
            android.app.ActivityManager memory = (android.app.ActivityManager) activity.getSystemService(android.content.Context.ACTIVITY_SERVICE);
            int detailEdge = memory != null && memory.isLowRamDevice() ? 2048 : 3072;
            int edge = "thumb".equals(size) ? 320 : video ? 640 : full ? detailEdge : 1600;
            String version = request.getQueryParameter("v");
            if (version == null || !version.matches("[0-9]{1,20}")) version = "0";
            String name = (video ? "video-" : "") + id + "-" + version + "-" + edge + ".jpg";
            InputStream stream = PreviewCache.forRoot(activity.getCacheDir()).open(false, name, output -> {
                Bitmap image = preview(source, edge, video, id);
                try {
                    if (!image.compress(Bitmap.CompressFormat.JPEG, 85, output)) throw new java.io.IOException("无法生成预览");
                } finally { image.recycle(); }
            });
            return uncached("image/jpeg", null, stream);
        } catch (Exception | OutOfMemoryError e) {
            // Let the viewer fall back to its standard-size preview if detail decoding fails.
            if ("full".equals(request.getQueryParameter("size")))
                return uncached("image/jpeg", null, new ByteArrayInputStream(new byte[0]));
            return missingImage();
        }
    }

    static WebResourceResponse uncached(String mime, String encoding, InputStream stream) {
        return new WebResourceResponse(mime, encoding, 200, "OK",
            java.util.Collections.singletonMap("Cache-Control", "no-store"), stream);
    }

    private Bitmap preview(Uri source, int edge, boolean video, long id) throws Exception {
        if (edge == 320 && Build.VERSION.SDK_INT >= 29) {
            try {
                Bitmap thumbnail = activity.getContentResolver().loadThumbnail(source, new android.util.Size(edge, edge), null);
                if (thumbnail != null) return thumbnail;
            } catch (java.io.IOException | UnsupportedOperationException ignored) { }
        }
        return video ? videoPoster(source, id, edge) : PhotoDecoder.decode(activity.getContentResolver(), source, edge);
    }

    private Bitmap videoPoster(Uri source, long id, int edge) throws Exception {
        Bitmap image;
        if (Build.VERSION.SDK_INT >= 27) {
            android.media.MediaMetadataRetriever retriever = new android.media.MediaMetadataRetriever();
            try {
                retriever.setDataSource(activity, source);
                image = retriever.getScaledFrameAtTime(-1, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, edge, edge);
            } finally { retriever.release(); }
        } else {
            // API 26 has no scaled frame extraction; the platform thumbnail is already bounded.
            image = MediaStore.Video.Thumbnails.getThumbnail(activity.getContentResolver(), id, MediaStore.Video.Thumbnails.MINI_KIND, null);
        }
        if (image == null) throw new java.io.IOException("视频封面不可用");
        return image;
    }

    private WebResourceResponse missingImage() {
        String svg = "<svg xmlns='http://www.w3.org/2000/svg' width='240' height='240'><rect width='240' height='240' fill='#d9d1c2'/><text x='120' y='125' text-anchor='middle' fill='#736b5c' font-size='14'>Photo unavailable</text></svg>";
        return uncached("image/svg+xml", "UTF-8", new ByteArrayInputStream(svg.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
}

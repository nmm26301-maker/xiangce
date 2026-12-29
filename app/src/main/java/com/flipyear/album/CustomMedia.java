package com.flipyear.album;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Build;
import android.provider.OpenableColumns;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceResponse;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Private video copies and self-contained album archives, transported through SAF. */
public final class CustomMedia {
    private static final int PICK = 211, EXPORT = 212, RESTORE = 213, PHOTOS = 214, PAIR = 216, EXPORT_ENCRYPTED = 217, RESTORE_ENCRYPTED = 218;
    private static final int ALBUM_PHOTO_LIMIT = 1000, JOURNAL_PHOTO_LIMIT = 20;
    private final Activity activity;
    private final MediaLibrary.Callback sink;
    // One application-wide queue also protects copies during Activity recreation.
    private static final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>());
    private static final AtomicBoolean busy = new AtomicBoolean();
    private String target, pairPage;
    private int pickerCode;
    private int photoLimit;
    private String albumOriginals;
    private char[] archivePassword;
    private volatile String pendingToken;
    private static volatile PhotoImport activeImport;
    private static volatile java.lang.ref.WeakReference<CustomMedia> currentOwner = new java.lang.ref.WeakReference<>(null);

    // The worker owns the cursor. The WebView can only request a stop between files.
    private static final class PhotoImport {
        final String book;
        final List<Uri> sources;
        final int capacity;
        final PhotoBatch batch;
        final JSONArray skipped = new JSONArray();
        final boolean journal;
        int position, saved;
        volatile boolean stopped;
        boolean more;

        PhotoImport(String book, List<Uri> sources, int capacity, PhotoBatch batch) {
            this.book = book;
            this.sources = sources;
            this.capacity = capacity;
            this.batch = batch;
            journal = book.startsWith("day:");
        }
    }

    @JavascriptInterface public void stopPhotoImport() {
        PhotoImport job = activeImport;
        if (job != null && !job.journal) job.stopped = true;
    }

    @JavascriptInterface public boolean photoImportActive() {
        return activeImport != null;
    }

    private void notifyOwner(String script) {
        CustomMedia owner = currentOwner.get();
        if (owner != null) owner.sink.script(script);
    }

    CustomMedia(Activity owner, MediaLibrary.Callback callback) {
        activity = owner; sink = callback;
        currentOwner = new java.lang.ref.WeakReference<>(this);
        pendingToken = owner.getSharedPreferences("album-media", 0).getString("pending", "");
        if (!pendingToken.isEmpty() || activeImport != null) busy.set(true);
        else if (worker.getActiveCount() == 0 && worker.getQueue().isEmpty()) busy.set(false);
    }

    static File file(Activity activity, String id) throws IOException {
        if (!AlbumArchive.validId(id)) throw new IOException("视频编号无效");
        File folder = new File(activity.getFilesDir(), "album-videos");
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("无法创建视频目录");
        return new File(folder, id + ".bin");
    }

    private File resultFile(String token) { return new File(activity.getFilesDir(), "album-result-" + token + ".json"); }
    void restoreTarget(android.os.Bundle saved) {
        if (saved != null) {
            target = saved.getString("albumVideoTarget"); pairPage = saved.getString("albumPairPage");
            pickerCode = saved.getInt("albumPickerCode", 0);
            photoLimit = saved.getInt("albumPhotoLimit", JOURNAL_PHOTO_LIMIT);
            byte[] originals = saved.getByteArray("albumOriginals");
            if (originals != null) albumOriginals = new String(originals, StandardCharsets.UTF_8);
            if (pickerCode != 0) busy.set(true);
        }
    }
    void saveTarget(android.os.Bundle out) {
        out.putString("albumVideoTarget", target); out.putString("albumPairPage", pairPage);
        out.putInt("albumPickerCode", pickerCode);
        out.putInt("albumPhotoLimit", photoLimit);
        if (pickerCode == PHOTOS && albumOriginals != null)
            out.putByteArray("albumOriginals", albumOriginals.getBytes(StandardCharsets.UTF_8));
    }
    private File exportDraft() { return new File(activity.getFilesDir(), "album-export-draft.json"); }
    private boolean claim() { return busy.compareAndSet(false, true); }
    private void error(String message) {
        busy.set(false);
        notifyOwner("window.onAlbumMediaError && window.onAlbumMediaError(" + JSONObject.quote(message) + ")");
    }
    private void launch(Intent intent, int code) {
        activity.runOnUiThread(() -> {
            pickerCode = code;
            try { activity.startActivityForResult(intent, code); }
            catch (Exception e) { pickerCode = 0; if (code == EXPORT || code == EXPORT_ENCRYPTED) exportDraft().delete(); clearArchivePassword(); error("系统文件选择器不可用"); }
        });
    }

    @JavascriptInterface public void chooseVideos(String bookId) {
        if (!claim()) { sink.script("window.onAlbumMediaError && window.onAlbumMediaError('请先完成当前视频操作')"); return; }
        if (bookId == null || bookId.isEmpty() || bookId.length() > 100) { error("相册编号无效"); return; }
        target = bookId;
        launch(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), PICK);
    }

    @JavascriptInterface public void saveArchive(String json) { prepareArchive(json, null); }
    @JavascriptInterface public void saveEncryptedArchive(String json, String password) { prepareArchive(json, password == null ? "" : password); }

    private void prepareArchive(String json, String password) {
        if (!claim()) { sink.script("window.onAlbumMediaError && window.onAlbumMediaError('请先完成当前媒体操作')"); return; }
        final boolean encrypted = password != null;
        worker.execute(() -> {
            try {
                if (encrypted) {
                    archivePassword = password.toCharArray();
                    EncryptedArchive.requirePassword(archivePassword);
                }
                if (json == null || json.getBytes(StandardCharsets.UTF_8).length > AlbumArchive.MAX_MANIFEST) throw new IOException("相册说明超过 32MB，请逐本导出");
                referenced(new JSONObject(json));
                File temp = File.createTempFile("album-export-", ".tmp", activity.getFilesDir());
                try {
                    try (FileOutputStream out = new FileOutputStream(temp)) { out.write(json.getBytes(StandardCharsets.UTF_8)); out.getFD().sync(); }
                    if (!temp.renameTo(exportDraft())) throw new IOException("无法保留备份会话");
                } finally { temp.delete(); }
                String extension = encrypted ? ".fya" : ".zip";
                launch(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(encrypted ? "application/octet-stream" : "application/zip")
                    .putExtra(Intent.EXTRA_TITLE, "FlipYear-" + new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()) + extension),
                    encrypted ? EXPORT_ENCRYPTED : EXPORT);
            } catch (Exception e) { exportDraft().delete(); clearArchivePassword(); error("备份无法准备：" + e.getMessage()); }
        });
    }

    private void clearArchivePassword() {
        if (archivePassword != null) Arrays.fill(archivePassword, '\0');
        archivePassword = null;
    }

    @JavascriptInterface public void choosePhotos(String bookId, int remainingPages) {
        openPhotoPicker(bookId, remainingPages, null);
    }

    @JavascriptInterface public void chooseDistinctPhotos(String bookId, int remainingPages, String originals) {
        openPhotoPicker(bookId, remainingPages, originals);
    }

    private void openPhotoPicker(String bookId, int remainingPages, String originals) {
        if (!claim()) { sink.script("window.onAlbumMediaError('请先完成当前媒体操作')"); return; }
        if (bookId == null || bookId.isEmpty() || bookId.length() > 100) { error("相册编号无效"); return; }
        if (originals != null && originals.length() > 130000) { error("相册原片索引过大"); return; }
        albumOriginals = originals;
        if (remainingPages < 1) { error("这本相册已满"); return; }
        target = bookId;
        photoLimit = Math.min(remainingPages, bookId.startsWith("day:") ? JOURNAL_PHOTO_LIMIT : ALBUM_PHOTO_LIMIT);
        launch(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), PHOTOS);
    }

    @JavascriptInterface public void pairVideo(String bookId, String pageId) {
        if (!claim()) { sink.script("window.onAlbumMediaError('请先完成当前媒体操作')"); return; }
        if (bookId == null || bookId.isEmpty() || bookId.length() > 100 || pageId == null || pageId.isEmpty() || pageId.length() > 100) { error("照片编号无效"); return; }
        target = bookId; pairPage = pageId;
        launch(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*"), PAIR);
    }

    private PhotoBatch startBatch(String originals) throws Exception {
        PhotoBatch batch = new PhotoBatch(originals != null, AlbumArchive.MAX_TOTAL);
        if (originals != null) {
            JSONObject index = new JSONObject(originals);
            for (Iterator<String> keys = index.keys(); keys.hasNext();) {
                String hash = keys.next();
                String id = index.optString(hash);
                if (AlbumArchive.photoId(id) && hash.matches("[a-f0-9]{64}"))
                    batch.remember(hash, file(activity, id));
            }
        }
        return batch;
    }

    private static final class PhotoSource {
        String name;
        long size = -1;
        PhotoSource(int position) { name = "第 " + position + " 张"; }
    }

    private PhotoSource describePhoto(Uri uri, int position) {
        PhotoSource source = new PhotoSource(position);
        String[] columns = {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        try (Cursor c = activity.getContentResolver().query(uri, columns, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int nameIndex = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int sizeIndex = c.getColumnIndex(OpenableColumns.SIZE);
                String name = nameIndex < 0 ? null : c.getString(nameIndex);
                if (name != null && !name.isEmpty()) source.name = name.substring(0, Math.min(500, name.length()));
                if (sizeIndex >= 0 && !c.isNull(sizeIndex)) source.size = c.getLong(sizeIndex);
            }
        } catch (RuntimeException ignored) { }
        return source;
    }

    private void importPhotos(String book, List<Uri> sources, int limit, String originals) {
        try {
            int selectionLimit = book != null && book.startsWith("day:") ? JOURNAL_PHOTO_LIMIT : ALBUM_PHOTO_LIMIT;
            if (book == null || sources.isEmpty() || sources.size() > selectionLimit)
                throw new IOException("本次请选择 1 至 " + selectionLimit + " 张原片");
            activeImport = new PhotoImport(book, sources, limit, startBatch(originals));
            copyNextBatch(activeImport);
        } catch (Exception e) {
            activeImport = null;
            error("无法开始原片导入：" + e.getMessage());
        }
    }

    private void copyNextBatch(PhotoImport job) {
        List<File> created = new ArrayList<>();
        try {
            JSONArray pages = new JSONArray();
            MediaLibrary library = new MediaLibrary(activity, sink);
            job.batch.nextBatch();
            while (job.position < job.sources.size() && !job.stopped) {
                int number = job.position + 1;
                Uri uri = job.sources.get(job.position);
                boolean valid = uri != null && "content".equals(uri.getScheme());
                PhotoSource source = valid ? describePhoto(uri, number) : new PhotoSource(number);
                if (!job.journal && job.batch.needsCheckpoint(source.size)) break;
                notifyOwner("window.onAlbumMediaProgress?.(" + number + "," + job.sources.size()
                    + "," + job.saved + "," + !job.journal + ")");
                String reason;
                if (job.saved + pages.length() >= job.capacity) reason = "相册页数已满";
                else if (!valid) reason = "文件地址不可用";
                else if (job.batch.limit() == 0) reason = "本批已满 512 MB";
                else reason = importPhoto(uri, source, job.batch, library, pages, created);
                if (reason != null) job.skipped.put(new JSONObject().put("name", source.name).put("reason", reason));
                job.position++;
            }
            job.more = !job.stopped && job.position < job.sources.size();
            JSONObject result = new JSONObject().put("type", "importPhotos").put("target", job.book)
                .put("pages", pages).put("savedBefore", job.saved).put("processed", job.position)
                .put("selected", job.sources.size()).put("more", job.more).put("skipped", job.skipped);
            emit(result, created);
            job.saved += pages.length();
        } catch (Exception e) {
            for (File f : created) f.delete();
            activeImport = null;
            error("导入中断，已保存 " + job.saved + " 张。" + e.getMessage());
        }
    }

    private String importPhoto(Uri uri, PhotoSource source, PhotoBatch batch, MediaLibrary library,
                               JSONArray pages, List<File> created) throws Exception {
        String id = "local-photo-" + UUID.randomUUID();
        File dest = file(activity, id);
        if (!dest.createNewFile()) throw new IOException("无法创建原片副本");
        created.add(dest);
        boolean accepted = false;
        try {
            OriginalBytes.Identity identity;
            try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
                identity = batch.copy(in, dest, source.size);
            }
            if (batch.duplicate(identity)) return "与当前相册或本批原片重复";
            android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(dest.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outMimeType == null)
                return "系统无法预览此格式";
            JSONObject page = new JSONObject().put("id", UUID.randomUUID().toString()).put("kind", "photo").put("originalId", id)
                .put("originalBytes", identity.size).put("originalSha256", identity.checksum).put("originalMime", bounds.outMimeType)
                .put("width", bounds.outWidth).put("height", bounds.outHeight).put("src", posterUrl(id)).put("caption", "").put("layout", "classic")
                .put("filename", source.name).put("date", library.selectedPhotoDate(uri, dest));
            pages.put(page);
            batch.accept(identity);
            accepted = true;
            return null;
        } catch (OriginalBytes.SizeLimitException e) {
            return batch.limit() < AlbumArchive.MAX_VIDEO ? "超出本批剩余容量，请分批导入" : "单张超过 250 MB";
        } catch (SecurityException e) {
            return "无法访问，请重新授权";
        } catch (IOException | RuntimeException e) {
            return "读取、保存或校验失败，请检查文件和可用空间";
        } finally {
            if (!accepted) {
                if (!dest.delete()) throw new IOException("无法清理未导入的副本");
                created.remove(created.size() - 1);
            }
        }
    }

    boolean aiMediaBusy() { return busy.get(); }

    void importEnhanced(String token,String book,String date,String name){
        try{
            JSONObject item=new JSONObject().put("token",token).put("date",date).put("name",name);
            importEnhancedBatch(book,new JSONArray().put(item).toString());
        }catch(JSONException e){notifyOwner("window.onAlbumMediaError?.('高清副本信息无效')");}
    }

    /** Only staged UUID files can become independent album pages. One durable result per batch. */
    void importEnhancedBatch(String book,String raw){
        final JSONArray items;
        try{
            if(raw==null||raw.length()>100000)throw new IOException();
            items=new JSONArray(raw);
            if(items.length()<1||items.length()>50)throw new IOException();
        }catch(Exception e){notifyOwner("window.onAlbumMediaError?.('高清副本清单无效')");return;}
        if(book==null||book.isEmpty()||book.length()>100||(book.startsWith("day:")&&items.length()!=1)||!claim()){
            clearEnhanced(items);
            notifyOwner("window.onAlbumMediaError?.('目标相册不可用或正在处理其他媒体，原片已保留')");return;
        }
        worker.execute(()->{
            List<File> created=new ArrayList<>();
            try{
                JSONArray pages=new JSONArray(),skipped=new JSONArray();
                HashSet<String> seen=new HashSet<>();
                List<String> submittedRows=new ArrayList<>();
                for(int i=0;i<items.length();i++){
                    JSONObject entry=items.getJSONObject(i);
                    String token=entry.optString("token"),date=entry.optString("date"),name=entry.optString("name");
                    int before=created.size();
                    try{
                        if(!seen.add(token))throw new IOException("重复副本");
                        File staged=AiUpscaleActivity.staged(activity,token);
                        if(!staged.isFile())throw new IOException("临时副本已失效");
                        pages.put(copyEnhanced(staged,name,date,created));
                        String row=entry.optString("checkpoint");
                        if(row.matches("[0-9a-f-]{36}"))submittedRows.add(row);
                    }catch(Exception problem){
                        while(created.size()>before)created.remove(created.size()-1).delete();
                        skipped.put(new JSONObject().put("name",name).put("reason","PNG 未能保存或校验失败"));
                    }
                }
                if(pages.length()==0)throw new IOException("没有可导入的高清副本");
                JSONObject payload=new JSONObject().put("type","importPhotos").put("target",book)
                    .put("pages",pages).put("selected",items.length()).put("processed",items.length())
                    .put("savedBefore",0).put("more",false).put("skipped",skipped).put("aiCopies",true);
                emit(payload,created,submittedRows);
            }catch(Exception|OutOfMemoryError e){
                for(File file:created)file.delete();
                error("高清副本未能导入："+e.getMessage());
            }finally{clearEnhanced(items);}
        });
    }
    private void clearEnhanced(JSONArray items){
        for(int i=0;i<items.length();i++)try{AiUpscaleActivity.staged(activity,items.getJSONObject(i).getString("token")).delete();}catch(Exception ignored){}
    }
    private JSONObject copyEnhanced(File staged,String name,String date,List<File> created)throws Exception{
                String id = "local-photo-" + UUID.randomUUID();
                File dest = file(activity, id);
                if (!dest.createNewFile()) throw new IOException("独立副本创建失败");
                created.add(dest);
                OriginalBytes.Identity identity;
                try (InputStream in = new FileInputStream(staged); FileOutputStream out = new FileOutputStream(dest)) {
                    identity = OriginalBytes.transfer(in, out, AlbumArchive.MAX_VIDEO); out.getFD().sync();
                }
                OriginalBytes.verify(dest, identity.size, identity.checksum);
                android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeFile(dest.getAbsolutePath(), bounds);
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || !"image/png".equals(bounds.outMimeType))
                    throw new IOException("高清副本不是可用 PNG");
                String filename = name == null || name.isEmpty() ? "FlipYear_AI.png" : name.substring(0, Math.min(200, name.length()));
                String selectedDate = date != null && date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") ? date : "";
                JSONObject page = new JSONObject().put("id", UUID.randomUUID().toString()).put("kind", "photo")
                    .put("originalId", id).put("originalBytes", identity.size).put("originalSha256", identity.checksum)
                    .put("originalMime", "image/png").put("width", bounds.outWidth).put("height", bounds.outHeight)
                    .put("src", posterUrl(id)).put("caption", "").put("layout", "classic").put("filename", filename).put("date", selectedDate);
                return page;
    }

    private void verifyOriginals(JSONObject manifest, Map<String, File> files) throws Exception {
        JSONArray books = manifest.getJSONArray("books"); Map<String, String> checked = new HashMap<>();
        for (int b = 0; b < books.length(); b++) {
            JSONArray pages = books.getJSONObject(b).getJSONArray("pages");
            for (int p = 0; p < pages.length(); p++) {
                JSONObject page = pages.getJSONObject(p);
                if (page.has("originalId")) {
                    String id = page.getString("originalId");
                    File file = files.get(id); if (file == null) throw new IOException("原文件缺失");
                    if (!checked.containsKey(id)) checked.put(id, OriginalBytes.sha256(file));
                    if (file.length() != page.getLong("originalBytes") || !checked.get(id).equals(page.getString("originalSha256"))) throw new IOException("原文件完整性校验失败");
                }
            }
        }
    }

    @JavascriptInterface public void restoreArchive() { chooseArchive(null); }
    @JavascriptInterface public void restoreEncryptedArchive(String password) { chooseArchive(password == null ? "" : password); }

    private void chooseArchive(String password) {
        if (!claim()) { sink.script("window.onAlbumMediaError && window.onAlbumMediaError('请先完成当前媒体操作')"); return; }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        if (password == null) {
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {"application/zip", "application/x-zip-compressed", "application/octet-stream"});
            launch(intent, RESTORE);
        } else {
            archivePassword = password.toCharArray();
            try { EncryptedArchive.requirePassword(archivePassword); launch(intent, RESTORE_ENCRYPTED); }
            catch (IOException e) { clearArchivePassword(); error(e.getMessage()); }
        }
    }

    @JavascriptInterface public String resultUrl() {
        pendingToken = activity.getSharedPreferences("album-media", 0).getString("pending", "");
        String token = pendingToken;
        return token.isEmpty() ? "" : "https://flipyear.local/album-result/" + token;
    }

    @JavascriptInterface public void finishResult(String token, boolean keep) {
        if (token == null || !token.equals(pendingToken)) return;
        worker.execute(() -> {
            try {
                android.content.SharedPreferences prefs = activity.getSharedPreferences("album-media", 0);
                if (!token.equals(prefs.getString("pending", ""))) return;
                if (!keep) {
                    JSONArray ids = new JSONArray(activity.getSharedPreferences("album-media", 0).getString("created", "[]"));
                    for (int i = 0; i < ids.length(); i++) file(activity, ids.getString(i)).delete();
                }
                android.content.SharedPreferences.Editor completion=prefs.edit().remove("pending").remove("created");
                new BatchCheckpoint(activity).acknowledge(completion,keep);
                if (!completion.commit())
                    throw new IOException("无法保存导入进度");
                resultFile(token).delete();
                pendingToken = "";
                PhotoImport job = activeImport;
                if (keep && job != null && job.more) {
                    copyNextBatch(job);
                } else {
                    activeImport = null;
                    busy.set(false);
                }
            } catch (Exception e) {
                activeImport = null;
                notifyOwner("window.onAlbumMediaError?.('媒体操作收尾失败，请重新打开应用')");
            }
        });
    }

    @JavascriptInterface public void cleanup(String keptJson) {
        if (!claim()) { sink.script("window.onAlbumMediaError && window.onAlbumMediaError('请先完成当前视频操作')"); return; }
        worker.execute(() -> {
            try {
                JSONArray values = new JSONArray(keptJson); Set<String> kept = new HashSet<>();
                if (values.length() > 10000) throw new IOException("视频引用过多");
                for (int i = 0; i < values.length(); i++) { String id = values.getString(i); if (!AlbumArchive.validId(id)) throw new IOException("视频引用无效"); kept.add(id); }
                File folder = new File(activity.getFilesDir(), "album-videos"); File[] files = folder.listFiles(); int deleted = 0;
                if (files != null) for (File f : files) {
                    String name = f.getName(); String id = name.endsWith(".bin") ? name.substring(0, name.length() - 4) : "";
                    if (AlbumArchive.validId(id) && !kept.contains(id)) { if (!f.delete()) throw new IOException("部分副本无法清理，请重试"); deleted++; }
                }
                busy.set(false); sink.script("window.onAlbumCleanup && window.onAlbumCleanup(" + deleted + ")");
            } catch (Exception e) { error("清理未完成：" + e.getMessage()); }
        });
    }

    boolean handleResult(int code, int result, Intent data) {
        boolean exporting = code == EXPORT || code == EXPORT_ENCRYPTED;
        boolean encrypted = code == EXPORT_ENCRYPTED || code == RESTORE_ENCRYPTED;
        if (!exporting && code != RESTORE && code != RESTORE_ENCRYPTED && code != PICK && code != PHOTOS && code != PAIR) return false;
        pickerCode = 0;
        busy.set(true);
        if (result != Activity.RESULT_OK || data == null) { if (exporting) exportDraft().delete(); clearArchivePassword(); error("操作已取消，现有相册保留"); return true; }
        if (code == PICK || code == PHOTOS || code == PAIR) {
            List<Uri> sources = new ArrayList<>();
            if (data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) sources.add(data.getClipData().getItemAt(i).getUri());
            else if (data.getData() != null) sources.add(data.getData());
            final String book = target, paired = code == PAIR ? pairPage : null;
            final int limit = photoLimit;
            final String originals = albumOriginals;
            albumOriginals = null;
            if (code == PHOTOS) worker.execute(() -> importPhotos(book, sources, limit, originals));
            else worker.execute(() -> importVideos(book, sources, paired));
        } else if (data.getData() == null) { if (exporting) exportDraft().delete(); clearArchivePassword(); error("没有选择文件"); }
        else if (exporting) {
            final Uri destination = data.getData();
            worker.execute(() -> export(destination, encrypted));
        } else { final Uri source = data.getData(); worker.execute(() -> restore(source, encrypted)); }
        return true;
    }

    private void importVideos(String book, List<Uri> sources, String paired) {
        List<File> created = new ArrayList<>();
        try {
            if (book == null || sources.isEmpty() || sources.size() > 20 || paired != null && sources.size() != 1) throw new IOException("每批请选择 1–20 段视频");
            JSONArray pages = new JSONArray(); long total = 0;
            for (int i = 0; i < sources.size(); i++) {
                Uri uri = sources.get(i);
                if (!"content".equals(uri.getScheme())) throw new IOException("请选择系统文件中的视频");
                sink.script("window.onAlbumMediaProgress && window.onAlbumMediaProgress(" + (i + 1) + "," + sources.size() + ")");
                String id = "local-video-" + UUID.randomUUID(); File dest = file(activity, id);
                if (!dest.createNewFile()) throw new IOException("无法创建独立视频副本");
                created.add(dest);
                try (InputStream in = activity.getContentResolver().openInputStream(uri); FileOutputStream out = new FileOutputStream(dest)) {
                    long size = AlbumArchive.copy(in, out, Math.min(AlbumArchive.MAX_VIDEO, AlbumArchive.MAX_TOTAL - total));
                    if (size == 0) throw new IOException("视频文件为空"); total += size; out.getFD().sync();
                }
                JSONObject p = metadata(dest, id); String name = "视频";
                try (Cursor c = activity.getContentResolver().query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) { if (c != null && c.moveToFirst()) name = c.getString(0); }
                catch (Exception ignored) { }
                p.put("filename", name == null ? "视频" : name.substring(0, Math.min(500, name.length()))); pages.put(p);
            }
            JSONObject payload = new JSONObject().put("type", paired == null ? "import" : "pair").put("pageId", paired).put("target", book).put("pages", pages);
            emit(payload, created);
        } catch (Exception e) { for (File f : created) f.delete(); error("视频导入失败：" + e.getMessage()); }
    }

    private JSONObject metadata(File f, String id) throws Exception {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(f.getAbsolutePath());
            if (!"yes".equals(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO))) throw new IOException("无法识别视频格式");
            String rawDate = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE), date = "";
            if (rawDate != null && rawDate.matches("[0-9]{8}T[0-9]{6}\\.[0-9]{3}Z")) {
                SimpleDateFormat parser = new SimpleDateFormat("yyyyMMdd'T'HHmmss.SSS'Z'", Locale.US); parser.setTimeZone(TimeZone.getTimeZone("UTC")); parser.setLenient(false);
                try { date = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(parser.parse(rawDate)); } catch (Exception ignored) { }
            }
            long duration = 0; try { duration = Math.max(0, Long.parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION))); } catch (Exception ignored) { }
            return new JSONObject().put("id", UUID.randomUUID().toString()).put("videoId", id).put("kind", "video")
                .put("src", posterUrl(id)).put("durationMs", duration).put("date", date).put("caption", "").put("layout", "classic");
        } finally { r.release(); }
    }

    private void emit(JSONObject result, List<File> created) throws Exception {
        emit(result,created,Collections.emptyList());
    }
    private void emit(JSONObject result,List<File> created,List<String> submittedRows)throws Exception {
        String token = UUID.randomUUID().toString(); JSONArray ids = new JSONArray();
        for (File f : created) ids.put(f.getName().substring(0, f.getName().length() - 4));
        result.put("token", token).put("created", ids);
        File temp = File.createTempFile("album-result-", ".tmp", activity.getFilesDir());
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) { out.write(result.toString().getBytes(StandardCharsets.UTF_8)); out.getFD().sync(); }
            if (!temp.renameTo(resultFile(token))) throw new IOException("无法保留导入结果");
            android.content.SharedPreferences.Editor pending=activity.getSharedPreferences("album-media",0).edit().putString("pending",token).putString("created",ids.toString());
            BatchCheckpoint.submitted(pending,submittedRows);
            if(!pending.commit())throw new IOException("无法保留导入记录");
            pendingToken = token;
            notifyOwner("window.onAlbumMediaResult && window.onAlbumMediaResult()");
        } finally { temp.delete(); }
    }

    private Set<String> referenced(JSONObject manifest) throws Exception {
        if (!"flipyear".equals(manifest.optString("format")) || (manifest.optInt("version") != 2 && manifest.optInt("version") != 3)) throw new IOException("备份格式无效");
        JSONArray books = manifest.getJSONArray("books"); if (books.length() > 200) throw new IOException("相册数量超限");
        Set<String> ids = new LinkedHashSet<>(); int total = 0;
        for (int b = 0; b < books.length(); b++) {
            JSONArray pages = books.getJSONObject(b).getJSONArray("pages"); total += pages.length();
            if (pages.length() > 1000 || total > 3000) throw new IOException("照片页数量超限");
            for (int p = 0; p < pages.length(); p++) {
                JSONObject page = pages.getJSONObject(p);
                if ("video".equals(page.optString("kind"))) {
                    String id = page.getString("videoId"); if (!AlbumArchive.videoId(id)) throw new IOException("视频编号无效"); ids.add(id);
                }
                if (page.has("originalId")) {
                    String id = page.getString("originalId");
                    if ("video".equals(page.optString("kind")) || manifest.optInt("version") != 3 || !AlbumArchive.photoId(id) || !page.optString("originalSha256").matches("[0-9a-f]{64}") || page.optLong("originalBytes") <= 0) throw new IOException("原图引用无效");
                    ids.add(id);
                }
                if (page.has("liveVideoId")) {
                    String id = page.getString("liveVideoId");
                    if ("video".equals(page.optString("kind")) || manifest.optInt("version") != 3 || !AlbumArchive.videoId(id)) throw new IOException("实况视频引用无效"); ids.add(id);
                }
            }
        }
        if (ids.size() > AlbumArchive.MAX_FILES) throw new IOException("单份备份最多 200 个媒体原文件，请分册导出");
        return ids;
    }

    private void export(Uri destination, boolean encrypted) {
        String failure = null;
        try {
            if (encrypted) EncryptedArchive.requirePassword(archivePassword);
            ByteArrayOutputStream manifest = new ByteArrayOutputStream();
            try (InputStream in = new FileInputStream(exportDraft())) { AlbumArchive.copy(in, manifest, AlbumArchive.MAX_MANIFEST); }
            String json = new String(manifest.toByteArray(), StandardCharsets.UTF_8);
            Map<String, File> files = new LinkedHashMap<>(); for (String id : referenced(new JSONObject(json))) files.put(id, file(activity, id));
            verifyOriginals(new JSONObject(json), files);
            try (OutputStream out = activity.getContentResolver().openOutputStream(destination, "wt")) {
                if (out == null) throw new IOException("无法打开保存位置");
                AlbumArchive.write(encrypted ? EncryptedArchive.encrypt(out, archivePassword) : out, json.getBytes(StandardCharsets.UTF_8), files);
            }
        } catch (Exception e) { failure = "媒体备份未保存：" + e.getMessage(); }
        finally { exportDraft().delete(); clearArchivePassword(); }
        if (failure == null) {
            busy.set(false);
            sink.script("window.onAlbumArchiveSaved && window.onAlbumArchiveSaved(" + encrypted + ")");
        } else error(failure);
    }

    private void restore(Uri source, boolean encrypted) {
        File staging = new File(activity.getFilesDir(), "album-restore-" + UUID.randomUUID()); List<File> committed = new ArrayList<>();
        try {
            if (encrypted) EncryptedArchive.requirePassword(archivePassword);
            if (!staging.mkdir()) throw new IOException("无法创建恢复暂存目录");
            AlbumArchive.Restored restored;
            try (InputStream in = activity.getContentResolver().openInputStream(source)) {
                if (in == null) throw new IOException("无法读取备份文件");
                restored = AlbumArchive.read(encrypted ? EncryptedArchive.decrypt(in, archivePassword) : in, staging, bytes -> {
                    try { return referenced(new JSONObject(new String(bytes, StandardCharsets.UTF_8))); }
                    catch (Exception e) { throw new IOException("备份说明无效", e); }
                });
            }
            JSONObject backup = new JSONObject(new String(restored.manifest, StandardCharsets.UTF_8)); verifyOriginals(backup, restored.files); Map<String, String> remap = new HashMap<>();
            for (Map.Entry<String, File> item : restored.files.entrySet()) {
                String id = (AlbumArchive.photoId(item.getKey()) ? "local-photo-" : "local-video-") + UUID.randomUUID(); File dest = file(activity, id);
                if (dest.exists() || !item.getValue().renameTo(dest)) throw new IOException("无法提交恢复的视频");
                committed.add(dest); remap.put(item.getKey(), id);
            }
            JSONArray books = backup.getJSONArray("books");
            for (int b = 0; b < books.length(); b++) {
                JSONArray pages = books.getJSONObject(b).getJSONArray("pages");
                for (int p = 0; p < pages.length(); p++) {
                    JSONObject page = pages.getJSONObject(p);
                    if ("video".equals(page.optString("kind"))) { String id = remap.get(page.getString("videoId")); page.put("videoId", id).put("src", posterUrl(id)); }
                    if (page.has("originalId")) { String id = remap.get(page.getString("originalId")); page.put("originalId", id).put("src", posterUrl(id)); }
                    if (page.has("liveVideoId")) page.put("liveVideoId", remap.get(page.getString("liveVideoId")));
                }
            }
            emit(new JSONObject().put("type", "restore").put("backup", backup), committed);
        } catch (Exception e) { for (File f : committed) f.delete(); error("恢复未完成，现有相册保留：" + e.getMessage()); }
        finally { clearArchivePassword(); File[] leftovers = staging.listFiles(); if (leftovers != null) for (File f : leftovers) f.delete(); staging.delete(); }
    }

    static String posterUrl(String id) { return "https://flipyear.local/custom-media/" + id + "/poster"; }
    WebResourceResponse resource(Uri uri) {
        try {
            if (uri.getPath().startsWith("/album-result/")) {
                String token = uri.getLastPathSegment();
                if (!token.equals(pendingToken) || pendingToken.isEmpty()) throw new IOException("导入结果已结束");
                return new WebResourceResponse("application/json", "UTF-8", new FileInputStream(resultFile(token)));
            }
            List<String> segments = uri.getPathSegments();
            if (segments.size() != 3 || !"custom-media".equals(segments.get(0)) || !"poster".equals(segments.get(2))) throw new IOException("预览路径无效");
            String id = segments.get(1); File source = file(activity, id); if (!source.isFile()) throw new IOException("视频副本不可用");
            boolean photo = AlbumArchive.photoId(id);
            android.app.ActivityManager memory = (android.app.ActivityManager) activity.getSystemService(android.content.Context.ACTIVITY_SERVICE);
            int fullEdge = memory != null && memory.isLowRamDevice() ? 2048 : 3072;
            int edge = "thumb".equals(uri.getQueryParameter("size")) ? 320 : photo ? ("full".equals(uri.getQueryParameter("size")) ? fullEdge : 1600) : 640;
            InputStream stream = PreviewCache.forRoot(activity.getCacheDir()).open(true, id + "-" + edge + ".jpg", output -> {
                Bitmap image;
                if (photo) image = PhotoDecoder.decode(activity.getContentResolver(), Uri.fromFile(source), edge);
                else if (Build.VERSION.SDK_INT >= 27) {
                    MediaMetadataRetriever reader = new MediaMetadataRetriever();
                    try {
                        reader.setDataSource(source.getAbsolutePath());
                        image = reader.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, edge, edge);
                    } finally { reader.release(); }
                } else image = ThumbnailUtils.createVideoThumbnail(source.getAbsolutePath(), android.provider.MediaStore.Video.Thumbnails.MINI_KIND);
                if (image == null) throw new IOException("视频封面不可用");
                try {
                    if (!image.compress(Bitmap.CompressFormat.JPEG, 85, output)) throw new IOException("封面生成失败");
                } finally { image.recycle(); }
            });
            return MediaLibrary.uncached("image/jpeg", null, stream);
        } catch (Exception e) { return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", Collections.emptyMap(), new ByteArrayInputStream(new byte[0])); }
    }
    void close() { /* In-flight SAF work belongs to the application-wide queue. */ }
}

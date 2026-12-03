package com.flipyear.album;

import android.app.Activity;
import android.content.Intent;
import android.graphics.*;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import org.json.*;
import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** A4 photo books with one uncropped image per page, exported through Android's document picker. */
public final class AlbumPdf {
    private static final int SAVE = 222, MAX_PAGES = 20, MAX_MANIFEST = 12 * 1024 * 1024;
    private static final int WIDTH = 595, HEIGHT = 842, MARGIN = 38;
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean exporting = new AtomicBoolean();
    private final Activity activity;
    private final MediaLibrary.Callback sink;

    AlbumPdf(Activity owner, MediaLibrary.Callback callback) { activity = owner; sink = callback; }

    private File draft() { return new File(activity.getCacheDir(), "flipyear-photobook-export.pdf"); }

    @JavascriptInterface public void save(String json) {
        if (!exporting.compareAndSet(false, true)) return;
        worker.execute(() -> {
            try {
                if (json == null || json.length() > MAX_MANIFEST) throw new IOException("照片书超过本次大小限制，请分册导出");
                JSONObject book = new JSONObject(json);
                String title = singleLine(book.optString("title"), 100);
                JSONArray photos = book.getJSONArray("photos");
                if (photos.length() < 1 || photos.length() > MAX_PAGES) throw new IOException("每份照片书可导出 1 至 20 张照片");
                writeBook(title, photos);
                String name = "FlipYear-" + title.replaceAll("[/\\\\:*?\"<>|]", "_") + ".pdf";
                activity.runOnUiThread(() -> {
                    try {
                        activity.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf").putExtra(Intent.EXTRA_TITLE, name), SAVE);
                    } catch (Exception error) { finish("无法打开 PDF 保存位置", false); }
                });
            } catch (Exception error) { finish("PDF 未导出：" + error.getMessage(), false); }
        });
    }

    private void writeBook(String title, JSONArray photos) throws Exception {
        PdfDocument document = new PdfDocument();
        try {
            for (int i = 0; i < photos.length(); i++) {
                JSONObject photo = photos.getJSONObject(i);
                Bitmap image = decode(photo);
                PdfDocument.Page page = document.startPage(new PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, i + 1).create());
                try { draw(page.getCanvas(), title, photo, image, i + 1, photos.length()); }
                finally { document.finishPage(page); image.recycle(); }
            }
            try (FileOutputStream stream = new FileOutputStream(draft())) { document.writeTo(stream); }
        } finally { document.close(); }
    }

    private Bitmap decode(JSONObject photo) throws Exception {
        String id = photo.optString("id");
        if (!id.isEmpty()) return PhotoDecoder.decode(activity.getContentResolver(), OriginalMedia.photoUri(activity, id), 1100);
        String data = photo.optString("data");
        if (!(data.startsWith("data:image/jpeg;base64,") || data.startsWith("data:image/png;base64,") ||
              data.startsWith("data:image/webp;base64,")) || data.length() > 4 * 1024 * 1024) throw new IOException("有照片无法读取");
        byte[] bytes = Base64.decode(data.substring(data.indexOf(',') + 1), Base64.DEFAULT);
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        int size = Math.max(bounds.outWidth, bounds.outHeight);
        if (size <= 0) throw new IOException("有照片格式不受支持");
        bounds.inJustDecodeBounds = false;
        bounds.inSampleSize = 1;
        while (size / bounds.inSampleSize > 1200) bounds.inSampleSize *= 2;
        Bitmap image = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (image == null) throw new IOException("有照片无法解码");
        return image;
    }

    private static void draw(Canvas canvas, String title, JSONObject photo, Bitmap image, int number, int total) {
        canvas.drawColor(Color.WHITE);
        TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        text.setColor(0xff294e40);
        text.setTextSize(25);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        drawLine(canvas, title.isEmpty() ? "FlipYear 照片书" : title, MARGIN, 63, text);
        text.setTextSize(11);
        text.setColor(0xff626d65);
        drawLine(canvas, singleLine(photo.optString("date"), 20), MARGIN, 88, text);
        float scale = Math.min((float)(WIDTH - 2 * MARGIN) / image.getWidth(), 620f / image.getHeight());
        float width = image.getWidth() * scale, height = image.getHeight() * scale;
        float left = (WIDTH - width) / 2, top = 110 + (620 - height) / 2;
        canvas.drawBitmap(image, null, new RectF(left, top, left + width, top + height), new Paint(Paint.FILTER_BITMAP_FLAG));
        text.setColor(0xff263d34);
        text.setTextSize(13);
        drawLine(canvas, singleLine(photo.optString("caption"), 180), MARGIN, 766, text);
        text.setColor(0xff626d65);
        text.setTextSize(10);
        drawLine(canvas, number + " / " + total, MARGIN, 802, text);
    }

    private static String singleLine(String value, int max) {
        return value.substring(0, Math.min(max, value.length())).replaceAll("[\\p{Cntrl}]", " ").trim();
    }

    private static void drawLine(Canvas canvas, String line, int x, int y, TextPaint paint) {
        canvas.drawText(TextUtils.ellipsize(line, paint, WIDTH - 2 * MARGIN, TextUtils.TruncateAt.END).toString(), x, y, paint);
    }

    boolean handleResult(int code, int result, Intent data) {
        if (code != SAVE) return false;
        Uri destination = data == null ? null : data.getData();
        if (result != Activity.RESULT_OK || destination == null) { finish("已取消保存 PDF", false); return true; }
        worker.execute(() -> {
            boolean copied = false;
            try (InputStream input = new FileInputStream(draft()); OutputStream output = activity.getContentResolver().openOutputStream(destination, "wt")) {
                AlbumArchive.copy(input, output, 120L * 1024 * 1024);
                copied = true;
            } catch (IOException | RuntimeException ignored) { copied = false; }
            finish(copied ? "照片书 PDF 已保存" : "PDF 未能完整保存，请重新导出", copied);
        });
        return true;
    }

    private void finish(String message, boolean saved) {
        draft().delete();
        exporting.set(false);
        sink.script("window.onAlbumPdfResult?.(" + saved + "," + JSONObject.quote(message) + ")");
    }
}

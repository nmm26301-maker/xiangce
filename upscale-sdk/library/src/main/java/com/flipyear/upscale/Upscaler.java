package com.flipyear.upscale;

import android.content.Context;
import android.content.ContentResolver;
import android.net.Uri;
import java.io.File;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.os.Looper;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Offline Real-ESRGAN, with no network access or changes to the original. */
public final class Upscaler implements AutoCloseable {
    public enum Model {
        PHOTO("realesrgan-x4plus"), ANIME("realesrgan-x4plus-anime"),
        FAST_PHOTO("realesr-general-x4v3"), GENTLE_PHOTO("realesr-general-wdn-x4v3"),
        DENOISE("ffdnet-color-clip"), PORTRAIT("realesr-general-wdn-x4v3"), AUTO_SELECT(""), AUTO_RETOUCH(""), RETOUCH_VIVID(""), RETOUCH_SMART(""), RETOUCH_STRONG(""), RETOUCH_HD("realesr-general-x4v3"), RETOUCH_FINE(""), RETOUCH_AI("realesr-general-x4v3");
        final String asset;
        Model(String asset) { this.asset = asset; }
    }
    public enum Backend { AUTO, CPU, VULKAN }
    public interface Progress { void onProgress(int completedTiles, int totalTiles, Backend backend); }
    /** Immutable options. Scale 1/2 use an area reduction of the neural 4x output. */
    public static final class Options {
        public final Model model;
        public final Backend backend;
        public final int scale, tileSize, threads, noiseSigma, strength;
        public final long maxOutputPixels;
        final AutoRetouch plan;
        /** First selection, or null when processing the full image. */
        public final Selection selection;
        public final java.util.List<Selection> selections;
        public Options(Model model, Backend backend, int scale, int tileSize, int threads, long maxOutputPixels) {
            this(model, backend, scale, tileSize, threads, maxOutputPixels, 25);
        }
        public Options(Model model, Backend backend, int scale, int tileSize, int threads, long maxOutputPixels, int noiseSigma) {
            this(model,backend,scale,tileSize,threads,maxOutputPixels,noiseSigma,100,java.util.Collections.emptyList());
        }
        private Options(Model model, Backend backend, int scale, int tileSize, int threads, long maxOutputPixels, int noiseSigma, int strength,java.util.List<Selection> areas) {
            this(model,backend,scale,tileSize,threads,maxOutputPixels,noiseSigma,strength,areas,null);
        }
        private Options(Model model, Backend backend, int scale, int tileSize, int threads, long maxOutputPixels, int noiseSigma, int strength,java.util.List<Selection> areas,AutoRetouch plan) {
            this.plan=plan;
            if((model==Model.AUTO_RETOUCH||model==Model.RETOUCH_VIVID||model==Model.RETOUCH_SMART||model==Model.RETOUCH_STRONG)&&scale!=1)throw new IllegalArgumentException("Auto retouch requires original size");
            this.selections=areas;
            this.selection=areas.isEmpty()?null:areas.get(0);
            this.strength=DetailBlend.checked(strength);
            this.model = Objects.requireNonNull(model);
            this.backend = Objects.requireNonNull(backend);
            if (scale != 1 && scale != 2 && scale != 4) throw new IllegalArgumentException("scale must be 1, 2 or 4");
            if (tileSize < 32 || tileSize > 160) throw new IllegalArgumentException("tileSize must be 32..160");
            if (threads < 1 || threads > 8) throw new IllegalArgumentException("threads must be 1..8");
            if (maxOutputPixels < 1 || maxOutputPixels > 64_000_000L) throw new IllegalArgumentException("invalid pixel limit");
            if (noiseSigma < 0 || noiseSigma > 75) throw new IllegalArgumentException("noiseSigma must be 0..75");
            if (model == Model.DENOISE && scale != 1) throw new IllegalArgumentException("FFDNet requires scale 1");
            this.noiseSigma = noiseSigma;
            this.scale = scale; this.tileSize = tileSize; this.threads = threads; this.maxOutputPixels = maxOutputPixels;
        }
        /** Same-size local retouch, with fresh measurements for each input. */
        public static Options autoRetouch(){return new Options(Model.AUTO_RETOUCH,Backend.CPU,1,160,1,64_000_000L);}
        /** Stronger same-size retouch with adaptive tone and local contrast. */
        public static Options vividRetouch(){return new Options(Model.RETOUCH_VIVID,Backend.CPU,1,160,1,64_000_000L);}
        public static Options smartRetouch(){return new Options(Model.RETOUCH_SMART,Backend.CPU,1,160,1,64_000_000L);}
        /** Same-size strong tone, colour and local detail. */
        public static Options strongRetouch(){return new Options(Model.RETOUCH_STRONG,Backend.CPU,1,160,1,64_000_000L);}
        /** Full-frame exposure, colour, local denoising and neural detail restoration. */
        public static Options hdRetouch(int scale){return new Options(Model.RETOUCH_HD,Backend.AUTO,scale,160,4,64_000_000L);}
        /** Gentle retouch at 1x, 2x or 4x. Limit warm casts and enlarge without neural reconstruction. */
        public static Options naturalHd(int scale){return new Options(Model.RETOUCH_FINE,Backend.CPU,scale,160,1,64_000_000L);}
        /** Restore full-frame detail from the unmodified image, with bounded colour correction. */
        public static Options aiRetouch(int scale){return new Options(Model.RETOUCH_AI,Backend.AUTO,scale,160,4,64_000_000L);}
        private boolean retouch(){return model==Model.RETOUCH_AI||model==Model.RETOUCH_FINE||model==Model.RETOUCH_HD||model==Model.AUTO_RETOUCH||model==Model.RETOUCH_VIVID||model==Model.RETOUCH_SMART||model==Model.RETOUCH_STRONG;}
        private Options measured(AutoRetouch plan){
            return new Options(model,(model==Model.RETOUCH_HD||model==Model.RETOUCH_AI)?backend:Backend.CPU,scale,tileSize,threads,maxOutputPixels,noiseSigma,strength,selections,plan);
        }
        public static Options automatic(int scale) {return new Options(Model.AUTO_SELECT,Backend.AUTO,scale,96,4,32_000_000L);}
        /** Percentage of neural colour in the result. The default, 100, preserves the unblended output. */
        public Options withStrength(int percent){return new Options(model,backend,scale,tileSize,threads,maxOutputPixels,noiseSigma,percent,selections);}
        /** Null restores full-frame processing. */
        public Options withSelection(Selection area){return area==null?withSelections():withSelections(area);}
        /** Up to eight upright rectangles. Empty arguments restore the full image. */
        public Options withSelections(Selection... areas){
            Objects.requireNonNull(areas);
            if(areas.length>Selection.LIMIT)throw new IllegalArgumentException("At most 8 rectangles");
            java.util.ArrayList<Selection> copy=new java.util.ArrayList<>(areas.length);
            for(Selection s:areas)copy.add(Objects.requireNonNull(s));
            return new Options(model,backend,scale,tileSize,threads,maxOutputPixels,noiseSigma,strength,
                java.util.Collections.unmodifiableList(copy));
        }
        Options resolve(Model chosen){return new Options(chosen,backend,scale,tileSize,threads,maxOutputPixels,noiseSigma,strength,selections);}
        public static Options denoise(int sigma) { return new Options(Model.DENOISE, Backend.AUTO, 1, 80, 4, 32_000_000, sigma); }
        public static Options portrait2x() { return new Options(Model.PORTRAIT, Backend.AUTO, 2, 80, 4, 32_000_000); }
        public static Options photo2x() { return new Options(Model.PHOTO, Backend.AUTO, 2, 64, 4, 32_000_000); }
        public static Options photo4x() { return new Options(Model.PHOTO, Backend.AUTO, 4, 64, 4, 32_000_000); }
        public static Options fast2x() { return new Options(Model.FAST_PHOTO, Backend.AUTO, 2, 80, 4, 32_000_000); }
        public static Options gentle1x() { return new Options(Model.GENTLE_PHOTO, Backend.AUTO, 1, 80, 4, 32_000_000); }
        public static Options anime4x() { return new Options(Model.ANIME, Backend.AUTO, 4, 96, 4, 32_000_000); }
    }
    /** Owns a newly allocated bitmap. Caller must release it when no longer needed. */
    public static final class Result {
        public final Bitmap bitmap;
        public final Backend backend;
        public final Model model;
        public final AutoRetouch adjustments;
        public final int scale, facesEnhanced;
        Result(Bitmap bitmap, Backend backend, Options options, int facesEnhanced) {
            this.facesEnhanced = facesEnhanced;adjustments=options.plan;
            this.bitmap = bitmap; this.backend = backend; model = options.model; scale = options.scale;
        }
        /** PNG lossless encoding; does not close the caller's stream. */
        public void writePng(OutputStream stream) throws IOException {
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) throw new IOException("PNG encoding failed");
        }
    }
    private static final Object NATIVE_LOCK = new Object();
    private final AssetManager assets;
    private volatile boolean closed;
    private boolean autoCpu;
    private long cachedHandle;
    private String cachedModel;
    private Backend cachedBackend;
    private int cachedThreads;
    private int modelLoads;
    /** Number of native model loads in this SDK instance, for profiling. */
    public int modelLoadCount() { synchronized(NATIVE_LOCK) {return modelLoads;} }
    private long acquire(Options options, Backend backend) throws UpscaleException {
        if(options.plan!=null&&options.model!=Model.RETOUCH_HD&&options.model!=Model.RETOUCH_AI)return 0L;
        if(cachedHandle!=0 && options.model.asset.equals(cachedModel) && backend==cachedBackend && options.threads==cachedThreads)return cachedHandle;
        releaseNative();
        long handle=NativeBridge.open(assets,options.model.asset,backend==Backend.VULKAN,options.threads);
        if(handle==0)throw new UpscaleException("Failed to initialize "+backend+" / "+options.model);
        cachedHandle=handle;cachedModel=options.model.asset;cachedBackend=backend;cachedThreads=options.threads;modelLoads++;
        return handle;
    }
    private void releaseNative(){if(cachedHandle!=0){NativeBridge.close(cachedHandle);cachedHandle=0;}}
    /** One matched patch in the EXIF-corrected original and its neural output. Close after display. */
    public static final class Preview implements AutoCloseable {
        public final Bitmap before,after;
        public final int left,top,sourceWidth,sourceHeight,scale;
        public final Model model;
        public final Backend backend;
        private int[] original,neural,work;
        private int percent=-1;
        private final Selection.Mask mask;
        Preview(Bitmap a,Bitmap b,Backend backend,Options options,int x,int y,int width,int height,int[] original,int[] neural){
            before=a;after=b;this.backend=backend;model=options.model;scale=options.scale;
            left=x;top=y;sourceWidth=width;sourceHeight=height;
            mask=Selection.mask(options.selections,width*scale,height*scale);
            this.original=original;this.neural=neural;work=new int[original.length];setStrength(options.strength);
        }
        /** Updates after in place from the same two sources, without loading weights or running inference. */
        public void setStrength(int value){
            DetailBlend.checked(value);
            if(after.isRecycled()||neural==null)throw new IllegalStateException("Preview closed");
            if(value==percent)return;
            int[] data=value==0?original:value==100&&mask==null?neural:work;
            if(data==work){
                int w=after.getWidth();
                for(int i=0;i<work.length;i++){
                    int amount=mask==null?value:mask.amount(left*scale+i%w,top*scale+i/w,value);
                    work[i]=DetailBlend.mix(original[i],neural[i],amount);
                }
            }
            after.setPixels(data,0,after.getWidth(),0,0,after.getWidth(),after.getHeight());
            percent=value;
        }
        @Override public void close(){original=neural=work=null;if(!before.isRecycled())before.recycle();if(!after.isRecycled())after.recycle();}
    }
    /** One local inference with context, without an output file. Normalized upright coordinates in [0,1]. */
    public Preview preview(ContentResolver resolver,Uri source,float x,float y,Options options)
            throws IOException,UpscaleException{
        Objects.requireNonNull(resolver);Objects.requireNonNull(source);Objects.requireNonNull(options);
        if(Looper.myLooper()==Looper.getMainLooper())throw new IllegalStateException("Use a worker thread");
        if(!(x>=0&&x<=1&&y>=0&&y<=1))throw new IllegalArgumentException("Preview coordinates must be 0..1");
        if(options.model==Model.PORTRAIT)throw new IllegalArgumentException("Portrait mode requires full-frame detection");
        checkCancellation();
        if(options.retouch())options=options.measured(measure(resolver,source,options.model));
        if(options.model==Model.AUTO_SELECT)options=options.resolve(PhotoAdvisor.suggest(resolver,source,options.scale));
        synchronized(NATIVE_LOCK){
            checkCancellation();
            Backend b=options.backend==Backend.AUTO?(autoCpu?Backend.CPU:Backend.VULKAN):options.backend;
            try{
                try{return RegionPng.preview(resolver,source,x,y,options,b,acquire(options,b),this::checkCancellation);}
                catch(UpscaleException e){
                    releaseNative();
                    if(options.backend!=Backend.AUTO||b!=Backend.VULKAN)throw e;
                    checkCancellation();autoCpu=true;
                    return RegionPng.preview(resolver,source,x,y,options,Backend.CPU,acquire(options,Backend.CPU),this::checkCancellation);
                }
            }catch(OutOfMemoryError e){releaseNative();throw new UpscaleException("Not enough memory for preview",e);}
            catch(LinkageError e){throw new UpscaleException("Native SDK unavailable",e);}
        }
    }

    public static final class StreamResult {
        public final int width,height,scale;
        public final Backend backend;
        public final Model model;
        /** Tiles restored from complete, validated strips, excluding newly inferred tiles. */
        public final int reusedTiles;
        public final AutoRetouch adjustments;
        StreamResult(int w,int h,Options o,Backend b,int reused){adjustments=o.plan;reusedTiles=reused;width=w;height=h;scale=o.scale;model=o.model;backend=b;}
    }
    /** Region-decode the original, stream a new PNG to a new local file. No full-size bitmap.
     *  File must not exist; failed/cancelled export deletes the temporary output. Portrait uses enhance().
     */
    public StreamResult enhanceToPng(ContentResolver resolver, Uri source, File output, Options options, Progress progress)
            throws IOException, UpscaleException {
        return renderPng(resolver,source,output,null,options,progress);
    }

    /** Replays validated full strips from a dedicated, private cache folder. Use a stable source. */
    public StreamResult enhanceToPngResumable(ContentResolver resolver,Uri source,File output,File cacheDirectory,
                                              Options options,Progress progress)throws IOException,UpscaleException{
        return renderPng(resolver,source,output,Objects.requireNonNull(cacheDirectory),options,progress);
    }
    /** Worker thread only. Removes SDK journal files, never follows other directories. */
    public static int clearResumeCache(File directory){
        if(Looper.myLooper()==Looper.getMainLooper())throw new IllegalStateException("Use a worker thread");
        synchronized(NATIVE_LOCK){return StripJournal.clear(Objects.requireNonNull(directory));}
    }
    private StreamResult renderPng(ContentResolver resolver,Uri source,File output,File cacheDirectory,
                                    Options options,Progress progress)throws IOException,UpscaleException{
        Objects.requireNonNull(resolver);Objects.requireNonNull(source);Objects.requireNonNull(output);Objects.requireNonNull(options);
        if(Looper.myLooper()==Looper.getMainLooper())throw new IllegalStateException("Use a worker thread");
        if(options.model==Model.PORTRAIT)throw new IllegalArgumentException("Portrait mode requires a full bitmap");
        if(output.exists())throw new IOException("Destination already exists");
        checkCancellation();
        if(options.retouch())options=options.measured(measure(resolver,source,options.model));
        if(options.model==Model.AUTO_SELECT)options=options.resolve(PhotoAdvisor.suggest(resolver,source,options.scale));
        synchronized(NATIVE_LOCK){
            checkCancellation();
            Backend b=options.backend==Backend.AUTO?(autoCpu?Backend.CPU:Backend.VULKAN):options.backend;
            try{
                try{return stream(resolver,source,output,cacheDirectory,options,b,progress);}
                catch(UpscaleException e){releaseNative();if(options.backend!=Backend.AUTO||b!=Backend.VULKAN)throw e;
                    autoCpu=true;checkCancellation();return stream(resolver,source,output,cacheDirectory,options,Backend.CPU,progress);}
            }catch(OutOfMemoryError e){releaseNative();throw new UpscaleException("Not enough memory for region processing",e);}
            catch(LinkageError e){throw new UpscaleException("Native SDK unavailable",e);}
        }
    }
    private StreamResult stream(ContentResolver resolver,Uri source,File output,File cacheDirectory,Options options,Backend backend,Progress progress)
            throws IOException,UpscaleException{
        long handle=acquire(options,backend);
        try{return RegionPng.render(resolver,source,output,cacheDirectory,options,backend,handle,progress,this::checkCancellation);}
        catch(UpscaleException|CancellationException failure){releaseNative();throw failure;}
    }

    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(8), runnable -> new Thread(runnable, "FlipYearUpscale"));
    public Upscaler(Context context) { assets = context.getApplicationContext().getAssets(); }

    /** Enqueue up to eight waiting requests; cancellation is checked between tiles. */
    public Future<Result> submit(Bitmap source, Options options, Progress progress) {
        return executor.submit(() -> enhance(source, options, progress));
    }

    /** Blocking; call on a background thread. Never writes to or recycles source. */
    public Result enhance(Bitmap source, Options options, Progress progress) throws UpscaleException {
        Objects.requireNonNull(source, "source"); Objects.requireNonNull(options, "options");
        if (Looper.myLooper() == Looper.getMainLooper()) throw new IllegalStateException("Use submit() or a worker thread");
        if (source.isRecycled()) throw new IllegalArgumentException("Source bitmap recycled");
        final int w = source.getWidth(), h = source.getHeight();
        long outW = (long) w * options.scale, outH = (long) h * options.scale;
        long pixels = outW * outH;
        if (outW > 32768 || outH > 32768 || pixels > options.maxOutputPixels) {
            throw new UpscaleException("Output exceeds pixel limit. Select lower scale or smaller source.");
        }
        long available = Runtime.getRuntime().maxMemory() -
                         (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory());
        long inputCopy = source.getConfig() == Bitmap.Config.HARDWARE ? (long)w*h*4 : 0;
        if (pixels * 4 + inputCopy + 16L*1024*1024 > available * 3 / 4) {
            throw new UpscaleException("Insufficient memory for safe enhancement. Select lower scale.");
        }
        Bitmap input = source;
        try {
            if (source.getConfig() == Bitmap.Config.HARDWARE) {
                input = source.copy(Bitmap.Config.ARGB_8888, false);
                if (input == null) throw new UpscaleException("Cannot read hardware bitmap");
            }
            checkCancellation();
            if(options.retouch())options=options.measured(measure(input,options.model));
            if(options.model==Model.AUTO_SELECT)options=options.resolve(PhotoAdvisor.suggest(input,options.scale));
            synchronized (NATIVE_LOCK) {
                checkCancellation();
                if (options.backend == Backend.AUTO && !autoCpu) {
                    try { return run(input, options, Backend.VULKAN, progress); }
                    catch (UpscaleException gpuError) {
                        releaseNative();autoCpu=true;checkCancellation();
                        return run(input, options, Backend.CPU, progress);
                    }
                }
                return run(input, options, options.backend==Backend.AUTO?Backend.CPU:options.backend, progress);
            }
        } catch (OutOfMemoryError error) {
            throw new UpscaleException("Not enough memory for this image", error);
        } catch (LinkageError error) {
            throw new UpscaleException("Native SDK unavailable for this device or ABI", error);
        } finally {
            if (input != null && input != source) input.recycle();
        }
    }
    private Result run(Bitmap input, Options options, Backend backend, Progress progress) throws UpscaleException {
        final int w = input.getWidth(), h = input.getHeight(), scale = options.scale;
        final int tile = (options.plan!=null?options.tileSize:backend == Backend.CPU ? Math.min(options.tileSize, 64) : options.tileSize) & ~1;
        final int padding = padding(options.model);
        final Selection.Mask mask=Selection.mask(options.selections,w*scale,h*scale);
        final int columns = (w+tile-1)/tile, rows = (h+tile-1)/tile, total = columns*rows;
        long handle = acquire(options, backend);
        Bitmap output = null;
        boolean success = false;
        try {
            output = Bitmap.createBitmap(w*scale, h*scale, Bitmap.Config.ARGB_8888);
            output.setHasAlpha(input.hasAlpha());
            int done = 0; notifyProgress(progress, done, total, backend);
            for (int y = 0; y < h; y += tile) {
                for (int x = 0; x < w; x += tile) {
                    checkCancellation();
                    int coreW = Math.min(tile, w-x), coreH = Math.min(tile, h-y);
                    int x0 = Math.max(0, x-padding), y0 = Math.max(0, y-padding);
                    int x1 = Math.min(w, x+coreW+padding), y1 = Math.min(h, y+coreH+padding);
                    int pw = x1-x0, ph = y1-y0;
                    int[] sourcePixels = new int[pw*ph];
                    input.getPixels(sourcePixels, 0, pw, x0, y0, pw, ph);
                    int[] enhanced=DetailBlend.render(handle,sourcePixels,pw,ph,x-x0,y-y0,coreW,coreH,
                        options,mask,x*scale,y*scale,null);
                    output.setPixels(enhanced, 0, coreW*scale, x*scale, y*scale, coreW*scale, coreH*scale);
                    notifyProgress(progress, ++done, total, backend);
                }
            }
            checkCancellation();
            int faces = options.model == Model.PORTRAIT && options.strength>0 ? PortraitDetail.enhance(input, output,options.strength,mask) : 0;
            checkCancellation();
            success = true;
            return new Result(output, backend, options, faces);
        } finally {
            if (!success) {releaseNative();if(output!=null)output.recycle();}
        }
    }
    private AutoRetouch measure(ContentResolver resolver,Uri uri,Model style)throws IOException{
        android.graphics.BitmapFactory.Options opt=new android.graphics.BitmapFactory.Options();
        opt.inJustDecodeBounds=true;opt.inScaled=false;
        try(java.io.InputStream in=resolver.openInputStream(uri)){
            android.graphics.BitmapFactory.decodeStream(in,null,opt);
        }
        if(opt.outWidth<1||opt.outHeight<1)throw new IOException("Cannot analyze input");
        SmartRetouch.Texture texture=null;
        if((style==Model.RETOUCH_SMART||(style==Model.RETOUCH_STRONG||style==Model.RETOUCH_HD))&&Math.max(opt.outWidth,opt.outHeight)>768){
            try(java.io.InputStream source=resolver.openInputStream(uri)){
                android.graphics.BitmapRegionDecoder decoder=android.graphics.BitmapRegionDecoder.newInstance(source,false);
                if(decoder!=null)try{texture=texture(null,decoder,opt.outWidth,opt.outHeight);}finally{decoder.recycle();}
            }catch(IOException|IllegalArgumentException ignored){ /* Fall back to the overview if region access is unsupported. */ }
        }
        opt.inSampleSize=1;
        while(Math.max(opt.outWidth,opt.outHeight)/opt.inSampleSize>768)opt.inSampleSize*=2;
        opt.inJustDecodeBounds=false;opt.inPreferredConfig=Bitmap.Config.ARGB_8888;
        checkCancellation();
        try(java.io.InputStream in=resolver.openInputStream(uri)){
            Bitmap b=android.graphics.BitmapFactory.decodeStream(in,null,opt);
            if(b==null)throw new IOException("Cannot analyze photo");
            try{return measure(b,style,texture);}finally{b.recycle();}
        }
    }
    private SmartRetouch.Texture texture(Bitmap input,android.graphics.BitmapRegionDecoder decoder,int w,int h){
        SmartRetouch.Texture t=new SmartRetouch.Texture();
        int pw=Math.min(144,w),ph=Math.min(144,h);int[] px=new int[pw*ph];
        for(int k=1;k<=3;k++){
            checkCancellation();
            int x=(w-pw)*k/4,y=(h-ph)*(k==1?3:k==2?2:1)/4;
            if(input!=null)input.getPixels(px,0,pw,x,y,pw,ph);
            else{
                Bitmap part=decoder.decodeRegion(new android.graphics.Rect(x,y,x+pw,y+ph),null);
                if(part==null)continue;
                try{part.getPixels(px,0,pw,0,0,pw,ph);}finally{part.recycle();}
            }
            t.sample(px,pw,ph);
        }
        return t;
    }
    private AutoRetouch measure(Bitmap input,Model style){
        int w=input.getWidth(),h=input.getHeight();
        return measure(input,style,(style==Model.RETOUCH_SMART||(style==Model.RETOUCH_STRONG||style==Model.RETOUCH_HD))&&Math.max(w,h)>768?texture(input,null,w,h):null);
    }
    private AutoRetouch measure(Bitmap input,Model style,SmartRetouch.Texture texture){
        checkCancellation();
        int w=input.getWidth(),h=input.getHeight();
        float ratio=Math.min(1,768f/Math.max(w,h));
        Bitmap sample=ratio==1?input:Bitmap.createScaledBitmap(input,Math.max(1,Math.round(w*ratio)),Math.max(1,Math.round(h*ratio)),true);
        try{
            w=sample.getWidth();h=sample.getHeight();
            int[] pixels=new int[w*h];sample.getPixels(pixels,0,w,0,0,w,h);
            if(style==Model.RETOUCH_SMART||(style==Model.RETOUCH_STRONG||style==Model.RETOUCH_HD))return AutoRetouch.analyzeSmart(pixels,w,h,texture,(style==Model.RETOUCH_STRONG||style==Model.RETOUCH_HD));
            if(style==Model.RETOUCH_FINE||style==Model.RETOUCH_AI)return AutoRetouch.analyzeFine(pixels,w,h);
            return style==Model.RETOUCH_VIVID?AutoRetouch.analyzeVivid(pixels,w,h):AutoRetouch.analyze(pixels,w,h);
        }finally{if(sample!=input)sample.recycle();}
    }
    static int padding(Model model){return model==Model.RETOUCH_AI?AiRetouch.PAD:model==Model.RETOUCH_FINE?NaturalHd.PAD:model==Model.RETOUCH_HD?36+SmartRetouch.STRONG_RADIUS:model==Model.RETOUCH_STRONG?SmartRetouch.STRONG_RADIUS:model==Model.RETOUCH_SMART?SmartRetouch.RADIUS:model==Model.RETOUCH_VIVID?AutoRetouch.RADIUS:model==Model.AUTO_RETOUCH?1:model==Model.DENOISE?28:(model==Model.FAST_PHOTO||model==Model.GENTLE_PHOTO||model==Model.PORTRAIT?36:24);}
    private void checkCancellation() {
        if (closed || Thread.currentThread().isInterrupted()) throw new CancellationException("Enhancement cancelled");
    }
    private static void notifyProgress(Progress callback, int done, int total, Backend backend) {
        if (callback != null) callback.onProgress(done, total, backend);
    }
    /** Cancels queued operations and interrupts the active worker between tiles. */
    @Override public void close() {
        closed=true;
        for (Runnable task : executor.shutdownNow()) if (task instanceof Future<?>) ((Future<?>)task).cancel(false);
        Runnable cleanup=()->{synchronized(NATIVE_LOCK){releaseNative();}};
        if(Looper.myLooper()==Looper.getMainLooper())new Thread(cleanup,"FlipYearUpscaleClose").start();else cleanup.run();
    }
}

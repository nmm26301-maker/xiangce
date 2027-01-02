package com.flipyear.album.tests;

import android.app.Instrumentation;
import android.app.Activity;
import android.content.Intent;
import com.flipyear.upscale.PhotoAdvisor;
import com.flipyear.upscale.RegionMatcher;
import org.json.JSONArray;
import org.json.JSONObject;
import android.os.Bundle;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.content.ContentResolver;
import android.net.Uri;
import android.media.ExifInterface;
import java.io.File;
import java.io.FileOutputStream;
import java.util.UUID;
import com.flipyear.upscale.Upscaler;
import com.flipyear.upscale.Selection;
import com.flipyear.upscale.SelectionPreset;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.CancellationException;

public final class AiSmoke extends Instrumentation {
    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments);start(); }
    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            smoke();
            result.putString("stream","\nAI_SMOKE_PASS\n");
            finish(-1,result);
        } catch(Throwable error) {
            result.putString("stream",android.util.Log.getStackTraceString(error));
            finish(0,result);
        }
    }
    private static void require(boolean check,String message){if(!check)throw new AssertionError(message);}
    private static int[] pixels(Bitmap b){int[] result=new int[b.getWidth()*b.getHeight()];b.getPixels(result,0,b.getWidth(),0,0,b.getWidth(),b.getHeight());return result;}
    private static double mse(int[] input,int[] reference){
        double sum=0;
        for(int i=0;i<input.length;i++)for(int k=0;k<24;k+=8){int d=((input[i]>>>k)&255)-((reference[i]>>>k)&255);sum+=d*d;}
        return sum/input.length/3;
    }
    private File scratch(String suffix){return new File(getTargetContext().getCacheDir(),"ai-smoke-"+UUID.randomUUID()+suffix);}
    private void streaming(Upscaler sdk,Bitmap input)throws Exception{
        ContentResolver resolver=getTargetContext().getContentResolver();
        File source=scratch(".png"),dest=scratch(".png"),second=scratch(".png"),cancel=scratch(".png"),jpeg=scratch(".jpg"),rotated=scratch(".png");
        try{
            try(FileOutputStream f=new FileOutputStream(source)){require(input.compress(Bitmap.CompressFormat.PNG,100,f),"input PNG");}
            Upscaler.Options o=new Upscaler.Options(Upscaler.Model.DENOISE,Upscaler.Backend.CPU,1,32,2,100000,25);
            Upscaler.Result reference=sdk.enhance(input,o,null);
            int loads=sdk.modelLoadCount();
            Upscaler.StreamResult streamed=sdk.enhanceToPng(resolver,Uri.fromFile(source),dest,o,null);
            require(streamed.width==input.getWidth()&&streamed.height==input.getHeight(),"streamed dimensions");
            Bitmap decoded=BitmapFactory.decodeFile(dest.getAbsolutePath());
            require(decoded!=null,"streamed PNG decodes");
            try{require(Arrays.equals(pixels(reference.bitmap),pixels(decoded)),"streamed / bitmap equality");}
            finally{decoded.recycle();reference.bitmap.recycle();}
            sdk.enhanceToPng(resolver,Uri.fromFile(source),second,o,null);
            require(sdk.modelLoadCount()==loads,"model reused across exports");
            long preserved=dest.length();
            try{sdk.enhanceToPng(resolver,Uri.fromFile(source),dest,o,null);throw new AssertionError("existing destination overwritten");}
            catch(java.io.IOException expected){}
            require(dest.length()==preserved,"existing file changed");
            try{sdk.enhanceToPng(resolver,Uri.fromFile(source),cancel,o,(done,total,b)->{if(done==1)throw new CancellationException();});throw new AssertionError("stream cancel did not propagate");}
            catch(CancellationException expected){}
            require(!cancel.exists(),"cancelled partial PNG remained");
            try(FileOutputStream f=new FileOutputStream(jpeg)){require(input.compress(Bitmap.CompressFormat.JPEG,96,f),"input JPEG");}
            ExifInterface exif=new ExifInterface(jpeg.getAbsolutePath());exif.setAttribute(ExifInterface.TAG_ORIENTATION,"6");exif.saveAttributes();
            Bitmap raw=BitmapFactory.decodeFile(jpeg.getAbsolutePath());Matrix m=new Matrix();m.setRotate(90);
            Bitmap oriented=Bitmap.createBitmap(raw,0,0,raw.getWidth(),raw.getHeight(),m,false);raw.recycle();
            Upscaler.Result rotatedReference=sdk.enhance(oriented,o,null);oriented.recycle();
            Upscaler.StreamResult rot=sdk.enhanceToPng(resolver,Uri.fromFile(jpeg),rotated,o,null);
            require(rot.width==input.getHeight()&&rot.height==input.getWidth(),"stream EXIF orientation");
            Bitmap actual=BitmapFactory.decodeFile(rotated.getAbsolutePath());
            require(actual!=null,"rotated PNG decodes");
            try{double difference=mse(pixels(rotatedReference.bitmap),pixels(actual));require(difference<3.0,"rotated tile parity "+difference);}
            finally{actual.recycle();rotatedReference.bitmap.recycle();}
            android.util.Log.i("FlipYearAiSmoke","STREAM_PNG_PASS exact PNG parity, JPEG rotation, model reuse, destination protection, cancellation");
        }finally{for(File f:new File[]{source,dest,second,cancel,jpeg,rotated})f.delete();}
    }
    private void automatic(Upscaler sdk,Bitmap input)throws Exception{
        Bitmap art=Bitmap.createBitmap(48,48,Bitmap.Config.ARGB_8888);
        for(int y=0;y<48;y++)for(int x=0;x<48;x++)art.setPixel(x,y,((x/8+y/8)%2==0)?0xff112233:0xffeeeeee);
        require(PhotoAdvisor.suggest(art,2)==Upscaler.Model.ANIME,"graphic selection");
        art.eraseColor(0xff889999);require(PhotoAdvisor.suggest(art,1)==Upscaler.Model.GENTLE_PHOTO,"flat selection");
        art.recycle();
        Bitmap noise=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888);Random random=new Random(130);
        for(int y=0;y<64;y++)for(int x=0;x<64;x++){int gray=128+random.nextInt(61)-30;noise.setPixel(x,y,0xff000000|gray*65793);}
        require(PhotoAdvisor.suggest(noise,1)==Upscaler.Model.DENOISE,"noise selection");
        require(PhotoAdvisor.suggest(noise,2)==Upscaler.Model.FAST_PHOTO,"user scale protected");
        Upscaler.Options o=new Upscaler.Options(Upscaler.Model.AUTO_SELECT,Upscaler.Backend.CPU,1,32,2,100000);
        Upscaler.Result a=sdk.enhance(noise,o,null);
        File src=scratch(".png"),dst=scratch(".png");
        try{
            require(a.model==Upscaler.Model.DENOISE,"resolved model");
            try(FileOutputStream out=new FileOutputStream(src)){noise.compress(Bitmap.CompressFormat.PNG,100,out);}
            Bitmap area=PhotoAdvisor.readPatch(getTargetContext().getContentResolver(),Uri.fromFile(src),1f,0f,12,17);
            require(area.getWidth()==12&&area.getHeight()==17&&area.getPixel(0,0)==noise.getPixel(52,0),"corner patch");area.recycle();
            Upscaler.StreamResult b=sdk.enhanceToPng(getTargetContext().getContentResolver(),Uri.fromFile(src),dst,o,null);
            require(b.model==a.model,"automatic stream model");
            Bitmap out=BitmapFactory.decodeFile(dst.getPath());require(Arrays.equals(pixels(a.bitmap),pixels(out)),"automatic stream parity");out.recycle();
        }finally{noise.recycle();a.bitmap.recycle();src.delete();dst.delete();}
        android.util.Log.i("FlipYearAiSmoke","AUTO_PATCH_PASS graphic, noise, flat, magnification, native corner crop, parity");
    }
    private void resumeTest(Upscaler sdk,Bitmap input)throws Exception{
        ContentResolver cr=getTargetContext().getContentResolver();
        File src=scratch(".png"),dest=scratch(".png"),ref=scratch(".png"),dir=scratch(".cache");
        File sentinel=new File(dir,"keep.txt");
        Uri uri=Uri.fromFile(src);
        Upscaler.Options o=new Upscaler.Options(Upscaler.Model.DENOISE,Upscaler.Backend.CPU,1,32,2,100000,25);
        Upscaler.Progress stop=(done,total,b)->{if(done==4)throw new CancellationException();};
        try{
            try(FileOutputStream f=new FileOutputStream(src)){require(input.compress(Bitmap.CompressFormat.PNG,100,f),"source");}
            sdk.enhanceToPng(cr,uri,ref,o,null);
            byte[] expected=java.nio.file.Files.readAllBytes(ref.toPath());
            for(int pass=0;pass<4;pass++){
                try{sdk.enhanceToPngResumable(cr,uri,dest,dir,o,stop);throw new AssertionError("no stop");}
                catch(CancellationException ok){}
                File[] parts=dir.listFiles();
                require(!dest.exists()&&parts!=null&&parts.length==1&&parts[0].length()>32,"first strip not recorded");
                if(pass==1)try(java.io.RandomAccessFile f=new java.io.RandomAccessFile(parts[0],"rw")){
                    f.seek(54);int v=f.readUnsignedByte();f.seek(54);f.write(v^1);
                }
                if(pass==2)try(java.io.RandomAccessFile f=new java.io.RandomAccessFile(parts[0],"rw")){
                    f.setLength(f.length()-3);
                }
                if(pass==3){
                    require(sdk.enhanceToPngResumable(cr,uri,dest,dir,o.withSelection(new Selection(.1f,.2f,.7f,.8f,true,12)),null).reusedTiles==0,"wrong rectangle reused");
                    require(dest.delete(),"remove partial selection output");
                    require(sdk.enhanceToPngResumable(cr,uri,dest,dir,o.withStrength(60),null).reusedTiles==0,"wrong strength reused");
                    require(dest.delete(),"remove mixed output");
                    Upscaler.Options other=new Upscaler.Options(Upscaler.Model.DENOISE,Upscaler.Backend.CPU,1,32,2,100000,50);
                    require(sdk.enhanceToPngResumable(cr,uri,dest,dir,other,null).reusedTiles==0,"wrong parameters reused");
                    require(dest.delete(),"remove alternate output");
                    Bitmap changed=Bitmap.createBitmap(input.getWidth(),input.getHeight(),Bitmap.Config.ARGB_8888);
                    changed.eraseColor(0xff123456);
                    try(FileOutputStream f=new FileOutputStream(src)){changed.compress(Bitmap.CompressFormat.PNG,100,f);}
                    finally{changed.recycle();}
                    require(sdk.enhanceToPngResumable(cr,uri,dest,dir,o,null).reusedTiles==0,"same URI different contents");
                    require(dest.delete()&&sentinel.createNewFile(),"sentinel");
                    require(Upscaler.clearResumeCache(dir)==1&&sentinel.isFile(),"selective cache cleanup");
                    break;
                }
                try(Upscaler fresh=new Upscaler(getTargetContext())){
                    Upscaler.StreamResult result=fresh.enhanceToPngResumable(cr,uri,dest,dir,o,null);
                    require(result.reusedTiles==(pass==0?3:0),"unexpected restored count "+result.reusedTiles);
                    require(Arrays.equals(expected,java.nio.file.Files.readAllBytes(dest.toPath())),"resumed bytes differ");
                    require(dir.listFiles().length==0,"cache remained after success");
                    require(dest.delete(),"remove resumed output");
                }
            }
            android.util.Log.i("FlipYearAiSmoke","RESUME_PASS restored 3/6 tiles, PNG bytes identical, CRC, torn write, changed options, changed source and cleanup");
        }finally{src.delete();ref.delete();dest.delete();Upscaler.clearResumeCache(dir);sentinel.delete();dir.delete();}
    }
    private void multiRegionTest(Upscaler sdk,Bitmap input)throws Exception{
        Selection a=new Selection(.03f,.05f,.66f,.81f,false,0);
        Selection b=new Selection(.49f,.25f,.96f,.97f,false,0);
        Selection guard=new Selection(.40f,.34f,.76f,.61f,true,0);
        Selection[] draft={a,b,guard};
        Upscaler.Options base=new Upscaler.Options(Upscaler.Model.DENOISE,Upscaler.Backend.CPU,1,32,2,100000,25);
        Upscaler.Options mixed=base.withSelections(draft).withStrength(70);
        draft[0]=guard;
        require(mixed.selection==a&&mixed.selections.size()==3&&mixed.withSelections().selection==null,"immutable selection copy");
        try{mixed.selections.clear();throw new AssertionError("mutable regions");}catch(UnsupportedOperationException ok){}
        try{base.withSelections(a,b,a,b,a,b,a,b,a);throw new AssertionError("too many");}catch(IllegalArgumentException ok){}
        ContentResolver cr=getTargetContext().getContentResolver();
        File src=scratch(".png"),dst=scratch(".png"),dir=scratch(".cache");Uri uri=Uri.fromFile(src);
        try{
            try(FileOutputStream f=new FileOutputStream(src)){input.compress(Bitmap.CompressFormat.PNG,100,f);}
            int w=input.getWidth(),h=input.getHeight();
            int[] raw=pixels(input);
            Upscaler.Result full=sdk.enhance(input,base.withStrength(70),null);
            Upscaler.Result selected=sdk.enhance(input,mixed,null);
            Upscaler.Result reverse=sdk.enhance(input,mixed.withSelections(guard,b,a),null);
            try{
                int[] enhanced=pixels(full.bitmap),out=pixels(selected.bitmap);
                require(Arrays.equals(out,pixels(reverse.bitmap)),"order dependent");
                for(int i=0;i<raw.length;i++){
                    float x=(i%w+.5f)/w,y=(i/w+.5f)/h;
                    boolean include=false,exclude=false;
                    for(Selection q:mixed.selections)if(x>=q.left&&x<q.right&&y>=q.top&&y<q.bottom){
                        if(q.protect)exclude=true;else include=true;
                    }
                    require(out[i]==(include&&!exclude?enhanced[i]:raw[i]),"union or priority mismatch");
                }
                try(Upscaler.Preview patch=sdk.preview(cr,uri,0f,0f,mixed)){
                    int[] ref=new int[1024];selected.bitmap.getPixels(ref,0,32,0,0,32,32);
                    patch.setStrength(0);patch.setStrength(70);
                    require(Arrays.equals(ref,pixels(patch.after)),"multi-region preview");
                }
                try{sdk.enhanceToPngResumable(cr,uri,dst,dir,mixed,(n,t,k)->{if(n==4)throw new CancellationException();});
                    throw new AssertionError("missing interruption");}catch(CancellationException ok){}
                require(sdk.enhanceToPngResumable(cr,uri,dst,dir,mixed.withSelections(a,b),null).reusedTiles==0,"stale protection reused");
                require(dst.delete(),"remove control output");
                require(sdk.enhanceToPngResumable(cr,uri,dst,dir,mixed,null).reusedTiles==3,"multi-area resume");
                Bitmap png=BitmapFactory.decodeFile(dst.getPath());
                try{require(Arrays.equals(out,pixels(png)),"resumed multi-area pixels");}finally{png.recycle();}
                require(Arrays.equals(raw,pixels(input)),"input modified");
            }finally{full.bitmap.recycle();selected.bitmap.recycle();reverse.bitmap.recycle();}
        }finally{src.delete();dst.delete();Upscaler.clearResumeCache(dir);dir.delete();}
        android.util.Log.i("FlipYearAiSmoke","MULTI_REGION_PASS order, union, protected overlap, preview, cache isolation and resumed PNG");
    }
    private void regionTest(Upscaler sdk,Bitmap input)throws Exception{
        ContentResolver cr=getTargetContext().getContentResolver();
        File src=scratch(".png"),dst=scratch(".png");Uri uri=Uri.fromFile(src);
        Upscaler.Options o=new Upscaler.Options(Upscaler.Model.DENOISE,Upscaler.Backend.CPU,1,32,2,100000,25);
        try{new Selection(Float.NaN,0,1,1,false,0);throw new AssertionError("NaN accepted");}catch(IllegalArgumentException ok){}
        try{new Selection(.6f,0,.4f,1,true,0);throw new AssertionError("inverted box accepted");}catch(IllegalArgumentException ok){}
        Upscaler.Result full=sdk.enhance(input,o,null);
        try{
            try(FileOutputStream f=new FileOutputStream(src)){input.compress(Bitmap.CompressFormat.PNG,100,f);}
            int w=input.getWidth(),h=input.getHeight();int[] raw=pixels(input),ai=pixels(full.bitmap);
            for(boolean protect:new boolean[]{false,true})for(int fade:new int[]{0,20}){
                Selection sel=new Selection(0f,0f,.45f,.8f,protect,fade);
                Upscaler.Options cfg=o.withSelection(sel).withStrength(100);
                require(cfg.selection==sel&&cfg.withSelection(null).selection==null,"options selection");
                Upscaler.Result result=sdk.enhance(input,cfg,null);
                try{
                    int[] out=pixels(result.bitmap);int altered=0,soft=0;
                    for(int i=0;i<raw.length;i++){
                        boolean in=(i%w+.5f)<w*.45f&&(i/w+.5f)<h*.8f;
                        if(in==protect)require(out[i]==raw[i],"modified protected pixel");
                        else if(fade==0)require(out[i]==ai[i],"hard mask mismatch");
                        if(out[i]!=raw[i])altered++;
                        if(out[i]!=raw[i]&&out[i]!=ai[i])soft++;
                    }
                    require(altered>0&&(fade==0||soft>0),"missing enhancement or feather");
                    sdk.enhanceToPng(cr,uri,dst,cfg,null);
                    Bitmap decoded=BitmapFactory.decodeFile(dst.getPath());
                    try{require(Arrays.equals(out,pixels(decoded)),"region stream mismatch");}
                    finally{decoded.recycle();dst.delete();}
                    try(Upscaler.Preview patch=sdk.preview(cr,uri,0,0,cfg)){
                        int[] first=new int[32*32];result.bitmap.getPixels(first,0,32,0,0,32,32);
                        patch.setStrength(0);require(Arrays.equals(pixels(patch.after),pixels(patch.before)),"masked preview reset");
                        patch.setStrength(100);require(Arrays.equals(first,pixels(patch.after)),"masked preview mismatch");
                    }
                }finally{result.bitmap.recycle();}
            }
            require(Arrays.equals(raw,pixels(input)),"changed original");
        }finally{full.bitmap.recycle();src.delete();dst.delete();}
        android.util.Log.i("FlipYearAiSmoke","REGION_PASS include/exclude, feather, original pixels, preview, bitmap and PNG parity");
    }
    private static Object member(Object target,String name){
        try{java.lang.reflect.Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(target);}
        catch(Exception e){throw new IllegalStateException(e);}
    }
    private static void call(Object target,String name){
        try{java.lang.reflect.Method m=target.getClass().getDeclaredMethod(name);m.setAccessible(true);m.invoke(target);}
        catch(Exception e){throw new IllegalStateException(e);}
    }
    private static boolean button(android.view.View v,String text){
        if(v instanceof android.widget.Button&&text.contentEquals(((android.widget.Button)v).getText())){v.performClick();return true;}
        if(v instanceof android.view.ViewGroup){
            android.view.ViewGroup g=(android.view.ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++)if(button(g.getChildAt(i),text))return true;
        }
        return false;
    }
    private void selectionUi()throws Exception{
        android.content.Context c=getTargetContext();String pkg=c.getPackageName(),id="local-photo-"+UUID.randomUUID();
        File folder=new File(c.getFilesDir(),"album-videos");folder.mkdirs();
        File source=new File(folder,id+".bin");
        try(java.io.InputStream in=c.getResources().openRawResource(c.getApplicationInfo().icon);
            FileOutputStream out=new FileOutputStream(source)){
            byte[] buf=new byte[8192];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);
        }
        Activity page=startActivitySync(new Intent().setClassName(pkg,pkg+".AiUpscaleActivity")
                .putExtra("source",id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try{
            for(int n=0;n<200&&!(Boolean)member(page,"loaded");n++){Thread.sleep(40);waitForIdleSync();}
            require((Boolean)member(page,"loaded"),"failed to open original");
            runOnMainSync(()->((android.view.View)member(page,"editArea")).performClick());
            waitForIdleSync();Thread.sleep(300);
            Object dialog=member(page,"editor");
            android.view.View view=(android.view.View)member(dialog,"box");
            android.graphics.RectF b=(android.graphics.RectF)member(view,"bounds");
            require(b.width()>0&&b.height()>0,"empty selection editor");
            runOnMainSync(()->{
                long start=android.os.SystemClock.uptimeMillis();
                int[] acts={0,2,1};
                for(int i=0;i<3;i++){
                    float f=i==0?.5f:.55f;
                    android.view.MotionEvent e=android.view.MotionEvent.obtain(start,start+i*10,acts[i],b.left+f*b.width(),b.centerY(),0);
                    view.dispatchTouchEvent(e);e.recycle();
                }
            });
            android.view.View root=((android.app.Dialog)member(dialog,"dialog")).getWindow().getDecorView();
            runOnMainSync(()->{
                button(root,"添加框");
                ((android.widget.RadioButton)member(dialog,"protect")).performClick();
                ((android.widget.SeekBar)member(dialog,"feather")).setProgress(18);
                button(root,"删除框");button(root,"撤销");
                button(root,"添加框");
            });
            waitForIdleSync();Thread.sleep(350);
            runOnMainSync(()->{
                ((android.view.ViewGroup)member(dialog,"choices")).getChildAt(1).performClick();
                button(root,"应用选区");
            });
            Selection[] areas=(Selection[])member(page,"selection");
            require(areas.length==3&&areas[1].protect&&areas[1].feather==18&&!areas[0].protect&&!areas[2].protect&&
                    Math.abs(areas[0].left-.25f)<.003f,"multiple area editor");
            runOnMainSync(()->{call(page,"remember");call(page,"loadSettings");});
            Selection[] restored=(Selection[])member(page,"selection");
            require(restored!=areas&&Arrays.equals(restored,areas),"multi area settings restore");
            c.getSharedPreferences("ai-stream-options",0).edit().clear().putString("source",id)
                .putFloat("l",.1f).putFloat("t",.2f).putFloat("r",.8f).putFloat("b",.9f)
                .putBoolean("protect",true).putInt("fade",19).commit();
            runOnMainSync(()->call(page,"loadSettings"));
            Selection[] legacy=(Selection[])member(page,"selection");
            require(legacy.length==1&&legacy[0].protect&&legacy[0].feather==19,"legacy settings");
            android.util.Log.i("FlipYearAiSmoke","REGION_UI_PASS drag, add, protect, delete, undo, select, apply, restore and legacy settings");
        }finally{runOnMainSync(page::finish);source.delete();c.getSharedPreferences("ai-stream-options",0).edit().clear().commit();}
    }
    private void strengthTest(Upscaler sdk,Bitmap input)throws Exception{
        ContentResolver cr=getTargetContext().getContentResolver();
        File source=scratch(".png"),out=scratch(".png");
        Uri uri=Uri.fromFile(source);
        Upscaler.Options o=new Upscaler.Options(Upscaler.Model.DENOISE,Upscaler.Backend.CPU,1,32,2,100000,25);
        require(o.strength==100&&o.withStrength(65).strength==65&&o.strength==100,"default and immutable options");
        for(int bad:new int[]{-1,101}){
            try{o.withStrength(bad);throw new AssertionError("bad strength accepted");}catch(IllegalArgumentException expected){}
        }
        try{
            try(FileOutputStream f=new FileOutputStream(source)){require(input.compress(Bitmap.CompressFormat.PNG,100,f),"input");}
            int[] raw=pixels(input);
            Upscaler.Result pure=sdk.enhance(input,o,null),zero=sdk.enhance(input,o.withStrength(0),null);
            Upscaler.Result mixed=sdk.enhance(input,o.withStrength(65),null);
            try{
                int[] full=pixels(pure.bitmap),blend=pixels(mixed.bitmap);
                require(Arrays.equals(raw,pixels(zero.bitmap))&&!Arrays.equals(raw,full),"zero endpoint");
                for(int i=0;i<raw.length;i++)for(int k=0;k<=16;k+=8){
                    int ref=(((raw[i]>>>k)&255)*35+((full[i]>>>k)&255)*65+50)/100;
                    require(((blend[i]>>>k)&255)==ref,"65% blend");
                }
                sdk.enhanceToPng(cr,uri,out,o.withStrength(65),null);
                Bitmap decoded=BitmapFactory.decodeFile(out.getPath());
                try{require(Arrays.equals(blend,pixels(decoded)),"strength stream mismatch");}finally{decoded.recycle();}
                try(Upscaler.Preview patch=sdk.preview(cr,uri,0f,0f,o.withStrength(65))){
                    int loads=sdk.modelLoadCount();
                    int[] initial=pixels(patch.after),ref=new int[32*32];
                    mixed.bitmap.getPixels(ref,0,32,0,0,32,32);
                    require(Arrays.equals(initial,ref),"preview strength");
                    patch.setStrength(0);require(Arrays.equals(pixels(patch.before),pixels(patch.after)),"preview raw");
                    patch.setStrength(100);pure.bitmap.getPixels(ref,0,32,0,0,32,32);
                    require(Arrays.equals(ref,pixels(patch.after)),"preview full");
                    for(int i=0;i<=100;i++)patch.setStrength(i);
                    patch.setStrength(65);require(Arrays.equals(initial,pixels(patch.after))&&sdk.modelLoadCount()==loads,"preview drift");
                }
            }finally{pure.bitmap.recycle();zero.bitmap.recycle();mixed.bitmap.recycle();}
            Upscaler.Options up=new Upscaler.Options(Upscaler.Model.FAST_PHOTO,Upscaler.Backend.CPU,2,32,2,100000).withStrength(45);
            Upscaler.Result big=sdk.enhance(input,up,null);
            try{
                require(out.delete(),"clear first output");
                sdk.enhanceToPng(cr,uri,out,up,null);Bitmap actual=BitmapFactory.decodeFile(out.getPath());
                try{require(Arrays.equals(pixels(big.bitmap),pixels(actual)),"2x blend parity");}finally{actual.recycle();}
            }finally{big.bitmap.recycle();}
            require(Arrays.equals(raw,pixels(input)),"input changed");
        }finally{source.delete();out.delete();}
        android.util.Log.i("FlipYearAiSmoke","STRENGTH_PASS 0, 65, 100, 101 slider positions, exact preview, 1x and 2x stream parity");
    }
    private void previewTest(Upscaler sdk)throws Exception{
        Bitmap input=Bitmap.createBitmap(131,91,Bitmap.Config.ARGB_8888);
        Random r=new Random(312);
        for(int y=0;y<91;y++)for(int x=0;x<131;x++)input.setPixel(x,y,0xff000000|(95+r.nextInt(66))*65793);
        File src=scratch(".png");ContentResolver cr=getTargetContext().getContentResolver();Uri uri=Uri.fromFile(src);
        try{
            try(FileOutputStream out=new FileOutputStream(src)){input.compress(Bitmap.CompressFormat.PNG,100,out);}
            Upscaler.Options opt=new Upscaler.Options(Upscaler.Model.DENOISE,Upscaler.Backend.CPU,1,32,2,100000L,25);
            Upscaler.Result full=sdk.enhance(input,opt,null);int loads=sdk.modelLoadCount();
            Upscaler.Preview patch=sdk.preview(cr,uri,1f,1f,opt);
            try{
                int w=patch.before.getWidth(),h=patch.before.getHeight();
                require(patch.left+w==131&&patch.top+h==91&&(patch.left&1)==0&&(patch.top&1)==0,"edge alignment");
                require(patch.before.getPixel(w-1,h-1)==input.getPixel(130,90),"source edge");
                int[] ref=new int[w*h];full.bitmap.getPixels(ref,0,w,patch.left,patch.top,w,h);
                double diff=mse(ref,pixels(patch.after));require(diff<1.0,"patch parity "+diff);
                require(loads==sdk.modelLoadCount(),"preview weights reused");
            }finally{patch.close();full.bitmap.recycle();}
            require(patch.before.isRecycled()&&patch.after.isRecycled(),"patch release");
            boolean invalid=false;try{sdk.preview(cr,uri,Float.NaN,0f,opt);}catch(IllegalArgumentException ex){invalid=true;}
            require(invalid,"invalid coordinate");
            try(Upscaler.Preview fast=sdk.preview(cr,uri,.5f,.5f,new Upscaler.Options(Upscaler.Model.FAST_PHOTO,Upscaler.Backend.CPU,2,32,2,100000L))){
                require(fast.after.getWidth()==64&&fast.after.getHeight()==64,"2x tile scale");
            }
        }finally{input.recycle();src.delete();}
        android.util.Log.i("FlipYearAiSmoke","TILE_PREVIEW_PASS edge parity, reuse, release, 2x");
    }
    private android.view.View rowButton(Activity page,int row,int index){
        return ((android.view.ViewGroup)((android.view.ViewGroup)member(page,"list")).getChildAt(row)).getChildAt(index);
    }
    private void clickCopy(Activity page){
        runOnMainSync(()->{
            rowButton(page,0,2).performClick();
            ((android.app.AlertDialog)member(page,"copyDialog")).getButton(-1).performClick();
        });
        waitForIdleSync();
    }
    // Same deterministic scene in two positions plus one unrelated, textureless frame.
    private static Bitmap fixture(int n){
        Bitmap b=Bitmap.createBitmap(192,144,Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c=new android.graphics.Canvas(b);
        android.graphics.Paint p=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        c.drawColor(0xffa4cadd);if(n==2)return b;
        if(n==1)c.translate(12,-5);
        p.setShader(new android.graphics.LinearGradient(0,-6,0,100,0xff587dbc,0xffffdf9c,android.graphics.Shader.TileMode.CLAMP));
        c.drawRect(-20,-10,220,165,p);p.setShader(null);p.setColor(0xffffefae);c.drawCircle(127,51,19,p);
        android.graphics.Path ridge=new android.graphics.Path();
        ridge.moveTo(-20,56);ridge.lineTo(19,70);ridge.lineTo(61,39);ridge.lineTo(112,83);ridge.lineTo(162,55);
        ridge.lineTo(220,86);ridge.lineTo(220,105);ridge.lineTo(-20,105);ridge.close();
        p.setColor(0xff485c85);c.drawPath(ridge,p);
        p.setColor(0xfff4dab8);ridge.reset();ridge.moveTo(43,52);ridge.lineTo(61,39);ridge.lineTo(80,56);ridge.lineTo(60,48);ridge.close();c.drawPath(ridge,p);
        p.setColor(0xff203953);c.drawOval(-54,74,88,134,p);c.drawOval(119,78,220,117,p);
        p.setShader(new android.graphics.LinearGradient(0,92,0,152,0xffe8ad75,0xff336c93,android.graphics.Shader.TileMode.CLAMP));
        c.drawRect(-20,92,220,158,p);p.setShader(null);
        Random random=new Random(15);
        for(int i=0;i<230;i++){int x=random.nextInt(205)-12,y=94+random.nextInt(58);
            p.setColor(x>102&&x<150?0x90fff3b0:0x55465376);c.drawLine(x,y,x+random.nextInt(13)+1,y,p);}
        p.setColor(0xfff3f1d8);ridge.reset();ridge.moveTo(94,72);ridge.lineTo(94,104);ridge.lineTo(72,104);ridge.close();c.drawPath(ridge,p);
        p.setColor(0xfffc7548);ridge.reset();ridge.moveTo(96,78);ridge.lineTo(96,104);ridge.lineTo(110,104);ridge.close();c.drawPath(ridge,p);
        p.setColor(0xff1b2d40);c.drawRect(72,106,111,111,p);
        return b;
    }
    private void rejectRepeatedPattern(){
        int[] pixels=new int[120*90];
        for(int k=0;k<pixels.length;k++)pixels[k]=k%8<4?0xff335588:0xff99ee33;
        com.flipyear.upscale.RegionMatcher.Frame bands=new com.flipyear.upscale.RegionMatcher.Frame(120,90,pixels);
        SelectionPreset preset=new SelectionPreset(new Selection(.17f,.23f,.58f,.75f,false,20));
        require(com.flipyear.upscale.RegionMatcher.match(bands,bands,preset).status==
                com.flipyear.upscale.RegionMatcher.Status.AMBIGUOUS,"repeated stripe ambiguity");
    }
    private static final class ScaleCheck {
 static final int w=128,h=96; static int[] tex=new int[w*h];
 static int grey(int v){return 0xff000000|v*65793;}
 static int[] make(int dx,int dy,float scale) {
  int[] result=new int[w*h];for(int y=0;y<h;y++)for(int x=0;x<w;x++){
    double xx=(x+.5-w/2-dx)/scale+w/2-.5,yy=(y+.5-h/2-dy)/scale+h/2-.5;
    int i=(int)Math.floor(xx),j=(int)Math.floor(yy);double u=xx-i,v=yy-j;
    if(i<0||j<0||i+1>=w||j+1>=h)continue;
    int k=i+j*w;
    result[x+y*w]=grey((int)Math.round((1-v)*((1-u)*tex[k]+u*tex[k+1])+v*((1-u)*tex[k+w]+u*tex[k+w+1])));
  }return result;
 }
 static RegionMatcher.Frame f(int[] a){return new RegionMatcher.Frame(w,h,a);}

        static void verify(){
            Random r=new Random(411);
            for(int k=0;k<tex.length;k++)tex[k]=r.nextInt(240)+8;
            for(int j=0;j<2;j++){
                int[] b=tex.clone();
                for(int i=w+1;i<tex.length-w-1;i++)tex[i]=(b[i]*4+b[i+w]+b[i-w]+b[i-1]+b[i+1])/8;
            }
            RegionMatcher.Frame ref=f(make(0,0,1));
            SelectionPreset p=new SelectionPreset(new Selection(.25f,.25f,.75f,.75f,true,33));
            for(float scale:new float[]{.90f,.95f,1f,1.05f,1.10f}){
                RegionMatcher.Result result=RegionMatcher.matchWithScale(ref,f(make(5,-3,scale)),p);
                require(result.preset!=null,"scale proposal "+scale+" "+result.status);
                Selection q=result.preset.selections()[0];
                require(Math.abs((q.right-q.left)*2-scale)<.001&&Math.abs((q.top+q.bottom-1)*h/2+3)<.01&&
                    Math.abs((q.left+q.right-1)*w/2-5)<.01&&q.feather==33&&q.protect,"scale geometry");
            }
            android.util.Log.i("FlipYearAiSmoke","SCALE_PASS five scales, translation, protect and feather");
        }
    }
    private void reviewEdit(Object review,int index,String action)throws Exception{
        android.view.ViewGroup rows=(android.view.ViewGroup)member(review,"list");
        runOnMainSync(()->((android.view.ViewGroup)rows.getChildAt(index+1)).getChildAt(0).performClick());
        for(int i=0;i<180&&member(review,"editor")==null;i++){Thread.sleep(30);waitForIdleSync();}
        Object editor=member(review,"editor");require(editor!=null,"manual editor");
        android.view.View root=((android.app.Dialog)member(editor,"dialog")).getWindow().getDecorView();
        runOnMainSync(()->{button(root,"添加框");button(root,action);});waitForIdleSync();
    }
    private static Bitmap turn(Bitmap input,int quarter,int tilt){
        int iw=input.getWidth(),ih=input.getHeight(),w=quarter%2==0?iw:ih,h=quarter%2==0?ih:iw;
        int[] original=pixels(input),result=new int[w*h];
        double angle=Math.toRadians(90*quarter+tilt),c=Math.cos(angle),s=Math.sin(angle);
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            double dx=x+.5-w*.5,dy=y+.5-h*.5;
            double u=Math.min(iw-1,Math.max(0,c*dx+s*dy+(iw-1)*.5));
            double v=Math.min(ih-1,Math.max(0,c*dy-s*dx+(ih-1)*.5));
            int l=Math.min((int)u,iw-2),t=Math.min((int)v,ih-2),k=t*iw+l;
            u-=l;v-=t;int color=0xff000000;
            for(int bit=0;bit<=16;bit+=8){
                double a=((original[k]>>>bit)&255)*(1-u)+((original[k+1]>>>bit)&255)*u;
                double b=((original[k+iw]>>>bit)&255)*(1-u)+((original[k+iw+1]>>>bit)&255)*u;
                color|=(int)Math.round(a*(1-v)+b*v)<<bit;
            }
            result[y*w+x]=color;
        }
        return Bitmap.createBitmap(result,w,h,Bitmap.Config.ARGB_8888);
    }
    private void rotationUi()throws Exception{
        android.content.Context c=getTargetContext();String pkg=c.getPackageName();
        File folder=new File(c.getFilesDir(),"album-videos");folder.mkdirs();
        File[] originals=new File[3];JSONArray photos=new JSONArray();
        Bitmap ref=fixture(0);
        for(int k=0;k<3;k++){
            String id="local-photo-"+UUID.randomUUID();originals[k]=new File(folder,id+".bin");
            Bitmap b=k==0?ref:k==1?turn(ref,1,0):turn(ref,0,-6);
            try(FileOutputStream f=new FileOutputStream(originals[k])){b.compress(Bitmap.CompressFormat.PNG,100,f);}
            finally{if(b!=ref)b.recycle();}
            photos.put(new JSONObject().put("id",id).put("name","湖畔 0"+(k+1)).put("selected",true));
        }
        ref.recycle();
        Activity page=startActivitySync(new Intent().setClassName(pkg,pkg+".AiBatchActivity")
                .putExtra("batchItems",new JSONObject().put("entries",photos).toString()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try{
            runOnMainSync(()->rowButton(page,0,1).performClick());
            for(int i=0;i<150&&member(page,"editor")==null;i++){Thread.sleep(40);waitForIdleSync();}
            Object editor=member(page,"editor");
            android.view.View root=((android.app.Dialog)member(editor,"dialog")).getWindow().getDecorView();
            runOnMainSync(()->{
                button(root,"添加框");((android.widget.RadioButton)member(editor,"protect")).performClick();
                button(root,"应用选区");
            });waitForIdleSync();
            runOnMainSync(()->{
                rowButton(page,0,2).performClick();
                ((android.app.AlertDialog)member(page,"copyDialog")).getButton(-3).performClick();
            });waitForIdleSync();
            Object review=member(page,"review");require(review!=null,"rotation preview");
            for(int i=0;i<250&&!(Boolean)member(review,"ready");i++){Thread.sleep(45);waitForIdleSync();}
            SelectionPreset[] chosen=(SelectionPreset[])member(review,"chosen");
            require((Boolean)member(review,"ready")&&chosen[0]!=null&&chosen[1]!=null,"turn and tilt proposals");
            Selection p=chosen[0].selections()[1],q=chosen[1].selections()[1];
            require(p.protect&&q.protect&&Math.abs(p.left-.43f)<.001&&Math.abs(p.top-.54f)<.001
                &&Math.abs(p.right-.72f)<.001&&Math.abs(p.bottom-.85f)<.001,"rotated protection");
            require(q.right-q.left>.32f&&q.top<.28f,"enclosing tilt bounds");
            runOnMainSync(()->((android.view.View)member(review,"apply")).performClick());waitForIdleSync();
            java.util.List<?> items=(java.util.List<?>)member(page,"items");
            for(int i=0;i<2;i++){
                SelectionPreset saved=(SelectionPreset)member(items.get(i+1),"preset");
                require(Arrays.equals(chosen[i].selections(),SelectionPreset.decode(saved.encode()).selections()),"rotated persistence");
            }
            runOnMainSync(()->((android.view.View)member(page,"undoCopy")).performClick());
            require(((SelectionPreset)member(items.get(1),"preset")).size()==0&&((SelectionPreset)member(items.get(2),"preset")).size()==0,"turn undo");
            android.util.Log.i("FlipYearAiSmoke","ROTATION_PASS quarter turn, roll, protection, apply, persistence and undo");
        }finally{runOnMainSync(page::finish);for(File f:originals)f.delete();}
    }
    private void burst()throws Exception{
        ScaleCheck.verify();
        rejectRepeatedPattern();
        android.content.Context c=getTargetContext();String pkg=c.getPackageName();
        File folder=new File(c.getFilesDir(),"album-videos");folder.mkdirs();
        File[] originals=new File[3];JSONArray photos=new JSONArray();
        for(int k=0;k<3;k++){
            String id="local-photo-"+UUID.randomUUID();originals[k]=new File(folder,id+".bin");
            Bitmap b=fixture(k);
            try(FileOutputStream f=new FileOutputStream(originals[k])){b.compress(Bitmap.CompressFormat.PNG,100,f);}finally{b.recycle();}
            photos.put(new JSONObject().put("id",id).put("name",new String[]{"湖畔 01","湖畔 02","天空 03"}[k]).put("selected",true));
        }
        Activity page=startActivitySync(new Intent().setClassName(pkg,pkg+".AiBatchActivity")
                .putExtra("batchItems",new JSONObject().put("entries",photos).toString()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try{
            runOnMainSync(()->rowButton(page,0,1).performClick());
            for(int i=0;i<150&&member(page,"editor")==null;i++){Thread.sleep(40);waitForIdleSync();}
            Object editor=member(page,"editor");
            android.view.View root=((android.app.Dialog)member(editor,"dialog")).getWindow().getDecorView();
            runOnMainSync(()->{
                button(root,"添加框");((android.widget.RadioButton)member(editor,"protect")).performClick();
                button(root,"应用选区");
            });waitForIdleSync();
            java.util.List<?> items=(java.util.List<?>)member(page,"items");
            SelectionPreset first=(SelectionPreset)member(items.get(0),"preset");
            for(int pass=0;pass<3;pass++){
                runOnMainSync(()->{
                    rowButton(page,0,2).performClick();
                    ((android.app.AlertDialog)member(page,"copyDialog")).getButton(-3).performClick();
                });waitForIdleSync();
                Object review=member(page,"review");require(review!=null,"review missing");
                for(int i=0;i<160&&!(Boolean)member(review,"ready");i++){Thread.sleep(45);waitForIdleSync();}
                SelectionPreset[] chosen=(SelectionPreset[])member(review,"chosen");
                require((Boolean)member(review,"ready")&&chosen.length==2&&chosen[0]!=null&&chosen[1]==null,"match and skip "+java.util.Arrays.toString(chosen));
                require(((SelectionPreset)member(items.get(1),"preset")).size()==0,"premature apply");
                if(pass==2){
                    reviewEdit(review,1,"应用选区");
                    require(chosen[1]!=null&&chosen[1].size()==3,"manual override");
                    reviewEdit(review,0,"应用选区");
                    require(chosen[0].size()==3,"correction");
                    runOnMainSync(()->((android.view.View)member(review,"apply")).performClick());waitForIdleSync();
                    require(((SelectionPreset)member(items.get(2),"preset")).size()==3&&
                        ((SelectionPreset)member(items.get(1),"preset")).size()==3,"manual commit");
                    runOnMainSync(()->((android.view.View)member(page,"undoCopy")).performClick());
                    require(((SelectionPreset)member(items.get(2),"preset")).size()==0&&
                        ((SelectionPreset)member(items.get(1),"preset")).size()==0,"manual undo");
                    android.util.Log.i("FlipYearAiSmoke","CORRECT_PASS reopen, include rejected image, edit, commit, undo");
                    continue;
                }
                if(pass==0){
                    reviewEdit(review,1,"取消");require(chosen[1]==null,"cancel manual");
                    reviewEdit(review,0,"恢复全图");require(chosen[0].size()==0,"explicit full frame");
                    runOnMainSync(()->call(review,"dismiss"));waitForIdleSync();
                    require((Boolean)member(items.get(2),"selected")&&((SelectionPreset)member(items.get(1),"preset")).size()==0,"cancel");
                    continue;
                }
                android.view.ViewGroup rows=(android.view.ViewGroup)member(review,"list");
                runOnMainSync(()->button(rows,"套用"));require(chosen[0]==null,"disable proposal");
                runOnMainSync(()->{button(rows,"套用");((android.view.View)member(review,"apply")).performClick();});waitForIdleSync();
                SelectionPreset moved=(SelectionPreset)member(items.get(1),"preset");
                for(int k=0;k<2;k++){
                    Selection a=first.selections()[k],b=moved.selections()[k];
                    require(Math.abs((b.left-a.left)*192-12)<.01&&Math.abs((b.top-a.top)*144+5)<.01&&a.protect==b.protect&&a.feather==b.feather,"wrong shift");
                }
                require(!(Boolean)member(items.get(2),"selected")&&((SelectionPreset)member(items.get(2),"preset")).size()==0,"unsafe failed match");
                runOnMainSync(()->((android.view.View)member(page,"undoCopy")).performClick());
                require((Boolean)member(items.get(2),"selected")&&((SelectionPreset)member(items.get(1),"preset")).size()==0,"undo match");
            }
            android.util.Log.i("FlipYearAiSmoke","BURST_PASS +12/-5, both boxes, blank rejected, preview, cancel, toggle, apply and undo");
        }finally{runOnMainSync(page::finish);for(File f:originals)f.delete();}
    }
    private void batchRegions(Bitmap input,boolean auto)throws Exception{
        android.content.Context c=getTargetContext();String pkg=c.getPackageName();
        File folder=new File(c.getFilesDir(),"album-videos");folder.mkdirs();
        File[] originals=new File[3];
        String testId=UUID.randomUUID().toString();
        JSONArray photos=new JSONArray();
        for(int k=0;k<3;k++){
            String id="local-photo-"+UUID.randomUUID();originals[k]=new File(folder,id+".bin");
            try(FileOutputStream f=new FileOutputStream(originals[k])){input.compress(Bitmap.CompressFormat.PNG,100,f);}
            photos.put(new JSONObject().put("id",id).put("name","连拍0"+(k+1)+".png").put("selected",k!=2));
        }
        Activity page=startActivitySync(new Intent().setClassName(pkg,pkg+".AiBatchActivity")
                .putExtra("batchItems",new JSONObject().put("entries",photos).toString()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        android.content.SharedPreferences prefs=c.getSharedPreferences("album-media",0);
        try{
            runOnMainSync(()->rowButton(page,0,1).performClick());
            for(int i=0;i<150&&member(page,"editor")==null;i++){Thread.sleep(40);waitForIdleSync();}
            Object dialog=member(page,"editor");require(dialog!=null,"batch editor missing");
            android.view.View root=((android.app.Dialog)member(dialog,"dialog")).getWindow().getDecorView();
            runOnMainSync(()->{
                button(root,"添加框");((android.widget.RadioButton)member(dialog,"protect")).performClick();
                button(root,"应用选区");
            });
            waitForIdleSync();
            java.util.List<?> items=(java.util.List<?>)member(page,"items");
            SelectionPreset first=(SelectionPreset)member(items.get(0),"preset");
            require(first.size()==2&&first.selections()[1].protect,"batch editor regions");
            clickCopy(page);
            require(member(items.get(1),"preset")==first&&((SelectionPreset)member(items.get(2),"preset")).size()==0,"unselected changed");
            runOnMainSync(()->((android.view.View)member(page,"undoCopy")).performClick());
            require(((SelectionPreset)member(items.get(1),"preset")).size()==0,"undo shared regions");
            clickCopy(page);
            runOnMainSync(()->rowButton(page,2,0).performClick());
            waitForIdleSync();Thread.sleep(400);
            java.lang.reflect.Method encode=page.getClass().getDeclaredMethod("encodeItem",items.get(0).getClass());encode.setAccessible(true);
            JSONArray rows=new JSONArray();
            for(Object item:items)rows.put(((JSONObject)encode.invoke(page,item)).put("name","连拍0"+(rows.length()+1)+"_"+testId+".png"));
            JSONObject job=new JSONObject().put("rows",rows).put("regionVersion",1).put("mode",4).put("backend",1);
            String valid=job.toString();
            rows.getJSONObject(1).put("regions","bad");
            prefs.edit().putString("aiQueueV1",job.toString()).commit();
            runOnMainSync(()->call(page,"restoreQueue"));
            require((Boolean)member(items.get(1),"invalid")&&!(Boolean)member(items.get(1),"selected"),"unsafe restore");
            prefs.edit().putString("aiQueueV1",valid).commit();
            runOnMainSync(()->call(page,"restoreQueue"));waitForIdleSync();
            require(Arrays.equals(first.selections(),((SelectionPreset)member(items.get(1),"preset")).selections()),"restore shared regions");
            require(((SelectionPreset)member(items.get(2),"preset")).size()==0,"restore full");
            runOnMainSync(()->((android.view.View)member(page,auto?"autoBatch":"start")).performClick());
            for(int n=0;n<500&&(Boolean)member(page,"busy");n++){Thread.sleep(60);waitForIdleSync();}
            String log=((android.widget.TextView)member(page,"log")).getText().toString();
            require(!(Boolean)member(page,"busy")&&!prefs.contains("aiQueueV1"),"batch incomplete "+log);
            if(auto)require(log.contains("AI 精修"),"auto batch "+log);
            ContentResolver cr=c.getContentResolver();
            Uri table=android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
            int count=0;int[][] results=new int[3][];
            try(android.database.Cursor cur=cr.query(table,new String[]{"_id","_display_name"},"_display_name LIKE ?",new String[]{"连拍0%"+testId+"_AI_1x_%.png"},null)){
                while(cur.moveToNext()){
                    String name=cur.getString(1);int index=name.charAt(3)-'1';
                    if(index<0||index>=3||!name.startsWith("连拍0"+(index+1)+"_"+testId+"_AI_1x_"))continue;
                    Uri uri=android.content.ContentUris.withAppendedId(table,cur.getLong(0));
                    try(java.io.InputStream in=cr.openInputStream(uri)){
                        Bitmap png=BitmapFactory.decodeStream(in);results[index]=pixels(png);png.recycle();count++;
                    }finally{cr.delete(uri,null,null);}
                }
            }
            require(count==3&&Arrays.equals(results[0],results[1]),"batch copies "+count+" "+log);
            int[] raw=pixels(input);int changed=0;
            for(int j=0;j<raw.length;j++){
                float x=(j%input.getWidth()+.5f)/input.getWidth(),y=(j/input.getWidth()+.5f)/input.getHeight();
                boolean include=false,protect=false;
                for(Selection q:first.selections())if(x>=q.left&&x<q.right&&y>=q.top&&y<q.bottom){
                    if(q.protect)protect=true;else include=true;
                }
                if(!include||protect)require(results[0][j]==raw[j],"changed protected pixel");
                else if(results[0][j]!=raw[j])changed++;
            }
            require(changed>0&&!Arrays.equals(results[0],results[2]),"full frame vs preset");
            android.util.Log.i("FlipYearAiSmoke",(auto?"BATCH_RETOUCH_PASS":"BATCH_REGIONS_PASS")+" edit, copy, undo, unchecked, resume, invalid record, 3 MediaStore exports, protected pixels "+changed);
        }finally{
            prefs.edit().remove("aiQueueV1").remove("aiWritingV1").commit();
            runOnMainSync(page::finish);for(File file:originals)file.delete();
        }
    }
    private void albumTest(Bitmap input)throws Exception{
        String pkg=getTargetContext().getPackageName();
        Activity owner=startActivitySync(new Intent().setClassName(pkg,pkg+".AiBatchActivity")
            .putExtra("batchItems","{\"entries\":[],\"books\":[{\"id\":\"test\",\"title\":\"Test\",\"room\":10}]}")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        File dir=new File(owner.getCacheDir(),"ai-upscale-results");dir.mkdirs();
        File storage=new File(owner.getFilesDir(),"album-videos");storage.mkdirs();
        File old=new File(storage,"local-photo-"+UUID.randomUUID()+".bin");
        try{
            try(FileOutputStream f=new FileOutputStream(old)){input.compress(Bitmap.CompressFormat.PNG,100,f);}
            byte[] original=java.nio.file.Files.readAllBytes(old.toPath());
            ClassLoader cl=owner.getClassLoader();
            Class<?> cls=cl.loadClass(pkg+".CustomMedia"),cb=cl.loadClass(pkg+".MediaLibrary$Callback");
            // SharedPreferences can expose the in-memory token before commit returns.
            // Wait for the same result event that the album UI consumes.
            java.util.concurrent.BlockingQueue<String> notifications=new java.util.concurrent.LinkedBlockingQueue<>();
            Object sink=java.lang.reflect.Proxy.newProxyInstance(cl,new Class[]{cb},(p,m,args)->{
                if("script".equals(m.getName())&&args!=null&&args.length>0)notifications.offer(String.valueOf(args[0]));
                return null;
            });
            java.lang.reflect.Constructor<?> ctor=cls.getDeclaredConstructor(Activity.class,cb);ctor.setAccessible(true);
            Object media=ctor.newInstance(owner,sink);
            java.lang.reflect.Method batch=cls.getDeclaredMethod("importEnhancedBatch",String.class,String.class);batch.setAccessible(true);
            java.lang.reflect.Method ack=cls.getMethod("finishResult",String.class,boolean.class);
            java.lang.reflect.Method busy=cls.getDeclaredMethod("aiMediaBusy");busy.setAccessible(true);
            Class<?> queueType=cl.loadClass(pkg+".BatchCheckpoint");
            java.lang.reflect.Constructor<?> qc=queueType.getDeclaredConstructor(android.content.Context.class);qc.setAccessible(true);
            Object checkpoint=qc.newInstance(owner);
            java.lang.reflect.Method startQueue=queueType.getDeclaredMethod("start",JSONObject.class);startQueue.setAccessible(true);
            android.content.SharedPreferences prefs=owner.getSharedPreferences("album-media",0);
            for(boolean keep:new boolean[]{false,true}){
                JSONArray rows=new JSONArray();
                JSONArray list=new JSONArray();
                for(int n=0;n<3;n++){
                    String token=UUID.randomUUID().toString();
                    if(n!=1)try(FileOutputStream out=new FileOutputStream(new File(dir,token+".png"))){out.write(original);}
                    String row=UUID.randomUUID().toString();
                    rows.put(new JSONObject().put("key",row).put("id","device-"+(n+1)).put("name","Photo"+n+".png"));
                    list.put(new JSONObject().put("checkpoint",row).put("token",token).put("name","Photo"+n+".png").put("date","2025-01-02"));
                }
                startQueue.invoke(checkpoint,new JSONObject().put("rows",rows).put("book","test").put("strength",63));
                batch.invoke(media,"test",list.toString());
                String event=notifications.poll(6,java.util.concurrent.TimeUnit.SECONDS);
                require(event!=null&&event.contains("window.onAlbumMediaResult"),"missing ready callback "+event);
                String token=prefs.getString("pending","");
                require(!token.isEmpty()&&token.equals(member(media,"pendingToken")),"pending album transaction");
                File manifest=new File(owner.getFilesDir(),"album-result-"+token+".json");
                JSONObject doc=new JSONObject(new String(java.nio.file.Files.readAllBytes(manifest.toPath()),"UTF-8"));
                JSONArray pages=doc.getJSONArray("pages");
                require(pages.length()==2&&doc.getJSONArray("skipped").length()==1&&"test".equals(doc.getString("target")),"good and missing PNG");
                require(!pages.getJSONObject(0).getString("originalId").equals(pages.getJSONObject(1).getString("originalId")),"independent photo ids");
                ack.invoke(media,token,keep);
                for(int i=0;i<200&&(Boolean)busy.invoke(media);i++)Thread.sleep(30);
                require(!(Boolean)busy.invoke(media)&&!manifest.exists()&&!prefs.contains("pending"),"transaction cleared "+notifications.peek());
                JSONArray remaining=new JSONObject(prefs.getString("aiQueueV1","")).getJSONArray("rows");
                require(remaining.length()==(keep?1:3),"unconfirmed or rolled back");
                if(keep)require(remaining.getJSONObject(0).getString("key").equals(rows.getJSONObject(1).getString("key")),"wrong remaining item");
                for(int i=0;i<2;i++){
                    File file=new File(storage,pages.getJSONObject(i).getString("originalId")+".bin");
                    require(file.exists()==keep,"commit/rollback mismatch");
                    if(keep){require(Arrays.equals(original,java.nio.file.Files.readAllBytes(file.toPath())),"changed bytes");file.delete();}
                }
                require(Arrays.equals(original,java.nio.file.Files.readAllBytes(old.toPath())),"original changed");
            }
            String key=new JSONObject(prefs.getString("aiQueueV1","")).getJSONArray("rows").getJSONObject(0).getString("key");
            java.lang.reflect.Method restore=owner.getClass().getDeclaredMethod("restoreQueue");restore.setAccessible(true);
            java.lang.reflect.Method count=owner.getClass().getDeclaredMethod("selectedCount");count.setAccessible(true);
            Runnable reload=()->{try{restore.invoke(owner);}catch(Exception e){throw new RuntimeException(e);}};
            runOnMainSync(reload);require((Integer)count.invoke(owner)==1,"restore selected");
            java.lang.reflect.Field field=owner.getClass().getDeclaredField("strength");field.setAccessible(true);
            Object control=field.get(owner);
            java.lang.reflect.Method value=control.getClass().getDeclaredMethod("value");value.setAccessible(true);
            require((Integer)value.invoke(control)==63,"batch strength restore");
            java.lang.reflect.Method writing=queueType.getDeclaredMethod("beforePublish",String.class);writing.setAccessible(true);
            writing.invoke(checkpoint,key);require(key.equals(prefs.getString("aiWritingV1","")),"missing write marker");
            runOnMainSync(reload);require((Integer)count.invoke(owner)==0,"unconfirmed write auto-selected");
            java.lang.reflect.Method done=queueType.getDeclaredMethod("completePhone",String.class,boolean.class);done.setAccessible(true);
            done.invoke(qc.newInstance(owner),key,true);require(!prefs.contains("aiQueueV1")&&!prefs.contains("aiWritingV1"),"queue not cleared");
            android.util.Log.i("FlipYearAiSmoke","CHECKPOINT_PASS reload, rollback, failed item, ambiguous publication, pruning");
            android.util.Log.i("FlipYearAiSmoke","BATCH_COMMIT_PASS launch, missing item isolation, commit, rollback, original bytes");
        }finally{old.delete();runOnMainSync(owner::finish);}
    }
    private void nativeProbe(Upscaler sdk)throws Exception{
        android.content.Context c=getTargetContext();
        int w=984,h=326;
        int[] raw=new int[w*h];Random r=new Random(327);
        for(int i=0;i<raw.length;i++){
            int y=46+i%w/25+r.nextInt(49)-24;
            raw[i]=0xff000000|y*65793;
        }
        File f=File.createTempFile("sensor",".png",c.getCacheDir()),dst=new File(c.getCacheDir(),"smart-"+UUID.randomUUID()+".png");
        Bitmap b=Bitmap.createBitmap(raw,w,h,Bitmap.Config.ARGB_8888);
        try{
            try(FileOutputStream o=new FileOutputStream(f)){b.compress(Bitmap.CompressFormat.PNG,100,o);}
            Upscaler.Options opts=Upscaler.Options.strongRetouch();
            Upscaler.StreamResult result=sdk.enhanceToPng(c.getContentResolver(),Uri.fromFile(f),dst,opts,null);
            require(result.adjustments.denoise>=60&&result.adjustments.recovery==0,"native resolution noise detection");
            Bitmap rendered=BitmapFactory.decodeFile(dst.getPath());
            try(Upscaler.Preview part=sdk.preview(c.getContentResolver(),Uri.fromFile(f),.49f,.52f,opts)){
                int pw=part.after.getWidth(),ph=part.after.getHeight();int[] region=new int[pw*ph];
                rendered.getPixels(region,0,pw,part.left,part.top,pw,ph);
                require(Arrays.equals(region,pixels(part.after)),"large preview parity");
            }finally{rendered.recycle();}
            android.util.Log.i("FlipYearAiSmoke","STRONG_NOISE_PASS original scale, no inverse filter, 984x326 preview and export parity");
        }finally{b.recycle();f.delete();dst.delete();}
    }
    private void retouchUi(Upscaler sdk)throws Exception{
        android.content.Context c=getTargetContext();
        String pkg=c.getPackageName(),id="local-photo-"+UUID.randomUUID();
        File folder=new File(c.getFilesDir(),"album-videos");folder.mkdirs();
        File src=new File(folder,id+".bin");
        Bitmap input;
        try(java.io.InputStream fixture=getContext().getAssets().open("china.jpg")){
            input=BitmapFactory.decodeStream(fixture);
        }
        int w=input.getWidth(),h=input.getHeight();
        int[] raw=pixels(input);
        try(FileOutputStream out=new FileOutputStream(src)){input.compress(Bitmap.CompressFormat.PNG,100,out);}
        byte[] original=java.nio.file.Files.readAllBytes(src.toPath());
        Upscaler.Options opts=Upscaler.Options.strongRetouch();
        Upscaler.Result smart=sdk.enhance(input,Upscaler.Options.smartRetouch(),null);
        int[] smartPixels=pixels(smart.bitmap);smart.bitmap.recycle();
        Upscaler.Result vivid=sdk.enhance(input,Upscaler.Options.vividRetouch(),null);
        int[] vividPixels=pixels(vivid.bitmap);vivid.bitmap.recycle();
        Upscaler.Result natural=sdk.enhance(input,Upscaler.Options.autoRetouch(),null);
        int[] baseline=pixels(natural.bitmap);
        require(!natural.adjustments.vividStyle,"legacy style");natural.bitmap.recycle();
        int loads=sdk.modelLoadCount();
        Upscaler.Result full=sdk.enhance(input,opts,null);
        Upscaler.Result zero=sdk.enhance(input,opts.withStrength(0),null);
        Upscaler.Result masked=sdk.enhance(input,opts.withSelection(new Selection(.25f,.25f,.75f,.75f,true,0)),null);
        int[] expected=pixels(full.bitmap),protectedPixels=pixels(masked.bitmap);
        require(!Arrays.equals(expected,baseline)&&full.adjustments.strongStyle&&!Arrays.equals(expected,smartPixels)&&sdk.modelLoadCount()==loads&&Arrays.equals(raw,pixels(zero.bitmap)),"retouch settings");
        long gain=0;
        for(int i=0;i<raw.length;i++){
            int x=i%w,y=i/w;
            boolean guard=x>=w/4&&x<3*w/4&&y>=h/4&&y<3*h/4;
            require(protectedPixels[i]==(guard?raw[i]:expected[i]),"retouch region");
            gain+=((expected[i]>>8)&255)-((raw[i]>>8)&255);
        }
        require(!Arrays.equals(raw,expected)&&Arrays.equals(raw,pixels(input)),"lift exposure and keep input");
        try(Upscaler.Preview patch=sdk.preview(c.getContentResolver(),Uri.fromFile(src),.5f,.5f,opts)){
            int pw=patch.after.getWidth(),ph=patch.after.getHeight();
            int[] reference=new int[pw*ph];
            full.bitmap.getPixels(reference,0,pw,patch.left,patch.top,pw,ph);
            require(Arrays.equals(reference,pixels(patch.after)),"retouch patch");
        }
        full.bitmap.recycle();zero.bitmap.recycle();masked.bitmap.recycle();
        // Keep the legacy reconstruction path covered, but never select it automatically.
        Bitmap small=Bitmap.createScaledBitmap(input,48,32,true);
        Upscaler.Result legacy=sdk.enhance(small,Upscaler.Options.hdRetouch(2),null);
        require(legacy.adjustments.strongStyle&&legacy.bitmap.getWidth()==96,"legacy HD");
        legacy.bitmap.recycle();
        int modelCount=sdk.modelLoadCount();
        Upscaler.Result four=sdk.enhance(small,Upscaler.Options.naturalHd(4),null);
        require(four.bitmap.getWidth()==192&&four.bitmap.getHeight()==128,"natural 4x");four.bitmap.recycle();small.recycle();
        Upscaler.Options hd=Upscaler.Options.naturalHd(2);
        long startTime=android.os.SystemClock.elapsedRealtime();
        Upscaler.Result twice=sdk.enhance(input,hd,null);
        long elapsed=android.os.SystemClock.elapsedRealtime()-startTime;
        require(twice.model==Upscaler.Model.RETOUCH_FINE&&!twice.adjustments.strongStyle&&twice.bitmap.getWidth()==w*2&&twice.bitmap.getHeight()==h*2,"natural dimensions");
        int[] hdPixels=pixels(twice.bitmap);twice.bitmap.recycle();
        Upscaler.Result plain=sdk.enhance(input,hd.withStrength(0),null);
        int[] linear=pixels(plain.bitmap);plain.bitmap.recycle();
        int maxShift=0,maxTint=0;
        for(int k=0;k<linear.length;k++){
            int a=hdPixels[k],b=linear[k],red=(a>>16&255)-(b>>16&255);
            int green=(a>>8&255)-(b>>8&255),blue=(a&255)-(b&255);
            maxTint=Math.max(maxTint,Math.max(Math.abs(red-blue),Math.abs(red-green)));
            maxShift=Math.max(maxShift,Math.max(Math.abs(blue),Math.abs(green)));
            maxShift=Math.max(maxShift,Math.abs(red));
        }
        require(maxShift>0&&maxShift<=28&&maxTint<=14&&modelCount==sdk.modelLoadCount(),"tone bounds");
        Bitmap chart=Bitmap.createBitmap(80,48,Bitmap.Config.ARGB_8888);
        chart.eraseColor(0xffddb39a);
        for(int j=0;j<48;j++)for(int i=0;i<32;i++)chart.setPixel(i,j,i<16?0xff151515:0xffbcbcbc);
        Upscaler.Result sample=sdk.enhance(chart,Upscaler.Options.naturalHd(1),null);
        for(int i:new int[]{8,24}){
            int pixel=sample.bitmap.getPixel(i,24);
            require((pixel>>16&255)==(pixel>>8&255)&&(pixel&255)==(pixel>>8&255),"neutral drift");
            require(Math.abs((pixel&255)-(chart.getPixel(i,24)&255))<=6,"neutral lift");
        }
        int tone=sample.bitmap.getPixel(58,24);
        int gap=(tone>>16&255)-(tone&255);
        require(gap>=53&&gap<67,"warm cast limit");
        sample.bitmap.recycle();chart.recycle();
        android.util.Log.i("FlipYearAiSmoke","NATURAL_PASS 2x ms="+elapsed+" maxShift="+maxShift+" maxTint="+maxTint);
        try(Upscaler.Preview patch=sdk.preview(c.getContentResolver(),Uri.fromFile(src),.5f,.5f,hd)){
            int[] changed=pixels(patch.after);patch.setStrength(0);
            require(!Arrays.equals(changed,pixels(patch.after)),"HD patch strength");
            patch.setStrength(100);require(Arrays.equals(changed,pixels(patch.after)),"HD patch reset");
        }
        // A synthetic fixture reproducible outside Android. No private photos in the build.
        Bitmap pattern=Bitmap.createBitmap(96,80,Bitmap.Config.ARGB_8888);
        for(int j=0;j<80;j++)for(int i=0;i<96;i++){
            int v=(i*3+j*2+((i+2*j)%13==0?35:0))%150;
            pattern.setPixel(i,j,0xff000000|((v+88)<<16)|((v+48)<<8)|(v+30));
        }
        Upscaler.Options aiOpt=new Upscaler.Options(Upscaler.Model.RETOUCH_AI,Upscaler.Backend.CPU,2,160,4,64_000_000L);
        Upscaler.Result fixture=sdk.enhance(pattern,aiOpt,null);
        try(FileOutputStream out=new FileOutputStream(new File(c.getExternalFilesDir(null),"ai-chart.png"))){
            fixture.bitmap.compress(Bitmap.CompressFormat.PNG,100,out);
        }
        fixture.bitmap.recycle();
        Upscaler.Result detail4=sdk.enhance(pattern,Upscaler.Options.aiRetouch(4),null);
        require(detail4.bitmap.getWidth()==384&&detail4.bitmap.getHeight()==320,"AI 4x");
        detail4.bitmap.recycle();pattern.recycle();
        Upscaler.Result reset=sdk.enhance(input,Upscaler.Options.gentle1x(),null);reset.bitmap.recycle();
        modelCount=sdk.modelLoadCount();
        long t0=android.os.SystemClock.elapsedRealtime();
        Upscaler.Result ai=sdk.enhance(input,Upscaler.Options.aiRetouch(2),null);
        long aiMs=android.os.SystemClock.elapsedRealtime()-t0;
        require(ai.model==Upscaler.Model.RETOUCH_AI&&sdk.modelLoadCount()>modelCount,"AI model required");
        int[] aiPixels=pixels(ai.bitmap);ai.bitmap.recycle();
        int visible=0;
        for(int k=0;k<aiPixels.length;k++)if(Math.abs((aiPixels[k]>>8&255)-(hdPixels[k]>>8&255))>=5)visible++;
        require(visible>aiPixels.length/100,"AI output too close to fast path");
        android.util.Log.i("FlipYearAiSmoke","AI_DETAIL_PASS delta>=5 on "+visible+"/"+aiPixels.length+" ms="+aiMs+" backend="+ai.backend);
        try(Upscaler.Preview patch=sdk.preview(c.getContentResolver(),Uri.fromFile(src),.5f,.5f,Upscaler.Options.aiRetouch(2))){
            int[] originalPatch=pixels(patch.after);patch.setStrength(0);
            require(!Arrays.equals(originalPatch,pixels(patch.after)),"AI strength zero");patch.setStrength(100);
            require(Arrays.equals(originalPatch,pixels(patch.after)),"AI strength reset");
        }
        require(Arrays.equals(raw,pixels(input)),"HD input changed");
        input.recycle();
        Activity automatic=startActivitySync(new Intent().setClassName(pkg,pkg+".HdRepairActivity")
            .putExtra("source",id).putExtra("autoRetouch",true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try{
            for(int i=0;i<3000&&member(automatic,"result")==null;i++){Thread.sleep(40);waitForIdleSync();}
            require(member(automatic,"result")!=null,"automatic editor "+((android.widget.TextView)member(automatic,"status")).getText());
            require(((android.view.View)member(automatic,"manual")).getVisibility()==android.view.View.GONE,"manual controls expanded");
            require(((android.view.View)member(automatic,"saveFile")).isEnabled(),"auto save unavailable");
            require(Arrays.equals(original,java.nio.file.Files.readAllBytes(src.toPath())),"auto modified original");
        }finally{runOnMainSync(automatic::finish);waitForIdleSync();}
        Activity page=startActivitySync(new Intent().setClassName(pkg,pkg+".AiUpscaleActivity")
            .putExtra("source",id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try{
            for(int i=0;i<400&&!(Boolean)member(page,"loaded");i++){Thread.sleep(40);waitForIdleSync();}
            runOnMainSync(()->((android.widget.Button[])member(page,"styles"))[6].performClick());
            for(int i=0;i<2400&&member(page,"streamedResult")==null;i++){Thread.sleep(40);waitForIdleSync();}
            Object r=member(page,"streamedResult");
            require(r!=null&&member(r,"model")==Upscaler.Model.RETOUCH_AI&&!((com.flipyear.upscale.AutoRetouch)member(r,"adjustments")).strongStyle&&(Integer)member(r,"width")==w*2&&(Integer)member(r,"height")==h*2,
                "auto start "+((android.widget.TextView)member(page,"status")).getText());
            Bitmap png=BitmapFactory.decodeFile(((File)member(page,"streamedFile")).getPath());
            int[] actual=pixels(png);long error=0;
            int[] quadrants=new int[4];
            for(int i=0;i<actual.length;i++){
                int x=i%(2*w),y=i/(2*w);
                if(actual[i]!=raw[(y/2)*w+x/2])quadrants[(y>=h?2:0)+(x>=w?1:0)]++;
                for(int bit=0;bit<24;bit+=8)error+=Math.abs(((actual[i]>>>bit)&255)-((aiPixels[i]>>>bit)&255));
            }
            require(error==0,"HD stream parity error "+error);
            for(int count:quadrants)require(count>actual.length/16,"untreated quadrant");
            try(FileOutputStream out=new FileOutputStream(new File(c.getExternalFilesDir(null),"hd.png"))){
                png.compress(Bitmap.CompressFormat.PNG,100,out);
            }
            png.recycle();android.util.Log.i("FlipYearAiSmoke","HD_PASS 2x, 4x, preview, quadrants "+Arrays.toString(quadrants)+" RGB sum abs error "+error);
            require((Boolean)member(page,"split")&&((android.view.View)member(page,"quickSave")).isEnabled(),"compare and save");
            Thread.sleep(5400);waitForIdleSync();
            Bitmap screen=getUiAutomation().takeScreenshot();require(screen!=null,"retouch screen");
            try(FileOutputStream out=new FileOutputStream(new File(c.getExternalFilesDir(null),"FlipYear-v2.26.0-retouch.png"))){
                screen.compress(Bitmap.CompressFormat.PNG,100,out);
            }finally{screen.recycle();}
            long opened=android.os.SystemClock.elapsedRealtime();
            runOnMainSync(()->((android.view.View)member(page,"enlarge")).performClick());waitForIdleSync();
            Object viewer=member(page,"pixelZoom");require(viewer!=null,"viewer not launched");
            for(int i=0;i<200&&member(viewer,"patch")==null;i++){Thread.sleep(20);waitForIdleSync();}
            long firstMs=android.os.SystemClock.elapsedRealtime()-opened;
            Bitmap tile=(Bitmap)member(viewer,"patch");
            require(tile!=null&&(Integer)member(viewer,"sample")==1&&(Float)member(viewer,"scale")==1f,"1:1 not ready");
            android.graphics.Rect area=(android.graphics.Rect)member(viewer,"loaded");
            int[] part=pixels(tile);
            for(int i=0;i<part.length;i++)if(part[i]!=actual[(area.top+i/area.width())*(w*2)+area.left+i%area.width()])throw new AssertionError("1:1 mismatch");
            android.view.View root=((android.app.Dialog)member(viewer,"dialog")).getWindow().getDecorView();
            int reads=(Integer)member(viewer,"reads");
            runOnMainSync(()->button(root,"2×"));Thread.sleep(300);waitForIdleSync();
            require((Float)member(viewer,"scale")==2f&&(Integer)member(viewer,"reads")==reads,"2x should reuse pixels");
            Bitmap zoomScreen=getUiAutomation().takeScreenshot();
            try(FileOutputStream out=new FileOutputStream(new File(c.getExternalFilesDir(null),"FlipYear-v2.26.0-zoom.png"))){
                zoomScreen.compress(Bitmap.CompressFormat.PNG,100,out);
            }finally{zoomScreen.recycle();}
            runOnMainSync(()->button(root,"4×"));Thread.sleep(120);waitForIdleSync();
            require((Float)member(viewer,"scale")==4f&&(Integer)member(viewer,"reads")==reads,"4x cache");
            runOnMainSync(()->button(root,"1:1"));Thread.sleep(120);waitForIdleSync();
            require((Float)member(viewer,"scale")==1f,"return to 1:1");
            runOnMainSync(()->call(viewer,"dismiss"));waitForIdleSync();
            android.util.Log.i("FlipYearAiSmoke","ZOOM_PASS "+part.length+" pixels matched PNG, 1x/2x/4x/1x reads="+reads+" open_ms="+firstMs);
            for(int i=0;i<3;i++){
                runOnMainSync(()->((android.view.View)member(page,"compare")).performClick());waitForIdleSync();
                require((Boolean)member(page,"split")== (i==2)&&(Boolean)member(page,"showingResult")== (i!=1),"compare toggle");
            }
            for(int pass=0;pass<4;pass++){
                final int style=(pass+1)%4;
                runOnMainSync(()->((android.widget.Button[])member(page,"styles"))[style].performClick());
                for(int i=0;i<2400&&member(page,"streamedResult")==null;i++){Thread.sleep(40);waitForIdleSync();}
                Object switched=member(page,"streamedResult");
                require(switched!=null,"missing style result");
                com.flipyear.upscale.AutoRetouch a=(com.flipyear.upscale.AutoRetouch)member(switched,"adjustments");
                require(a.vividStyle==(pass==2)&&a.smartStyle==(pass==0)&&a.strongStyle==(pass==3),"style toggle");
                Bitmap switchedPng=BitmapFactory.decodeFile(((File)member(page,"streamedFile")).getPath());
                if(pass==3)try(FileOutputStream out=new FileOutputStream(new File(c.getExternalFilesDir(null),"strong.png"))){
                    switchedPng.compress(Bitmap.CompressFormat.PNG,100,out);
                }
                require(Arrays.equals(pass==0?smartPixels:pass==1?baseline:pass==2?vividPixels:expected,pixels(switchedPng)),"style applied on top of old image");switchedPng.recycle();
            }
            android.util.Log.i("FlipYearAiSmoke","STRONG_PASS 160 vs 96 tiles, strong to smart to natural to vivid to strong, pixel exact");
            // Test the isolated worker on 2x, after the retouch path has completed.
            runOnMainSync(()->{
                ((android.widget.Spinner)member(page,"model")).setSelection(0);
                ((android.widget.Spinner)member(page,"scale")).setSelection(1);
                ((android.widget.Spinner)member(page,"sourceMode")).setSelection(2);
                ((android.widget.Spinner)member(page,"backend")).setSelection(1);
            });waitForIdleSync();runOnMainSync(()->((android.widget.Button)member(page,"start")).performClick());
            for(int i=0;i<3000&&member(page,"streamedResult")==null;i++){Thread.sleep(40);waitForIdleSync();}
            Object guarded=member(page,"streamedResult");
            require(guarded!=null&&(Integer)member(guarded,"width")==w*2&&(Integer)member(guarded,"height")==h*2&&member(guarded,"model")==Upscaler.Model.FAST_PHOTO,"guarded 2x failed");
            android.util.Log.i("FlipYearAiSmoke","GUARDED_2X_PASS");
            require(Arrays.equals(original,java.nio.file.Files.readAllBytes(src.toPath())),"original bytes changed");
            android.util.Log.i("FlipYearAiSmoke","RETOUCH_PASS one click, original bytes, exposure, mask, strength, preview, stream parity and compare");
        }finally{runOnMainSync(page::finish);src.delete();}
    }

    // Very small source exercises the smart second-stage worker, exact-size PNG,
    // and automatic engine setting without making CI run a huge photograph.
    private void smartHugeSmoke()throws Exception{
        android.content.Context c=getTargetContext();String pkg=c.getPackageName(),id="local-photo-"+UUID.randomUUID();
        File folder=new File(c.getFilesDir(),"album-videos");folder.mkdirs();File source=new File(folder,id+".bin");
        int w=48,h=36;Bitmap chart=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        try{
            int[] p=new int[w*h];for(int y=0;y<h;y++)for(int x=0;x<w;x++){
                int q=x<24?200+(int)(15*Math.sin(x*1.6)+8*Math.cos(y*1.2)):160;
                p[y*w+x]=0xff000000|q*65793;
            }
            chart.setPixels(p,0,w,0,0,w,h);
            try(FileOutputStream out=new FileOutputStream(source)){require(chart.compress(Bitmap.CompressFormat.PNG,100,out),"smart chart");}
        }finally{chart.recycle();}
        byte[] original=java.nio.file.Files.readAllBytes(source.toPath());
        Activity page=startActivitySync(new Intent().setClassName(pkg,pkg+".AiUpscaleActivity")
            .putExtra("source",id).putExtra("hugeDefault",true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try{
            for(int i=0;i<400&&!(Boolean)member(page,"loaded");i++){Thread.sleep(40);waitForIdleSync();}
            require((Boolean)member(page,"loaded"),"smart source loading");
            require(((android.widget.Spinner)member(page,"deepScale")).getSelectedItemPosition()==1,"smart mode default");
            runOnMainSync(()->{
                ((android.widget.Spinner)member(page,"backend")).setSelection(1);
                ((android.widget.Button)member(page,"start")).performClick();
            });
            for(int i=0;i<3000&&member(page,"streamedResult")==null;i++){Thread.sleep(40);waitForIdleSync();}
            Object result=member(page,"streamedResult");
            require(result!=null&&(Integer)member(result,"width")==w*8&&(Integer)member(result,"height")==h*8,
                "smart huge worker "+((android.widget.TextView)member(page,"status")).getText());
            Bitmap png=BitmapFactory.decodeFile(((File)member(page,"streamedFile")).getPath());
            require(png!=null&&png.getWidth()==w*8&&png.getHeight()==h*8,"smart huge dimensions");
            png.recycle();require(Arrays.equals(original,java.nio.file.Files.readAllBytes(source.toPath())),"smart original changed");
            android.util.Log.i("FlipYearAiSmoke","SMART_HUGE_8X_PASS");
        }finally{runOnMainSync(page::finish);source.delete();waitForIdleSync();}
    }

    // Run real packaged ONNX graphs in the target app's classloader and verify non-destructive outputs.
    // Optional large DDColor remains a separately imported model and is tested in the desktop fixture.
    private void photoToneSmoke() throws Exception {
        android.content.Context c=getTargetContext();
        ClassLoader loader=c.getClassLoader();
        Class<?> models=Class.forName("com.flipyear.album.PhotoToneModels",true,loader);
        Class<?> progress=Class.forName("com.flipyear.album.HdRepairModels$Progress",true,loader);
        Class<?> cancel=Class.forName("com.flipyear.album.HdRepairModels$Cancel",true,loader);
        Object tick=java.lang.reflect.Proxy.newProxyInstance(loader,new Class<?>[]{progress},(proxy,m,args)->null);
        Object noCancel=java.lang.reflect.Proxy.newProxyInstance(loader,new Class<?>[]{cancel},(proxy,m,args)->false);
        java.lang.reflect.Method run=models.getDeclaredMethod("lighting",android.content.Context.class,Bitmap.class,int.class,float.class,boolean.class,int.class,progress,cancel);run.setAccessible(true);
        Bitmap input=Bitmap.createBitmap(96,64,Bitmap.Config.ARGB_8888);
        int[] raw=new int[96*64];for(int i=0;i<raw.length;i++){int g=16+(i%96)*42/96+(i/96)%13;raw[i]=0xff000000|((g+7)<<16)|(g<<8)|(g-6);}
        input.setPixels(raw,0,96,0,0,96,64);
        try{
            for(int mode=0;mode<3;mode++){
                Bitmap out=(Bitmap)run.invoke(null,c,input,mode,.65f,true,96,tick,noCancel);
                try{
                    require(out.getWidth()==96&&out.getHeight()==64,"tone preserves dimensions");
                    require(!Arrays.equals(raw,pixels(out)),"real tone network changes output "+mode);
                    require(Arrays.equals(raw,pixels(input)),"tone source preserved");
                }finally{out.recycle();}
            }
            java.lang.reflect.Method fabric=models.getDeclaredMethod("fabric",android.content.Context.class,Bitmap.class,android.net.Uri.class,int.class,float.class,int.class,progress,cancel);
            fabric.setAccessible(true);
            for(int factor:new int[]{2,4}){
                Bitmap large=(Bitmap)fabric.invoke(null,c,input,null,factor,.85f,160,tick,noCancel);
                try{
                    require(large.getWidth()==96*factor&&large.getHeight()==64*factor,"fabric output dimensions");
                    require(Arrays.equals(raw,pixels(input)),"fabric preserves input");
                    require(large.getPixel(12,12)!=large.getPixel(90*factor,12),"fabric output not blank");
                }finally{large.recycle();}
            }
            android.util.Log.i("FlipYearAiSmoke","PHOTO_TONE_ONNX_PASS packaged IAT & Retinexformer");
        }finally{input.recycle();}
    }

    private void smoke() throws Exception {
        photoToneSmoke();
        int w=65,h=35;
        Bitmap input=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        int[] clean=new int[w*h],noisy=new int[w*h];Random random=new Random(41);
        for(int i=0;i<noisy.length;i++){
            int base=75+i%w/4;int a=255;
            clean[i]=(a<<24)|(base<<16)|((base+42)<<8)|(base+77);
            int p=a<<24;
            for(int k=0;k<24;k+=8){int n=((clean[i]>>>k)&255)+(int)Math.round(random.nextGaussian()*25);p|=Math.min(255,Math.max(0,n))<<k;}
            noisy[i]=p;
        }
        input.setPixels(noisy,0,w,0,0,w,h);
        try(Upscaler sdk=new Upscaler(getTargetContext())){
            int[] progress={0,0};
            Upscaler.Result denoise=sdk.enhance(input,new Upscaler.Options(Upscaler.Model.DENOISE,Upscaler.Backend.CPU,1,32,2,100000,25),(done,total,backend)->{progress[0]=done;progress[1]=total;});
            try{
                require(denoise.bitmap.getWidth()==w&&denoise.bitmap.getHeight()==h,"FFDNet odd dimensions");
                require(progress[0]==progress[1]&&progress[0]>1,"multi-tile progress");
                double before=mse(noisy,clean),after=mse(pixels(denoise.bitmap),clean);
                require(after<before,"FFDNet actual noise reduction "+before+" -> "+after);
                android.util.Log.i("FlipYearAiSmoke","FFDNet MSE "+before+" -> "+after);
                require(Arrays.equals(pixels(input),noisy),"source mutated");
            }finally{denoise.bitmap.recycle();}
            streaming(sdk,input);
            resumeTest(sdk,input);
            automatic(sdk,input);
            regionTest(sdk,input);
            multiRegionTest(sdk,input);
            strengthTest(sdk,input);
            previewTest(sdk);
            albumTest(input);
            selectionUi();
            batchRegions(input,false);
            batchRegions(input,true);
            burst();
            rotationUi();
            nativeProbe(sdk);
            retouchUi(sdk);
            smartHugeSmoke();
            Bitmap small=Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888);small.eraseColor(0xff8a6245);
            try{
                for(Upscaler.Model model:new Upscaler.Model[]{Upscaler.Model.FAST_PHOTO,Upscaler.Model.ANIME,Upscaler.Model.PORTRAIT}){
                    Upscaler.Result r=sdk.enhance(small,new Upscaler.Options(model,Upscaler.Backend.CPU,2,32,2,100000),null);
                    try{
                        require(r.bitmap.getWidth()==64&&r.bitmap.getHeight()==64,"upscale dimensions "+model);
                        require(r.model==model&&r.backend==Upscaler.Backend.CPU,"result identity");
                    }finally{r.bitmap.recycle();}
                }
                Bitmap transparent=Bitmap.createBitmap(9,7,Bitmap.Config.ARGB_8888);
                transparent.eraseColor(0x808a6245);
                int sourceAlpha=transparent.getPixel(0,0)>>>24;
                try{
                    Upscaler.Result r=sdk.enhance(transparent,new Upscaler.Options(Upscaler.Model.DENOISE,Upscaler.Backend.CPU,1,32,2,100000,10),null);
                    try{require((r.bitmap.getPixel(0,0)>>>24)==sourceAlpha,"alpha preservation");}
                    finally{r.bitmap.recycle();}
                }finally{transparent.recycle();}
                try{
                    sdk.enhance(small,new Upscaler.Options(Upscaler.Model.DENOISE,Upscaler.Backend.CPU,1,32,2,100000),(done,total,backend)->{throw new CancellationException();});
                    throw new AssertionError("cancellation not propagated");
                }catch(CancellationException expected){}
            }finally{small.recycle();}
        }finally{input.recycle();}
    }
}

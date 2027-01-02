package com.flipyear.album;

import android.content.Context;
import android.graphics.*;
import android.net.Uri;
import com.flipyear.upscale.*;
import java.io.*;
import java.util.*;

/** One full 4x neural pass, optional second neural pass, then exact bounded scanline export. */
final class LargeScaleRenderer {
    static final int[] SCALES={1,2,4,8,10,12,16,20};
    static final long MAX_PIXELS=640_000_000L;
    interface Progress{void post(int done,int total,String label);}
    static boolean fits(int w,int h,int f){return w>0&&h>0&&(long)w*f<=32768&&(long)h*f<=32768&&(long)w*h*f*f<=MAX_PIXELS&&FourXPolicy.fits(w,h);}
    static File preview(File output){return new File(output.getPath()+".preview.png");}
    static int clear(File root){int count=0;File[] a=root.listFiles();if(a!=null)for(File f:a)if(f.isFile()&&(f.getName().matches("[0-9a-f]{64}(-[24]x(-smart-v1)?)?[.](png|part)"))&&f.delete())count++;return count;}
    private static void verifyHeader(File f,int w,int h)throws IOException{
        try(LargePng.Reader r=new LargePng.Reader(f)){if(r.w!=w||r.h!=h)throw new IOException("中间图尺寸不符");}
        try(RandomAccessFile tail=new RandomAccessFile(f,"r")){
            if(tail.length()<57)throw new IOException("中间图未完成");
            tail.seek(tail.length()-12);
            if(tail.readInt()!=0||tail.readInt()!=0x49454e44||tail.readInt()!=0xae426082)throw new IOException("中间图未完成");
        }
    }
    private static String hash(byte[] b)throws Exception{
        byte[] digest=java.security.MessageDigest.getInstance("SHA-256").digest(b);
        StringBuilder s=new StringBuilder();for(byte a:digest)s.append(String.format(Locale.US,"%02x",a&255));return s.toString();
    }
    static void render(Context c,Uri source,File output,int w,int h,int factor,int strength,boolean deep,boolean smart,Selection[] areas,boolean cpu,Progress progress,Runnable check)throws Exception{
        if(!fits(w,h,factor)||factor<8)throw new IOException("超出超高清像素上限");
        int ow=w*factor,oh=h*factor;
        if(output.getParentFile().getUsableSpace()<Math.min(1800L*1024*1024,4L*ow*oh+96L*1024*1024))
            throw new IOException("可用空间不足，超高清 PNG 需要较大临时空间");
        File dir=new File(c.getCacheDir(),"huge-ai-bases");if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("无法建立超高清缓存");
        // Key binds complete neural intermediate to original bytes, model parameters and backend.
        progress.post(0,1000,"核对原图与 4 倍缓存");String identity;
        try(InputStream in=c.getContentResolver().openInputStream(source)){identity=OriginalBytes.transfer(in,null,AlbumArchive.MAX_VIDEO).checksum;}
        check.run();
        // Probe a small image of the current scene instead of assuming a GPU is always faster.
        Bitmap probe=PhotoDecoder.decode(c.getContentResolver(),source,160);
        final Upscaler.Model model;final StyleModel.Transform style;final Upscaler.Backend backend;
        try{
            int[] p=new int[probe.getWidth()*probe.getHeight()];probe.getPixels(p,0,probe.getWidth(),0,0,probe.getWidth(),probe.getHeight());
            AutoPlan analysis=new AutoPlan(p,probe.getWidth(),probe.getHeight(),80,2);
            model=analysis.noisy?Upscaler.Model.GENTLE_PHOTO:Upscaler.Model.FAST_PHOTO;
            style=areas.length==0&&!analysis.flat&&!analysis.document?PersonalStyle.choose(c,p,probe.getWidth(),probe.getHeight()):null;
            if(cpu)backend=Upscaler.Backend.CPU;
            else backend=fastBackend(c,probe,model,progress,check);
        }finally{probe.recycle();}
        String route=backend==Upscaler.Backend.CPU?"CPU":"GPU";
        progress.post(0,1000,route+" · "+(model==Upscaler.Model.GENTLE_PHOTO?"柔和降噪":"快速照片")+(style==null?"":" · 个人学习参数"));
        StringBuilder config=new StringBuilder(identity+"|v3|"+w+"|"+h+"|"+strength+"|"+backend+"|"+model);
        for(Selection a:areas)config.append("|").append(a.left).append(',').append(a.top).append(',').append(a.right).append(',').append(a.bottom).append(',').append(a.feather).append(',').append(a.protect);
        String key=hash(config.toString().getBytes("UTF-8"));File base=new File(dir,key+".png"),part=new File(dir,key+".part");
        File second=new File(output.getPath()+".stage2.png");
        File deepBase=null;
        // Avoid heavyweight second inference for protected/selected regions; the existing mask applies in stage one.
        deep=deep&&areas.length==0&&strength>0;
        int split=deep?230:660;
        boolean ok=false;
        try{
            if(base.isFile())try{verifyHeader(base,w*4,h*4);}catch(IOException broken){base.delete();}
            if(!base.isFile()){
                // Retain only the most recent completed base to cap private disk use.
                clear(dir);part.delete();
                try(Upscaler sdk=new Upscaler(c)){
                    Upscaler.Options options=new Upscaler.Options(model,backend,4,96,4,64_000_000L).withStrength(strength).withSelections(areas);
                    Upscaler.StreamResult r=sdk.enhanceToPngResumable(c.getContentResolver(),source,part,new File(c.getCacheDir(),backend==Upscaler.Backend.CPU?"ai-4x-cpu":"ai-4x-gpu"),options,
                        (n,total,b)->{check.run();progress.post((int)(split*(long)n/Math.max(1,total)),1000,route+" · 第一次 AI 超分 "+n+"/"+total);});
                    if(r.width!=w*4||r.height!=h*4)throw new IOException("原图尺寸已变化");
                }
                if(!part.renameTo(base))throw new IOException("无法保存神经超分缓存");
            }else progress.post(split,1000,"已复用 4 倍 AI 超分缓存");
            check.run();File input=base;
            if(deep){
                int multiple=factor>=16?4:2;
                // A completed second neural pass is independent of the final 8/10/12 or 16/20 multiplier.
                deepBase=new File(dir,key+"-"+multiple+"x"+(smart?"-smart-v1":"")+".png");
                if(deepBase.isFile())try{verifyHeader(deepBase,w*4*multiple,h*4*multiple);}catch(IOException broken){deepBase.delete();}
                if(!deepBase.isFile()){
                    File[] old=dir.listFiles();if(old!=null)for(File f:old)
                        if(f.isFile()&&f.getName().matches("[0-9a-f]{64}-[24]x(-smart-v1)?[.]png"))f.delete();
                    stageTwo(c,base,second,multiple,Math.max(35,Math.round(strength*.65f)),backend,smart,progress,check);
                    try(FileOutputStream sync=new FileOutputStream(second,true)){sync.getFD().sync();}
                    if(!second.renameTo(deepBase))throw new IOException("无法保存二次 AI 缓存");
                }else progress.post(850,1000,smart?"已复用智能二次 AI 缓存":"已复用二次 AI 完整缓存");
                input=deepBase;
            }
            int pw=Math.max(1,(int)Math.round(ow*Math.min(1,1000d/Math.max(ow,oh))));
            int ph=Math.max(1,(int)Math.round(oh*Math.min(1,1000d/Math.max(ow,oh))));
            int[] mini=new int[pw*ph];int[] py={0};final int start=deep?850:660;
            try(LargePng.Writer writer=new LargePng.Writer(output,ow,oh)){
                LargePng.resize(input,ow,oh,(y,row)->{
                    writer.row(row,0);
                    while(py[0]<ph&&(long)(2*py[0]+1)*oh/(2*ph)==y){
                        for(int x=0;x<pw;x++)mini[py[0]*pw+x]=row[Math.min(ow-1,(int)((long)(2*x+1)*ow/(2*pw)))];py[0]++;
                    }
                    if((y&31)==0||y==oh-1)progress.post(start+(int)((1000-start)*(long)(y+1)/oh),1000,"输出 PNG 行 "+(y+1)+"/"+oh);
                },check,style==null?null:style::apply);
                writer.finish();
            }
            try(FileOutputStream sync=new FileOutputStream(output,true)){sync.getFD().sync();}
            Bitmap preview=Bitmap.createBitmap(pw,ph,Bitmap.Config.ARGB_8888);
            try{preview.setPixels(mini,0,pw,0,0,pw,ph);try(FileOutputStream out=new FileOutputStream(preview(output))){if(!preview.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("预览编码失败");out.getFD().sync();}}
            finally{preview.recycle();}
            ok=true;
        }finally{part.delete();second.delete();if(!ok){output.delete();preview(output).delete();}}
    }
    private static long time(Context c,Bitmap b,Upscaler.Model model,Upscaler.Backend backend,Runnable check)throws Exception{
        long start=System.nanoTime();
        try(Upscaler sdk=new Upscaler(c)){
            Bitmap out=sdk.enhance(b,new Upscaler.Options(model,backend,4,64,4,1_000_000L),null).bitmap;
            out.recycle();check.run();
        }
        return (System.nanoTime()-start)/1000000L;
    }
    private static Upscaler.Backend fastBackend(Context c,Bitmap probe,Upscaler.Model model,Progress progress,Runnable check)throws Exception{
        // A short cached benchmark per model/device avoids repeating initialization on every photo.
        File cache=new File(c.getCacheDir(),"huge-speed-"+model.name()+".txt");
        if(cache.isFile()&&System.currentTimeMillis()-cache.lastModified()<3L*24*3600000){
            try(DataInputStream in=new DataInputStream(new FileInputStream(cache))){int v=in.readInt();if(v==1||v==2)return v==1?Upscaler.Backend.CPU:Upscaler.Backend.VULKAN;}catch(IOException ignored){}
        }
        Bitmap sample=Bitmap.createScaledBitmap(probe,48,48,true);
        try{
            progress.post(0,1000,"GPU 小块测速");
            long gpu=time(c,sample,model,Upscaler.Backend.VULKAN,check);
            progress.post(0,1000,"CPU 小块测速 · GPU "+gpu+" ms");
            long cpu;
            try{cpu=time(c,sample,model,Upscaler.Backend.CPU,check);}catch(UpscaleException e){cpu=Long.MAX_VALUE;}
            Upscaler.Backend result=cpu<gpu*.90?Upscaler.Backend.CPU:Upscaler.Backend.VULKAN;
            progress.post(0,1000,"测速 CPU "+cpu+" ms / GPU "+gpu+" ms，选择 "+result);
            try(DataOutputStream out=new DataOutputStream(new FileOutputStream(cache))){out.writeInt(result==Upscaler.Backend.CPU?1:2);}catch(IOException ignored){}
            return result;
        }finally{if(sample!=probe)sample.recycle();}
    }
    /** Decode each 4x input scanline once. Reuse overlap rows and bound second-stage allocations to a strip. */
    private static void stageTwo(Context c,File in,File out,int mult,int strength,Upscaler.Backend backend,boolean smart,Progress progress,Runnable check)throws Exception{
        int halo=36,tile=backend==Upscaler.Backend.VULKAN?88:128;boolean ok=false;
        try(LargePng.Reader reader=new LargePng.Reader(in);Upscaler sdk=new Upscaler(c)){
            int w=reader.w,h=reader.h,ow=w*mult;
            int band=Math.max(8,Math.min(backend==Upscaler.Backend.VULKAN?88:128,(int)(10L*1024*1024/(4L*w*mult*mult))));
            int columns=(w+tile-1)/tile,total=columns*((h+band-1)/band),done=0,neural=0;
            LargePng.Axis xAxis=smart?new LargePng.Axis(w,ow):null,yAxis=smart?new LargePng.Axis(h,h*mult):null;
            ArrayList<int[]> rows=new ArrayList<>();int first=0,last=0;
            try(LargePng.Writer writer=new LargePng.Writer(out,ow,h*mult)){
                for(int y=0;y<h;y+=band){
                    check.run();int ch=Math.min(band,h-y),top=Math.max(0,y-halo),bottom=Math.min(h,y+ch+halo);
                    while(first<top){rows.remove(0);first++;}
                    while(last<bottom){int[] row=new int[w];reader.row(row);rows.add(row);last++;}
                    int[] strip=new int[ow*ch*mult];boolean[] chosen=null;
                    if(smart){
                        double[] scores=new double[columns];
                        for(int col=0;col<columns;col++){int x=col*tile;scores[col]=TexturePolicy.score(rows,first,w,h,x,y,Math.min(tile,w-x),ch);}
                        chosen=TexturePolicy.select(scores,backend==Upscaler.Backend.VULKAN);
                    }
                    for(int x=0;x<w;x+=tile){
                        check.run();int cw=Math.min(tile,w-x),left=Math.max(0,x-halo),right=Math.min(w,x+cw+halo),bw=right-left,bh=bottom-top;
                        boolean infer=!smart||chosen[x/tile];
                        if(infer){
                            Bitmap patch=Bitmap.createBitmap(bw,bh,Bitmap.Config.ARGB_8888),result=null;
                            try{
                                for(int j=0;j<bh;j++)patch.setPixels(rows.get(top-first+j),left,w,0,j,bw,1);
                                Upscaler.Options opt=new Upscaler.Options(Upscaler.Model.FAST_PHOTO,backend,mult,160,4,64_000_000L).withStrength(strength);
                                final int completed=done;
                                result=sdk.enhance(patch,opt,(n,t,b)->{check.run();progress.post(230+(int)(620L*completed/total),1000,(smart?"智能重点":"完整")+"二次 AI "+(completed+1)+"/"+total+" · "+n+"/"+t);}).bitmap;
                                result.getPixels(strip,x*mult,ow,(x-left)*mult,(y-top)*mult,cw*mult,ch*mult);
                                neural++;
                            }finally{if(result!=null)result.recycle();patch.recycle();}
                        }
                        if(smart)fillCore(rows,first,strip,ow,h*mult,x*mult,y*mult,cw*mult,ch*mult,mult,xAxis,yAxis,infer,check);
                        progress.post(230+(int)(620L*(++done)/total),1000,smart?"智能二次 · 已检查 "+done+"/"+total+" · AI "+neural+" 块":"二次 AI 超分 "+done+"/"+total);
                    }
                    for(int r=0;r<ch*mult;r++){check.run();writer.row(strip,r*ow);}
                }
                reader.finish();writer.finish();
            }ok=true;
        }finally{if(!ok)out.delete();}
    }
    private static void fillCore(ArrayList<int[]> rows,int first,int[] strip,int ow,int oh,int gx,int gy,int cw,int ch,int scale,
                                 LargePng.Axis x,LargePng.Axis y,boolean neural,Runnable check){
        if(!neural){LargePng.interpolateCore(rows,first,strip,ow,gx,gy,cw,ch,x,y,check);return;}
        for(int j=0;j<ch;j++){
            if((j&63)==0)check.run();
            int yy=gy+j;int[] top=rows.get(y.left[yy]-first),bottom=rows.get(y.right[yy]-first);int f=y.frac[yy];
            for(int i=0;i<cw;i++){
                int amount=neural?TexturePolicy.seam(i,j,cw,ch,gx,gy,ow,oh,6*scale):0;
                if(amount==256)continue;
                int xx=gx+i,idx=j*ow+xx,l=x.left[xx],r=x.right[xx],t=x.frac[xx];
                int base=LargePng.mix(LargePng.mix(top[l],top[r],t),LargePng.mix(bottom[l],bottom[r],t),f);
                strip[idx]=amount==0?base:LargePng.mix(base,strip[idx],amount);
            }
        }
    }

}

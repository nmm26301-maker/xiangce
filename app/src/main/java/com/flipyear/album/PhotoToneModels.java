package com.flipyear.album;

import android.content.Context;
import android.graphics.Bitmap;
import ai.onnxruntime.*;
import java.io.*;
import java.nio.FloatBuffer;
import java.util.*;

/** Three bundled learned lighting graphs and optional DDColor chroma-only inference. */
final class PhotoToneModels {
    static final int LOW_FAST=0, LOW_FINE=1, EXPOSURE=2, FABRIC=3;
    private static final String[] FILES={"iat_lol_v1.onnx","iat_lol_v1.onnx.data","iat_exposure.onnx","iat_exposure.onnx.data","resenh-web-dl.onnx","realesr-general-x4v3.onnx"};
    private static final long[] SIZES={66698,355264,66820,355264,6793096,4866420};
    private static final String[] SHA={"cfc50128b40b65edd0dbeeb724d283639d129f70fd838c159f9106c463277fca",
      "fc59e6ecbcff44683654c318b50e649321d83050528a14165f059b70d24d1901",
      "bd16c959a336b99ff15bef071ad6e9b081017241e5575d9e391653b676f2a5c6",
      "f92c0ab92266a096d117d3747fbbce244ca91e8a3f28f70db5b2048f478418a8",
      "d1626409382459efeb2f6937d38f6d3348de6c6956bb1c6796f31ef22784d7a7",
      "7b10e80021ec3e0ff35017ae5022791879d93a799b2e201e1010a37510202266"};
    static final String[] NAMES={"IAT 低光恢复","Retinexformer 精细暗光","IAT 曝光校正"};
    static Bitmap fabric(Context c,Bitmap src,android.net.Uri guide,int scale,float amount,int memory,
                         HdRepairModels.Progress progress,HdRepairModels.Cancel cancel)throws Exception{
        int w=src.getWidth(),h=src.getHeight();
        long pixels=(long)w*h*scale*scale;
        long cap=memory<192?7_000_000L:memory<320?13_000_000L:memory<480?18_000_000L:25_165_824L;
        if(pixels>cap||Math.max(w,h)*scale>8192)
            throw new IOException(scale==4?"当前图片的 4× 结果太大，请改选 2×。":"当前图片的 2× 结果太大，请用较小图或返回 AI 高清化进行分块导出。");
        int[] p=new int[w*h];src.getPixels(p,0,w,0,0,w,h);
        if(guide!=null){
            progress.post("正在比对同图参考，融合浅色纹理…");
            Bitmap ref=PhotoDecoder.decode(c.getContentResolver(),guide,Math.max(64,Math.max(w,h)));
            try{
                if(ref.getWidth()!=w||ref.getHeight()!=h)throw new IOException("请选与当前工作图同尺寸、同构图的参考图。");
                int[] other=new int[p.length];ref.getPixels(other,0,w,0,0,w,h);
                PairedTexture.apply(p,other,w,h,cancel::stopped);
            }finally{ref.recycle();}
        }
        check(cancel);
        File network=bundled(c,FABRIC);
        Bitmap out=Bitmap.createBitmap(w*scale,h*scale,Bitmap.Config.ARGB_8888);
        boolean ok=false;
        try{
            FabricDetail.run(network.getAbsolutePath(),p,w,h,scale,amount,memory<192?80:memory<320?112:160,
                Math.max(1,Math.min(4,Runtime.getRuntime().availableProcessors()-1)),
                (rgba,x,y,bw,bh,n,total)->{
                    out.setPixels(rgba,0,bw,x,y,bw,bh);
                    progress.post((guide==null?"单图精修":"参考辅助精修")+" "+scale+"× · "+n+"/"+total);
                },cancel::stopped);
            ok=true;return out;
        }finally{if(!ok)out.recycle();}
    }
    private static synchronized File bundled(Context c,int mode)throws IOException{
        // The IAT graphs refer to external weights under exact file names. Extract only signed assets.
        File dir=new File(c.getCacheDir(),"photo-tone-2.20");
        if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("无法建立模型缓存");
        int first=mode==FABRIC?5:mode==LOW_FINE?4:mode==EXPOSURE?2:0;
        int end=first>=4?first+1:first+2;
        for(int i=first;i<end;i++){
            File dest=new File(dir,FILES[i]),part=new File(dir,FILES[i]+".part");
            if(dest.isFile()&&dest.length()==SIZES[i]&&SHA[i].equals(OriginalBytes.sha256(dest)))continue;
            try{
                try(InputStream in=c.getAssets().open("photo-tone/"+FILES[i]);FileOutputStream out=new FileOutputStream(part)){
                    OriginalBytes.transfer(in,out,SIZES[i]).require(SIZES[i],SHA[i]);out.getFD().sync();
                }
                if(!part.renameTo(dest))throw new IOException("模型提取失败");
            }finally{part.delete();}
        }
        return new File(dir,FILES[first]);
    }
    private static void check(HdRepairModels.Cancel c)throws InterruptedException{
        if(c.stopped()||Thread.currentThread().isInterrupted())throw new InterruptedException("已取消处理");
    }
    static int choose(Bitmap source){
        // Coarse exposure assessment: avoid brightening an already well-exposed scene.
        Bitmap small=Bitmap.createScaledBitmap(source,32,32,true);
        try{
            int[] p=new int[1024];small.getPixels(p,0,32,0,0,32,32);
            float sum=0;int dark=0,high=0;
            for(int x:p){
                float y=PhotoToneMath.y(((x>>16)&255)/255f,((x>>8)&255)/255f,(x&255)/255f);
                sum+=y;if(y<.22)dark++;if(y>.92)high++;
            }
            return (sum/p.length<.34f&&dark>p.length*.42f&&high<p.length*.08f)?LOW_FINE:EXPOSURE;
        }finally{if(small!=source)small.recycle();}
    }
    static Bitmap lighting(Context context,Bitmap source,int mode,float amount,boolean preserveColor,int proxyEdge,HdRepairModels.Progress progress,HdRepairModels.Cancel cancel)throws Exception{
        check(cancel);progress.post("正在运行 "+NAMES[mode]+"，建立全图色调预测…");
        int w=source.getWidth(),h=source.getHeight();
        float ratio=Math.min(1f,proxyEdge/(float)Math.max(w,h));
        int pw=Math.max(32,Math.round(w*ratio/16)*16),ph=Math.max(32,Math.round(h*ratio/16)*16);
        Bitmap proxy=Bitmap.createScaledBitmap(source,pw,ph,true);
        int n=pw*ph;float[] input=new float[3*n];
        try{
            int[] pixels=new int[n];proxy.getPixels(pixels,0,pw,0,0,pw,ph);
            for(int i=0;i<n;i++){
                int p=pixels[i];input[i]=((p>>16)&255)/255f;input[i+n]=((p>>8)&255)/255f;input[i+2*n]=(p&255)/255f;
            }
        }finally{if(proxy!=source)proxy.recycle();}
        float[] predicted;
        String in=mode==LOW_FINE?"x":"input",out=mode==LOW_FINE?"y":"enhanced";
        OrtEnvironment env=OrtEnvironment.getEnvironment();
        try(OrtSession.SessionOptions options=HdRepairModels.options();OrtSession session=env.createSession(bundled(context,mode).getAbsolutePath(),options);
            OnnxTensor t=OnnxTensor.createTensor(env,FloatBuffer.wrap(input),new long[]{1,3,ph,pw})){
            if(!session.getInputNames().equals(Collections.singleton(in))||!session.getOutputNames().contains(out))throw new IOException("光照模型接口不符");
            try(OrtSession.Result r=session.run(Collections.singletonMap(in,t),Collections.singleton(out))){
                predicted=HdRepairModels.values(r,out,3*n);
            }
        }
        check(cancel);
        // Denoise/lighting network runs on one bounded proxy. Resample the correction field, not the photo.
        // This prevents the proxy's resolution becoming the export's resolution and avoids lighting tile seams.
        Bitmap result=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);result.setHasAlpha(source.hasAlpha());
        int[] row=new int[w];float[] p=new float[3],q=new float[3];
        try{
            progress.post("正在将光照场融合到原始纹理…");
            for(int iy=0;iy<h;iy++){
                if((iy&31)==0){check(cancel);if(iy%256==0)progress.post("自然光影 · 保留原图细节 "+iy+"/"+h);}
                float sy=(iy+.5f)*ph/h-.5f;source.getPixels(row,0,w,0,iy,w,1);
                for(int ix=0;ix<w;ix++){
                    float sx=(ix+.5f)*pw/w-.5f;
                    for(int c=0;c<3;c++){p[c]=PhotoToneMath.sample(input,c*n,pw,ph,sx,sy);q[c]=PhotoToneMath.sample(predicted,c*n,pw,ph,sx,sy);}
                    row[ix]=PhotoToneMath.tone(row[ix],p,q,amount,preserveColor);
                }
                result.setPixels(row,0,w,0,iy,w,1);
            }
            return result;
        }catch(Exception|OutOfMemoryError e){result.recycle();throw e;}
    }

    static Bitmap colorize(Bitmap source,File model,float strength,HdRepairModels.Progress progress,HdRepairModels.Cancel cancel)throws Exception{
        check(cancel);progress.post("DDColor 正在推断黑白照片的色彩…");
        final int n=512,s=n*n,w=source.getWidth(),h=source.getHeight();
        Bitmap proxy=Bitmap.createScaledBitmap(source,n,n,true);float[] input=new float[3*s],lab=new float[3];
        try{
            int[] pixels=new int[s];proxy.getPixels(pixels,0,n,0,0,n,n);
            for(int i=0;i<s;i++){
                PhotoToneMath.lab(pixels[i],lab);
                float gray=PhotoToneMath.grayFromLightness(lab[0]);input[i]=input[i+s]=input[i+2*s]=gray;
            }
        }finally{if(proxy!=source)proxy.recycle();}
        float[] ab;OrtEnvironment env=OrtEnvironment.getEnvironment();
        try(OrtSession.SessionOptions o=HdRepairModels.options();OrtSession session=env.createSession(model.getAbsolutePath(),o);
            OnnxTensor t=OnnxTensor.createTensor(env,FloatBuffer.wrap(input),new long[]{1,3,n,n})){
            HdRepairModels.verify(session,3);
            try(OrtSession.Result r=session.run(Collections.singletonMap("input",t))){ab=HdRepairModels.values(r,"output",2*s);}
        }
        check(cancel);
        Bitmap result=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);result.setHasAlpha(source.hasAlpha());
        int[] row=new int[w];float[] scratch=new float[3];
        try{
            for(int y=0;y<h;y++){
                if((y&15)==0){check(cancel);if(y%256==0)progress.post("将 AI 色彩与原片明度融合 "+y+"/"+h);}
                source.getPixels(row,0,w,0,y,w,1);float sy=(y+.5f)*n/h-.5f;
                for(int x=0;x<w;x++){
                    float sx=(x+.5f)*n/w-.5f;
                    float a=PhotoToneMath.sample(ab,0,n,n,sx,sy),b=PhotoToneMath.sample(ab,s,n,n,sx,sy);
                    row[x]=PhotoToneMath.color(row[x],lab,a,b,strength,scratch);
                }
                result.setPixels(row,0,w,0,y,w,1);
            }
            return result;
        }catch(Exception|OutOfMemoryError e){result.recycle();throw e;}
    }
}

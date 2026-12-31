package com.flipyear.album;

import android.graphics.Bitmap;
import android.graphics.Rect;
import ai.onnxruntime.*;
import java.io.*;
import java.nio.FloatBuffer;
import java.util.*;

/** CPU-only ONNX graphs. No network, no inference fallback, no writes to the input. */
final class LocalAiModels {
    static final int N=512, PIXELS=N*N;
    static final String LAMA_SHA="1faef5301d78db7dda502fe59966957ec4b79dd64e16f03ed96913c7a4eb68d6";
    static final String SKIN_SHA="9cd9d7fe96eb0f76175405e138c555dd14a45b8b590636aef87ddcc5cc84dc10";
    static final String[] NAMES={"lama_fp32.onnx","retouch_generator.onnx"};
    // Retouch generator contract: ModelScope ABPN smoothing-only export, not full skin pipeline.
    static String outputName(int mode){return mode==0?"output":"pred_mg";}
    static long[] shape(int channels){return new long[]{1,channels,N,N};}
    static boolean shapeMatches(long[] actual,int channels){return actual.length==4&&(actual[0]==1||actual[0]==-1)&&actual[1]==channels&&actual[2]==N&&actual[3]==N;}
    static void verify(OrtSession session,int mode) throws Exception {
        Set<String> names=session.getInputNames();
        if(!names.equals(mode==0?new HashSet<>(Arrays.asList("image","mask")):Collections.singleton("image")) ||
          !session.getOutputNames().equals(Collections.singleton(outputName(mode))))
            throw new IOException("模型输入/输出与要求不符");
        for(Map.Entry<String,NodeInfo> entry:session.getInputInfo().entrySet()) {
            if(!(entry.getValue().getInfo() instanceof TensorInfo))throw new IOException("模型必须使用浮点张量");
            TensorInfo info=(TensorInfo)entry.getValue().getInfo();
            if(info.type!=OnnxJavaType.FLOAT || !shapeMatches(info.getShape(),entry.getKey().equals("mask")?1:3))
                throw new IOException("模型尺寸或格式不正确，需要固定 512×512 FP32");
        }
        TensorInfo out=(TensorInfo)session.getOutputInfo().get(outputName(mode)).getInfo();
        if(out.type!=OnnxJavaType.FLOAT||!shapeMatches(out.getShape(),3))throw new IOException("模型输出格式不正确");
    }
    private static OrtSession.SessionOptions options() throws OrtException {
        OrtSession.SessionOptions opts=new OrtSession.SessionOptions();
        opts.setIntraOpNumThreads(Math.max(1,Math.min(4,Runtime.getRuntime().availableProcessors()-1)));
        opts.setInterOpNumThreads(1);
        return opts;
    }
    static void validate(File file,int mode) throws Exception {
        OrtEnvironment env=OrtEnvironment.getEnvironment();
        try(OrtSession.SessionOptions opt=options();OrtSession session=env.createSession(file.getAbsolutePath(),opt)){verify(session,mode);}
    }
    static float[] run(File file,int mode,float[] image,float[] mask) throws Exception {
        OrtEnvironment env=OrtEnvironment.getEnvironment();
        try(OrtSession.SessionOptions opt=options();OrtSession session=env.createSession(file.getAbsolutePath(),opt);
            OnnxTensor input=OnnxTensor.createTensor(env,FloatBuffer.wrap(image),shape(3))) {
            verify(session,mode);
            Map<String,OnnxTensor> feed=new HashMap<>();feed.put("image",input);
            try(OnnxTensor m=mode==0?OnnxTensor.createTensor(env,FloatBuffer.wrap(mask),shape(1)):null) {
                if(m!=null)feed.put("mask",m);
                try(OrtSession.Result result=session.run(feed)){
                    OnnxTensor t=(OnnxTensor)result.get(outputName(mode)).orElseThrow(()->new IllegalStateException("模型没有输出"));
                    FloatBuffer buf=t.getFloatBuffer();
                    if(buf==null||buf.remaining()!=3*PIXELS)throw new IOException("模型输出大小不正确");
                    float[] out=new float[3*PIXELS];buf.get(out);
                    for(float v:out)if(!Float.isFinite(v))throw new IOException("模型输出无效数值");
                    return out;
                }
            }
        }
    }
    static Bitmap edit(Bitmap original,Bitmap mask,File model,int mode,float strength)throws Exception {
        int w=original.getWidth(),h=original.getHeight();
        int[] maskPx=new int[w*h];mask.getPixels(maskPx,0,w,0,0,w,h);
        int l=w,r=-1,t=h,b=-1;
        for(int y=0;y<h;y++)for(int x=0;x<w;x++)if((maskPx[y*w+x]>>>24)>20){l=Math.min(l,x);r=Math.max(r,x);t=Math.min(t,y);b=Math.max(b,y);}
        if(r<l||b<t)throw new IOException("请先涂抹需要处理的区域");
        int[] bounds=LocalAiMath.cropBounds(w,h,l,t,r+1,b+1);
        Rect crop=new Rect(bounds[0],bounds[1],bounds[2],bounds[3]);
        Bitmap patch=Bitmap.createBitmap(original,crop.left,crop.top,crop.width(),crop.height());
        Bitmap patchMask=Bitmap.createBitmap(mask,crop.left,crop.top,crop.width(),crop.height());
        Bitmap small=Bitmap.createScaledBitmap(patch,N,N,true), smallMask=Bitmap.createScaledBitmap(patchMask,N,N,true);
        try {
            int[] pixels=new int[PIXELS],ms=new int[PIXELS];
            small.getPixels(pixels,0,N,0,0,N,N);smallMask.getPixels(ms,0,N,0,0,N,N);
            float[] rgb=new float[3*PIXELS],m=new float[PIXELS];
            for(int i=0;i<PIXELS;i++){
                int p=pixels[i];m[i]=(ms[i]>>>24)>12?1:0;
                for(int c=0;c<3;c++){float value=((p>>(16-8*c))&255)/255f;rgb[c*PIXELS+i]=mode==0?value:2*value-1;}
            }
            float[] pred=run(model,mode,rgb,m);
            Bitmap target=original.copy(Bitmap.Config.ARGB_8888,true);
            if(target==null)throw new IOException("内存不足");
            int[] row=new int[crop.width()];
            try {
                for(int y=crop.top;y<crop.bottom;y++){
                    if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                    target.getPixels(row,0,crop.width(),crop.left,y,crop.width(),1);
                    float fy=(y-crop.top+.5f)*N/crop.height()-.5f;
                    for(int x=0;x<row.length;x++){
                        float opacity=(maskPx[y*w+x+crop.left]>>>24)/255f;
                        if(opacity<=0)continue;
                        float fx=(x+.5f)*N/crop.width()-.5f;int p=row[x],val=p&0xff000000;
                        for(int c=0;c<3;c++){
                            int v=(p>>(16-8*c))&255;
                            float q=LocalAiMath.sample(pred,c*N*N,N,fx,fy);
                            int out=mode==0?LocalAiMath.mix(v,q,opacity):LocalAiMath.skin(v,q,opacity*strength);
                            val|=out<<(16-8*c);
                        }
                        row[x]=val;
                    }
                    target.setPixels(row,0,crop.width(),crop.left,y,crop.width(),1);
                }
                return target;
            } catch(Exception|OutOfMemoryError err){target.recycle();throw err;}
        } finally {
            if(small!=patch)small.recycle();if(patch!=original)patch.recycle();
            if(smallMask!=patchMask)smallMask.recycle();if(patchMask!=mask)patchMask.recycle();
        }
    }
}

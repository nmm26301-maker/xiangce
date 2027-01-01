package com.flipyear.album;

import android.graphics.*;
import ai.onnxruntime.*;
import java.io.*;
import java.nio.FloatBuffer;
import java.util.*;

/** Real, offline neural photo restoration. YuNet detects landmarks, GFPGAN restores aligned faces. */
final class HdRepairModels {
    static final String[] NAMES={"face_detection_yunet_2023mar.onnx","gfpgan-v1.4-int8.onnx","deblurring_nafnet_2025may.onnx","ddcolor-paper-tiny-int8.onnx"};
    static final String[] SHA={"8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4",
        "9771b4b4eb9568d4458bbee4ebb59ef9380827a6f91a5814603b08bf356db91b","07263f416febecce10193dd648e950b22e397cf521eedab1a114ef77b2bc9587","29f3a5f5f794959faebaf034a142c34712833623f9ce672f6ef8f0a8ae8e5f5a"};
    static final long[] LIMITS={1_000_000L,90_000_000L,95_000_000L,60_000_000L};
    static final int DET=640,FACE=512;
    static final float[][] TEMPLATE={{192.98138f,239.94708f},{318.90277f,240.1936f},{256.63416f,314.01935f},{201.26117f,371.41043f},{313.08905f,371.15118f}};
    interface Progress{void post(String msg);}
    interface Cancel{boolean stopped();}
    private static void check(Cancel c)throws InterruptedException{if(c.stopped()||Thread.currentThread().isInterrupted())throw new InterruptedException("已取消处理");}
    static OrtSession.SessionOptions options()throws OrtException{
        OrtSession.SessionOptions o=new OrtSession.SessionOptions();
        o.setIntraOpNumThreads(Math.max(1,Math.min(4,Runtime.getRuntime().availableProcessors()-1)));
        o.setInterOpNumThreads(1);return o;
    }
    static String inputName(int n){return n==2?"lq":"input";}
    static void verify(OrtSession s,int n)throws Exception{
        if(!s.getInputNames().equals(Collections.singleton(inputName(n))))throw new IOException("模型输入名称错误");
        TensorInfo in=(TensorInfo)s.getInputInfo().get(inputName(n)).getInfo();
        long[] d=in.getShape();
        if(in.type!=OnnxJavaType.FLOAT||d.length!=4||d[1]!=3||(d[0]!=1&&d[0]!=-1)||
           (n==0&&(d[2]!=DET||d[3]!=DET))||((n==1||n==3)&&(d[2]!=FACE||d[3]!=FACE)))throw new IOException("模型输入格式错误");
        if(n<1){for(int stride:new int[]{8,16,32})for(String prefix:new String[]{"cls_","obj_","bbox_","kps_"})if(!s.getOutputNames().contains(prefix+stride))throw new IOException("YuNet 输出缺失");}
        else if(!s.getOutputNames().equals(Collections.singleton("output")))throw new IOException("模型输出错误");
        if(n==3){
            TensorInfo out=(TensorInfo)s.getOutputInfo().get("output").getInfo();
            long[] shape=out.getShape();
            if(out.type!=OnnxJavaType.FLOAT||shape.length!=4||shape[1]!=2||shape[2]!=512||shape[3]!=512)throw new IOException("DDColor 色彩输出结构不符");
        }
    }
    static void validate(File file,int n)throws Exception{
        try(OrtSession.SessionOptions o=options();OrtSession s=OrtEnvironment.getEnvironment().createSession(file.getAbsolutePath(),o)){verify(s,n);}
    }
    static float[] rgb(Bitmap b,int size,boolean bgr,boolean normalize){
        int n=size*size;int[] px=new int[n];b.getPixels(px,0,size,0,0,size,size);float[] data=new float[3*n];
        for(int i=0;i<n;i++)for(int c=0;c<3;c++){
            int val=(px[i]>>(bgr?c*8:16-c*8))&255;
            data[c*n+i]=bgr?val:normalize?val/127.5f-1:val/255f;
        }
        return data;
    }
    static float[] values(OrtSession.Result r,String name,int length)throws IOException{
        OnnxValue v=r.get(name).orElseThrow(()->new IllegalStateException("缺少 "+name));
        FloatBuffer f=((OnnxTensor)v).getFloatBuffer();
        if(f==null||f.remaining()!=length)throw new IOException("模型输出大小异常");
        float[] out=new float[length];f.get(out);
        for(float a:out)if(!Float.isFinite(a))throw new IOException("模型输出非有限数值");
        return out;
    }
    static float[] run(OrtSession s,int idx,float[] input,int size)throws Exception{
        try(OnnxTensor tensor=OnnxTensor.createTensor(OrtEnvironment.getEnvironment(),FloatBuffer.wrap(input),new long[]{1,3,size,size});
            OrtSession.Result result=s.run(Collections.singletonMap(inputName(idx),tensor))){
            return values(result,"output",3*size*size);
        }
    }
    static float clamp(float a,float min,float max){return Math.max(min,Math.min(max,a));}
    static int channel(float f){return Math.round(clamp(f,0,1)*255);}
    static final class Detection{
        final RectF box;final float[] points;final float score;
        Detection(RectF b,float[] p,float s){box=b;points=p;score=s;}
    }
    static float iou(RectF a,RectF b){
        float x=Math.max(0,Math.min(a.right,b.right)-Math.max(a.left,b.left));
        float y=Math.max(0,Math.min(a.bottom,b.bottom)-Math.max(a.top,b.top));
        float i=x*y;return i/Math.max(1,a.width()*a.height()+b.width()*b.height()-i);
    }
    static List<Detection> detect(Bitmap source,File model,Cancel cancel)throws Exception{
        int w=source.getWidth(),h=source.getHeight();float ratio=DET/(float)Math.max(w,h);
        int dw=Math.max(1,Math.round(w*ratio)),dh=Math.max(1,Math.round(h*ratio));
        Bitmap small=Bitmap.createBitmap(DET,DET,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(small);canvas.drawColor(Color.BLACK);
        canvas.drawBitmap(source,null,new RectF(0,0,dw,dh),new Paint(Paint.FILTER_BITMAP_FLAG));
        float[] data;try{data=rgb(small,DET,true,false);}finally{small.recycle();}
        List<Detection> all=new ArrayList<>();
        try(OrtSession.SessionOptions o=options();OrtSession s=OrtEnvironment.getEnvironment().createSession(model.getAbsolutePath(),o);
            OnnxTensor tensor=OnnxTensor.createTensor(OrtEnvironment.getEnvironment(),FloatBuffer.wrap(data),new long[]{1,3,DET,DET});
            OrtSession.Result result=s.run(Collections.singletonMap("input",tensor))){
            verify(s,0);check(cancel);
            for(int stride:new int[]{8,16,32}){
                int grid=DET/stride,n=grid*grid;
                float[] cls=values(result,"cls_"+stride,n),obj=values(result,"obj_"+stride,n),
                    box=values(result,"bbox_"+stride,4*n),kps=values(result,"kps_"+stride,10*n);
                for(int i=0;i<n;i++){
                    float score=(float)Math.sqrt(clamp(cls[i],0,1)*clamp(obj[i],0,1));if(score<.75f)continue;
                    int x=i%grid,y=i/grid;
                    float cx=(x+box[4*i])*stride,cy=(y+box[4*i+1])*stride;
                    float bw=(float)Math.exp(clamp(box[4*i+2],-8,8))*stride,bh=(float)Math.exp(clamp(box[4*i+3],-8,8))*stride;
                    if(cx<0||cx>=dw||cy<0||cy>=dh||Math.min(bw,bh)<12||bw>dw*2||bh>dh*2)continue;
                    float[] p=new float[10];for(int j=0;j<5;j++){p[2*j]=(x+kps[10*i+2*j])*stride/ratio;p[2*j+1]=(y+kps[10*i+2*j+1])*stride/ratio;}
                    float eye=(float)Math.hypot(p[0]-p[2],p[1]-p[3]);if(eye<5||eye>bw/ratio)continue;
                    all.add(new Detection(new RectF((cx-bw/2)/ratio,(cy-bh/2)/ratio,(cx+bw/2)/ratio,(cy+bh/2)/ratio),p,score));
                }
            }
        }
        all.sort((a,b)->Float.compare(b.score,a.score));List<Detection> keep=new ArrayList<>();
        for(Detection d:all){boolean overlap=false;for(Detection k:keep)if(iou(k.box,d.box)>.3f){overlap=true;break;}if(!overlap)keep.add(d);}
        keep.sort((a,b)->Float.compare(b.box.width()*b.box.height(),a.box.width()*a.box.height()));
        return keep;
    }
    static Matrix align(float[] points)throws IOException{
        double x=0,y=0,u=0,v=0;for(int i=0;i<5;i++){x+=points[2*i];y+=points[2*i+1];u+=TEMPLATE[i][0];v+=TEMPLATE[i][1];}
        x/=5;y/=5;u/=5;v/=5;double den=0,a=0,b=0;
        for(int i=0;i<5;i++){double xx=points[2*i]-x,yy=points[2*i+1]-y,uu=TEMPLATE[i][0]-u,vv=TEMPLATE[i][1]-v;den+=xx*xx+yy*yy;a+=xx*uu+yy*vv;b+=xx*vv-yy*uu;}
        if(den<1)throw new IOException("人脸关键点无效");a/=den;b/=den;
        if(!Double.isFinite(a)||!Double.isFinite(b)||a*a+b*b<.000001)throw new IOException("人脸对齐异常");
        Matrix matrix=new Matrix();matrix.setValues(new float[]{(float)a,(float)-b,(float)(u-a*x+b*y),(float)b,(float)a,(float)(v-b*x-a*y),0,0,1});return matrix;
    }
    static Bitmap faces(Bitmap source,File detector,File restore,float strength,boolean enlarge,Progress progress,Cancel cancel)throws Exception{
        progress.post("正在定位人脸和五官关键点…");List<Detection> detected=detect(source,detector,cancel);
        return restoreFaces(source,detected,restore,strength,enlarge,progress,cancel);
    }
    static Bitmap restoreFaces(Bitmap source,List<Detection> detected,File restore,float strength,boolean enlarge,Progress progress,Cancel cancel)throws Exception{
        if(detected.isEmpty())throw new IOException("没有检测到可靠的人脸，换一张正面人像试试。");
        check(cancel);int count=Math.min(4,detected.size());
        int factor=enlarge&&Math.max(source.getWidth(),source.getHeight())<=1536?2:1;
        Bitmap out=Bitmap.createBitmap(source.getWidth()*factor,source.getHeight()*factor,Bitmap.Config.ARGB_8888);
        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        Canvas dest=new Canvas(out);dest.drawBitmap(source,null,new Rect(0,0,out.getWidth(),out.getHeight()),paint);
        try(OrtSession.SessionOptions o=options();OrtSession s=OrtEnvironment.getEnvironment().createSession(restore.getAbsolutePath(),o)){
            verify(s,1);
            for(int n=0;n<count;n++){
                check(cancel);progress.post("GFPGAN 人脸细节重建 "+(n+1)+"/"+count+"（检测 "+detected.size()+" 张）");
                Matrix m=align(detected.get(n).points);Bitmap crop=Bitmap.createBitmap(FACE,FACE,Bitmap.Config.ARGB_8888);
                try{
                    Canvas c=new Canvas(crop);c.drawColor(0xff808080);c.drawBitmap(source,m,paint);
                    float[] input=rgb(crop,FACE,false,true);float[] prediction=run(s,1,input,FACE);check(cancel);
                    int[] pixels=new int[FACE*FACE];int area=FACE*FACE;
                    // Feather the face, not the scene. Only blend the new synthetic detail by user-selected intensity.
                    for(int j=0;j<area;j++){
                        float dx=(j%FACE-256f)/206f,dy=(j/FACE-281f)/220f;float dist=(float)Math.sqrt(dx*dx+dy*dy);
                        float t=clamp((1-dist)/.27f,0,1);int alpha=Math.round(255*strength*t*t*(3-2*t));
                        pixels[j]=(alpha<<24)|(channel(prediction[j]*.5f+.5f)<<16)|(channel(prediction[area+j]*.5f+.5f)<<8)|channel(prediction[2*area+j]*.5f+.5f);
                    }
                    crop.setPixels(pixels,0,FACE,0,0,FACE,FACE);Matrix inverse=new Matrix();if(!m.invert(inverse))throw new IOException("人脸逆变换失败");
                    inverse.postScale(factor,factor);dest.drawBitmap(crop,inverse,paint);
                }finally{crop.recycle();}
            }
            return out;
        }catch(Exception|OutOfMemoryError|LinkageError e){out.recycle();throw e;}
    }
    static int reflect(int p,int n){if(n<=1)return 0;while(p<0||p>=n)p=p<0?-p:2*n-p-2;return p;}
    // A fixed-size overlapping inference tile, central region stitched without resizing the selected working image.
    static Bitmap deblur(Bitmap source,File model,float strength,Progress progress,Cancel cancel)throws Exception{
        final int size=384,halo=32,core=size-2*halo,overlap=32,step=core-overlap,area=size*size,w=source.getWidth(),h=source.getHeight();
        int[] original=new int[w*h];source.getPixels(original,0,w,0,0,w,h);
        Bitmap out=source.copy(Bitmap.Config.ARGB_8888,true);if(out==null)throw new IOException("内存不足");
        int cols=w<=core?1:1+(w-core+step-1)/step,rows=h<=core?1:1+(h-core+step-1)/step,all=cols*rows,num=0;
        try(OrtSession.SessionOptions o=options();OrtSession s=OrtEnvironment.getEnvironment().createSession(model.getAbsolutePath(),o)){
            verify(s,2);
            for(int row=0;row<rows;row++)for(int col=0;col<cols;col++){
                int y=row*step,x=col*step;
                check(cancel);progress.post("NAFNet 真实去模糊 "+(++num)+"/"+all+"（可在当前区块完成后取消）");
                float[] data=new float[3*area];
                // Use luminance-only restoration: published NAFNet weights can be unstable on highly saturated RGB.
                for(int j=0;j<size;j++)for(int i=0;i<size;i++){
                    int p=original[reflect(y+j-halo,h)*w+reflect(x+i-halo,w)];
                    float gray=(.2126f*((p>>16)&255)+.7152f*((p>>8)&255)+.0722f*(p&255))/255f;
                    int k=j*size+i;data[k]=data[k+area]=data[k+2*area]=gray;
                }
                float[] pred=run(s,2,data,size);check(cancel);
                int cw=Math.min(core,w-x),ch=Math.min(core,h-y);int[] tile=new int[cw*ch];
                out.getPixels(tile,0,cw,x,y,cw,ch);int rejected=0;
                for(int j=0;j<ch;j++)for(int i=0;i<cw;i++){
                    int p=original[(y+j)*w+x+i],k=(j+halo)*size+i+halo;
                    float l=.2126f*pred[k]+.7152f*pred[k+area]+.0722f*pred[k+area*2];
                    // Reject wildly unstable predictions rather than hallucinating a clipped solid channel.
                    if(l<-.25f||l>1.25f){l=data[k];rejected++;}
                    float delta=(clamp(l,0,1)-data[k])*strength;
                    int r=channel(((p>>16)&255)/255f+delta),g=channel(((p>>8)&255)/255f+delta),b=channel((p&255)/255f+delta);
                    int old=tile[j*cw+i];float blend=Math.min(col>0?clamp(i/(float)overlap,0,1):1,row>0?clamp(j/(float)overlap,0,1):1);
                    r=Math.round(((old>>16)&255)*(1-blend)+r*blend);
                    g=Math.round(((old>>8)&255)*(1-blend)+g*blend);
                    b=Math.round((old&255)*(1-blend)+b*blend);
                    tile[j*cw+i]=(p&0xff000000)|(r<<16)|(g<<8)|b;
                }
                if(rejected>cw*ch/4)throw new IOException("部分区域模型预测不稳定，已停止以保护照片。");
                out.setPixels(tile,0,cw,x,y,cw,ch);
            }
            return out;
        }catch(Exception|OutOfMemoryError|LinkageError e){out.recycle();throw e;}
    }
}

package com.flipyear.album;

import android.content.Context;
import android.graphics.*;
import java.io.*;
import java.util.*;

/** Per-request policy. Model selection and file access run on the photo worker. */
final class AutoEditor {
    private final Context app;
    private final ExtraModels extra;
    private final int mem;
    private final HdRepairModels.Cancel cancel;
    private final HdRepairModels.Progress progress;
    private final List<String> applied=new ArrayList<>(),skipped=new ArrayList<>();
    private Bitmap current,source;
    private int w,h;
    private final boolean wholePhoto;
    int neuralScale,neuralStrength;
    boolean gentle;
    StyleModel.Transform learnedStyle;
    private interface Step {Bitmap run()throws Exception;}
    AutoEditor(Context c,ExtraModels extra,int memory,HdRepairModels.Progress progress,HdRepairModels.Cancel cancel){
        this(c,extra,memory,progress,cancel,false);
    }
    AutoEditor(Context c,ExtraModels extra,int memory,HdRepairModels.Progress progress,HdRepairModels.Cancel cancel,boolean wholePhoto){
        app=c.getApplicationContext();this.extra=extra;mem=memory;this.progress=progress;this.cancel=cancel;this.wholePhoto=wholePhoto;
    }
    private File file(int id){return new File(new File(app.getFilesDir(),"hd-repair-models"),HdRepairModels.NAMES[id]);}
    private File prepare(int id)throws IOException{return extra.prepare(file(id),HdRepairModels.SHA[id],HdRepairModels.LIMITS[id]);}
    private boolean has(int id){return extra.ready(file(id));}
    private void check()throws InterruptedException{
        if(cancel.stopped()||Thread.currentThread().isInterrupted())throw new InterruptedException("已停止");
    }
    private void take(Bitmap image){
        if(current!=source&&current!=image)current.recycle();
        current=image;
    }
    private void attempt(String label,Step op)throws Exception{
        check();progress.post("自动选择 · "+label);
        try{Bitmap image=op.run();if(image==null)throw new IOException("没有输出");take(image);applied.add(label);}
        catch(InterruptedException e){throw e;}
        catch(Exception|LinkageError e){check();skipped.add(label);}
        check();
    }
    String summary(){return String.join(" · ",applied)+(skipped.isEmpty()?"":"。已跳过 "+String.join("、",skipped));}
    Bitmap run(Bitmap src)throws Exception{
        current=source=src;w=src.getWidth();h=src.getHeight();
        try{
            progress.post("分析明暗、清晰度和局部纹理…");
            int[] pixels=new int[w*h];src.getPixels(pixels,0,w,0,0,w,h);
            AutoPlan plan=new AutoPlan(pixels,w,h,mem<192?96:160,mem<192?3:6);
            check();progress.post(plan.description());
            if(plan.document||plan.flat){
                applied.add(plan.description());
                Bitmap copy=src.copy(Bitmap.Config.ARGB_8888,true);
                if(copy==null)throw new IOException("可用内存不足");
                return copy;
            }
            StyleModel.Transform learned=learnedStyle=PersonalStyle.choose(app,pixels,w,h);
            boolean relight=plan.light!=AutoPlan.NORMAL&&(learned==null||!learned.paired);
            if(relight){
                int mode=plan.light==AutoPlan.VERY_DARK&&mem>=256?PhotoToneModels.LOW_FINE:
                    plan.light==AutoPlan.BRIGHT?PhotoToneModels.EXPOSURE:PhotoToneModels.LOW_FAST;
                attempt(PhotoToneModels.NAMES[mode],()->PhotoToneModels.lighting(app,current,mode,
                    mode==PhotoToneModels.EXPOSURE?.34f:.68f,true,mode==PhotoToneModels.LOW_FINE?192:256,progress,cancel));
            }
            boolean lightFailed=relight&&current==source;
            List<HdRepairModels.Detection> faces=new ArrayList<>();
            File skin=new File(new File(app.getFilesDir(),"local-ai-models"),LocalAiModels.NAMES[1]);
            if(plan.faces(has(0)&&(has(1)||extra.ready(skin)),mem)){
                check();progress.post("检测人脸，判断是否需要局部修复…");
                try{
                    for(HdRepairModels.Detection f:HdRepairModels.detect(current,prepare(0),cancel)){
                        if(f.score>=.82f&&Math.min(f.box.width(),f.box.height())>=38)faces.add(f);
                        if(faces.size()==2)break;
                    }
                }catch(Exception|LinkageError e){check();skipped.add("人脸检测");}
            }
            if(plan.deblur(has(2),!faces.isEmpty(),w,h,mem)){
                attempt("去模糊",()->HdRepairModels.deblur(current,prepare(2),.53f,progress,cancel));
            }
            if(plan.color(has(3))&&mem>=192){
                attempt("黑白上色",()->PhotoToneModels.colorize(current,prepare(3),.76f,progress,cancel));
            }
            if(!faces.isEmpty()){
                float faceWidth=faces.get(0).box.width();
                if(has(1)&&(faceWidth<245||plan.soft)){
                    attempt("人脸修复",()->HdRepairModels.restoreFaces(current,faces,prepare(1),
                        faceWidth<90?.29f:.38f,false,progress,cancel));
                }else if(plan.noisy&&faceWidth>=245&&extra.ready(skin)&&mem>=320){
                    attempt("面颊降噪",()->cheeks(faces.get(0),skin));
                }
            }
            check();
            if(current!=src)current.getPixels(pixels,0,w,0,0,w,h);
            progress.post("快速处理全图细节…");
            Bitmap base=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            try{
                int[] row=new int[w];
                for(int j=0;j<h;j++){
                    if((j&31)==0)check();
                    for(int i=0;i<w;i++){
                        int k=j*w+i;
                        int c=QuickFinish.pixel(pixels[k],pixels[i==0?k:k-1],pixels[i+1==w?k:k+1],
                            pixels[j==0?k:k-w],pixels[j+1==h?k:k+w],plan.noisy,plan.soft,lightFailed&&plan.light!=AutoPlan.BRIGHT,learned==null?1f:learned.detailFor(pixels[k]));
                        row[i]=learned==null?c:learned.apply(c);
                    }
                    base.setPixels(row,0,w,0,j,w,1);
                }
            }catch(Exception|Error e){base.recycle();throw e;}
            take(base);
            if(learned!=null){
                applied.add(learned.paired?"个人精修模型":"参考色调学习");
                // Local neural patches must see the same learned color transform as the base.
                if(plan.focus.length>0&&(!wholePhoto||FullPhotoPolicy.scale(plan,w,h,mem)==0))for(int j=0;j<h;j++){
                    if((j&31)==0)check();
                    for(int i=0;i<w;i++)pixels[j*w+i]=learned.apply(pixels[j*w+i]);
                }
            }
            applied.add(plan.noisy?"快速降噪":"细节优化");
            neuralScale=wholePhoto?FullPhotoPolicy.scale(plan,w,h,mem):0;
            if(neuralScale>0){
                gentle=plan.noisy;neuralStrength=FullPhotoPolicy.strength(plan.noisy,plan.soft,learned==null?1:learned.detail);
                applied.add("自动全图 "+neuralScale+" 倍 AI 计划");
                Bitmap result=current;current=null;return result;
            }
            int scale=plan.scale(w,h,mem);
            if(scale==2){
                Bitmap large=Bitmap.createBitmap(w*2,h*2,Bitmap.Config.ARGB_8888);
                new Canvas(large).drawBitmap(current,null,new Rect(0,0,w*2,h*2),new Paint(Paint.FILTER_BITMAP_FLAG));
                take(large);applied.add("2 倍输出");
            }
            if(plan.focus.length>0){
                check();
                try{
                    FabricDetail.runSelected(PhotoToneModels.bundled(app,PhotoToneModels.FABRIC).getAbsolutePath(),
                        pixels,w,h,2,learned==null?.85f:StyleModel.clamp(.85f*learned.detail,.4f,.95f),plan.tile,Math.max(1,Math.min(4,Runtime.getRuntime().availableProcessors()-1)),
                        (patch,x,y,pw,ph,n,total)->{
                            check();
                            if(scale==1){
                                for(int j=0;j<ph;j+=2)for(int i=0;i<pw;i+=2){
                                    int k=j*pw+i,c=0;
                                    for(int bit=0;bit<=24;bit+=8)c|=(((patch[k]>>>bit&255)+(patch[k+1]>>>bit&255)
                                      +(patch[k+pw]>>>bit&255)+(patch[k+pw+1]>>>bit&255)+2)/4)<<bit;
                                    patch[(j/2)*(pw/2)+i/2]=c;
                                }
                                x/=2;y/=2;pw/=2;ph/=2;
                            }
                            int[] bg=new int[pw*ph];current.getPixels(bg,0,pw,x,y,pw,ph);
                            QuickFinish.blend(patch,bg,x,y,pw,ph,w*scale,h*scale,scale*18,true);
                            current.setPixels(patch,0,pw,x,y,pw,ph);
                            progress.post("浅色细纹 · 已处理 "+n+" / "+total+" 个重点区域");
                        },cancel::stopped,plan.focus);
                    applied.add("局部超分 "+plan.focus.length+" 区");
                }catch(Exception|LinkageError|OutOfMemoryError e){check();skipped.add("局部超分");}
            }
            check();
            Bitmap result=current;current=null;return result;
        }finally{if(current!=null&&current!=src)current.recycle();}
    }
    private Bitmap cheeks(HdRepairModels.Detection f,File skin)throws Exception{
        Bitmap mask=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        try{
            Canvas c=new Canvas(mask);Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            float[] k=f.points;
            for(int i=0;i<2;i++){
                float x=k[2*i]*.6f+k[6+2*i]*.4f,y=k[2*i+1]*.43f+k[7+2*i]*.57f;
                float radius=f.box.width()*.108f;
                p.setShader(new RadialGradient(x,y,radius,Color.WHITE,Color.TRANSPARENT,Shader.TileMode.CLAMP));
                c.drawCircle(x,y,radius,p);
            }
            return LocalAiModels.edit(current,mask,extra.prepare(skin,LocalAiModels.SKIN_SHA,70_000_000L),1,.28f);
        }finally{mask.recycle();}
    }
}

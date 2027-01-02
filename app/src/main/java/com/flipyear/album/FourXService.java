package com.flipyear.album;

import android.app.Service;
import android.content.Intent;
import android.net.Uri;
import android.os.*;
import com.flipyear.upscale.Selection;
import com.flipyear.upscale.Upscaler;
import java.io.*;
import java.util.concurrent.CancellationException;

/** Private, bound, one-job worker. A blocked graphics driver must not own the album UI. */
public class FourXService extends Service {
    public static final class Cpu extends FourXService {}
    static final int START=1,STOP=2,PREPARE=3,PROGRESS=4,DONE=5,FAIL=6,INPUT=7;
    private final Handler main=new Handler(Looper.getMainLooper(),this::receive);
    private final Messenger inbox=new Messenger(main);
    private volatile Thread task;
    private volatile boolean aborted;
    private String current;
    private volatile File partial;
    @Override public IBinder onBind(Intent intent){return inbox.getBinder();}
    private static void send(Messenger receiver,int event,int a,int b,String note){
        Message m=Message.obtain(null,event,a,b);
        if(note!=null)m.getData().putString("note",note);
        try{receiver.send(m);}catch(RemoteException lost){throw new CancellationException();}
    }
    private boolean receive(Message m){
        Bundle args=m.getData();
        String token=args.getString("token","");
        if(m.what==STOP){
            if(token.equals(current))abort();
            return true;
        }
        if(m.what!=START||m.replyTo==null)return true;
        final Messenger reply=m.replyTo;
        if(task!=null){
            try{send(reply,FAIL,0,0,"上一项处理还在退出，请稍后重试。");}catch(CancellationException ignored){}
            return true;
        }
        current=token;aborted=false;partial=null;
        task=new Thread(()->render(args,reply),"FlipYear-4x");
        task.start();return true;
    }
    private void check(){
        if(aborted||Thread.currentThread().isInterrupted())throw new CancellationException();
    }
    private void render(Bundle args,Messenger reply){
        int event=FAIL,reused=0;
        String note=null;
        RepairSpeedPolicy.ProgressGate gate=new RepairSpeedPolicy.ProgressGate();
        try{
            Uri source=Uri.parse(args.getString("uri",""));
            File output=AiUpscaleActivity.staged(this,args.getString("token"));
            partial=output;
            check();
            try(InputStream stream=getContentResolver().openInputStream(source)){
                if(stream==null||stream.read()<0)throw new IOException("照片为空或已移动");
            }
            check();
            send(reply,PREPARE,0,0,null);
            boolean cpu=this instanceof Cpu;
            int count=args.getInt("count");
            if(count<0||count>Selection.LIMIT)throw new IllegalArgumentException("选区无效");
            Selection[] areas=new Selection[count];
            for(int i=0;i<count;i++){
                float[] a=args.getFloatArray("area"+i);
                areas[i]=new Selection(a[0],a[1],a[2],a[3],a[4]!=0,(int)a[5]);
            }
            int factor=args.getInt("factor",4);
            if(factor>4){
                LargeScaleRenderer.render(this,source,output,args.getInt("width"),args.getInt("height"),factor,
                    args.getInt("strength"),args.getBoolean("deep"),args.getBoolean("smartDeep"),areas,cpu,(done,total,label)->{
                        check();if(gate.send(SystemClock.elapsedRealtime(),done,total))send(reply,PROGRESS,done,total,label);
                    },this::check);
            }else{
            if(factor!=1&&factor!=2&&factor!=4)throw new IOException("倍率无效");
            Upscaler.Model model=Upscaler.Model.valueOf(args.getString("model","FAST_PHOTO"));
            if(model==Upscaler.Model.PORTRAIT)throw new IOException("人像模型需要整图检测");
            Upscaler.Options options=new Upscaler.Options(model,
                cpu?Upscaler.Backend.CPU:Upscaler.Backend.VULKAN,factor,cpu||factor==4?96:160,4,64_000_000L,args.getInt("sigma",25))
                .withStrength(args.getInt("strength")).withSelections(areas);
            try(Upscaler sdk=new Upscaler(this)){
                Upscaler.StreamResult r=sdk.enhanceToPngResumable(getContentResolver(),source,output,
                    new File(getCacheDir(),cpu?"ai-4x-cpu":"ai-4x-gpu"),options,(done,total,backend)->{
                        check();
                        if(gate.send(SystemClock.elapsedRealtime(),done,total))send(reply,PROGRESS,done,total,null);
                    });
                if(r.width!=args.getInt("width")*factor||r.height!=args.getInt("height")*factor)
                    throw new IOException("原图尺寸已变化，请重新打开");
                reused=r.reusedTiles;
            }
            }
            check();
            if(output.length()<=0||output.length()>LargePng.LIMIT)throw new IOException("输出文件大小异常");
            event=DONE;
        }catch(CancellationException stopped){note="已停止";}
        catch(IOException|SecurityException error){event=INPUT;note=error.getMessage();}
        catch(Exception|LinkageError|OutOfMemoryError error){note=error.getMessage();}
        final int result=event,rows=reused;
        final String message=note;
        main.post(()->{
            task=null;
            if((aborted||result!=DONE)&&partial!=null)discard(partial);
            if(!aborted)try{send(reply,result,rows,0,message);}
            catch(CancellationException gone){if(partial!=null)discard(partial);}
        });
    }
    private static void discard(File f){f.delete();LargeScaleRenderer.preview(f).delete();new File(f.getPath()+".stage2.png").delete();}
    private void abort(){
        final Thread running=task;
        if(running==null||aborted)return;
        aborted=true;running.interrupt();
        // Native Vulkan calls may never return. Only the dedicated worker may exit, never the UI.
        main.postDelayed(()->{
            if(task!=running||!aborted||!running.isAlive())return;
            if(partial!=null)discard(partial);
            if(Build.VERSION.SDK_INT>=28){
                String expected=getPackageName()+(this instanceof Cpu?":four_cpu":":four_gpu");
                if(expected.equals(android.app.Application.getProcessName()))
                    android.os.Process.killProcess(android.os.Process.myPid());
            }
        },1500);
    }
    @Override public void onDestroy(){abort();super.onDestroy();}
}

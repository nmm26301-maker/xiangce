package com.flipyear.album;

import android.app.Activity;
import android.content.*;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.*;
import com.flipyear.upscale.Selection;
import com.flipyear.upscale.Upscaler;
import java.io.*;
import java.util.UUID;
import java.util.concurrent.Executor;

/** Main-thread coordinator. Each binding has a fresh reply channel and unique output path. */
final class FourXJob {
    interface Listener {
        void progress(String text,int done,int total);
        void failed(String message);
        void ready(File file,Bitmap preview,boolean cpu,int reused);
    }
    private final Activity owner;
    private final Executor reader;
    private final Listener listener;
    private final Bundle args=new Bundle();
    private final Handler main=new Handler(Looper.getMainLooper());
    private Attempt active;
    private boolean stopped,skipPreview,cooldown;
    private long start;
    FourXJob(Activity owner,Executor reader,Uri source,int w,int h,int strength,Selection[] selections,Listener listener){
        this(owner,reader,source,w,h,strength,selections,4,false,listener);
    }
    FourXJob(Activity owner,Executor reader,Uri source,int w,int h,int strength,Selection[] selections,int factor,boolean deep,Listener listener){
        this(owner,reader,source,w,h,strength,selections,factor,deep,Upscaler.Model.FAST_PHOTO,25,listener);
    }
    FourXJob(Activity owner,Executor reader,Uri source,int w,int h,int strength,Selection[] selections,int factor,boolean deep,Upscaler.Model model,int sigma,Listener listener){
        this.owner=owner;this.reader=reader;this.listener=listener;
        args.putString("model",model.name());args.putInt("sigma",sigma);
        args.putInt("factor",factor);args.putBoolean("deep",deep);
        args.putString("uri",source.toString());args.putInt("strength",strength);
        args.putInt("width",w);args.putInt("height",h);args.putInt("count",selections.length);
        for(int i=0;i<selections.length;i++){
            Selection a=selections[i];
            args.putFloatArray("area"+i,new float[]{a.left,a.top,a.right,a.bottom,a.protect?1:0,a.feather});
        }
    }
    FourXJob withoutPreview(){skipPreview=true;return this;}
    FourXJob smartDeep(boolean smart){args.putBoolean("smartDeep",smart);return this;}
    void start(boolean cpu){
        start=SystemClock.elapsedRealtime();
        cooldown=!cpu&&RepairSpeedPolicy.recentGpuFailure(owner.getSharedPreferences("ai-backend-health",0).getLong("gpuFailedAt",0),System.currentTimeMillis());
        begin(cpu||cooldown,false);
    }
    private void begin(boolean cpu,boolean retry){
        Attempt task=new Attempt(cpu,retry);active=task;
        task.tick();
        try{
            task.file=AiUpscaleActivity.staged(owner,task.token);
            Intent intent=new Intent(owner,cpu?FourXService.Cpu.class:FourXService.class);
            task.bound=owner.bindService(intent,task,Context.BIND_AUTO_CREATE);
            if(!task.bound)task.fail("无法连接高清处理服务",false);
        }catch(Exception e){task.fail("启动处理失败，请重新打开照片",false);}
    }
    void stop(){
        stopped=true;
        if(active!=null){active.detach(true);active=null;}
    }
    private final class Attempt implements ServiceConnection {
        final String token=UUID.randomUUID().toString();
        final boolean cpu,retry;
        final Messenger replies=new Messenger(new Handler(Looper.getMainLooper(),this::receive));
        final Runnable timer=this::tick;
        long changed=SystemClock.elapsedRealtime();
        int done,total;
        boolean bound,finishing;
        File file;
        Messenger remote;
        String phase="启动独立处理服务";
        Attempt(boolean cpu,boolean retry){this.cpu=cpu;this.retry=retry;}
        boolean current(){return active==this&&!stopped;}
        @Override public void onServiceConnected(ComponentName name,IBinder service){
            if(!current()||finishing||remote!=null)return;
            remote=new Messenger(service);
            Message m=Message.obtain(null,FourXService.START);
            Bundle data=new Bundle(args);data.putString("token",token);m.setData(data);m.replyTo=replies;
            phase="读取原图";show();
            try{remote.send(m);}catch(RemoteException lost){fail("处理服务未响应",false);}
        }
        @Override public void onServiceDisconnected(ComponentName name){if(!finishing)fail("处理服务已断开",false);}
        @Override public void onBindingDied(ComponentName name){onServiceDisconnected(name);}
        @Override public void onNullBinding(ComponentName name){onServiceDisconnected(name);}
        void detach(boolean discard){
            main.removeCallbacks(timer);
            if(discard&&remote!=null){
                Message m=Message.obtain(null,FourXService.STOP);m.getData().putString("token",token);
                try{remote.send(m);}catch(RemoteException ignored){}
            }
            if(bound){owner.unbindService(this);bound=false;}
            remote=null;
            if(discard&&file!=null){file.delete();LargeScaleRenderer.preview(file).delete();}
        }
        void fail(String reason,boolean inputError){
            if(!current())return;
            detach(true);active=null;
            if(FourXPolicy.retry(cpu,stopped,inputError)){
                owner.getSharedPreferences("ai-backend-health",0).edit().putLong("gpuFailedAt",System.currentTimeMillis()).apply();
                begin(true,true);return;
            }
            listener.failed((reason==null||reason.isEmpty()?"高清处理未完成":reason)
                +(inputError?"。请检查照片及可用空间。":"。可改用 2 倍或省内存模式。"));
        }
        void show(){
            long now=SystemClock.elapsedRealtime();
            String label=retry?"GPU 未响应或失败，已切换 CPU":cooldown?"GPU 近期失败，直接使用 CPU":cpu?"CPU":args.getInt("factor",4)>4?"自动后端":"GPU";
            long wait=now-changed;
            String hint=!cpu&&!finishing&&wait>=5000?" · "+Math.max(1,(FourXPolicy.limit(cpu,done)-wait+999)/1000)+" 秒无进展后切 CPU":"";
            listener.progress(label+" · "+phase+" · 已用 "+(now-start)/1000+" 秒"+hint,done,total);
        }
        void tick(){
            if(!current())return;
            long idle=SystemClock.elapsedRealtime()-changed;
            if(idle>=(finishing?60000:FourXPolicy.limit(cpu,done))){
                fail(phase+"长时间无进展",finishing);return;
            }
            show();main.postDelayed(timer,1000);
        }
        boolean receive(Message m){
            if(!current()||finishing)return true;
            switch(m.what){
                case FourXService.PREPARE:phase="加载模型并检查续算缓存";break;
                case FourXService.PROGRESS:
                    changed=SystemClock.elapsedRealtime();
                    done=m.arg1;total=m.arg2;
                    String note=m.getData().getString("note");
                    phase=note!=null?note:done==total?"写入 PNG":done==0?"正在计算首块，共 "+total+" 块":"原像素分块 "+done+" / "+total;
                    break;
                case FourXService.DONE:finishPreview(m.arg1);return true;
                case FourXService.INPUT:case FourXService.FAIL:
                    fail(m.getData().getString("note"),m.what==FourXService.INPUT);return true;
                default:return true;
            }
            show();return true;
        }
        void finishPreview(int reused){
            finishing=true;changed=SystemClock.elapsedRealtime();phase="生成高清预览";
            detach(false);
            if(skipPreview){active=null;listener.ready(file,null,cpu,reused);return;}
            tick();
            reader.execute(()->{
                Bitmap b=null;
                try{
                    BitmapFactory.Options options=new BitmapFactory.Options();
                    options.inSampleSize=1;
                    int edge=args.getInt("factor",4)*Math.max(args.getInt("width"),args.getInt("height"));
                    while(edge/options.inSampleSize>1200)options.inSampleSize*=2;
                    File proxy=LargeScaleRenderer.preview(file);
                    if(proxy.isFile()){b=BitmapFactory.decodeFile(proxy.getAbsolutePath());proxy.delete();}
                    else b=BitmapFactory.decodeFile(file.getAbsolutePath(),options);
                }catch(RuntimeException|OutOfMemoryError ignored){}
                final Bitmap visual=b;
                main.post(()->{
                    if(!current()){if(visual!=null)visual.recycle();file.delete();return;}
                    if(visual==null){fail("无法生成高清预览",true);return;}
                    main.removeCallbacks(timer);active=null;
                    listener.ready(file,visual,cpu,reused);
                });
            });
        }
    }
}

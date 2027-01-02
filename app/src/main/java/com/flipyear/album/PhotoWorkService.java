package com.flipyear.album;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.*;
import android.text.*;
import android.widget.*;
import java.util.UUID;

/** A user-started foreground session. Workers remain owned by the visible editor;
 * Home, screen-off and app switching do not destroy that editor. */
public final class PhotoWorkService extends Service {
    private static final String CHANNEL="photo-work", START="photo.start", STOP="photo.stop";
    private static final int ID=2710, FINISHED=2711;
    private static Handle active;
    private static PhotoWorkService running;
    private PowerManager.WakeLock lock;
    private String token;

    static final class Handle {
        final String token=UUID.randomUUID().toString(), title;
        final Activity owner; final Runnable cancel;
        final PendingIntent reopen;
        final TextView status;
        final ProgressBar progress;
        final TextWatcher observer;
        private long last;
        private boolean closed, stopping;
        Handle(Activity a,String title,Runnable cancel,TextView status,ProgressBar progress){
            this.owner=a;this.title=title;this.cancel=cancel;this.status=status;this.progress=progress;
            Intent back=new Intent(a.getIntent()).setClass(a,a.getClass()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
            reopen=PendingIntent.getActivity(a,token.hashCode(),back,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            observer=new TextWatcher(){
                public void beforeTextChanged(CharSequence s,int start,int count,int after){}
                public void onTextChanged(CharSequence s,int start,int before,int count){}
                public void afterTextChanged(Editable s){update();}
            };
            status.addTextChangedListener(observer);
        }
        void update(){
            if(closed||active!=this)return;
            long now=SystemClock.elapsedRealtime();
            if(now-last<700)return;last=now;
            if(running!=null&&token.equals(running.token))running.publish(this);
        }
        void stop(){
            if(closed||stopping)return;stopping=true;
            if(running!=null&&token.equals(running.token))running.publish(this);
            cancel.run();
        }
        void finish(boolean success,String message){
            if(closed)return;closed=true;status.removeTextChangedListener(observer);
            if(active==this)active=null;
            if(running!=null&&token.equals(running.token))running.release();
            if(success&&message!=null&&!owner.hasWindowFocus()&&!owner.isFinishing()){
                try{manager(owner).notify(FINISHED,notification(owner,this,message,true));}catch(RuntimeException ignored){}
            }
        }
    }
    static Handle start(Activity a,String title,Runnable cancel,TextView status,ProgressBar progress){
        if(active!=null){Toast.makeText(a,"已有后台修图任务，请先完成或停止。",Toast.LENGTH_LONG).show();return null;}
        Handle h=new Handle(a,title,cancel,status,progress);
        active=h;
        try{
            channel(a);manager(a).cancel(FINISHED);
            Intent i=new Intent(a,PhotoWorkService.class).setAction(START).putExtra("token",h.token);
            if(Build.VERSION.SDK_INT>=26)a.startForegroundService(i);else a.startService(i);
        }catch(RuntimeException e){
            h.finish(false,null);Toast.makeText(a,"无法启动后台修图，请保持页面打开后重试。",Toast.LENGTH_LONG).show();return null;
        }
        if(Build.VERSION.SDK_INT>=33&&a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
            android.content.SharedPreferences p=a.getSharedPreferences("photo-work",Context.MODE_PRIVATE);
            if(!p.getBoolean("asked",false)){p.edit().putBoolean("asked",true).apply();a.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},2712);}
        }
        return h;
    }
    private static NotificationManager manager(Context c){return (NotificationManager)c.getSystemService(Context.NOTIFICATION_SERVICE);}
    private static void channel(Context c){
        if(Build.VERSION.SDK_INT>=26)manager(c).createNotificationChannel(new NotificationChannel(CHANNEL,"后台 AI 修图",NotificationManager.IMPORTANCE_LOW));
    }
    private static Notification notification(Context c,Handle h,String body,boolean done){
        Notification.Builder n=Build.VERSION.SDK_INT>=26?new Notification.Builder(c,CHANNEL):new Notification.Builder(c);
        n.setSmallIcon(android.R.drawable.ic_menu_gallery).setContentTitle(done?"FlipYear 修图已完成":h==null?"FlipYear 后台修图":h.title)
            .setContentText(body).setStyle(new Notification.BigTextStyle().bigText(body)).setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setOngoing(!done).setAutoCancel(done);
        if(h!=null){
            n.setContentIntent(h.reopen);
            if(!done){
                ProgressBar b=h.progress;
                n.setProgress(b==null?100:b.getMax(),b==null?0:b.getProgress(),b==null||b.isIndeterminate());
                if(!h.stopping&&h.cancel!=null){
                    Intent i=new Intent(c,PhotoWorkService.class).setAction(STOP).putExtra("token",h.token);
                    n.addAction(android.R.drawable.ic_menu_close_clear_cancel,"停止修图",PendingIntent.getService(c,h.token.hashCode(),i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE));
                }
            }
        }
        return n.build();
    }
    private void promote(Notification n){
        if(Build.VERSION.SDK_INT>=35)startForeground(ID,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING);
        else if(Build.VERSION.SDK_INT>=29)startForeground(ID,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(ID,n);
    }
    @Override public void onCreate(){super.onCreate();running=this;channel(this);}
    @Override public IBinder onBind(Intent i){return null;}
    @Override public int onStartCommand(Intent i,int flags,int startId){
        Handle h=active;
        String key=i==null?null:i.getStringExtra("token");
        if(i!=null&&STOP.equals(i.getAction())){
            if(h!=null&&key!=null&&key.equals(h.token)&&h.cancel!=null)h.stop();
            return START_NOT_STICKY;
        }
        // Promote even if the job completed before the service was delivered.
        try{
            promote(notification(this,h,"正在准备本地修图…",false));
            if(h==null){release();return START_NOT_STICKY;}
            token=h.token;
            PowerManager pm=(PowerManager)getSystemService(POWER_SERVICE);
            if(lock==null){lock=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"FlipYear:PhotoWork");lock.setReferenceCounted(false);}
            if(!lock.isHeld())lock.acquire(6L*60*60*1000);
            publish(h);
        }catch(RuntimeException e){
            if(h!=null&&h.cancel!=null)h.stop();
            release();
        }
        return START_NOT_STICKY;
    }
    private void publish(Handle h){
        if(h.closed||!h.token.equals(token))return;
        try{manager(this).notify(ID,notification(this,h,h.stopping?"正在停止当前区块…":h.status.getText().toString(),false));}catch(RuntimeException ignored){}
    }
    private void release(){
        token=null;
        if(lock!=null&&lock.isHeld())lock.release();
        stopForeground(true);stopSelf();
    }
    @Override public void onTimeout(int startId,int type){
        Handle h=active;if(h!=null&&h.token.equals(token)&&h.cancel!=null)h.stop();
        release();
    }
    @Override public void onTaskRemoved(Intent i){
        Handle h=active;if(h!=null&&h.token.equals(token)&&h.cancel!=null)h.stop();
        release();super.onTaskRemoved(i);
    }
    @Override public void onDestroy(){
        if(lock!=null&&lock.isHeld())lock.release();
        if(running==this)running=null;
        super.onDestroy();
    }
}

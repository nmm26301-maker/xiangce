package com.flipyear.album;

import android.app.*;
import android.graphics.*;
import android.media.ExifInterface;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.concurrent.*;

/** Native viewer in upright source coordinates. A single reader serves the most recent viewport. */
final class PixelZoom extends View {
    final Dialog dialog;
    private final Activity host;
    private final TextView status;
    private final ExecutorService reader=Executors.newSingleThreadExecutor();
    private final Paint paint=new Paint();
    private final GestureDetector gestures;
    private final ScaleGestureDetector pinch;
    private final float startX,startY;
    private Bitmap overview,full,patch;
    private Rect loaded;
    private int sample,iw,ih,reads;
    private float cx,cy,scale,fit;
    private boolean closed,busy,changed,started;
    private BitmapRegionDecoder decoder;
    private InputStream stream;
    private int orientation=1;
    private final Runnable update=this::load;
    PixelZoom(Activity owner,Uri uri,Bitmap small,Bitmap bitmap,float x,float y,boolean edited){
        super(owner);host=owner;overview=small;full=bitmap;startX=x;startY=y;
        dialog=new Dialog(owner,android.R.style.Theme_Material_NoActionBar);
        LinearLayout root=new LinearLayout(owner);root.setOrientation(1);root.setBackgroundColor(0xff101b18);
        LinearLayout bar=new LinearLayout(owner);bar.setGravity(Gravity.CENTER_VERTICAL);
        Button back=button("返回");back.setOnClickListener(v->dismiss());bar.addView(back,new LinearLayout.LayoutParams(dp(70),dp(48)));
        status=new TextView(owner);status.setTextSize(13);status.setTextColor(0xffe4f3e9);status.setPadding(dp(10),0,0,0);
        status.setText("正在读取高清图…");bar.addView(status,new LinearLayout.LayoutParams(0,-2,1));root.addView(bar);
        setContentDescription(edited?"精修成片，可双指缩放，拖动查看细节":"原片，可双指缩放，拖动查看细节");
        root.addView(this,new LinearLayout.LayoutParams(-1,0,1));
        TextView hint=new TextView(owner);hint.setGravity(Gravity.CENTER);hint.setTextColor(0xffb2cbbf);hint.setTextSize(13);
        hint.setText((edited?"精修成片":"原始照片")+"  ·  双指缩放，双击切换全图");
        root.addView(hint,new LinearLayout.LayoutParams(-1,dp(34)));
        LinearLayout row=new LinearLayout(owner);
        for(int n:new int[]{0,1,2,4}){
            Button b=button(n==0?"全图":n==1?"1:1":n+"×");
            b.setOnClickListener(v->{if(!started)return;if(n==0){cx=iw*.5f;cy=ih*.5f;}scale=n==0?fit:n;move();});
            row.addView(b,new LinearLayout.LayoutParams(0,dp(52),1));
        }
        root.addView(row);
        pinch=new ScaleGestureDetector(owner,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
            @Override public boolean onScale(ScaleGestureDetector d){
                zoom(scale*d.getScaleFactor(),d.getFocusX(),d.getFocusY());return true;
            }
        });
        pinch.setQuickScaleEnabled(false);
        gestures=new GestureDetector(owner,new GestureDetector.SimpleOnGestureListener(){
            @Override public boolean onDown(MotionEvent e){return true;}
            @Override public boolean onDoubleTap(MotionEvent e){
                if(Math.abs(scale-fit)>.01f){cx=iw*.5f;cy=ih*.5f;scale=fit;move();}
                else zoom(Math.max(1,fit*2),e.getX(),e.getY());
                return true;
            }
            @Override public boolean onScroll(MotionEvent first,MotionEvent e,float dx,float dy){
                if(e.getPointerCount()==1&&!pinch.isInProgress()){cx+=dx/scale;cy+=dy/scale;move();}
                return true;
            }
        });
        dialog.setContentView(root);dialog.setOnDismissListener(d->release());dialog.show();
        if(bitmap!=null)ready(bitmap.getWidth(),bitmap.getHeight());
        else reader.execute(()->{
            try{
                if(!edited)try(InputStream input=owner.getContentResolver().openInputStream(uri)){
                    orientation=new ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION,1);
                }catch(IOException|RuntimeException ignored){}
                if(orientation<1||orientation>8)orientation=1;
                stream=owner.getContentResolver().openInputStream(uri);
                if(stream==null)throw new IOException();
                decoder=BitmapRegionDecoder.newInstance(stream,false);
                int w=PhotoRegionPlan.width(decoder.getWidth(),decoder.getHeight(),orientation);
                int h=PhotoRegionPlan.height(decoder.getWidth(),decoder.getHeight(),orientation);
                owner.runOnUiThread(()->ready(w,h));
            }catch(Exception|OutOfMemoryError e){owner.runOnUiThread(()->{if(!closed)status.setText("无法读取原始像素");});}
        });
    }
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private Button button(String label){
        Button b=new Button(host);b.setText(label);b.setTextSize(15);b.setPadding(0,0,0,0);b.setTextColor(0xffedfff5);
        b.setBackgroundColor(0xff1c4538);b.setMinWidth(0);b.setMinimumWidth(0);return b;
    }
    private void ready(int w,int h){if(closed)return;iw=w;ih=h;layoutZoom();}
    @Override protected void onSizeChanged(int w,int h,int ow,int oh){layoutZoom();}
    private void layoutZoom(){
        if(closed||iw==0||getWidth()==0||getHeight()==0)return;
        boolean fitted=started&&Math.abs(scale-fit)<.001f;
        fit=Math.min(getWidth()/(float)iw,getHeight()/(float)ih);
        if(!started){started=true;scale=1;cx=startX*iw;cy=startY*ih;}
        else if(fitted)scale=fit;
        move();
    }
    private void zoom(float value,float x,float y){
        float next=Math.max(Math.min(fit,1),Math.min(Math.max(fit,8),value));
        cx+=(x-getWidth()*.5f)*(1/scale-1/next);cy+=(y-getHeight()*.5f)*(1/scale-1/next);scale=next;move();
    }
    @Override public boolean onTouchEvent(MotionEvent e){
        if(started&&!closed){pinch.onTouchEvent(e);gestures.onTouchEvent(e);}
        return true;
    }
    private static float bound(float c,int n,float half){return half*2>=n?n*.5f:Math.max(half,Math.min(n-half,c));}
    private void move(){
        if(closed)return;
        cx=bound(cx,iw,getWidth()/(2*scale));cy=bound(cy,ih,getHeight()/(2*scale));
        invalidate();removeCallbacks(update);
        if(busy)changed=true;else postOnAnimation(update);
    }
    private String info(){return iw+" × "+ih+"   ·   "+(scale==1?"1:1":Math.round(scale*100)+"%");}
    private void load(){
        if(closed||busy||!started)return;
        float dx=getWidth()/(2*scale),dy=getHeight()/(2*scale);
        Rect visible=box(dx,dy);
        int step=1;
        while(step*2*scale<=1)step*=2;
        if(patch!=null&&sample<=step&&loaded.contains(visible)){status.setText(info());return;}
        Rect wanted=box(dx*1.16f,dy*1.16f);
        if((long)wanted.width()*wanted.height()>6_000_000L*step*step)wanted=visible;
        while((long)wanted.width()*wanted.height()>8_500_000L*step*step)step*=2;
        final int factor=step;
        final Rect area=wanted;
        status.setText(info()+"  ·  读取中");
        if(full!=null){
            try{
                // Work with a private crop so a large source is never uploaded as one GPU texture.
                Bitmap copy=Bitmap.createBitmap((area.width()+factor-1)/factor,(area.height()+factor-1)/factor,Bitmap.Config.ARGB_8888);
                new Canvas(copy).drawBitmap(full,area,new Rect(0,0,copy.getWidth(),copy.getHeight()),new Paint(Paint.FILTER_BITMAP_FLAG));
                accept(copy,area,factor);
            }catch(RuntimeException|OutOfMemoryError e){accept(null,area,factor);}
            return;
        }
        busy=true;
        reader.execute(()->{
            Bitmap tile=null;
            try{
                PhotoRegionPlan p=new PhotoRegionPlan(decoder.getWidth(),decoder.getHeight(),orientation,area.left,area.top,area.width(),area.height(),2048);
                BitmapFactory.Options opts=new BitmapFactory.Options();opts.inSampleSize=factor;opts.inScaled=false;opts.inPreferredConfig=Bitmap.Config.ARGB_8888;
                tile=decoder.decodeRegion(new Rect(p.left,p.top,p.right,p.bottom),opts);
                if(tile!=null)tile=PhotoRegions.orient(tile,orientation);
            }catch(RuntimeException|OutOfMemoryError e){if(tile!=null)tile.recycle();tile=null;}
            final Bitmap done=tile;
            host.runOnUiThread(()->accept(done,area,factor));
        });
    }
    private Rect box(float dx,float dy){
        return new Rect(Math.max(0,(int)(cx-dx)),Math.max(0,(int)(cy-dy)),Math.min(iw,(int)Math.ceil(cx+dx)),Math.min(ih,(int)Math.ceil(cy+dy)));
    }
    private void accept(Bitmap b,Rect area,int factor){
        busy=false;
        if(closed){if(b!=null)b.recycle();return;}
        if(b==null){status.setText("高清区域不可用，请缩小后重试");}
        else{
            patch=b;loaded=area;sample=factor;reads++;
            status.setText(info()+(sample>1?"  ·  缩略":""));invalidate();
        }
        if(changed){changed=false;postOnAnimation(update);}
    }
    @Override protected void onDraw(Canvas c){
        if(!started||closed)return;
        float x=getWidth()*.5f-cx*scale,y=getHeight()*.5f-cy*scale;
        if(scale==Math.round(scale)){x=Math.round(x);y=Math.round(y);}
        if(overview!=null&&!overview.isRecycled()){
            paint.setFilterBitmap(true);c.drawBitmap(overview,null,new RectF(x,y,x+iw*scale,y+ih*scale),paint);
        }
        if(patch==null)return;
        RectF dst=new RectF(x+loaded.left*scale,y+loaded.top*scale,x+loaded.right*scale,y+loaded.bottom*scale);
        paint.setFilterBitmap(scale<1||sample>1);
        if(overview!=null&&patch.hasAlpha())c.drawRect(dst,background);
        c.drawBitmap(patch,null,dst,paint);
    }
    private final Paint background=new Paint();
    void dismiss(){release();dialog.dismiss();}
    private void release(){
        if(closed)return;
        closed=true;removeCallbacks(update);patch=null;overview=null;full=null;
        reader.execute(()->{if(decoder!=null)decoder.recycle();if(stream!=null)try{stream.close();}catch(IOException ignored){}});
        reader.shutdown();
    }
}

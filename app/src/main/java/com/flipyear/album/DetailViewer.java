package com.flipyear.album;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.*;
import android.view.*;
import android.widget.*;

/** Shared image coordinates, movable divider and pinch focus, without full-size crops. */
final class DetailViewer extends View {
    private final Bitmap a,b;
    private final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG|Paint.ANTI_ALIAS_FLAG);
    private final RectF dst=new RectF();
    private final ScaleGestureDetector pinch;
    private final float dp;
    private float x,y,zoom=1,cut=.33f,lastX,lastY;
    private boolean split,ignore;
    private final TextView info;
    static void show(Activity activity,Bitmap a,Bitmap b,float u,float v){
        Dialog d=new Dialog(activity,android.R.style.Theme_Material_NoActionBar);
        LinearLayout root=new LinearLayout(activity);root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xff10231d);
        TextView info=new TextView(activity);info.setGravity(Gravity.CENTER);info.setTextColor(Color.WHITE);
        info.setPadding(0,15,0,15);root.addView(info);
        DetailViewer view=new DetailViewer(activity,a,b,u,v,info);
        root.addView(view,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout row=new LinearLayout(activity);root.addView(row);
        for(int level:new int[]{1,2,4,0}){
            Button button=new Button(activity);button.setText(level==0?"完成":level*100+"%");
            button.setOnClickListener(vw->{if(level==0)d.dismiss();else view.scale(level,view.getWidth()/2f,view.getHeight()/2f);});
            row.addView(button,new LinearLayout.LayoutParams(0,-2,1));
        }
        d.setContentView(root);d.show();
    }
    private DetailViewer(Activity c,Bitmap a,Bitmap b,float u,float v,TextView info){
        super(c);this.a=a;this.b=b;this.info=info;dp=getResources().getDisplayMetrics().density;
        x=u*b.getWidth();y=v*b.getHeight();
        pinch=new ScaleGestureDetector(c,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
            public boolean onScale(ScaleGestureDetector g){
                scale(zoom*g.getScaleFactor(),g.getFocusX(),g.getFocusY());return true;
            }
        });
        pinch.setQuickScaleEnabled(false);scale(1,0,0);
    }
    private void scale(float next,float px,float py){
        next=Math.max(.25f,Math.min(8,next));
        x+=(px-getWidth()*.5f)*(1/zoom-1/next);
        y+=(py-getHeight()*.5f)*(1/zoom-1/next);
        zoom=next;info.setText("左原图  ·  右修后 "+Math.round(zoom*100)+"%  ·  拖动平移，双指缩放");invalidate();
    }
    @Override protected void onDraw(Canvas c){
        if(a.isRecycled()||b.isRecycled())return;
        float w=getWidth(),h=getHeight(),cx=w*.5f,cy=h*.5f;
        x=Math.max(0,Math.min(b.getWidth(),x));y=Math.max(0,Math.min(b.getHeight(),y));
        float dx=Math.round(cx-x*zoom),dy=Math.round(cy-y*zoom);
        dst.set(dx,dy,dx+b.getWidth()*zoom,dy+b.getHeight()*zoom);
        float line=w*cut;
        c.drawBitmap(b,null,dst,paint);
        int save=c.save();c.clipRect(0,0,line,h);c.drawBitmap(a,null,dst,paint);c.restoreToCount(save);
        paint.setColor(0xccffffff);paint.setStrokeWidth(dp*1.5f);c.drawLine(line,0,line,h,paint);
        c.drawCircle(line,cy,13*dp,paint);paint.setColor(0xff235742);
        c.drawLine(line-3*dp,cy-5*dp,line-3*dp,cy+5*dp,paint);
        c.drawLine(line+3*dp,cy-5*dp,line+3*dp,cy+5*dp,paint);
    }
    @Override public boolean onTouchEvent(MotionEvent e){
        pinch.onTouchEvent(e);
        float px=e.getX(),py=e.getY();
        switch(e.getActionMasked()){
            case MotionEvent.ACTION_DOWN:ignore=false;split=Math.abs(px-cut*getWidth())<22*dp;break;
            case MotionEvent.ACTION_POINTER_DOWN:ignore=true;break;
            case MotionEvent.ACTION_MOVE:
                if(!ignore && e.getPointerCount()==1){
                    if(split)cut=Math.max(0,Math.min(1,px/getWidth()));
                    else{x-=(px-lastX)/zoom;y-=(py-lastY)/zoom;}
                    invalidate();
                }
                break;
        }
        lastX=px;lastY=py;return true;
    }
}

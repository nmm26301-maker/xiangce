package com.flipyear.album;

import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.widget.ImageView;

/** Compare the two downsampled previews without allocating a third bitmap. */
final class RetouchView extends ImageView {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final RectF bounds=new RectF();
    private final float density;
    private Bitmap before,after;
    private float fraction=.36f;
    private final android.view.GestureDetector taps;
    interface Open{void at(float x,float y);}
    Open open;
    private void openAt(float x,float y){
        if(open==null||getDrawable()==null)return;
        RectF r=new RectF(getDrawable().getBounds());getImageMatrix().mapRect(r);
        if(r.contains(x,y))open.at((x-r.left)/r.width(),(y-r.top)/r.height());
    }
    RetouchView(Context context){super(context);density=getResources().getDisplayMetrics().density;
        taps=new android.view.GestureDetector(context,new android.view.GestureDetector.SimpleOnGestureListener(){
            public boolean onDown(MotionEvent e){return true;}
            public boolean onDoubleTap(MotionEvent e){openAt(e.getX(),e.getY());return true;}
        });
    }
    void showSplit(Bitmap a,Bitmap b){
        before=a;after=b;fraction=.36f;
        setContentDescription(a==null?"照片预览":"左右拖动对比，左侧原图，右侧自动修图");
        invalidate();
    }
    @Override protected void onDraw(Canvas canvas){
        if(before==null||after==null){super.onDraw(canvas);return;}
        int w=getWidth(),h=getHeight();
        float scale=Math.min(w/(float)after.getWidth(),h/(float)after.getHeight());
        float dx=(w-after.getWidth()*scale)/2f,dy=(h-after.getHeight()*scale)/2f;
        bounds.set(dx,dy,w-dx,h-dy);
        float cut=bounds.left+fraction*bounds.width();
        paint.setStyle(Paint.Style.FILL);paint.setColor(Color.WHITE);
        canvas.drawBitmap(after,null,bounds,paint);
        int save=canvas.save();canvas.clipRect(bounds.left,bounds.top,cut,bounds.bottom);
        canvas.drawBitmap(before,null,bounds,paint);canvas.restoreToCount(save);
        paint.setStrokeWidth(1.6f*density);canvas.drawLine(cut,bounds.top,cut,bounds.bottom,paint);
        if(bounds.height()>55*density&&bounds.width()>120*density){
            if(fraction*bounds.width()>65*density)tag(canvas,"原图",bounds.left+7*density);
            if((1-fraction)*bounds.width()>70*density)tag(canvas,"修后",bounds.right-49*density);
            float y=bounds.centerY();
            paint.setColor(Color.WHITE);canvas.drawCircle(cut,y,12*density,paint);
            paint.setColor(0xff235742);paint.setStrokeCap(Paint.Cap.ROUND);
            for(int side:new int[]{-1,1}){
                float x=cut+side*6*density;
                canvas.drawLine(x,y,cut+side*3*density,y-3*density,paint);
                canvas.drawLine(x,y,cut+side*3*density,y+3*density,paint);
            }
        }
    }
    private void tag(Canvas c,String text,float x){
        float y=bounds.top+7*density;
        paint.setColor(0x990d211b);c.drawRoundRect(x,y,x+42*density,y+22*density,6*density,6*density,paint);
        paint.setTextSize(12*density);paint.setTextAlign(Paint.Align.CENTER);paint.setColor(Color.WHITE);
        c.drawText(text,x+21*density,y+15*density,paint);
    }
    @Override public boolean onTouchEvent(MotionEvent e){
        if(open!=null){
            taps.onTouchEvent(e);
            if(e.getActionMasked()==MotionEvent.ACTION_POINTER_DOWN&&e.getPointerCount()==2){
                openAt((e.getX(0)+e.getX(1))*.5f,(e.getY(0)+e.getY(1))*.5f);
                return true;
            }
            if(after==null||bounds.width()<1)return true;
        }
        if(after==null||bounds.width()<1)return super.onTouchEvent(e);
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN&&!bounds.contains(e.getX(),e.getY()))return false;
        if(action==MotionEvent.ACTION_DOWN)getParent().requestDisallowInterceptTouchEvent(true);
        if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL)getParent().requestDisallowInterceptTouchEvent(false);
        if(action!=MotionEvent.ACTION_CANCEL){
            fraction=Math.min(1,Math.max(0,(e.getX()-bounds.left)/bounds.width()));invalidate();
        }
        return true;
    }
}

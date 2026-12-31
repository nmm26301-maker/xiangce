package com.flipyear.album;

import android.content.Context;
import android.graphics.*;
import android.view.*;

/** Paint in bitmap coordinates independent of screen rotation and letterboxing. */
final class AiBrushView extends View {
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final RectF dst=new RectF();
    Bitmap photo,mask,result; boolean preview,enabled=true;
    float radius=24,px,py; boolean drawing;
    AiBrushView(Context ctx){super(ctx);setBackgroundColor(0xff15201d);setContentDescription("在照片上涂抹处理区域");}
    void photo(Bitmap b){photo=b;mask=Bitmap.createBitmap(b.getWidth(),b.getHeight(),Bitmap.Config.ARGB_8888);result=null;preview=false;invalidate();}
    void clear(){if(mask!=null)mask.eraseColor(Color.TRANSPARENT);invalidate();}
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);if(photo==null)return;
        Bitmap current=preview&&result!=null?result:photo;
        float scale=Math.min(getWidth()/(float)current.getWidth(),getHeight()/(float)current.getHeight());
        float w=current.getWidth()*scale,h=current.getHeight()*scale;
        dst.set((getWidth()-w)/2,(getHeight()-h)/2,(getWidth()+w)/2,(getHeight()+h)/2);
        p.setColor(Color.WHITE);p.setAlpha(255);p.setColorFilter(null);
        c.drawBitmap(current,null,dst,p);
        if(!preview&&mask!=null){p.setAlpha(125);p.setColorFilter(new PorterDuffColorFilter(0xffe94c63,PorterDuff.Mode.SRC_IN));c.drawBitmap(mask,null,dst,p);p.setColorFilter(null);p.setAlpha(255);}
    }
    @Override public boolean onTouchEvent(android.view.MotionEvent e){
        if(!enabled||preview||mask==null)return false;
        int action=e.getActionMasked();if(action==MotionEvent.ACTION_DOWN&&!dst.contains(e.getX(),e.getY()))return false;
        if(action==MotionEvent.ACTION_DOWN){drawing=true;getParent().requestDisallowInterceptTouchEvent(true);}
        if(!drawing)return false;
        float x=LocalAiMath.clamp((e.getX()-dst.left)*mask.getWidth()/dst.width(),0,mask.getWidth()-1);
        float y=LocalAiMath.clamp((e.getY()-dst.top)*mask.getHeight()/dst.height(),0,mask.getHeight()-1);
        if(action==MotionEvent.ACTION_DOWN||action==MotionEvent.ACTION_MOVE){
            Canvas c=new Canvas(mask);Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);brush.setColor(Color.WHITE);brush.setStrokeCap(Paint.Cap.ROUND);
            float width=radius*mask.getWidth()/dst.width();
            brush.setStrokeWidth(width);if(action==MotionEvent.ACTION_DOWN)c.drawCircle(x,y,width/2,brush);else c.drawLine(px,py,x,y,brush);
            px=x;py=y;invalidate();return true;
        }
        if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){drawing=false;getParent().requestDisallowInterceptTouchEvent(false);return true;}
        return true;
    }
}

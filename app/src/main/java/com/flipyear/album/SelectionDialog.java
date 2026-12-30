package com.flipyear.album;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import com.flipyear.upscale.Selection;
import java.util.function.Consumer;

/** Edits a normalized rectangle over the already oriented preview. Changes are local until apply. */
final class SelectionDialog {
    private final Dialog dialog;
    private final Box box;
    private final SeekBar feather;
    private final RadioButton protect;
    private final TextView hint;
    private static TextView label(Activity a,String s,int size){
        TextView v=new TextView(a);v.setText(s);v.setTextSize(size);v.setTextColor(0xff24362e);return v;
    }
    SelectionDialog(Activity a,Bitmap bitmap,Selection current,Consumer<Selection> done){
        dialog=new Dialog(a,android.R.style.Theme_Material_Light_NoActionBar);
        LinearLayout root=new LinearLayout(a);root.setOrientation(LinearLayout.VERTICAL);
        int pad=Math.round(a.getResources().getDisplayMetrics().density*14);
        root.setPadding(pad,pad,pad,pad);root.setBackgroundColor(0xfff7f5ef);
        TextView title=label(a,"选择增强范围",21);title.setTypeface(null,Typeface.BOLD);root.addView(title);
        root.addView(label(a,"拖动四角调整大小，拖动框内移动，框外拖动重新画框。",13));
        box=new Box(a,bitmap,current);root.addView(box,new LinearLayout.LayoutParams(-1,0,1));
        RadioGroup mode=new RadioGroup(a);mode.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton inside=new RadioButton(a);inside.setText("只增强框内");inside.setId(View.generateViewId());
        protect=new RadioButton(a);protect.setText("保护框内");protect.setId(View.generateViewId());
        mode.addView(inside,new LinearLayout.LayoutParams(0,-2,1));mode.addView(protect,new LinearLayout.LayoutParams(0,-2,1));
        root.addView(mode);mode.check(current!=null&&current.protect?protect.getId():inside.getId());
        hint=label(a,"",13);root.addView(hint);
        feather=new SeekBar(a);feather.setMax(50);feather.setProgress(current==null?12:current.feather);
        feather.setContentDescription("边缘过渡占框短边的百分比");root.addView(feather,new LinearLayout.LayoutParams(-1,pad*3));
        feather.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int value,boolean user){update();}
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){}
        });
        mode.setOnCheckedChangeListener((g,id)->update());update();
        LinearLayout actions=new LinearLayout(a);
        Button cancel=new Button(a),reset=new Button(a),apply=new Button(a);
        cancel.setText("取消");reset.setText("恢复全图");apply.setText("应用选区");
        cancel.setOnClickListener(v->dismiss());
        reset.setOnClickListener(v->{dismiss();done.accept(null);});
        apply.setOnClickListener(v->{
            RectF r=box.region;
            Selection next=new Selection(r.left,r.top,r.right,r.bottom,protect.isChecked(),feather.getProgress());
            dismiss();done.accept(next);
        });
        for(Button b:new Button[]{cancel,reset,apply}){b.setTextSize(13);b.setMinWidth(0);b.setPadding(0,0,0,0);actions.addView(b,new LinearLayout.LayoutParams(0,-2,1));}
        root.addView(actions);dialog.setContentView(root);dialog.show();
    }
    private void update(){
        box.protect=protect.isChecked();box.fade=feather.getProgress();box.invalidate();
        hint.setText("暗色区域保留原图  ·  "+(box.protect?"向外":"向内")+"过渡 "+box.fade+"%");
    }
    void dismiss(){dialog.dismiss();}
    private static final class Box extends View{
        private final Bitmap image;
        private final RectF bounds=new RectF(),initial=new RectF();
        final RectF region=new RectF(.2f,.2f,.8f,.8f);
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        private final float density;
        boolean protect;int fade;
        private int drag;private float downX,downY;
        Box(Activity a,Bitmap bitmap,Selection s){
            super(a);image=bitmap;density=getResources().getDisplayMetrics().density;
            if(s!=null)region.set(s.left,s.top,s.right,s.bottom);
            setBackgroundColor(0xff19251f);setContentDescription("照片选区，拖动边角可调整，拖动中间可移动");
        }
        protected void onSizeChanged(int w,int h,int oldW,int oldH){
            float ratio=Math.min((w-16*density)/image.getWidth(),(h-16*density)/image.getHeight());
            float dx=Math.max(0,ratio)*image.getWidth()/2,dy=Math.max(0,ratio)*image.getHeight()/2;
            bounds.set(w*.5f-dx,h*.5f-dy,w*.5f+dx,h*.5f+dy);
        }
        protected void onDraw(Canvas c){
            super.onDraw(c);if(bounds.isEmpty()||image.isRecycled())return;
            paint.setColor(Color.WHITE);paint.setStyle(Paint.Style.FILL);c.drawBitmap(image,null,bounds,paint);
            RectF r=new RectF(bounds.left+region.left*bounds.width(),bounds.top+region.top*bounds.height(),
                bounds.left+region.right*bounds.width(),bounds.top+region.bottom*bounds.height());
            c.save();c.clipRect(bounds);paint.setColor(0x86091815);
            if(protect)c.drawRect(r,paint);
            else{
                c.drawRect(bounds.left,bounds.top,bounds.right,r.top,paint);
                c.drawRect(bounds.left,r.bottom,bounds.right,bounds.bottom,paint);
                c.drawRect(bounds.left,r.top,r.left,r.bottom,paint);
                c.drawRect(r.right,r.top,bounds.right,r.bottom,paint);
            }
            if(fade>0){
                RectF edge=new RectF(r);float dx=Math.min(r.width(),r.height())*fade/100f*(protect?-1:1);
                edge.inset(dx,dx);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(density);
                paint.setColor(0xbfffffff);c.drawRect(edge,paint);
            }
            c.restore();paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(2*density);
            paint.setColor(Color.WHITE);c.drawRect(r,paint);paint.setStyle(Paint.Style.FILL);
            for(float x:new float[]{r.left,r.right})for(float y:new float[]{r.top,r.bottom}){
                paint.setColor(Color.WHITE);c.drawCircle(x,y,7*density,paint);
                paint.setColor(0xff286850);c.drawCircle(x,y,4*density,paint);
            }
        }
        private static float clamp(float x,float min,float max){return Math.max(min,Math.min(max,x));}
        public boolean onTouchEvent(MotionEvent e){
            if(bounds.isEmpty())return false;
            float x=clamp((e.getX()-bounds.left)/bounds.width(),0,1),y=clamp((e.getY()-bounds.top)/bounds.height(),0,1);
            float mw=Math.min(.15f,22*density/bounds.width()),mh=Math.min(.15f,22*density/bounds.height());
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    downX=x;downY=y;initial.set(region);
                    float dx=Math.min(Math.abs(x-region.left),Math.abs(x-region.right))*bounds.width();
                    float dy=Math.min(Math.abs(y-region.top),Math.abs(y-region.bottom))*bounds.height();
                    if(dx<=Math.min(21*density,region.width()*bounds.width()*.38f)&&dy<=Math.min(21*density,region.height()*bounds.height()*.38f))
                        drag=(x<region.centerX()?1:2)|(y<region.centerY()?4:8);
                    else if(region.contains(x,y))drag=16;
                    else if(bounds.contains(e.getX(),e.getY()))drag=32;
                    else return false;
                    return true;
                case MotionEvent.ACTION_CANCEL:region.set(initial);invalidate();return true;
                case MotionEvent.ACTION_MOVE:
                case MotionEvent.ACTION_UP:
                    if(drag==16){
                        region.set(initial);region.offset(clamp(x-downX,-initial.left,1-initial.right),clamp(y-downY,-initial.top,1-initial.bottom));
                        region.left=Math.max(0,region.left);region.top=Math.max(0,region.top);
                        region.right=Math.min(1,region.right);region.bottom=Math.min(1,region.bottom);
                    }else if(drag==32){
                        if(Math.abs(downX-x)>=mw&&Math.abs(downY-y)>=mh)
                            region.set(Math.min(x,downX),Math.min(y,downY),Math.max(x,downX),Math.max(y,downY));
                    }else{
                        if((drag&1)!=0)region.left=clamp(initial.left+x-downX,0,initial.right-Math.min(mw,initial.width()));
                        if((drag&2)!=0)region.right=clamp(initial.right+x-downX,initial.left+Math.min(mw,initial.width()),1);
                        if((drag&4)!=0)region.top=clamp(initial.top+y-downY,0,initial.bottom-Math.min(mh,initial.height()));
                        if((drag&8)!=0)region.bottom=clamp(initial.bottom+y-downY,initial.top+Math.min(mh,initial.height()),1);
                    }
                    invalidate();if(e.getActionMasked()==MotionEvent.ACTION_UP)performClick();return true;
                default:return true;
            }
        }
        public boolean performClick(){super.performClick();return true;}
    }
}

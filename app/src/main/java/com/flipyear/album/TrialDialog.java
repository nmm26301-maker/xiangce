package com.flipyear.album;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.*;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import com.flipyear.upscale.Upscaler;
import com.flipyear.upscale.Selection;
import java.util.concurrent.Executor;

/** Preview the real model at a point without creating a media entry. */
final class TrialDialog {
    private final Activity owner;
    private final Dialog dialog;
    private final Executor worker;
    private final Uri uri;
    private final Upscaler sdk;
    private final Upscaler.Options options;
    private final Overview overview;
    private final DetailCompare.Split split;
    private final TextView status;
    private final Button apply;
    private Upscaler.Preview patch;
    private final StrengthControl strength;
    private volatile int generation;
    private volatile boolean closed;
    TrialDialog(Activity a,Executor executor,Uri input,Bitmap small,Upscaler.Options settings,java.util.function.IntConsumer change,Runnable process){
        owner=a;worker=executor;uri=input;options=settings;sdk=new Upscaler(a);
        dialog=new Dialog(a,android.R.style.Theme_Material_Light_NoActionBar);
        LinearLayout root=new LinearLayout(a);root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16),dp(12),dp(16),dp(12));root.setBackgroundColor(0xfff7f5ef);
        TextView heading=label("局部试算",22);heading.setTypeface(null,Typeface.BOLD);root.addView(heading);
        root.addView(label(options.selection==null?"点选上图位置，拖动下图分界线对比。试算不会保存照片。":
            "绿框增强，橙框保护。点选照片移动白色试算框。",14));
        overview=new Overview(a);overview.areas=settings.selections;overview.setScaleType(ImageView.ScaleType.FIT_CENTER);overview.setImageBitmap(small);
        root.addView(overview,new LinearLayout.LayoutParams(-1,0,1));
        overview.setOnTouchListener((v,e)->{
            if(e.getActionMasked()==MotionEvent.ACTION_UP){
                RectF bounds=overview.area();
                if(bounds.contains(e.getX(),e.getY()))load((e.getX()-bounds.left)/bounds.width(),(e.getY()-bounds.top)/bounds.height());
                v.performClick();
            }
            return true;
        });
        status=label("",14);root.addView(status);
        split=new DetailCompare.Split(a);root.addView(split,new LinearLayout.LayoutParams(-1,0,1.65f));
        root.addView(label("左侧原图      右侧为当前强度的效果",13));
        strength=new StrengthControl(a,settings.strength,value->{
            change.accept(value);
            if(!closed&&patch!=null){patch.setStrength(value);split.invalidate();}
        });
        root.addView(strength);
        LinearLayout buttons=new LinearLayout(a);
        Button back=new Button(a);back.setText("调整参数");back.setOnClickListener(v->dismiss());
        buttons.addView(back,new LinearLayout.LayoutParams(0,dp(52),1));
        apply=new Button(a);apply.setText(options.selection==null?"处理整张":"按选区处理");apply.setEnabled(false);
        apply.setOnClickListener(v->{dismiss();process.run();});buttons.addView(apply,new LinearLayout.LayoutParams(0,dp(52),1));
        root.addView(buttons);dialog.setContentView(root);dialog.setOnDismissListener(d->release());
        dialog.show();
        Selection s=options.selection;
        if(s==null)load(.5f,.5f);
        else load(s.protect?s.left:(s.left+s.right)/2,(s.top+s.bottom)/2);
    }
    private int dp(float n){return Math.round(owner.getResources().getDisplayMetrics().density*n);}
    private TextView label(String s,int size){TextView v=new TextView(owner);v.setText(s);v.setTextSize(size);v.setTextColor(0xff24362e);v.setPadding(0,dp(4),0,dp(4));return v;}
    void dismiss(){release();dialog.dismiss();}
    private void clearPatch(){
        split.replace(null,null);
        if(patch!=null){patch.close();patch=null;}
    }
    private void release(){
        if(closed)return;closed=true;generation++;overview.setImageDrawable(null);clearPatch();sdk.close();
    }
    private void load(float x,float y){
        if(closed)return;
        int g=++generation;apply.setEnabled(false);clearPatch();
        overview.point(x,y);status.setText("正在试算选中区域…");
        worker.execute(()->{
            if(closed||generation!=g)return;
            try{
                Upscaler.Preview p=sdk.preview(owner.getContentResolver(),uri,x,y,options);
                owner.runOnUiThread(()->{
                    if(closed||generation!=g){p.close();return;}
                    patch=p;p.setStrength(strength.value());split.replace(p.before,p.after);overview.showPatch(p);apply.setEnabled(true);
                    status.setText(AiUpscaleActivity.modelName(p.model)+" · "+p.scale+" 倍 · "+(p.backend==Upscaler.Backend.CPU?"CPU":"GPU")+" · "+p.before.getWidth()+" × "+p.before.getHeight()+" 原始像素");
                });
            }catch(Exception|OutOfMemoryError error){
                owner.runOnUiThread(()->{if(!closed&&generation==g)status.setText("此区域无法试算，可返回调整参数或改用整图处理。");});
            }
        });
    }
    private static final class Overview extends ImageView{
        private final Paint edge=new Paint(Paint.ANTI_ALIAS_FLAG);
        java.util.List<Selection> areas;
        private final RectF crop=new RectF();
        Overview(Activity owner){super(owner);edge.setStyle(Paint.Style.STROKE);setContentDescription("点选要试算的照片区域");}
        RectF area(){RectF r=new RectF();if(getDrawable()!=null){r.set(getDrawable().getBounds());getImageMatrix().mapRect(r);}return r;}
        void point(float x,float y){crop.set(x,y,x,y);invalidate();}
        void showPatch(Upscaler.Preview p){
            crop.set((float)p.left/p.sourceWidth,(float)p.top/p.sourceHeight,
                (float)(p.left+p.before.getWidth())/p.sourceWidth,(float)(p.top+p.before.getHeight())/p.sourceHeight);invalidate();
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);if(getDrawable()==null)return;RectF r=area();
            float x=r.left+crop.centerX()*r.width(),y=r.top+crop.centerY()*r.height();
            float w=Math.max(14,crop.width()*r.width()/2),h=Math.max(14,crop.height()*r.height()/2);
            c.save();c.clipRect(r);
            for(Selection selection:areas){
                RectF mark=new RectF(r.left+r.width()*selection.left,r.top+r.height()*selection.top,
                    r.left+r.width()*selection.right,r.top+r.height()*selection.bottom);
                edge.setColor(0xaa13241e);edge.setStrokeWidth(9);c.drawRect(mark,edge);
                edge.setColor(selection.protect?0xffffad66:0xff60f5ad);edge.setStrokeWidth(5);c.drawRect(mark,edge);
            }
            edge.setColor(0xbb102b24);edge.setStrokeWidth(7);c.drawRect(x-w,y-h,x+w,y+h,edge);
            edge.setColor(Color.WHITE);edge.setStrokeWidth(3);c.drawRect(x-w,y-h,x+w,y+h,edge);c.restore();
        }
    }
}

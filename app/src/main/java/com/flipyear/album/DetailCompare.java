package com.flipyear.album;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.*;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import com.flipyear.upscale.PhotoAdvisor;
import java.io.File;
import java.util.concurrent.Executor;

/** Select an area on the overview and compare two corresponding pixel crops. */
final class DetailCompare {
    private final Activity owner;
    private final Dialog dialog;
    private final Uri source;
    private final File file;
    private final Bitmap result;
    private final int ow,oh,iw,ih;
    private final Executor worker;
    private final ImageView overview;
    private final Split split;
    private final TextView message;
    private float px=.5f,py=.5f;
    private int side=384,generation;
    private boolean active=true;
    DetailCompare(Activity a,Executor worker,Uri source,int iw,int ih,Bitmap small,Bitmap output,File png,int w,int h){
        owner=a;this.worker=worker;this.source=source;this.iw=iw;this.ih=ih;result=output;file=png;ow=w;oh=h;
        dialog=new Dialog(a,android.R.style.Theme_Material_Light_NoActionBar);
        LinearLayout root=new LinearLayout(a);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(16),dp(12),dp(16),dp(12));root.setBackgroundColor(0xfff7f5ef);
        LinearLayout header=new LinearLayout(a);Button back=new Button(a);back.setText("返回");back.setOnClickListener(v->dialog.dismiss());header.addView(back);
        TextView title=label("局部对比",20);title.setPadding(dp(10),dp(11),0,0);header.addView(title);root.addView(header);
        root.addView(label("点选上图位置，拖动下图分界线查看细节",14));
        overview=new ImageView(a);overview.setImageBitmap(small);overview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        root.addView(overview,new LinearLayout.LayoutParams(-1,0,1f));
        overview.setOnTouchListener((v,e)->{
            if(e.getActionMasked()==MotionEvent.ACTION_UP){
                RectF area=new RectF(overview.getDrawable().getBounds());overview.getImageMatrix().mapRect(area);
                if(area.contains(e.getX(),e.getY())){px=(e.getX()-area.left)/area.width();py=(e.getY()-area.top)/area.height();load();}
                v.performClick();
            }return true;
        });
        message=label("",13);root.addView(message);
        split=new Split(a);root.addView(split,new LinearLayout.LayoutParams(-1,0,2f));
        LinearLayout zoom=new LinearLayout(a);
        for(int size:new int[]{768,384,192}){
            Button button=new Button(a);button.setText(size==768?"较大范围":size==384?"局部":"细节");
            button.setOnClickListener(v->{side=size;load();});zoom.addView(button,new LinearLayout.LayoutParams(0,dp(48),1));
        }
        root.addView(zoom);dialog.setContentView(root);
        dialog.setOnDismissListener(d->{active=false;generation++;overview.setImageDrawable(null);split.replace(null,null);});
        dialog.show();load();
    }
    void dismiss(){dialog.dismiss();}
    private int dp(int x){return Math.round(x*owner.getResources().getDisplayMetrics().density);}
    private TextView label(String value,int size){TextView t=new TextView(owner);t.setText(value);t.setTextSize(size);t.setTextColor(0xff213b30);t.setPadding(0,dp(4),0,dp(4));return t;}
    private void load(){
        final int id=++generation;
        final int w=Math.min(side,ow),h=Math.min(side,oh);
        final int x=Math.max(0,Math.min(ow-w,Math.round(px*ow-w*.5f))),y=Math.max(0,Math.min(oh-h,Math.round(py*oh-h*.5f)));
        final float cx=(x+w*.5f)/ow,cy=(y+h*.5f)/oh;
        final int bw=Math.max(1,Math.round((float)w*iw/ow)),bh=Math.max(1,Math.round((float)h*ih/oh));
        message.setText("正在读取局部像素…");split.replace(null,null);
        // Copy the small output crop while the owner still owns its Bitmap.
        Bitmap patch=null;
        if(result!=null){
            try{
                patch=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
                new Canvas(patch).drawBitmap(result,new Rect(x,y,x+w,y+h),new Rect(0,0,w,h),null);
            }catch(RuntimeException|OutOfMemoryError e){if(patch!=null)patch.recycle();message.setText("无法读取此区域");return;}
        }
        final Bitmap copy=patch;
        worker.execute(()->{
            Bitmap original=null,enhanced=copy;
            try{
                int step=Math.max(1,(Math.max(bw,bh)+2047)/2048);
                if(step>1)throw new java.io.IOException("原片区域过大，请选择细节");
                original=PhotoAdvisor.readPatch(owner.getContentResolver(),source,cx,cy,bw,bh);
                if(enhanced==null)enhanced=PhotoAdvisor.readPatch(owner.getContentResolver(),Uri.fromFile(file),cx,cy,w,h);
                Bitmap left=original,right=enhanced;original=null;enhanced=null;
                owner.runOnUiThread(()->{
                    if(!active||generation!=id){left.recycle();right.recycle();return;}
                    split.replace(left,right);message.setText("左侧原图 · 右侧高清图     位置 "+Math.round(cx*100)+"% / "+Math.round(cy*100)+"%");
                });
            }catch(Exception|OutOfMemoryError e){owner.runOnUiThread(()->{if(active&&id==generation)message.setText("局部读取失败，请换用细节视图或查看整图");});}
            finally{if(original!=null)original.recycle();if(enhanced!=null)enhanced.recycle();}
        });
    }
    private static final class Split extends View{
        Bitmap before,after;float fraction=.5f;final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG|Paint.ANTI_ALIAS_FLAG);
        Split(Activity a){super(a);setBackgroundColor(0xff18241d);setContentDescription("左侧原图，右侧高清图，横向拖动比较");}
        void replace(Bitmap a,Bitmap b){if(before!=null)before.recycle();if(after!=null)after.recycle();before=a;after=b;invalidate();}
        @Override public boolean onTouchEvent(MotionEvent e){
            if(e.getActionMasked()==MotionEvent.ACTION_UP)performClick();
            if(getWidth()>0){fraction=Math.max(0,Math.min(1,e.getX()/getWidth()));invalidate();}return true;
        }
        @Override public boolean performClick(){super.performClick();return true;}
        @Override protected void onDraw(Canvas c){
            if(after==null||before==null)return;
            float f=Math.min((float)getWidth()/after.getWidth(),(float)getHeight()/after.getHeight());
            float w=f*after.getWidth(),h=f*after.getHeight(),l=(getWidth()-w)/2,t=(getHeight()-h)/2;
            RectF r=new RectF(l,t,l+w,t+h);float cut=Math.max(l,Math.min(l+w,getWidth()*fraction));
            c.save();c.clipRect(l,t,cut,t+h);c.drawBitmap(before,null,r,paint);c.restore();
            c.save();c.clipRect(cut,t,l+w,t+h);c.drawBitmap(after,null,r,paint);c.restore();
            paint.setColor(Color.WHITE);paint.setStrokeWidth(3);c.drawLine(cut,t,cut,t+h,paint);c.drawCircle(cut,t+h/2,10,paint);
        }
    }
}

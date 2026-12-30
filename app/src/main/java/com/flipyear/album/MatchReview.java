package com.flipyear.album;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import com.flipyear.upscale.*;
import java.io.IOException;
import java.util.concurrent.*;

/** The batch remains untouched until the user confirms the reviewed proposals. */
final class MatchReview {
    interface Input {
        Bitmap preview(int index)throws IOException;
        String name(int index);
        void commit(SelectionPreset[] proposals);
    }
    private final Activity owner;
    private final Input input;
    private final Dialog dialog;
    private final LinearLayout list;
    private final TextView note;
    private final Button apply;
    private final SelectionPreset[] chosen;
    private boolean ready;
    private volatile boolean closed;
    private Future<?> task;
    private static final int GREEN=0xff216149, INK=0xff1d352b;
    private int dp(int n){return Math.round(n*owner.getResources().getDisplayMetrics().density);}
    private TextView text(String label,int size,int color){
        TextView v=new TextView(owner);v.setText(label);v.setTextSize(size);v.setTextColor(color);return v;
    }
    private void fill(View v,int color){
        GradientDrawable bg=new GradientDrawable();bg.setColor(color);bg.setCornerRadius(dp(12));v.setBackground(bg);
    }
    private Button button(String label,boolean main){
        Button b=new Button(owner);b.setAllCaps(false);b.setText(label);b.setTextSize(15);
        b.setPadding(0,0,0,0);b.setStateListAnimator(null);b.setElevation(0);
        fill(b,main?GREEN:0xffe3ebe6);b.setTextColor(main?Color.WHITE:INK);return b;
    }
    MatchReview(Activity a,ExecutorService worker,SelectionPreset source,int count,Input in,Runnable release){
        owner=a;input=in;chosen=new SelectionPreset[count];dialog=new Dialog(a,android.R.style.Theme_Material_Light_NoActionBar);
        LinearLayout root=new LinearLayout(a);root.setOrientation(1);root.setBackgroundColor(0xfff7f6f0);
        root.setPadding(dp(14),dp(10),dp(14),dp(10));
        TextView title=text("连拍选区匹配",22,INK);title.setTypeface(null,Typeface.BOLD);root.addView(title);
        root.addView(text("绿色增强，橙色保护。请逐张核对位置。",13,GREEN));
        ScrollView scroll=new ScrollView(a);list=new LinearLayout(a);list.setOrientation(1);scroll.addView(list);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        note=text("正在读取参考图…",13,INK);note.setPadding(0,dp(5),0,dp(6));root.addView(note);
        LinearLayout actions=new LinearLayout(a);root.addView(actions);
        Button cancel=button("取消",false);cancel.setOnClickListener(v->dismiss());
        actions.addView(cancel,new LinearLayout.LayoutParams(0,dp(46),1));
        apply=button("匹配中",true);apply.setEnabled(false);apply.setAlpha(.55f);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(46),2);lp.leftMargin=dp(8);actions.addView(apply,lp);
        apply.setOnClickListener(v->{if(ready&&!closed){input.commit(chosen.clone());dismiss();}});
        dialog.setContentView(root);dialog.setOnDismissListener(d->{stop();release.run();});dialog.show();
        task=worker.submit(()->process(source));
    }
    private void stop(){closed=true;if(task!=null)task.cancel(true);}
    void dismiss(){stop();dialog.dismiss();}
    private static RegionMatcher.Frame frame(Bitmap b){
        int w=b.getWidth(),h=b.getHeight();int[] pixels=new int[w*h];b.getPixels(pixels,0,w,0,0,w,h);
        return new RegionMatcher.Frame(w,h,pixels);
    }
    private void process(SelectionPreset source){
        try{
            Bitmap ref=input.preview(-1);
            RegionMatcher.Frame a=frame(ref);publish(-1,ref,source,"参考图");
            for(int i=0;i<chosen.length&&!closed;i++){
                Bitmap target=null;
                try{
                    target=input.preview(i);
                    RegionMatcher.Result result=RegionMatcher.match(a,frame(target),source);
                    publish(i,target,result.preset,reason(result.status));
                }catch(CancellationException e){return;}
                catch(Exception e){publish(i,null,null,"读取失败");}
            }
            owner.runOnUiThread(()->{if(!closed){ready=true;update();}});
        }catch(Exception|OutOfMemoryError error){
            owner.runOnUiThread(()->{if(!closed){note.setText("无法完成预览，请检查原片或减少照片数量。");apply.setText("无法套用");}});
        }
    }
    private String reason(RegionMatcher.Status status){
        switch(status){
            case MATCHED:return "匹配成功";
            case ASPECT:return "宽高比不同";
            case FLAT:return "纹理不足";
            case EDGE:return "接近搜索边界";
            case TOO_SMALL:return "选区过小";
            case AMBIGUOUS:return "多处相似";
            case INCONSISTENT:return "反向核对失败";
            default:return "画面差异较大";
        }
    }
    private void update(){
        if(!ready)return;
        int n=0;for(SelectionPreset p:chosen)if(p!=null)n++;
        apply.setEnabled(n>0);apply.setAlpha(n>0?1f:.55f);apply.setText("套用 "+n+" 张");
        int excluded=chosen.length-n;
        note.setText(n==0?"未选中匹配结果，取消可保留原批次。":
            "勾选项会替换原选区。"+(excluded==0?"可在批量页撤销。":"其余 "+excluded+" 张保留原设置并取消勾选。"));
    }
    private Bitmap overlay(Bitmap b,SelectionPreset preset){
        if(b==null||preset==null)return b;
        Bitmap preview=b.isMutable()?b:b.copy(Bitmap.Config.ARGB_8888,true);
        if(preview!=b)b.recycle();
        if(preset!=null){
            Canvas c=new Canvas(preview);Paint line=new Paint(Paint.ANTI_ALIAS_FLAG);line.setStyle(Paint.Style.STROKE);
            int w=preview.getWidth(),h=preview.getHeight();
            for(Selection box:preset.selections()){
                RectF r=new RectF(box.left*w,box.top*h,box.right*w,box.bottom*h);
                float unit=Math.max(1f,Math.max(w,h)/110f);
                line.setColor(0xb0001610);line.setStrokeWidth(2.2f*unit);c.drawRect(r,line);
                line.setColor(box.protect?0xffffa338:0xff4af0ad);line.setStrokeWidth(1.3f*unit);c.drawRect(r,line);
            }
        }
        return preview;
    }
    private void publish(int i,Bitmap original,SelectionPreset preset,String message){
        Bitmap b=overlay(original,preset);
        owner.runOnUiThread(()->{
            if(closed||owner.isDestroyed()||owner.isFinishing()){if(b!=null)b.recycle();return;}
            boolean reference=i<0;
            LinearLayout row=new LinearLayout(owner);row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(8),dp(7),dp(8),dp(7));fill(row,reference?0xffdeece4:Color.WHITE);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(reference?110:126));lp.topMargin=dp(9);list.addView(row,lp);
            ImageView image=new ImageView(owner);image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            if(b!=null)image.setImageBitmap(b);
            row.addView(image,new LinearLayout.LayoutParams(0,-1,1.35f));
            LinearLayout info=new LinearLayout(owner);info.setOrientation(1);info.setPadding(dp(9),0,0,0);
            row.addView(info,new LinearLayout.LayoutParams(0,-2,1));
            TextView label=text(input.name(i),14,INK);label.setMaxLines(2);label.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            info.addView(label);
            info.addView(text(message,13,preset==null?0xff974815:GREEN));
            if(!reference){
                chosen[i]=preset;
                if(preset!=null){
                    CheckBox box=new CheckBox(owner);box.setText("套用");box.setTextSize(14);box.setTextColor(INK);box.setChecked(true);
                    box.setOnCheckedChangeListener((v,checked)->{chosen[i]=checked?preset:null;update();});
                    info.addView(box,new LinearLayout.LayoutParams(-1,dp(44)));
                }else info.addView(text("跳过",13,0xff846858));
                note.setText("已核对 "+(i+1)+" / "+chosen.length+" 张");
            }
        });
    }
}

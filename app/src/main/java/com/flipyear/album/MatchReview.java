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
        Bitmap preview(int index,int edge)throws IOException;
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
    private final SelectionPreset reference;
    private final ExecutorService worker;
    private SelectionDialog editor;
    private Future<?> decode;
    private boolean ready,loading;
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
        owner=a;input=in;this.worker=worker;reference=source;chosen=new SelectionPreset[count];dialog=new Dialog(a,android.R.style.Theme_Material_Light_NoActionBar);
        LinearLayout root=new LinearLayout(a);root.setOrientation(1);root.setBackgroundColor(0xfff7f6f0);
        root.setPadding(dp(14),dp(10),dp(14),dp(10));
        TextView title=text("连拍选区匹配",22,INK);title.setTypeface(null,Typeface.BOLD);root.addView(title);
        root.addView(text("绿框增强，橙框保护。点目标图可校正。",13,GREEN));
        ScrollView scroll=new ScrollView(a);list=new LinearLayout(a);list.setOrientation(1);scroll.addView(list);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        note=text("正在读取参考图…",13,INK);note.setPadding(0,dp(5),0,dp(6));root.addView(note);
        LinearLayout actions=new LinearLayout(a);root.addView(actions);
        Button cancel=button("取消",false);cancel.setOnClickListener(v->dismiss());
        actions.addView(cancel,new LinearLayout.LayoutParams(0,dp(46),1));
        apply=button("匹配中",true);apply.setEnabled(false);apply.setAlpha(.55f);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(46),2);lp.leftMargin=dp(8);actions.addView(apply,lp);
        apply.setOnClickListener(v->{if(ready&&!closed&&!loading&&editor==null){input.commit(chosen.clone());dismiss();}});
        dialog.setContentView(root);dialog.setOnDismissListener(d->{stop();release.run();});dialog.show();
        task=worker.submit(()->process(source));
    }
    private void stop(){closed=true;if(task!=null)task.cancel(true);if(decode!=null)decode.cancel(true);if(editor!=null)editor.dismiss();}
    void dismiss(){stop();dialog.dismiss();}
    private static RegionMatcher.Frame frame(Bitmap b){
        int w=b.getWidth(),h=b.getHeight();int[] pixels=new int[w*h];b.getPixels(pixels,0,w,0,0,w,h);
        return new RegionMatcher.Frame(w,h,pixels);
    }
    private void process(SelectionPreset source){
        try{
            Bitmap ref=input.preview(-1,256);
            RegionMatcher.Frame a=frame(ref);publish(-1,ref,source,"参考图");
            for(int i=0;i<chosen.length&&!closed;i++){
                Bitmap target=null;
                try{
                    target=input.preview(i,256);
                    RegionMatcher.Result result=RegionMatcher.matchWithRotation(a,frame(target),source);
                    publish(i,target,result.preset,result.preset==null?reason(result.status):summary(result.preset,result.rotationDegrees));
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
        apply.setEnabled(n>0&&!loading);apply.setAlpha(n>0&&!loading?1f:.55f);apply.setText("套用 "+n+" 张");
        int excluded=chosen.length-n;
        note.setText(n==0?"可手动框选，或取消并保留原批次。":
            "勾选项会替换原选区。"+(excluded==0?"可在批量页撤销。":"其余 "+excluded+" 张保留原设置并取消勾选。"));
    }
    private String summary(SelectionPreset preset,int degrees){
        if(degrees==180)return "旋转 180°";
        if(degrees!=0)return (degrees>0?"顺时针 ":"逆时针 ")+Math.abs(degrees)+"°";
        if(preset.size()==0)return "全图";
        Selection[] from=reference.selections(),to=preset.selections();
        int low=999,high=0;
        for(int i=0;i<from.length;i++){
            int scale=Math.round(100f*(to[i].right-to[i].left)/(from[i].right-from[i].left));
            low=Math.min(low,scale);high=Math.max(high,scale);
        }
        if(low==100&&high==100)return "位置匹配";
        return "框宽 "+low+"%"+(low==high?"":" 至 "+high+"%");
    }
    // Keep the bitmap clean so reopening a corrected row never bakes in old outlines.
    private final class Preview extends ImageView {
        SelectionPreset area;
        final Paint stroke=new Paint(Paint.ANTI_ALIAS_FLAG);
        Preview(Bitmap b,SelectionPreset p){
            super(MatchReview.this.owner);area=p;
            setScaleType(ScaleType.FIT_CENTER);setImageBitmap(b);stroke.setStyle(Paint.Style.STROKE);
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);if(area==null||getDrawable()==null)return;
            Rect bounds=getDrawable().getBounds();
            for(Selection box:area.selections()){
                RectF r=new RectF(box.left*bounds.width(),box.top*bounds.height(),box.right*bounds.width(),box.bottom*bounds.height());
                getImageMatrix().mapRect(r);
                stroke.setColor(0xb5001610);stroke.setStrokeWidth(dp(3));c.drawRect(r,stroke);
                stroke.setColor(box.protect?0xffffa338:0xff4af0ad);stroke.setStrokeWidth(dp(2));c.drawRect(r,stroke);
            }
        }
    }
    private void edit(int i,Preview image,CheckBox use,Button adjust,TextView status){
        if(!ready||closed||loading||editor!=null){
            if(!ready)Toast.makeText(owner,"请等待本批匹配完成",Toast.LENGTH_SHORT).show();
            return;
        }
        loading=true;update();adjust.setText("读取中");
        decode=worker.submit(()->{
            try{
                Bitmap large=input.preview(i,1000);
                owner.runOnUiThread(()->{
                    if(closed||owner.isDestroyed()||owner.isFinishing()){large.recycle();return;}
                    loading=false;update();adjust.setText(image.area==null?"手动框选":"校正选区");
                    SelectionPreset initial=image.area==null?reference:image.area;
                    editor=new SelectionDialog(owner,large,initial.selections(),boxes->{
                        if(closed)return;
                        image.area=new SelectionPreset(boxes);image.invalidate();
                        chosen[i]=image.area;use.setEnabled(true);use.setChecked(true);
                        adjust.setText("校正选区");
                        status.setText(boxes.length==0?"已选全图":"已校正 · "+boxes.length+" 框");
                        status.setTextColor(GREEN);update();
                    });
                    editor.onClose(()->{large.recycle();editor=null;});
                });
            }catch(Exception|OutOfMemoryError error){
                owner.runOnUiThread(()->{
                    if(closed)return;
                    loading=false;update();adjust.setText("重新读取");
                    Toast.makeText(owner,"无法读取原片，本次修改未生效",Toast.LENGTH_SHORT).show();
                });
            }
        });
    }
    private void publish(int i,Bitmap b,SelectionPreset preset,String message){
        owner.runOnUiThread(()->{
            if(closed||owner.isDestroyed()||owner.isFinishing()){if(b!=null)b.recycle();return;}
            boolean ref=i<0;
            LinearLayout row=new LinearLayout(owner);row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(7),dp(6),dp(7),dp(6));fill(row,ref?0xffdeece4:Color.WHITE);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(8);list.addView(row,lp);
            Preview image=new Preview(b,preset);
            row.addView(image,new LinearLayout.LayoutParams(0,dp(ref?88:119),1.35f));
            LinearLayout info=new LinearLayout(owner);info.setOrientation(1);info.setPadding(dp(9),0,0,0);
            row.addView(info,new LinearLayout.LayoutParams(0,-2,1));
            TextView label=text(input.name(i),14,INK);label.setSingleLine(true);label.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            info.addView(label);
            TextView status=text(message,13,preset==null?0xff974815:GREEN);info.addView(status);
            if(!ref){
                chosen[i]=preset;
                if(b!=null){
                    CheckBox box=new CheckBox(owner);box.setText("套用");box.setTextSize(14);box.setTextColor(INK);
                    box.setChecked(preset!=null);box.setEnabled(preset!=null);
                    box.setOnCheckedChangeListener((v,checked)->{chosen[i]=checked?image.area:null;update();});
                    info.addView(box,new LinearLayout.LayoutParams(-1,dp(40)));
                    Button adjust=button(preset==null?"手动框选":"校正选区",false);adjust.setTextSize(14);
                    info.addView(adjust,new LinearLayout.LayoutParams(-1,dp(40)));
                    adjust.setOnClickListener(v->edit(i,image,box,adjust,status));
                    image.setContentDescription("校正 "+input.name(i)+" 的选区");
                    image.setOnClickListener(v->adjust.performClick());
                }else info.addView(text("跳过",13,0xff846858));
                note.setText("已核对 "+(i+1)+" / "+chosen.length+" 张");
            }
        });
    }
}

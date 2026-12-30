package com.flipyear.album;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import com.flipyear.upscale.Selection;
import java.util.*;
import java.util.function.Consumer;

/** Draft edits stay private until Apply. Numbered buttons keep nested boxes individually reachable. */
final class SelectionDialog {
    private static final int GREEN=0xff23664e,ORANGE=0xff984815,INK=0xff20372e;
    private final Activity owner;
    private final Dialog dialog;
    private final Box box;
    private final SeekBar feather;
    private final RadioButton protect,inside;
    private final TextView hint;
    private final LinearLayout choices;
    private final HorizontalScrollView strip;
    private final Button plus,remove,undo;
    private final ArrayList<Selection> draft=new ArrayList<>();
    private int active;
    private boolean loading;
    private static final class State {
        final Selection[] items;final int index;
        State(List<Selection> list,int i){items=list.toArray(new Selection[0]);index=i;}
    }
    private final ArrayDeque<State> history=new ArrayDeque<>();
    private int dp(int n){return Math.round(n*owner.getResources().getDisplayMetrics().density);}
    private TextView label(String text,int size){
        TextView v=new TextView(owner);v.setText(text);v.setTextSize(size);v.setTextColor(INK);return v;
    }
    private Button button(LinearLayout row,String title,boolean primary){
        Button b=new Button(owner);b.setText(title);b.setTextSize(14);b.setMinWidth(0);b.setMinimumWidth(0);
        b.setPadding(0,0,0,0);b.setAllCaps(false);b.setElevation(0);b.setStateListAnimator(null);
        style(b,primary?GREEN:0xffe6ebe5,primary?Color.WHITE:INK);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(42),1);lp.setMargins(dp(2),dp(3),dp(2),dp(3));row.addView(b,lp);return b;
    }
    private void style(TextView b,int bg,int fg){
        GradientDrawable shape=new GradientDrawable();shape.setCornerRadius(dp(10));shape.setColor(bg);
        b.setBackground(shape);b.setTextColor(fg);
    }
    SelectionDialog(Activity a,Bitmap bitmap,Selection[] current,Consumer<Selection[]> done){
        owner=a;dialog=new Dialog(a,android.R.style.Theme_Material_Light_NoActionBar);
        Collections.addAll(draft,current);
        if(draft.isEmpty())draft.add(new Selection(.2f,.2f,.8f,.8f,false,12));
        LinearLayout root=new LinearLayout(a){
            @Override protected void onMeasure(int w,int h){
                int width=MeasureSpec.getSize(w),height=MeasureSpec.getSize(h);
                boolean wide=width>height;
                setOrientation(wide?HORIZONTAL:VERTICAL);
                LinearLayout.LayoutParams preview=(LinearLayout.LayoutParams)getChildAt(0).getLayoutParams();
                LinearLayout.LayoutParams panel=(LinearLayout.LayoutParams)getChildAt(1).getLayoutParams();
                preview.width=wide?0:-1;preview.height=wide?-1:0;preview.weight=1;
                panel.width=wide?Math.min(dp(385),width/2):-1;
                panel.height=wide?-1:Math.min(dp(315),Math.round(height*.56f));
                super.onMeasure(w,h);
            }
        };
        root.setPadding(dp(12),dp(8),dp(12),dp(8));root.setBackgroundColor(0xfff7f5ef);
        box=new Box(a,bitmap);root.addView(box,new LinearLayout.LayoutParams(-1,0,1));
        ScrollView scroller=new ScrollView(a);root.addView(scroller,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout panel=new LinearLayout(a);panel.setOrientation(LinearLayout.VERTICAL);panel.setPadding(dp(4),dp(4),dp(4),0);scroller.addView(panel);
        TextView title=label("选择增强范围",19);title.setTypeface(null,Typeface.BOLD);panel.addView(title);
        panel.addView(label("点编号切换，拖动框或四角。重叠时保护优先。",12));
        strip=new HorizontalScrollView(a);strip.setHorizontalScrollBarEnabled(false);choices=new LinearLayout(a);
        strip.addView(choices);panel.addView(strip,new LinearLayout.LayoutParams(-1,dp(44)));
        LinearLayout tools=new LinearLayout(a);panel.addView(tools);
        plus=button(tools,"添加框",false);remove=button(tools,"删除框",false);undo=button(tools,"撤销",false);
        plus.setOnClickListener(v->{
            if(draft.size()>=Selection.LIMIT)return;
            record();int i=draft.size()-1;
            float x=new float[]{.54f,.08f,.57f,.12f,.34f,.04f,.55f}[i];
            float y=new float[]{.28f,.56f,.61f,.09f,.35f,.30f,.06f}[i];
            draft.add(new Selection(x,y,x+.31f,y+.29f,false,12));select(draft.size()-1);
        });
        remove.setOnClickListener(v->{
            if(draft.size()<2)return;
            record();draft.remove(active);select(Math.min(active,draft.size()-1));
        });
        undo.setOnClickListener(v->{
            if(history.isEmpty())return;
            State s=history.removeLast();draft.clear();Collections.addAll(draft,s.items);select(s.index);
        });
        RadioGroup mode=new RadioGroup(a);mode.setOrientation(RadioGroup.HORIZONTAL);
        inside=new RadioButton(a);inside.setText("增强框内");inside.setTextColor(GREEN);inside.setId(View.generateViewId());
        protect=new RadioButton(a);protect.setText("保护框内");protect.setTextColor(ORANGE);protect.setId(View.generateViewId());
        mode.addView(inside,new LinearLayout.LayoutParams(0,dp(42),1));mode.addView(protect,new LinearLayout.LayoutParams(0,dp(42),1));
        panel.addView(mode);
        hint=label("",13);panel.addView(hint);
        feather=new SeekBar(a);feather.setMax(50);feather.setContentDescription("过渡宽度占当前框短边的百分比");
        panel.addView(feather,new LinearLayout.LayoutParams(-1,dp(38)));
        feather.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int value,boolean user){
                if(!loading){box.fade=value;update();}
            }
            public void onStartTrackingTouch(SeekBar s){record();}
            public void onStopTrackingTouch(SeekBar s){commit();}
        });
        mode.setOnCheckedChangeListener((g,id)->{
            if(loading||id<0)return;
            record();box.protect=id==protect.getId();commit();refresh();
        });
        LinearLayout actions=new LinearLayout(a);panel.addView(actions);
        button(actions,"取消",false).setOnClickListener(v->dismiss());
        button(actions,"恢复全图",false).setOnClickListener(v->{dismiss();done.accept(new Selection[0]);});
        button(actions,"应用选区",true).setOnClickListener(v->{commit();dismiss();done.accept(draft.toArray(new Selection[0]));});
        select(0);dialog.setContentView(root);dialog.show();
    }
    private void commit(){
        RectF r=box.region;
        draft.set(active,new Selection(r.left,r.top,r.right,r.bottom,box.protect,box.fade));
    }
    private void record(){
        commit();if(history.size()>=30)history.removeFirst();
        history.addLast(new State(draft,active));undo.setEnabled(true);undo.setAlpha(1f);
    }
    private void select(int index){
        active=index;Selection s=draft.get(index);loading=true;
        box.region.set(s.left,s.top,s.right,s.bottom);box.protect=s.protect;box.fade=s.feather;
        (s.protect?protect:inside).setChecked(true);feather.setProgress(s.feather);loading=false;refresh();
    }
    private void refresh(){
        choices.removeAllViews();
        for(int i=0;i<draft.size();i++){
            final int index=i;boolean guard=draft.get(i).protect;int color=guard?ORANGE:GREEN;
            TextView item=label((i+1)+(guard?" 保护":" 增强"),14);item.setGravity(Gravity.CENTER);
            item.setSelected(i==active);item.setFocusable(true);
            style(item,i==active?color:(guard?0xfff6e4d5:0xffdeece4),i==active?Color.WHITE:color);
            item.setOnClickListener(v->{commit();select(index);});
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(75),dp(36));lp.setMargins(dp(2),dp(4),dp(2),dp(4));
            choices.addView(item,lp);
        }
        strip.post(()->strip.scrollTo(Math.max(0,dp(79)*active-(strip.getWidth()-dp(79))/2),0));
        plus.setEnabled(draft.size()<Selection.LIMIT);remove.setEnabled(draft.size()>1);undo.setEnabled(!history.isEmpty());
        for(Button item:new Button[]{plus,remove,undo})item.setAlpha(item.isEnabled()?1f:.42f);
        update();
    }
    private void update(){
        box.invalidate();hint.setText("暗色保留原图  ·  "+(active+1)+" 号框"+(box.protect?"向外":"向内")+"过渡 "+box.fade+"%");
    }
    void onClose(Runnable action){dialog.setOnDismissListener(d->action.run());}
    void dismiss(){dialog.dismiss();}
    private final class Box extends View{
        private final Bitmap image;
        private final RectF bounds=new RectF(),initial=new RectF();
        final RectF region=new RectF(.2f,.2f,.8f,.8f);
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        private final float density;
        boolean protect;int fade;
        private int drag;private float downX,downY;private boolean recorded;
        Box(Activity a,Bitmap bitmap){
            super(a);image=bitmap;density=getResources().getDisplayMetrics().density;
            setBackgroundColor(0xff19251f);setContentDescription("拖动当前框移动，拖动四角调整，框外拖动重画");
        }
        protected void onSizeChanged(int w,int h,int oldW,int oldH){
            float ratio=Math.min((w-16*density)/image.getWidth(),(h-16*density)/image.getHeight());
            float dx=Math.max(0,ratio)*image.getWidth()/2,dy=Math.max(0,ratio)*image.getHeight()/2;
            bounds.set(w*.5f-dx,h*.5f-dy,w*.5f+dx,h*.5f+dy);
        }
        private RectF rect(int i){
            Selection s=draft.get(i);RectF p=i==active?region:new RectF(s.left,s.top,s.right,s.bottom);
            return new RectF(bounds.left+p.left*bounds.width(),bounds.top+p.top*bounds.height(),
                bounds.left+p.right*bounds.width(),bounds.top+p.bottom*bounds.height());
        }
        private void outline(Canvas c,int i){
            boolean selected=i==active,guard=selected?protect:draft.get(i).protect;
            RectF r=rect(i);int color=guard?0xffffa363:0xff62ecaf;
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth((selected?4:2)*density);paint.setColor(0xa5112321);c.drawRect(r,paint);
            paint.setColor(color);paint.setStrokeWidth((selected?2.5f:1.3f)*density);c.drawRect(r,paint);
            if(selected&&fade>0){
                RectF edge=new RectF(r);float dx=Math.min(r.width(),r.height())*fade/100f*(guard?-1:1);
                edge.inset(dx,dx);paint.setStrokeWidth(density);paint.setColor(0xcaffffff);c.drawRect(edge,paint);
            }
            paint.setStyle(Paint.Style.FILL);
            float cx=Math.min(r.centerX(),r.left+16*density),cy=Math.min(r.centerY(),r.top+16*density);
            paint.setColor(guard?ORANGE:GREEN);c.drawCircle(cx,cy,10*density,paint);
            paint.setColor(Color.WHITE);paint.setTextAlign(Paint.Align.CENTER);paint.setTextSize(12*density);
            c.drawText(String.valueOf(i+1),cx,cy-(paint.ascent()+paint.descent())/2,paint);
            if(selected)for(float x:new float[]{r.left,r.right})for(float y:new float[]{r.top,r.bottom}){
                paint.setColor(Color.WHITE);c.drawCircle(x,y,6*density,paint);
                paint.setColor(guard?ORANGE:GREEN);c.drawCircle(x,y,3.5f*density,paint);
            }
        }
        protected void onDraw(Canvas c){
            super.onDraw(c);if(bounds.isEmpty()||image.isRecycled())return;
            paint.setColor(Color.WHITE);paint.setStyle(Paint.Style.FILL);c.drawBitmap(image,null,bounds,paint);
            Path enhanced=new Path(),locked=new Path(),shade=new Path();
            for(int i=0;i<draft.size();i++){
                boolean guard=i==active?protect:draft.get(i).protect;
                (guard?locked:enhanced).addRect(rect(i),Path.Direction.CW);
            }
            if(enhanced.isEmpty())enhanced.addRect(bounds,Path.Direction.CW);
            enhanced.op(locked,Path.Op.DIFFERENCE);shade.addRect(bounds,Path.Direction.CW);
            shade.op(enhanced,Path.Op.DIFFERENCE);paint.setColor(0x88081816);c.drawPath(shade,paint);
            c.save();c.clipRect(bounds.left-7*density,bounds.top-7*density,bounds.right+7*density,bounds.bottom+7*density);
            for(int i=0;i<draft.size();i++)if(i!=active)outline(c,i);
            outline(c,active);c.restore();
        }
        private float clamp(float x,float min,float max){return Math.max(min,Math.min(max,x));}
        public boolean onTouchEvent(MotionEvent e){
            if(bounds.isEmpty())return false;
            float x=clamp((e.getX()-bounds.left)/bounds.width(),0,1),y=clamp((e.getY()-bounds.top)/bounds.height(),0,1);
            float mw=Math.min(.15f,22*density/bounds.width()),mh=Math.min(.15f,22*density/bounds.height());
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    downX=x;downY=y;initial.set(region);recorded=false;
                    float dx=Math.min(Math.abs(x-region.left),Math.abs(x-region.right))*bounds.width();
                    float dy=Math.min(Math.abs(y-region.top),Math.abs(y-region.bottom))*bounds.height();
                    if(dx<=Math.min(21*density,region.width()*bounds.width()*.38f)&&dy<=Math.min(21*density,region.height()*bounds.height()*.38f))
                        drag=(x<region.centerX()?1:2)|(y<region.centerY()?4:8);
                    else if(region.contains(x,y))drag=16;
                    else if(bounds.contains(e.getX(),e.getY()))drag=32;
                    else return false;
                    return true;
                case MotionEvent.ACTION_CANCEL:region.set(initial);if(recorded){history.removeLast();refresh();}invalidate();return true;
                case MotionEvent.ACTION_MOVE:
                case MotionEvent.ACTION_UP:
                    if(!recorded&&(Math.abs(x-downX)>.0001f||Math.abs(y-downY)>.0001f)){record();recorded=true;}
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
                    invalidate();if(e.getActionMasked()==MotionEvent.ACTION_UP){commit();performClick();}return true;
                default:return true;
            }
        }
        public boolean performClick(){super.performClick();return true;}
    }
}

package com.flipyear.album;

import android.content.Context;
import android.graphics.Color;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import java.util.function.IntConsumer;

/** One value for the single, batch and local-preview screens. */
final class StrengthControl extends LinearLayout {
    private final SeekBar bar;
    private final TextView title;
    StrengthControl(Context c,int initial,IntConsumer changed){
        super(c);
        setOrientation(HORIZONTAL);setGravity(Gravity.CENTER_VERTICAL);
        int px=Math.round(48*c.getResources().getDisplayMetrics().density);
        title=new TextView(c);title.setTextSize(14);title.setTextColor(Color.rgb(36,54,46));
        addView(title,new LayoutParams(Math.round(121*c.getResources().getDisplayMetrics().density),-2));
        bar=new SeekBar(c);bar.setMax(100);bar.setProgress(initial);
        ColorStateList tint=ColorStateList.valueOf(Color.rgb(40,104,80));
        bar.setProgressTintList(tint);bar.setThumbTintList(tint);
        bar.setContentDescription("AI 增强强度，向左保留原片，向右加强处理");
        addView(bar,new LayoutParams(0,px,1));
        label(initial);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            @Override public void onProgressChanged(SeekBar v,int value,boolean fromUser){
                label(value);if(changed!=null)changed.accept(value);
            }
            @Override public void onStartTrackingTouch(SeekBar v){}
            @Override public void onStopTrackingTouch(SeekBar v){}
        });
    }
    private void label(int p){title.setText("AI 强度  "+p+"%");}
    int value(){return bar.getProgress();}
    void value(int p){bar.setProgress(Math.max(0,Math.min(p,100)));}
    void allow(boolean enabled){bar.setEnabled(enabled);setAlpha(enabled?1f:.58f);}
}

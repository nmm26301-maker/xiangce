package com.flipyear.album;

/** Bound automatic whole-photo inference to the edited working image and available heap class. */
final class FullPhotoPolicy {
    static int scale(AutoPlan plan,int w,int h,int memory){
        long pixels=(long)w*h;
        if(plan.document||plan.flat||memory<192||pixels>3_000_000L||w<8||h<8)return 0;
        if(!plan.soft&&!plan.noisy&&plan.focus.length==0&&Math.max(w,h)>=900)return 0;
        int factor=plan.scale(w,h,memory);
        if(factor==2&&pixels*4*4+pixels*12L+48L*1024*1024>memory*1024L*1024L*2/3)factor=1;
        return factor;
    }
    static int strength(boolean noisy,boolean soft,float learnedDetail){
        return Math.max(42,Math.min(92,Math.round((noisy?64:soft?82:74)*Math.max(.8f,Math.min(1.15f,learnedDetail)))));
    }
}

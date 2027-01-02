package com.flipyear.album;

/** Edge-aware base pass for the whole photo, plus soft joins into selected neural patches. */
final class QuickFinish {
    private static int cap(int n){return Math.min(255,Math.max(0,n));}
    static int pixel(int p,int l,int r,int t,int b,boolean noise,boolean soft,boolean dim){
        return pixel(p,l,r,t,b,noise,soft,dim,1f);
    }
    static int pixel(int p,int l,int r,int t,int b,boolean noise,boolean soft,boolean dim,float detailGain){
        int center=AutoPlan.y(p);
        int avg=(AutoPlan.y(l)+AutoPlan.y(r)+AutoPlan.y(t)+AutoPlan.y(b)+2)>>2;
        int dif=center-avg;
        int edge=Math.abs(AutoPlan.y(l)-AutoPlan.y(r))+Math.abs(AutoPlan.y(t)-AutoPlan.y(b));
        float amount=noise&&edge<42?-.43f:soft?.85f:.36f;
        if(center>162&&AutoPlan.spread(p)<36&&!noise)amount+=.47f;
        float detail=amount*detailGain*dif/(1f+dif*dif/155f+edge*edge/5000f);
        if(dim)detail+=.14f*center*(1-center/255f);
        int delta=Math.round(detail);
        return (p&0xff000000)|(cap((p>>16&255)+delta)<<16)|(cap((p>>8&255)+delta)<<8)|cap((p&255)+delta);
    }
    static void blend(int[] patch,int[] base,int x,int y,int w,int h,int width,int height,int fade,boolean pale){
        for(int j=0;j<h;j++)for(int i=0;i<w;i++){
            int k=j*w+i,p=base[k],c=patch[k];
            int dist=Math.min(Math.min(x==0?fade:i,x+w==width?fade:w-1-i),
                              Math.min(y==0?fade:j,y+h==height?fade:h-1-j));
            float t=Math.min(1f,dist/(float)fade);t=t*t*(3-2*t);
            if(pale)t*=.28f+.72f*Math.max(0,Math.min(1,(AutoPlan.y(p)-132)/53f))*
                Math.max(0,Math.min(1,(52-AutoPlan.spread(p))/23f));
            int rgb=p&0xff000000;
            for(int bit=0;bit<=16;bit+=8)rgb|=Math.round((p>>bit&255)*(1-t)+(c>>bit&255)*t)<<bit;
            patch[k]=rgb;
        }
    }
}

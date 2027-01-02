package com.flipyear.album;

import java.util.*;

/** Texture classes are pixel evidence, not object/identity recognition. */
final class TexturePolicy {
    static final int GROUPS=4;
    static float unit(float v){return Math.max(0,Math.min(1,v));}
    static int group(int pixel){
        int y=AutoPlan.y(pixel),c=AutoPlan.spread(pixel);
        if(y>=166&&c<=48)return 1;
        if(y<=92)return 2;
        if(c>=45)return 3;
        return 0;
    }
    static float gain(float[] g,float global,int pixel){
        int y=AutoPlan.y(pixel),c=AutoPlan.spread(pixel);
        float pale=unit((y-142)/40f)*unit((63-c)/30f),dark=unit((111-y)/34f),color=unit((c-23)/55f)*(1-pale)*(1-dark);
        float neutral=Math.max(0,1-pale-dark-color);
        return neutral*g[0]+pale*g[1]+dark*g[2]+color*g[3];
    }
    /** A narrow structure is supported along one axis and contrasted across the other one. */
    static float ridge(int center,int l,int r,int t,int b){
        int horizontal=Math.abs(l-r),vertical=Math.abs(t-b),acrossH=Math.abs(2*center-l-r),acrossV=Math.abs(2*center-t-b);
        float a=acrossH/(1f+(horizontal*horizontal+vertical*vertical*.35f)/125f);
        float q=acrossV/(1f+(vertical*vertical+horizontal*horizontal*.35f)/125f);
        return Math.max(a,q);
    }
    static float evidence(int c,int l,int r,int t,int b,boolean noisy){
        int y=AutoPlan.y(c),lv=AutoPlan.y(l),rv=AutoPlan.y(r),tv=AutoPlan.y(t),bv=AutoPlan.y(b);
        int range=Math.max(y,Math.max(Math.max(lv,rv),Math.max(tv,bv)))-Math.min(y,Math.min(Math.min(lv,rv),Math.min(tv,bv)));
        float narrow=ridge(y,lv,rv,tv,bv);
        float support=unit((range-2)/11f)*unit((narrow-.7f)/5f)*unit((66-range)/42f);
        float pale=unit((y-142)/38f)*unit((57-AutoPlan.spread(c))/30f),dark=unit((120-y)/50f)*unit((y-20)/35f);
        return support*(.42f+.58f*Math.max(pale,dark))*(noisy?.32f:1f);
    }
    /** Score a small core in the already reconstructed first-stage image. */
    static double score(List<int[]> rows,int start,int width,int height,int x,int y,int cw,int ch){
        double sum=0;int n=0;
        for(int j=y;j<y+ch;j+=3){
            if(j<=0||j+1>=height)continue;
            int[] a=rows.get(j-start),t=rows.get(j-start-1),b=rows.get(j-start+1);
            for(int i=x;i<x+cw;i+=3){
                if(i<=0||i+1>=width)continue;
                int p=a[i],v=AutoPlan.y(p),l=AutoPlan.y(a[i-1]),r=AutoPlan.y(a[i+1]),u=AutoPlan.y(t[i]),d=AutoPlan.y(b[i]);
                int delta=Math.abs(l-r)+Math.abs(u-d);
                float thin=ridge(v,l,r,u,d);
                // Suppress isolated hard boundaries; favor detailed strands and shallow fabric ridges.
                if(delta<65&&thin>.75f)sum+=Math.min(8,thin)*(.65+.35*unit((v-135)/60f)*unit((60-AutoPlan.spread(p))/30f));
                n++;
            }
        }
        return sum/Math.max(1,n);
    }
    static boolean[] select(double[] scores,boolean gpu){
        boolean[] out=new boolean[scores.length];Integer[] order=new Integer[scores.length];
        for(int i=0;i<order.length;i++)order[i]=i;
        Arrays.sort(order,(a,b)->Double.compare(scores[b],scores[a]));
        int budget=Math.max(1,(scores.length+(gpu?2:4))/(gpu?3:5));
        for(int i=0;i<Math.min(budget,order.length);i++)if(scores[order[i]]>=.065)out[order[i]]=true;
        return out;
    }
    /** Feather a partly neural output to the same bilinear lattice used by skipped cores. */
    static int seam(int x,int y,int w,int h,int gx,int gy,int fullW,int fullH,int feather){
        int dx=Math.min(gx==0?feather:x,gx+w==fullW?feather:w-1-x);
        int dy=Math.min(gy==0?feather:y,gy+h==fullH?feather:h-1-y);
        int t=Math.min(feather,Math.min(dx,dy))*256/feather;
        return (t*t*(768-2*t)+32768)>>>16;
    }
}

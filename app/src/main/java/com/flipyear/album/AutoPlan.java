package com.flipyear.album;

import java.util.*;

/** Sample at native pitch, so a resize cannot hide narrow strokes or make noise into edges. */
final class AutoPlan {
    static final int NORMAL=0,DARK=1,VERY_DARK=2,BRIGHT=3;
    final int light,columns,tile;
    final boolean gray,document,soft,noisy,flat;
    final int[] focus;
    final float energy,contrast,mean;
    static int y(int c){return ((c>>16&255)*54+(c>>8&255)*183+(c&255)*19+128)>>8;}
    static int spread(int c){
        int r=c>>16&255,g=c>>8&255,b=c&255;
        return Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b));
    }
    AutoPlan(int[] src,int w,int h,int size,int maxTiles){
        tile=size;columns=(w+tile-1)/tile;
        int[] scores=new int[columns*((h+tile-1)/tile)];
        int[] counts=new int[scores.length];
        int step=Math.max(1,Math.max(w,h)/450);
        int n=0,neutral=0,white=0,black=0,empty=0,noise=0,hard=0,lit=0;
        double sum=0,sq=0,curvature=0,edge=0;
        for(int j=2;j<h-2;j+=step)for(int i=2;i<w-2;i+=step){
            int k=j*w+i,p=src[k];
            if((p>>>24)<220)continue;
            int v=y(p),chroma=spread(p);
            n++;sum+=v;sq+=v*v;
            if(chroma<=6)neutral++;
            if(v>=245)white++;
            if(v<=22)black++;
            if(v>150)lit++;
            int l=y(src[k-1]),r=y(src[k+1]),t=y(src[k-w]),b=y(src[k+w]);
            int dx=Math.abs(l-r),dy=Math.abs(t-b);
            int ax=Math.abs(2*v-l-r),ay=Math.abs(2*v-t-b);
            int g=dx+dy,a=ax+ay;
            if(g+a<4)empty++;
            if(g>140)hard++;
            if(g<14&&a>26&&a<110)noise++;
            edge+=Math.min(115,g);
            curvature+=Math.min(90,a);
            int cell=(j/tile)*columns+i/tile;counts[cell]++;
            if(v>167&&v<249&&chroma<34&&a>=4&&a<55&&g<60){
                int across=Math.abs(y(src[k-2])-y(src[k+2]))+Math.abs(y(src[k-2*w])-y(src[k+2*w]));
                if(across>5&&across<76)scores[cell]+=1+(Math.max(ax,ay)>=7&&Math.min(dx,dy)<8?2:0);
            }
        }
        int total=Math.max(n,1);
        mean=(float)(sum/total);contrast=(float)Math.sqrt(Math.max(0,sq/total-mean*mean));
        energy=(float)(curvature/Math.max(1,edge));
        flat=n<36||contrast<4;
        gray=neutral>.988*n;
        document=!flat&&((empty>.62*n&&hard>.006*n)||(white>.54*n&&black>.022*n)
            ||(empty>.43*n&&hard>.027*n&&gray));
        noisy=!flat&&noise>.065*n&&energy>1.1;
        soft=!flat&&!noisy&&!document&&energy<.56&&edge/total>1.7;
        light=flat||document?NORMAL:mean<53&&lit<.12*n?VERY_DARK:
            mean<91&&lit<.27*n?DARK:mean>194&&white>.08*n?BRIGHT:NORMAL;
        ArrayList<Integer> ranking=new ArrayList<>();
        if(!flat&&!noisy&&!document){
            for(int i=0;i<scores.length;i++){
                if(counts[i]<32)continue;
                scores[i]=Math.round(1000f*scores[i]/Math.max(counts[i],(tile/step)*(tile/step)/2));
                if(scores[i]>=260)ranking.add(i);
            }
            ranking.sort((a,b)->Integer.compare(scores[b],scores[a]));
        }
        focus=new int[Math.min(maxTiles,ranking.size())];
        for(int i=0;i<focus.length;i++)focus[i]=ranking.get(i);
    }
    boolean color(boolean installed){return installed&&gray&&!flat&&!document&&contrast>=22;}
    boolean faces(boolean have,int mem){return have&&!flat&&!document&&mem>=192;}
    boolean deblur(boolean have,boolean face,int w,int h,int mem){
        return have&&mem>=256&&soft&&!face&&focus.length==0&&Math.max(w,h)<=604&&light==NORMAL;
    }
    int scale(int w,int h,int mem){
        return !document&&!flat&&mem>=192&&Math.max(w,h)<=1600&&(long)w*h<=1_800_000L
            &&(focus.length>0||soft||Math.max(w,h)<750)?2:1;
    }
    String description(){
        if(flat)return "低纹理 · 保留原图";
        if(document)return "文字或线稿 · 保护边缘";
        String s=light==VERY_DARK?"极暗":light==DARK?"偏暗":light==BRIGHT?"偏亮":"自然光";
        return s+(gray?" · 黑白":"")+(noisy?" · 噪点":soft?" · 偏软":"")+(focus.length==0?"":" · 浅色细纹");
    }
}

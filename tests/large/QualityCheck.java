package com.flipyear.album;

import java.util.*;
public final class QualityCheck{
    static int gray(int x){return 0xff000000|x*65793;}
    static void req(boolean b,String msg){if(!b)throw new AssertionError(msg);}
    static double error(int[] a,int[] b,int w,int h,int left,int right){
        long sum=0;int n=0;for(int y=0;y<h;y++)for(int x=left;x<right;x++){int k=y*w+x;sum+=Math.abs(AutoPlan.y(a[k])-AutoPlan.y(b[k]));n++;}return sum/(double)n;
    }
    static int[] resize(int[] src,int w,int h,int s){
        int[] out=new int[w*h*s*s];LargePng.Axis ax=new LargePng.Axis(w,w*s),ay=new LargePng.Axis(h,h*s);
        for(int y=0;y<h*s;y++)for(int x=0;x<w*s;x++){
            int a=ay.left[y]*w,b=ay.right[y]*w,l=ax.left[x],r=ax.right[x];
            out[y*w*s+x]=LargePng.mix(LargePng.mix(src[a+l],src[a+r],ax.frac[x]),LargePng.mix(src[b+l],src[b+r],ax.frac[x]),ay.frac[y]);
        }return out;
    }
    static PhotoQuality.Report run(int[] src,int w,int h,int s,int[] result)throws Exception{
        return PhotoQuality.run(src,w,h,s,(y,row)->System.arraycopy(result,y*w*s,row,0,row.length),(y,row)->System.arraycopy(row,0,result,y*w*s,row.length),false,null,x->{},()->{});
    }
    public static void main(String[] args)throws Exception{
        final int w=320,h=160,s=2,ow=w*s,oh=h*s;
        int[] original=new int[w*h];
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            int v=x<w/2?202+(int)(9*Math.sin(x*1.1)+4*Math.sin(y*.81)):130;original[y*w+x]=gray(v);
        }
        int[] expected=resize(original,w,h,s),candidate=expected.clone();
        for(int y=0;y<oh;y++)for(int x=0;x<ow;x++){
            if(x>=ow/2)candidate[y*ow+x]=gray(169+((x+y)%2==0?20:-20));
            else if(x<ow/2-8){int p=AutoPlan.y(candidate[y*ow+x]);candidate[y*ow+x]=gray(p+(int)Math.signum(p-202)*2);}
        }
        double before=error(expected,candidate,ow,oh,ow/2+80,ow);
        PhotoQuality.Report report=run(original,w,h,s,candidate);
        double after=error(expected,candidate,ow,oh,ow/2+80,ow);
        req(after<before*.65,"artifact not constrained "+after+" vs "+before);
        req(report.protectedRegions>0&&report.textureRegions>0,"region evidence "+report.label());
        req(error(expected,candidate,ow,oh,0,ow/2-20)<6,"healthy texture overchanged");
        int[] flat=new int[90*70];Arrays.fill(flat,gray(160));int[] pure=resize(flat,90,70,2);int[] copy=pure.clone();run(flat,90,70,2,pure);req(Arrays.equals(copy,pure),"flat identity");
        int[] same=flat.clone();run(flat,90,70,1,same);req(Arrays.equals(same,flat),"1x identity");
        double[] scores={.3,10,.01,3,0,7,1,2,0};boolean[] gpu=TexturePolicy.select(scores,true),cpu=TexturePolicy.select(scores,false);
        int g=0,c=0;for(boolean v:gpu)if(v)g++;for(boolean v:cpu)if(v)c++;
        req(g==3&&c==2&&gpu[1]&&gpu[5]&&cpu[1]&&cpu[5]&&!gpu[2],"budget or ranking");
        boolean[] empty=TexturePolicy.select(new double[10],true);for(boolean b:empty)req(!b,"flat tile selected");
        ArrayList<int[]> texture=new ArrayList<>();for(int y=0;y<h;y++)texture.add(Arrays.copyOfRange(original,y*w,(y+1)*w));
        req(TexturePolicy.score(texture,0,w,h,0,10,80,80)>.065,"pale fine texture detected");
        req(TexturePolicy.score(texture,0,w,h,200,10,80,80)==0,"flat score");
        req(TexturePolicy.seam(0,10,40,50,10,0,100,100,8)==0&&TexturePolicy.seam(20,25,40,50,10,10,100,100,8)==256,"seam boundaries");
        try{PhotoQuality.run(original,w,h,s,(y,row)->{},(y,row)->{},false,null,x->{},()->{throw new InterruptedException();});throw new AssertionError("cancellation");}catch(InterruptedException ok){}
        System.out.printf("PASS quality artifact luminance error %.2f -> %.2f; %s; smart tiles GPU %d CPU %d, flat skip, seam and cancel%n",before,after,report.label(),g,c);
    }
}

package com.flipyear.upscale;

/** Combine neural detail with measured directional texture and original colour. */
final class AiRetouch {
    static final int MARGIN=4;
    static final int PAD=4+34+MARGIN;
    private AiRetouch(){}
    private static float unit(float f){return Math.min(1,Math.max(0,f));}
    private static int clip(float v){return Math.max(0,Math.min(255,Math.round(v)));}
    private static float y(int p){return (54*(p>>16&255)+183*(p>>8&255)+19*(p&255))*(1f/256f);}
    private static final class Means {
        final int w,h,d;
        final int[] sums;
        Means(int[] rgb,int w,int h){
            this.w=w;this.h=h;d=w+1;sums=new int[d*(h+1)];
            for(int j=0;j<h;j++){
                int row=0;
                for(int x=0;x<w;x++){
                    row+=Math.round(y(rgb[j*w+x])*8);
                    sums[(j+1)*d+x+1]=row+sums[j*d+x+1];
                }
            }
        }
        float smooth(float fx,float fy,int radius){
            float xx=Math.max(0,Math.min(w-1,fx)),yy=Math.max(0,Math.min(h-1,fy));
            int x=(int)xx,j=(int)yy,r=Math.min(w-1,x+1),b=Math.min(h-1,j+1);
            float u=xx-x,v=yy-j;
            return (1-v)*((1-u)*at(x,j,radius)+u*at(r,j,radius))+v*((1-u)*at(x,b,radius)+u*at(r,b,radius));
        }
        float at(int x,int j,int radius){
            int l=Math.max(0,x-radius),r=Math.min(w,x+radius+1);
            int t=Math.max(0,j-radius),b=Math.min(h,j+radius+1);
            return (sums[b*d+r]-sums[b*d+l]-sums[t*d+r]+sums[t*d+l])/(8f*(r-l)*(b-t));
        }
    }
    // Directional high frequencies often disappear in denoised dark hair. Keep only
    // variations supported by a local gradient direction, avoiding isolated noise.
    private static float[] strands(int[] src,int w,int h,AutoRetouch plan){
        float[] detail=new float[w*h];
        float damp=1-.8f*unit(plan.denoise/36f);
        for(int j=2;j<h-2;j++)for(int x=2;x<w-2;x++){
            int k=j*w+x;
            float v=y(src[k]);
            if(v>=120)continue;
            float xx=0,xy=0,yy=0,sum=0,lo=v,hi=v;
            for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++){
                int i=k+dy*w+dx;
                float a=y(src[i+1])-y(src[i-1]),b=y(src[i+w])-y(src[i-w]);
                xx+=a*a;yy+=b*b;xy+=a*b;
                float val=y(src[i]);sum+=val;lo=Math.min(lo,val);hi=Math.max(hi,val);
            }
            float orientation=(float)Math.sqrt((xx-yy)*(xx-yy)+4*xy*xy)/(xx+yy+24);
            float weight=damp*orientation*unit((120-v)/50)*unit((27-hi+lo)/16);
            float d=v-sum/9f;
            detail[k]=weight*d*3.7f/(1+Math.abs(d)/4);
        }
        return detail;
    }
    private static float sample(float[] v,int w,int h,float fx,float fy){
        fx=Math.max(0,Math.min(w-1,fx));fy=Math.max(0,Math.min(h-1,fy));
        int x=(int)fx,j=(int)fy,r=Math.min(w-1,x+1),b=Math.min(h-1,j+1);
        float u=fx-x,t=fy-j;
        return (1-t)*((1-u)*v[j*w+x]+u*v[j*w+r])+t*((1-u)*v[b*w+x]+u*v[b*w+r]);
    }
    static int[] fuse(int[] src,int w,int h,int left,int top,int cw,int ch,int s,AutoRetouch plan,
                      int[] neural,int x0,int y0,int pw,int ph){
        int ow=cw*s,oh=ch*s,stride=pw*s;
        int[] out=new int[ow*oh];
        Means ai=new Means(neural,stride,ph*s),raw=new Means(src,w,h);
        float[] strands=strands(src,w,h,plan);
        float cast=unit((plan.blueGain-1)/.064f);
        for(int j=0,i=0;j<oh;j++)for(int x=0;x<ow;x++,i++){
            int p=DetailBlend.sample(src,w,h,left,top,x,j,s);
            out[i]=p;
            if((p>>>24)!=255)continue;
            int ix=left+x/s,iy=top+j/s;
            if((src[iy*w+Math.max(0,ix-1)]&src[iy*w+Math.min(w-1,ix+1)]&
                src[Math.max(0,iy-1)*w+ix]&src[Math.min(h-1,iy+1)*w+ix])>>>24!=255)continue;
            int px=x+(left-x0)*s,py=j+(top-y0)*s;
            int n=neural[py*stride+px];
            int tmp=p;
            float fx=left+(x+.5f)/s-.5f,fy=top+(j+.5f)/s-.5f;
            float lum=y(p),estimated=y(n),signal=lum,base=raw.smooth(fx,fy,4);
            float dark=unit((110-base)/68)*unit((112-lum)/61);
            float aiMean=ai.at(px,py,4*s);
            float fine=estimated-ai.at(px,py,s);
            float change=estimated-signal;
            // Discard low-frequency shifts. The neural signal supplies edges, never global exposure.
            float residual=change-.72f*(aiMean-base);
            float edgeProtect=unit((Math.abs(lum-base)-14)/40);
            float gain=(.90f-.34f*edgeProtect)*(1-.08f*dark);
            float limit=47-16*dark;
            float detail=residual*gain/(1+Math.abs(residual)/limit);
            float texture=fine*(.28f+.44f*dark)/(1+Math.abs(fine)/11);
            float body=lum-base;
            float shape=body*(.28f+dark*.69f)/(1+Math.abs(body)/10);
            float r=p>>16&255,g=p>>8&255,b=p&255;
            float warm=unit((r-b-2)/32)*unit((g-b+6)/19)*unit((r-g+5)/18);
            float balance=cast*warm*unit((128-r+b)/41)*(.68f+.32f*unit((g-89)/86));
            float mid=unit((lum-31)/79)*unit((242-lum)/61);
            float lift=mid*(plan.exposure+plan.contrast*(lum-112)/80+1.2f*warm);
            float curve=unit((lum-22)/36)*unit((153-lum)/53)*(1-unit((r-g-32)/32));
            float shadow=unit((66-lum)/29)*unit(lum/15);
            float delta=detail+texture+shape+sample(strands,w,h,fx,fy)+lift-2.9f*curve+1.15f*shadow;
            float chroma=.28f*(1-dark);
            float dr=((n>>16&255)-(tmp>>16&255)-change)*chroma;
            float dg=((n>>8&255)-(tmp>>8&255)-change)*chroma;
            float db=((n&255)-(tmp&255)-change)*chroma;
            float cool=cast*unit((g-b-2)/12)*unit((255-r)/30)*unit((r-b)/18);
            out[i]=0xff000000|(clip(r+delta+dr-balance*2.9f*unit((r-185)/43))<<16)
                |(clip(g+delta+dg+balance*3.1f)<<8)|clip(b+delta+db+balance*9.1f+cool*2.4f);
        }
        return out;
    }
}

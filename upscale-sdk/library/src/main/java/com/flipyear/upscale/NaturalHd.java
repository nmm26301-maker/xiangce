package com.flipyear.upscale;

/** Colour-preserving, non-generative enlargement. Work only on measured luminance.
 * The four-tap monotone interpolator cannot invent a peak between two samples.
 * Source pixels have a two-pixel local neighbourhood, then interpolation uses two more.
 */
final class NaturalHd {
    static final int PAD=4;
    private NaturalHd(){}
    private static float unit(float f){return Math.max(0f,Math.min(1f,f));}
    private static int clip(int x,int n){return Math.max(0,Math.min(n-1,x));}
    private static float slope(float a,float b){
        return a*b<=0?0:2*a*b/(a+b);
    }
    private static float interpolate(float a,float b,float c,float d,float t){
        float e=c-b;
        return b+t*(e+(1-t)*((1-t)*(slope(b-a,e)-e)+t*(e-slope(e,d-c))));
    }
    private static float[] tone(int[] src,int w,int h,AutoRetouch plan){
        float[] y=new float[src.length],out=new float[src.length];
        for(int i=0;i<src.length;i++){
            int p=src[i]; y[i]=(54*(p>>>16&255)+183*(p>>>8&255)+19*(p&255))/256f;
        }
        for(int row=0;row<h;row++)for(int x=0;x<w;x++){
            int i=row*w+x,p=src[i];float center=y[i];
            out[i]=center;
            if((p>>>24)!=255)continue;
            float sum=0,near=0,lo=center,hi=center;
            boolean opaque=true;
            for(int j=-2;j<=2;j++){
                int base=w*clip(row+j,h);
                for(int k=-2;k<=2;k++){
                    int ix=base+clip(x+k,w);
                    if((src[ix]>>>24)!=255)opaque=false;
                    float v=y[ix];sum+=v;
                    if(j>=-1&&j<=1&&k>=-1&&k<=1){
                        near+=v;lo=Math.min(lo,v);hi=Math.max(hi,v);
                    }
                }
            }
            if(!opaque)continue;
            float r=p>>>16&255,g=p>>>8&255,b=p&255;
            float warm=unit((r-b-5)/29)*unit((r-g+3)/21)*unit((g-b+13)/27);
            float range=hi-lo;
            float gate=unit((range-3)/15)*(1-.65f*unit((range-55)/90));
            float fine=center-near/9f, broad=center-sum/25f;
            float signal=fine*.44f+broad*.24f;
            float detail=(7*signal/(7+Math.abs(signal)))*gate*(1-.49f*warm);
            detail=Math.max(lo-center,Math.min(hi-center,detail));
            float mid=unit((center-20)/83)*unit((237-center)/80);
            float balance=plan.exposure+plan.contrast*(center-112)/100f;
            float lift=mid*balance*(1-.56f*warm);
            out[i]=center+detail+lift;
        }
        return out;
    }
    static int[] render(int[] src,int w,int h,int left,int top,int cw,int ch,int s,AutoRetouch plan){
        int ow=cw*s,oh=ch*s;
        int[] output=new int[ow*oh];
        float[] y=tone(src,w,h,plan);
        float[] across=new float[ow*h];
        for(int j=0;j<h;j++)for(int x=0;x<ow;x++){
            float u=left+(x+.5f)/s-.5f;
            int k=(int)Math.floor(u),i=j*w;
            across[j*ow+x]=interpolate(y[i+clip(k-1,w)],y[i+clip(k,w)],y[i+clip(k+1,w)],y[i+clip(k+2,w)],u-k);
        }
        for(int j=0;j<oh;j++){
            float v=top+(j+.5f)/s-.5f;
            int k=(int)Math.floor(v);
            int a=clip(k-1,h)*ow,b=clip(k,h)*ow,c=clip(k+1,h)*ow,d=clip(k+2,h)*ow;
            for(int x=0;x<ow;x++){
                int idx=j*ow+x;
                int p=DetailBlend.sample(src,w,h,left,top,x,j,s);
                output[idx]=p;
                if((p>>>24)!=255)continue;
                int ix=left+x/s,iy=top+j/s;
                if((src[iy*w+Math.max(0,ix-1)]&src[iy*w+Math.min(w-1,ix+1)]&
                    src[Math.max(0,iy-1)*w+ix]&src[Math.min(h-1,iy+1)*w+ix])>>>24!=255)continue;
                float value=interpolate(across[a+x],across[b+x],across[c+x],across[d+x],v-k);
                int r=p>>>16&255,g=p>>>8&255,blue=p&255;
                float adjust=value-(54*r+183*g+19*blue)/256f;
                int limit=s==1?8:14;
                int shift=Math.max(-Math.min(limit,Math.min(r,Math.min(g,blue))),
                    Math.min(Math.min(limit,255-Math.max(r,Math.max(g,blue))),Math.round(adjust)));
                output[idx]=0xff000000|((r+shift)<<16)|((g+shift)<<8)|(blue+shift);
            }
        }
        return output;
    }
}

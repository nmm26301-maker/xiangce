package com.flipyear.album;

/** Pure colour math. Model outputs are used as a low-resolution tone field, not enlarged pixels. */
final class PhotoToneMath {
    private PhotoToneMath(){}
    private static final float[] LINEAR=new float[256];
    private static final int LUT_N=16384;
    private static final float[] SRGB=new float[LUT_N+1];
    static {
        for(int i=0;i<256;i++){float v=i/255f;LINEAR[i]=v<=.04045f?v/12.92f:(float)Math.pow((v+.055f)/1.055f,2.4);}
        for(int i=0;i<=LUT_N;i++){float v=i/(float)LUT_N;SRGB[i]=v<=.0031308f?12.92f*v:(float)(1.055*Math.pow(v,1/2.4)-.055);}
    }
    static float clamp(float v,float l,float h){return Math.max(l,Math.min(v,h));}
    static float unit(float v){return clamp(v,0,1);}
    static float y(float r,float g,float b){return .2126f*r+.7152f*g+.0722f*b;}
    static int pack(int alpha,float r,float g,float b){return (alpha&0xff000000)|(Math.round(unit(r)*255)<<16)|(Math.round(unit(g)*255)<<8)|Math.round(unit(b)*255);}
    /** Apply the actual predicted light field to original fine details, with a bounded chroma update. */
    static int tone(int argb,float[] p,float[] q,float amount,boolean preserveColor){
        if(amount<=0)return argb;
        float r=((argb>>16)&255)/255f,g=((argb>>8)&255)/255f,b=(argb&255)/255f;
        float old=y(r,g,b),base=y(p[0],p[1],p[2]),target=y(unit(q[0]),unit(q[1]),unit(q[2]));
        float gain=(float)Math.sqrt(clamp((target+.06f)/(base+.06f),.36f,2.56f));
        float detail=clamp(target+(old-base)*gain,0,1);
        float afterY=old+(detail-old)*amount;
        // Keep luminance detail and limit model-driven hue shifts when requested.
        float colorMix=preserveColor?.25f:1;
        float chromaGain=clamp(gain,.75f,preserveColor?1.6f:1.8f);
        float cr=(r-old)*chromaGain*(1-colorMix)+((unit(q[0])-target)+(r-old-(p[0]-base))*gain)*colorMix;
        float cg=(g-old)*chromaGain*(1-colorMix)+((unit(q[1])-target)+(g-old-(p[1]-base))*gain)*colorMix;
        float cb=(b-old)*chromaGain*(1-colorMix)+((unit(q[2])-target)+(b-old-(p[2]-base))*gain)*colorMix;
        cr=(r-old)+(cr-(r-old))*amount;cg=(g-old)+(cg-(g-old))*amount;cb=(b-old)+(cb-(b-old))*amount;
        // Compress saturation symmetrically around luminance rather than clip individual channels.
        float scale=1;
        float max=Math.max(cr,Math.max(cg,cb)),min=Math.min(cr,Math.min(cg,cb));
        if(max>0)scale=Math.min(scale,(1-afterY)/max);
        if(min<0)scale=Math.min(scale,afterY/-min);
        scale=clamp(scale,0,1);
        return pack(argb,afterY+cr*scale,afterY+cg*scale,afterY+cb*scale);
    }
    private static final float DELTA=6f/29f;
    private static float f(float t){return t>DELTA*DELTA*DELTA?(float)Math.cbrt(t):t/(3*DELTA*DELTA)+4f/29f;}
    private static float fi(float t){return t>DELTA?t*t*t:3*DELTA*DELTA*(t-4f/29f);}
    private static float gamma(float q){float x=unit(q)*LUT_N;int j=(int)x;return j>=LUT_N?1:SRGB[j]+(SRGB[j+1]-SRGB[j])*(x-j);}
    static void lab(int pixel,float[] out){
        float r=LINEAR[(pixel>>16)&255],g=LINEAR[(pixel>>8)&255],b=LINEAR[pixel&255];
        float x=f((.4124564f*r+.3575761f*g+.1804375f*b)/.95047f);
        float y=f(.2126729f*r+.7151522f*g+.0721750f*b);
        float z=f((.0193339f*r+.1191920f*g+.9503041f*b)/1.08883f);
        out[0]=116*y-16;out[1]=500*(x-y);out[2]=200*(y-z);
    }
    static float grayFromLightness(float l){return gamma(fi((l+16)/116));}
    private static void labLinear(float l,float a,float b,float[] rgb){
        float fy=(l+16)/116,fx=fy+a/500,fz=fy-b/200;
        float x=.95047f*fi(fx),y=fi(fy),z=1.08883f*fi(fz);
        rgb[0]=3.2404542f*x-1.5371385f*y-.4985314f*z;
        rgb[1]=-.9692660f*x+1.8760108f*y+.0415560f*z;
        rgb[2]=.0556434f*x-.2040259f*y+1.0572252f*z;
    }
    private static boolean inGamut(float[] c){return c[0]>=-.00001f&&c[1]>=-.00001f&&c[2]>=-.00001f&&c[0]<=1.00001f&&c[1]<=1.00001f&&c[2]<=1.00001f;}
    static int color(int argb,float[] current,float a,float b,float strength,float[] scratch){
        if(strength<=0)return argb;
        lab(argb,current);
        float ca=current[1]+strength*(clamp(a,-128,127)-current[1]),cb=current[2]+strength*(clamp(b,-128,127)-current[2]);
        labLinear(current[0],ca,cb,scratch);
        if(!inGamut(scratch)){
            float lo=0,hi=1;for(int i=0;i<7;i++){float v=(lo+hi)/2;labLinear(current[0],ca*v,cb*v,scratch);if(inGamut(scratch))lo=v;else hi=v;}
            labLinear(current[0],ca*lo,cb*lo,scratch);
        }
        return pack(argb,gamma(scratch[0]),gamma(scratch[1]),gamma(scratch[2]));
    }
    static float sample(float[] values,int offset,int w,int h,float x,float y){
        x=clamp(x,0,w-1);y=clamp(y,0,h-1);int x0=(int)x,y0=(int)y,x1=Math.min(w-1,x0+1),y1=Math.min(h-1,y0+1);
        float tx=x-x0,ty=y-y0;float a=values[offset+y0*w+x0]*(1-tx)+values[offset+y0*w+x1]*tx;
        float b=values[offset+y1*w+x0]*(1-tx)+values[offset+y1*w+x1]*tx;
        return a*(1-ty)+b*ty;
    }
}

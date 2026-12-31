package com.flipyear.upscale;

/** Non-generative enlargement with directional luminance detail and a limited warm-cast adjustment.
 * The four-tap monotone interpolator cannot invent a peak between two samples.
 * Source pixels have a five-pixel local neighbourhood, then interpolation uses two more.
 */
final class NaturalHd {
    static final int PAD=7;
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
        int stride=w+1;
        long[] sums=new long[stride*(h+1)];
        for(int row=0;row<h;row++){
            long line=0;
            for(int x=0;x<w;x++){
                int i=row*w+x,p=src[i];
                int lum=54*(p>>>16&255)+183*(p>>>8&255)+19*(p&255);
                y[i]=lum/256f;
                line+=lum;
                sums[(row+1)*stride+x+1]=line+sums[row*stride+x+1];
            }
        }
        for(int row=0;row<h;row++)for(int x=0;x<w;x++){
            int i=row*w+x,p=src[i];float center=y[i];
            out[i]=center;
            if((p>>>24)!=255)continue;
            float sum=0,near=0,lo=center,hi=center,lo5=center,hi5=center,xx=0,xy=0,yy=0;
            boolean opaque=true;
            for(int j=-2;j<=2;j++){
                int base=w*clip(row+j,h);
                for(int k=-2;k<=2;k++){
                    int ix=base+clip(x+k,w);
                    if((src[ix]>>>24)!=255)opaque=false;
                    float v=y[ix];sum+=v;lo5=Math.min(lo5,v);hi5=Math.max(hi5,v);
                    if(j>=-1&&j<=1&&k>=-1&&k<=1){
                        near+=v;lo=Math.min(lo,v);hi=Math.max(hi,v);
                        int col=clip(x+k,w);
                        float gx=y[base+clip(col+1,w)]-y[base+clip(col-1,w)];
                        float gy=y[w*clip(row+j+1,h)+col]-y[w*clip(row+j-1,h)+col];
                        xx+=gx*gx;xy+=gx*gy;yy+=gy*gy;
                    }
                }
            }
            if(!opaque)continue;
            int ll=Math.max(x-5,0),rr=Math.min(w,x+6),tt=Math.max(row-5,0),bb=Math.min(h,row+6);
            float mean=(sums[bb*stride+rr]+sums[tt*stride+ll]-sums[bb*stride+ll]-sums[tt*stride+rr])/(256f*(rr-ll)*(bb-tt));
            // Gradients aligned along a strand get more weight than isolated noise.
            float coherence=(float)Math.sqrt((xx-yy)*(xx-yy)+4*xy*xy)/(xx+yy+30);
            float r=p>>>16&255,g=p>>>8&255,b=p&255;
            float warm=unit((r-b-5)/29)*unit((r-g+3)/21)*unit((g-b+13)/27);
            float range=hi-lo;
            float dark=unit((115-center)/63);
            float gate=unit((range-.45f)/4)*(.12f+.88f*coherence)*(1-.90f*unit((range-12)/38));
            float quiet=unit((mean-18)/11)*unit((100-mean)/40);
            float thin=unit((mean-102)/34)*unit((194-mean)/34)*unit((r-b-6)/27)*unit((88-r+b)/30);
            float protect=unit((32-range)/16);
            float edgeLift=quiet*dark*protect+thin*warm*protect;
            gate*=1-.72f*unit((hi5-lo5-31)/44);
            // Smooth isolated deviations along the dominant tangent, never across a strong edge.
            float tx=-2*xy,ty=xx-yy+(float)Math.sqrt((xx-yy)*(xx-yy)+4*xy*xy);
            float norm=Math.max(Math.abs(tx),Math.abs(ty));
            if(norm<.01f){tx=1;ty=0;}else{tx/=norm;ty/=norm;}
            int dx=tx<0?-1:1,dy=ty<0?-1:1;
            float u=Math.abs(tx),v=Math.abs(ty);
            float along=0;
            for(int side=-1;side<=1;side+=2){
                int col=clip(x+side*dx,w),r2=clip(row+side*dy,h);
                along+=((1-u)*center+u*y[row*w+col])*(1-v)+((1-u)*y[r2*w+x]+u*y[r2*w+col])*v;
            }
            float smooth=(along*.5f-center)*coherence;
            smooth*=.55f*unit(1-Math.abs(smooth)/11);
            float fine=center-near/9f,broad=center-sum/25f;
            float signal=fine*1.22f+broad*.78f+(center-mean)*.38f;
            float weight=(.20f+dark*1.12f+.18f*warm+edgeLift*2.1f)*(1-plan.denoise*.011f);
            weight*=1-.65f*unit((r-g-50)/20);
            float edge=(signal+smooth*1.35f)*weight*gate;
            float detail=14*edge/(14+Math.abs(edge))+smooth;
            float room=1+unit(range/12)*5;
            detail=Math.max(lo-center-room,Math.min(hi-center+room,detail));
            float mid=unit((center-20)/83)*unit((237-center)/80);
            float balance=plan.exposure+plan.contrast*(center-112)/100f;
            float lift=mid*balance*(.36f+.54f*warm)+plan.shadows*unit(center/9)*unit((29-center)/15);
            lift-=unit((center-25)/25)*unit((144-center)/59)*(2.8f-2.4f*unit((r-g-37)/27));
            lift+=warm*unit((r-g-55)/20)*2;
            out[i]=center+detail+lift;
        }
        return out;
    }
    static int[] render(int[] src,int w,int h,int left,int top,int cw,int ch,int s,AutoRetouch plan){
        int ow=cw*s,oh=ch*s;
        int[] output=new int[ow*oh];
        float cast=unit((plan.blueGain-1)/.064f);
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
                int limit=s==1?12:17;
                int shift=Math.max(-Math.min(limit,Math.min(r,Math.min(g,blue))),
                    Math.min(Math.min(limit,255-Math.max(r,Math.max(g,blue))),Math.round(adjust)));
                float warm=cast*unit((r-blue-2)/32f)*unit((g-blue+6)/19f)*unit((r-g+5)/18f);
                float correct=warm*unit((128-r+blue)/41f)*(.68f+.32f*unit((g-89)/86));
                float neutral=cast*unit((g-blue-2)/12f)*unit((255-r)/30f)*unit((r-blue)/18f);
                int dr= Math.round(-correct*unit((r-187)/43f)*2.8f);
                int dg= Math.round(correct*3.3f);
                int db= Math.round(correct*8.2f+neutral*2.2f);
                output[idx]=0xff000000|(clip(r+shift+dr,256)<<16)|(clip(g+shift+dg,256)<<8)|clip(blue+shift+db,256);
            }
        }
        return output;
    }
}

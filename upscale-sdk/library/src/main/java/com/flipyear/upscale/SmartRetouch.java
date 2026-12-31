package com.flipyear.upscale;

/** Full-resolution texture estimates plus a per-photo tone curve. No Android dependencies. */
final class SmartRetouch {
    static final int RADIUS=6;
    private static int luma(int p){return (54*((p>>>16)&255)+183*((p>>>8)&255)+19*(p&255)+128)>>8;}
    private static float bound(float f,float lo,float hi){return Math.min(hi,Math.max(lo,f));}
    private static float unit(float f){return bound(f,0,1);}
    private static int percentile(int[] h,int n,int percent){
        long target=((long)n*percent+99)/100;
        for(int i=0;i<h.length;i++)if((target-=h[i])<=0)return i;
        return h.length-1;
    }
    static final class Texture {
        final int[] noise=new int[511],chroma=new int[511],edge=new int[101];
        int samples,edges;
        void sample(int[] p,int w,int h){
            for(int y=2;y<h-2;y++)for(int x=2,i=y*w+2;x<w-2;x++,i++){
                int a=p[i],b=p[i+1],c=p[i+w],d=p[i+w+1];
                if((a>>>24)<224||(b>>>24)<224||(c>>>24)<224||(d>>>24)<224)continue;
                int m=luma(a),u=luma(b),v=luma(c),t=luma(d);
                if(m<6||m>249)continue;
                // A diagonal high-pass cancels linear gradients without requiring a flat surface.
                int hh=Math.abs(m-u-v+t);
                int blue=Math.abs((a&255)-(b&255)-(c&255)+(d&255));
                int red=Math.abs(((a>>16)&255)-((b>>16)&255)-((c>>16)&255)+((d>>16)&255));
                noise[hh]++;chroma[(red+blue)/2]++;samples++;
                int dx=Math.abs(luma(p[i+2])-luma(p[i-2])),dy=Math.abs(luma(p[i+2*w])-luma(p[i-2*w]));
                int span=Math.max(dx,dy);if(span<32)continue;
                int s=dx>=dy?1:w;
                int lo=luma(p[i-2*s]),hi=luma(p[i+2*s]),l=luma(p[i-s]),r=luma(p[i+s]);
                if(Math.abs(lo-l)+Math.abs(l-m)+Math.abs(m-r)+Math.abs(r-hi)>span+5)continue;
                int peak=Math.max(Math.max(Math.abs(lo-l),Math.abs(l-m)),Math.max(Math.abs(m-r),Math.abs(r-hi)));
                edge[Math.min(100,peak*100/span)]++;edges++;
            }
        }
    }
    final int noise,colourNoise,restore,lift,roll;
    final boolean backlit,lowLight;
    final float[] curve=new float[256];
    final float saturation;
    final String key;
    SmartRetouch(int[] pixels,Texture t,float[] vivid){
        int[] hist=new int[256];int n=0;
        for(int p:pixels)if((p>>>24)>=224){hist[luma(p)]++;n++;}
        int lo=percentile(hist,n,5),hi=percentile(hist,n,95),mid=percentile(hist,n,50);
        int q25=percentile(hist,n,25),q75=percentile(hist,n,75);
        int sigma=t.samples<64?0:Math.round(percentile(t.noise,t.samples,50)/1.35f);
        noise=Math.min(30,sigma);
        colourNoise=t.samples<64?0:Math.min(36,Math.round(percentile(t.chroma,t.samples,50)/1.43f));
        int peak=t.edges<Math.max(20,t.samples/1500)?75:percentile(t.edge,t.edges,50);
        float softness=unit((51-peak)/12f);
        restore=Math.round(100*softness*unit((6-noise)/5f));
        backlit=n>=32&&lo<62&&hi>=202&&q25<96&&(q75>151||hi>230);
        lowLight=n>=32&&mid<95&&q75<146;
        float deep=unit((100-q25)/68f),bright=unit((hi-172)/54f);
        lift=n<32?0:Math.round(deep*(backlit?42:lowLight?26:12));
        roll=Math.round(bright*(backlit?13:6));
        float texture=unit((hi-lo-4f*noise-9)/32f);
        float clean=unit((9-noise)/7f);
        saturation=(.58f+.42f*clean)*texture;
        for(int k=0;k<=255;k++){
            float f=k/255f;
            float v=vivid[k];
            float s=unit(k/42f)*unit((178-k)/106f);
            float h=unit((k-165)/56f)*unit((255-k)/34f);
            float base=k+lift*s-roll*h;
            float mix=backlit?.22f:lowLight?.70f:.94f;
            if(hi>165&&lowLight)mix*=1-.70f*unit((k-110)/82f);
            float target=base+(v-base)*mix*texture;
            // Retain colour and texture in deep shadows and the top of the shoulder.
            if(lowLight&&hi<170){
                float cap=bound(mid*.74f,32,65);
                float minLift=Math.min(cap,k*1.01f)*unit((229-k)/90f);
                target=Math.max(target,k+minLift);
            }
            if(backlit&&mid<125)target=Math.max(target,k+Math.min(41,k*1.03f)*unit((165-k)/90f)-h*roll);
            if(lowLight&&hi>=165&&mid<68)target=k+(target-k)*(.76f-.29f*unit((k-95)/80f));
            if(n<32||hi-lo<6)target=k;
            curve[k]=bound(k==0?0:Math.max(curve[k-1]+.35f,target),0,255-(255-k)*.35f);
        }
        key="smart1:"+noise+","+colourNoise+","+restore+","+java.util.Arrays.hashCode(curve)+","+saturation;
    }

    private static int channel(float c){return Math.round(bound(c,0,255));}
    // One pass of the separable binomial kernel approximates a small optical blur.
    private static void blur(float[] src,float[] work,float[] out,int w,int h){
        for(int y=0;y<h;y++)for(int x=0,i=y*w;x<w;x++,i++){
            int a=Math.min(2,x),b=Math.min(2,w-x-1);
            work[i]=(src[i-a]+4*src[i-Math.min(a,1)]+6*src[i]+4*src[i+Math.min(b,1)]+src[i+b])*.0625f;
        }
        for(int y=0;y<h;y++){
            int a=Math.min(2,y),b=Math.min(2,h-y-1);
            for(int i=y*w,end=i+w;i<end;i++)
                out[i]=(work[i-a*w]+4*work[i-Math.min(a,1)*w]+6*work[i]+4*work[i+Math.min(b,1)*w]+work[i+b*w])*.0625f;
        }
    }
    int[] render(int[] src,int w,int h,int left,int top,int cw,int ch,AutoRetouch plan){
        int[] out=new int[cw*ch];
        int size=w*h;
        float[] y0=new float[size],tmp=new float[size],soft=new float[size];
        boolean opaque=true;
        for(int i=0;i<size;i++){
            y0[i]=luma(src[i]);if((src[i]>>>24)!=255)opaque=false;
        }
        blur(y0,tmp,soft,w,h);
        float[] estimate=null;
        if(restore>0){
            estimate=new float[size];
            float[] next=new float[size];
            for(int i=0;i<size;i++)estimate[i]=y0[i]+(y0[i]-soft[i]);
            // Limited inverse filtering. The estimate is pulled toward the observed image twice.
            for(int j=0;j<2;j++){
                blur(estimate,tmp,next,w,h);
                for(int i=0;i<size;i++)estimate[i]+=y0[i]-next[i];
            }
        }
        float noiseMix=unit((noise-1.5f)/6f),chromaMix=unit((colourNoise-2f)/6f);
        float range=Math.max(8,noise*3.85f);
        float amount=restore*.01f;
        for(int y=top,k=0;y<top+ch;y++)for(int x=left;x<left+cw;x++,k++){
            int i=y*w+x,p=src[i],alpha=p>>>24;
            if(alpha==0){out[k]=p;continue;}
            float r=(p>>16)&255,g=(p>>8)&255,b=p&255,L=y0[i];
            float low=L,high=L;
            boolean clear=true;
            // Gate the filter at hard edges; restrict the recovered signal to local extrema.
            int rad=opaque?2:RADIUS;
            for(int row=Math.max(0,y-rad);row<=Math.min(h-1,y+rad);row++)
              for(int col=Math.max(0,x-rad);col<=Math.min(w-1,x+rad);col++){
                int j=row*w+col;
                if((src[j]>>>24)!=255){clear=false;continue;}
                if(Math.abs(row-y)<=2&&Math.abs(col-x)<=2){low=Math.min(low,y0[j]);high=Math.max(high,y0[j]);}
              }
            float baseLum=L;
            if(noiseMix>0||chromaMix>0){
                float sr=0,sg=0,sb=0,total=0;
                for(int row=Math.max(0,y-2);row<=Math.min(h-1,y+2);row++)
                  for(int col=Math.max(0,x-2);col<=Math.min(w-1,x+2);col++){
                    int j=row*w+col,q=src[j];if((q>>>24)<192)continue;
                    int rr=(q>>16)&255,gg=(q>>8)&255,bb=q&255;
                    float delta=(L-y0[j])/range;
                    float chroma=(Math.abs((rr-gg)-(r-g))+Math.abs((bb-gg)-(b-g)))/(50+5f*colourNoise);
                    float fall=delta*delta+chroma*chroma*.29f;
                    float weight=1/(1+4*fall*fall);
                    sr+=rr*weight;sg+=gg*weight;sb+=bb*weight;total+=weight;
                  }
                if(total>0){
                    sr/=total;sg/=total;sb/=total;
                    float d=(54*(sr-r)+183*(sg-g)+19*(sb-b))/256f;
                    float c=Math.max(chromaMix,noiseMix*.8f)*.97f;
                    baseLum+=d*noiseMix*.99f;
                    r+=(sr-r-d)*c+baseLum-L;g+=(sg-g-d)*c+baseLum-L;b+=(sb-b-d)*c+baseLum-L;
                }
            }
            float detail=0;
            if(clear){
                float structure=unit((high-low-3*noise-3)/14f);
                float residual=L-soft[i];
                float restoration=estimate==null?0:estimate[i]-L;
                float sharp=residual*(.43f-.42f*noiseMix)*(1-amount)+restoration*amount;
                float limit=6+amount*26;
                detail=bound(bound(sharp,-limit,limit)*structure,low-L,high-L);
            }
            r*=plan.redGain;g*=plan.greenGain;b*=plan.blueGain;
            float lum=bound((54*r+183*g+19*b)/256,0,255);
            int l=(int)lum;
            float mapped=l==255?curve[255]:curve[l]+(lum-l)*(curve[l+1]-curve[l]);
            float mx=Math.max(r,Math.max(g,b)),mn=Math.min(r,Math.min(g,b));
            float skin=r>g&&g>b&&r-b>14&&r-g<1.8f*(g-b)+12?.58f:1;
            mapped=bound(mapped+detail*(skin+.4f*(1-skin))*unit(Math.min(mapped,255-mapped)/15),0,255);
            float sat=1+plan.vibrance*.01f*unit(1-(mx-mn)/212)*skin;
            float brighten=unit((mapped-lum)/Math.max(40,lum));
            sat+=brighten*(noiseMix>0?.35f:.50f)*unit((mx-mn)/35)*skin;
            if(mx>lum)sat=Math.min(sat,(255-mapped)/(mx-lum));
            if(lum>mn)sat=Math.min(sat,mapped/(lum-mn));
            out[k]=(p&0xff000000)|(channel(mapped+(r-lum)*sat)<<16)|(channel(mapped+(g-lum)*sat)<<8)|channel(mapped+(b-lum)*sat);
        }
        return out;
    }
}

package com.flipyear.upscale;

/** A per-image, immutable tonal and detail plan for natural, same-size edits. */
public final class AutoRetouch {
    public final int exposure,shadows,highlights,contrast,vibrance,denoise,clarity;
    public final float redGain,greenGain,blueGain;
    private final float[] tone=new float[256];
    private final int[] weight=new int[256];
    private static int y(int p){return (54*((p>>>16)&255)+183*((p>>>8)&255)+19*(p&255)+128)>>8;}
    private static float clamp(float v,float lo,float hi){return Math.max(lo,Math.min(hi,v));}
    private static int channel(float v){return Math.min(255,Math.max(0,Math.round(v)));}
    private static int percentile(int[] hist,int n,int percent){
        int target=Math.max(1,(n*percent+99)/100);
        for(int i=0;i<hist.length;i++)if((target-=hist[i])<=0)return i;
        return 0;
    }
    /** Analyze an ARGB thumbnail. Ignore nearly transparent samples, avoid extreme colour casts. */
    public static AutoRetouch analyze(int[] pixels,int width,int height){
        if(width<1||height<1||width>1024||height>1024||pixels.length!=width*height)
            throw new IllegalArgumentException("Supply a thumbnail up to 1024 pixels per side");
        int[] hist=new int[256],detail=new int[256];
        int count=0,neutral=0,flat=0;
        long reds=0,greens=0,blues=0,chroma=0;
        for(int i=0;i<pixels.length;i++){
            int p=pixels[i];if((p>>>24)<224)continue;
            int l=y(p),r=(p>>>16)&255,g=(p>>>8)&255,b=p&255;
            int span=Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b));
            hist[l]++;count++;chroma+=span;
            if(l>=52&&l<=230&&span<=Math.min(40,l*.26f)){
                reds+=r;greens+=g;blues+=b;neutral++;
            }
            if(i>=width&&i<pixels.length-width&&i%width>0&&i%width<width-1){
                int u=y(pixels[i-width]),d=y(pixels[i+width]),a=y(pixels[i-1]),b2=y(pixels[i+1]);
                if(Math.abs(u-d)+Math.abs(a-b2)<54){
                    detail[Math.abs(l-(u+d+a+b2+2)/4)]++;flat++;
                }
            }
        }
        if(count<16)return new AutoRetouch(0,0,0,0,0,0,0,1,1,1);
        int p10=percentile(hist,count,10),mid=percentile(hist,count,50),p90=percentile(hist,count,90);
        float spread=p90-p10;
        int exposure=Math.round(clamp((mid<108?108-mid:mid>155?155-mid:0)*.60f,-31,43));
        int shadow=Math.round(clamp((62-p10)*.38f,0,21));
        int highlight=Math.round(clamp((p90-207)*.36f,0,16));
        int contrast=Math.round(clamp((172-spread)*.17f,0,18));
        int vivid=Math.round(clamp((72-chroma/(float)count)*.19f,0,10));
        int noise=flat>=count/10?percentile(detail,flat,50):0;
        int denoise=Math.round(clamp((noise-2)*5f,0,68));
        int clarity=spread<8?0:Math.round(clamp(24-noise*2,0,22));
        float rg=1,gg=1,bg=1;
        if(neutral>=Math.max(24,count/9)&&spread>=22){
            float average=(reds+greens+blues)/3f;
            float trust=Math.min(.65f,neutral*1.5f/count);
            rg=1+clamp((average/reds-1)*trust,-.065f,.065f);
            gg=1+clamp((average/greens-1)*trust,-.065f,.065f);
            bg=1+clamp((average/blues-1)*trust,-.065f,.065f);
        }
        return new AutoRetouch(exposure,shadow,highlight,contrast,vivid,denoise,clarity,rg,gg,bg);
    }
    private AutoRetouch(int exp,int shadow,int highlight,int cont,int vivid,int noise,int sharp,float rg,float gg,float bg){
        exposure=exp;shadows=shadow;highlights=highlight;contrast=cont;vibrance=vivid;denoise=noise;clarity=sharp;
        redGain=rg;greenGain=gg;blueGain=bg;
        int range=14+noise;
        for(int k=0;k<256;k++){
            float f=k/255f,bell=4*f*(1-f);
            // Endpoints stay anchored. A smooth shoulder keeps bright areas from hard clipping.
            float delta=exp*bell+shadow*bell*(1-f)*(1-f)*2.3f-highlight*bell*f*f*2.3f
                       +cont*.01f*(k-128)*bell;
            tone[k]=clamp(k+delta,0,255);
            if(k>0)tone[k]=Math.max(tone[k-1],tone[k]);
            weight[k]=k>=range?0:(range-k)*128/range;
        }
    }
    public boolean adjustsColor(){return Math.max(Math.abs(redGain-1),Math.max(Math.abs(greenGain-1),Math.abs(blueGain-1)))>.005f;}
    String cacheKey(){return "retouch1:"+exposure+","+shadows+","+highlights+","+contrast+","+vibrance+
        ","+denoise+","+clarity+","+redGain+","+greenGain+","+blueGain+"|";}
    // Source contains a one-pixel halo. No tile-local statistics: boundaries and previews agree.
    int[] render(int[] src,int w,int h,int left,int top,int cw,int ch){
        int[] out=new int[cw*ch];
        for(int y=top,k=0;y<top+ch;y++)for(int x=left;x<left+cw;x++,k++){
            int i=y*w+x,p=src[i],alpha=p>>>24;
            if(alpha==0){out[k]=p;continue;}
            int r=(p>>16)&255,g=(p>>8)&255,b=p&255,l=y(p);
            float rr=r,gg=g,bb=b;
            if(denoise>0||clarity>0){
                int sumR=0,sumG=0,sumB=0,sum=0;
                for(int j=Math.max(0,y-1);j<=Math.min(h-1,y+1);j++)
                    for(int a=Math.max(0,x-1);a<=Math.min(w-1,x+1);a++){
                        if(a==x&&j==y)continue;
                        int v=src[j*w+a];if((v>>>24)<192)continue;
                        int cr=(v>>16)&255,cg=(v>>8)&255,cb=v&255;
                        int distance=Math.max(Math.abs(l-y(v)),(Math.abs(r-cr)+Math.abs(g-cg)+Math.abs(b-cb))/5);
                        int amount=weight[distance];
                        sumR+=cr*amount;sumG+=cg*amount;sumB+=cb*amount;sum+=amount;
                    }
                if(sum>0){
                    float blend=denoise*.01f/Math.max(sum,320);
                    float sharp=clamp((l-(54f*sumR+183f*sumG+19f*sumB)/(256*sum))*clarity*.01f,-4,4);
                    rr+=(sumR-r*sum)*blend+sharp;gg+=(sumG-g*sum)*blend+sharp;bb+=(sumB-b*sum)*blend+sharp;
                }
            }
            rr*=redGain;gg*=greenGain;bb*=blueGain;
            float lum=clamp((54*rr+183*gg+19*bb)/256,0,255);
            int low=(int)lum;
            float mapped=low==255?tone[255]:tone[low]+(lum-low)*(tone[low+1]-tone[low]);
            float high=Math.max(rr,Math.max(gg,bb)),dark=Math.min(rr,Math.min(gg,bb));
            float sat=1+vibrance*.01f*clamp(1-(high-dark)/130,0,1);
            // Limit saturation to the available gamut before rounding.
            if(high>lum)sat=Math.min(sat,(255-mapped)/(high-lum));
            if(lum>dark)sat=Math.min(sat,mapped/(lum-dark));
            out[k]=(p&0xff000000)|(channel(mapped+(rr-lum)*sat)<<16)|
                   (channel(mapped+(gg-lum)*sat)<<8)|channel(mapped+(bb-lum)*sat);
        }
        return out;
    }
}

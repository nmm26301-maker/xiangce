package com.flipyear.upscale;

/** A per-image, immutable tonal and detail plan for natural, same-size edits. */
public final class AutoRetouch {
    /** True for the higher contrast style. Natural mode retains the original curves. */
    public final boolean vividStyle,smartStyle,strongStyle,backlit,lowLight;
    /** Estimated detail recovery on a 0 to 100 scale, not a quality score. */
    public final int recovery;
    private final SmartRetouch smart;
    static final int RADIUS=6;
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
        return analyze(pixels,width,height,false);
    }
    static AutoRetouch analyzeFine(int[] pixels,int width,int height){
        AutoRetouch p=analyze(pixels,width,height);
        // A dark backdrop or hair is not evidence that the entire portrait is underexposed.
        int shift=p.exposure>0?Math.min(6,Math.round(p.exposure*.15f)):Math.max(-3,Math.round(p.exposure*.1f));
        int contrast=p.clarity==0?0:Math.min(4,2+p.contrast/6);
        int n=0,warm=0,deep=0;
        long difference=0;
        for(int argb:pixels){
            if((argb>>>24)<240)continue;
            int r=argb>>>16&255,g=argb>>>8&255,b=argb&255;
            n++;difference+=Math.max(-45,Math.min(45,r-b));
            if(g<55)deep++;
            if(r>g+12&&g>b+4&&g-b<46&&r-b<105&&g>88&&r<250)warm++;
        }
        // Require a consistent warm bias as well as a sizeable area of warm midtones.
        float cast=n<64?0:clamp((difference/(float)n-6)/16,0,1)*clamp((warm/(float)n-.05f)/.18f,0,1);
        float amount= Math.round(cast*16)/16f;
        int shadow=deep>n*.15f?3:0;
        return new AutoRetouch(shift,shadow,0,contrast,0,p.denoise,24,1,1+.022f*amount,1+.064f*amount,false);
    }
    public static AutoRetouch analyzeVivid(int[] pixels,int width,int height){
        return analyze(pixels,width,height,true);
    }
    public static AutoRetouch analyzeSmart(int[] pixels,int width,int height){
        return analyzeSmart(pixels,width,height,null,false);
    }
    public static AutoRetouch analyzeStrong(int[] pixels,int width,int height){
        return analyzeSmart(pixels,width,height,null,true);
    }
    static AutoRetouch analyzeSmart(int[] pixels,int width,int height,SmartRetouch.Texture texture,boolean strong){
        AutoRetouch vivid=analyzeVivid(pixels,width,height);
        if(texture==null||texture.samples<64){
            texture=new SmartRetouch.Texture();texture.sample(pixels,width,height);
        }
        return new AutoRetouch(vivid,new SmartRetouch(pixels,texture,vivid.tone,strong));
    }
    private AutoRetouch(AutoRetouch v,SmartRetouch profile){
        smart=profile;strongStyle=profile.strong;smartStyle=!strongStyle;vividStyle=false;
        backlit=smart.backlit;lowLight=smart.lowLight;recovery=smart.restore;
        exposure=Math.round(smart.curve[128]-128);shadows=Math.max(0,Math.round(smart.curve[50]-50));
        highlights=Math.max(0,Math.round(220-smart.curve[220]));contrast=v.contrast;
        vibrance=Math.round(v.vibrance*profile.saturation);
        denoise=Math.min(100,Math.max(0,Math.max(profile.noise,profile.colourNoise)-2)*16);
        clarity=Math.max(recovery,Math.max(0,42-profile.noise*6));
        redGain=v.redGain;greenGain=v.greenGain;blueGain=v.blueGain;
    }
    private static AutoRetouch analyze(int[] pixels,int width,int height,boolean plus){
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
        if(count<16)return new AutoRetouch(0,0,0,0,0,0,0,1,1,1,plus);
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
        if(plus&&spread>=8){
            int lo=percentile(hist,count,4),hi=percentile(hist,count,96);
            // Expand compressed histograms while leaving headroom for highlights.
            int range=hi-lo;
            float flatness=clamp((218-range)/125f,0,1);
            float room=clamp((218-hi)/70f,0,1);
            int gain=Math.round(clamp((139-mid)*.42f,-23,38)*(mid<139?.30f+.70f*room:1));
            int lift=Math.round(clamp((75-lo)*.27f,0,18));
            int recover=Math.round(clamp((hi-210)*.23f,0,10));
            int colour=Math.round(clamp(47-chroma/(float)count*.22f,20,45));
            int structure=Math.round(clamp(55-4*noise,0,50));
            float textureConfidence=clamp((range-5f*noise)/48f,0,1);
            int stretch=Math.round((.10f+.65f*flatness)*100*textureConfidence);
            colour=Math.round((colour+flatness*16)*(.45f+.55f*textureConfidence));
            AutoRetouch p=new AutoRetouch(gain,lift,recover,stretch,colour,denoise,structure,rg,gg,bg,true);
            p.buildVividCurve(lo,hi,mid);
            return p;
        }
        return new AutoRetouch(exposure,shadow,highlight,contrast,vivid,denoise,clarity,rg,gg,bg,plus);
    }
    private AutoRetouch(int exp,int shadow,int highlight,int cont,int vivid,int noise,int sharp,float rg,float gg,float bg,boolean plus){
        smart=null;strongStyle=smartStyle=backlit=lowLight=false;recovery=0;
        vividStyle=plus;
        exposure=exp;shadows=shadow;highlights=highlight;contrast=cont;vibrance=vivid;denoise=noise;clarity=sharp;
        redGain=rg;greenGain=gg;blueGain=bg;
        int range=(plus?28:14)+noise;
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
    private void buildVividCurve(int lo,int hi,int mid){
        // Linear through the body of the histogram, rational toes with continuous slopes.
        float slope=1+contrast*.01f;
        float anchor=mid+(128-mid)*clamp((hi-143)/60f,0,1);
        float pivot=anchor+exposure;
        float shift=clamp(128f-(pivot+((lo+hi)*.5f-anchor)*slope),-35,35)*clamp((215-(hi-lo))/115f,0,.85f);
        for(int k=0;k<256;k++){
            float v=pivot+shift+(k-anchor)*slope;
            float low=38,high=222;
            if(v<low)v=low*low/(2*low-v);
            else if(v>high)v=255-(255-high)*(255-high)/(255-2*high+v);
            float f=k/255f, bell=f*(1-f)*4;
            float d=shadows*bell*(1-f)*(1-f)*2.4f-highlights*bell*f*f*1.8f;
            float blend=clamp(Math.min(k,255-k)/36f,0,1);
            float headroom=clamp((hi-147)/56f,0,1);
            float mix=headroom*clamp((k-102)/96f,0,1)*.68f;
            float target=k+((v+d-k)*(1-mix))*blend;
            // Prevent flat plateaus near a compressed toe or shoulder.
            tone[k]=clamp(k==0?0:Math.max(tone[k-1]+.25f,target),0,255-(255-k)*.25f);
        }
    }
    public boolean adjustsColor(){return Math.max(Math.abs(redGain-1),Math.max(Math.abs(greenGain-1),Math.abs(blueGain-1)))>.005f;}
    String cacheKey(){if(smart!=null)return smart.key+":"+vibrance+","+redGain+","+greenGain+","+blueGain+"|";return (vividStyle?"vivid1:":"retouch1:")+exposure+","+shadows+","+highlights+","+contrast+","+vibrance+
        ","+denoise+","+clarity+","+redGain+","+greenGain+","+blueGain+(vividStyle?":"+java.util.Arrays.hashCode(tone):"")+"|";}
    // Integral sums make local contrast independent of tile size. Transparent samples do not vote.
    private static final class Local {
        final int[] lum,count;
        final int stride,width,height;
        Local(int[] src,int w,int h){
            width=w;height=h;stride=w+1;
            lum=new int[stride*(h+1)];count=new int[lum.length];
            for(int row=0;row<h;row++){
                int total=0,n=0;
                for(int x=0;x<w;x++){
                    int p=src[row*w+x],i=(row+1)*stride+x+1;
                    if((p>>>24)>=192){total+=y(p);n++;}
                    lum[i]=total+lum[i-stride];count[i]=n+count[i-stride];
                }
            }
        }
        float mean(int x,int y,int r,float fallback){
            int l=Math.max(0,x-r),right=Math.min(width,x+r+1),top=Math.max(0,y-r)*stride,bottom=Math.min(height,y+r+1)*stride;
            int a=bottom+right,b=bottom+l,c=top+right,d=top+l;
            int n=count[a]-count[b]-count[c]+count[d];
            return n<3?fallback:(lum[a]-lum[b]-lum[c]+lum[d])/(float)n;
        }
    }
    // Caller supplies the halo for the selected style.
    int[] render(int[] src,int w,int h,int left,int top,int cw,int ch){
        if(smart!=null)return smart.render(src,w,h,left,top,cw,ch,this);
        int[] out=new int[cw*ch];
        Local local=vividStyle&&clarity>0?new Local(src,w,h):null;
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
            if(vividStyle){
                float span=high-dark;
                float warm=(rr>gg&&gg>bb&&rr-bb>12&&rr-gg<1.65f*(gg-bb)+16)?.56f:1;
                sat=1+vibrance*.01f*clamp(1-span/210f,0,1)*warm;
                if(local!=null&&alpha>=192){
                    float near=local.mean(x,y,2,l),far=local.mean(x,y,RADIUS,l);
                    float texture=clamp(.45f*(l-near)+.68f*(near-far),-17,17);
                    float safe=clamp((90-Math.abs(l-far))/60f,0,1);
                    float gate=warm*clamp(Math.min(mapped,255-mapped)/32f,0,1);
                    mapped=clamp(mapped+texture*clarity*.012f*safe*gate,0,255);
                }
            }
            // Limit saturation to the available gamut before rounding.
            if(high>lum)sat=Math.min(sat,(255-mapped)/(high-lum));
            if(lum>dark)sat=Math.min(sat,mapped/(lum-dark));
            out[k]=(p&0xff000000)|(channel(mapped+(rr-lum)*sat)<<16)|
                   (channel(mapped+(gg-lum)*sat)<<8)|channel(mapped+(bb-lum)*sat);
        }
        return out;
    }
}

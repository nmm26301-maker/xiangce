package com.flipyear.upscale;

/** Blends original samples with neural output. Input includes the halo of the current tile. */
final class DetailBlend {
    private DetailBlend(){}
    static int checked(int p){
        if(p<0||p>100)throw new IllegalArgumentException("Strength must be 0..100");
        return p;
    }
    static int mix(int original,int neural,int percent){
        if(percent==100)return neural;
        if(percent==0)return original;
        int keep=100-percent;
        int r=(((original>>>16)&255)*keep+((neural>>>16)&255)*percent+50)/100;
        int g=(((original>>>8)&255)*keep+((neural>>>8)&255)*percent+50)/100;
        int b=((original&255)*keep+(neural&255)*percent+50)/100;
        return (original&0xff000000)|(r<<16)|(g<<8)|b;
    }
    // Pixel-centre bilinear sampling. Alpha-weighted colour avoids pulling black from transparent neighbours.
    // Keep the same source alpha as the native engine for every strength.
    static int sample(int[] src,int w,int h,int left,int top,int x,int y,int s){
        if(s==1)return src[(top+y)*w+left+x];
        int d=s*2;
        int fx=Math.max(0,Math.min((w-1)*d,left*d+2*x+1-s));
        int fy=Math.max(0,Math.min((h-1)*d,top*d+2*y+1-s));
        int xi=fx/d,yi=fy/d,rx=fx%d,ry=fy%d;
        int i=yi*w+xi,j=i+(xi+1<w?1:0),row=yi+1<h?w:0;
        int a=src[i],b=src[j],c=src[i+row],e=src[j+row];
        int wa=(d-rx)*(d-ry)*(a>>>24),wb=rx*(d-ry)*(b>>>24);
        int wc=(d-rx)*ry*(c>>>24),we=rx*ry*(e>>>24);
        int sum=wa+wb+wc+we;
        int value=src[(top+y/s)*w+left+x/s]&0xff000000;
        if(value==0||sum==0)return 0;
        for(int k=0;k<=16;k+=8){
            int v=wa*((a>>>k)&255)+wb*((b>>>k)&255)+wc*((c>>>k)&255)+we*((e>>>k)&255);
            value|=((v+sum/2)/sum)<<k;
        }
        return value;
    }
    // Preserve measured tone and colour while transferring the neural luminance residual.
    private static int fuse(int toned,int predicted,int noise,int scale){
        if((toned>>>24)==0)return toned;
        int r=toned>>>16&255,g=toned>>>8&255,b=toned&255;
        int dr=(predicted>>>16&255)-r,dg=(predicted>>>8&255)-g,db=(predicted&255)-b;
        float l=(54*dr+183*dg+19*db)/256f;
        float warm=Math.min(1,Math.max(0,(r-b-8)/40f))*Math.min(1,Math.max(0,(r-g+3)/22f))*Math.min(1,Math.max(0,(g-b+8)/24f));
        float trust=(scale==1?.76f:.95f)-.19f*warm;
        float limit=60-21*warm;
        float detail=l*trust/(1+Math.abs(l)/limit);
        float chroma=.33f+.002f*noise;
        int out=(toned&0xff000000)|(clamp(r+detail+(dr-l)*chroma)<<16)|(clamp(g+detail+(dg-l)*chroma)<<8)|clamp(b+detail+(db-l)*chroma);
        return out;
    }
    private static int clamp(float v){return Math.max(0,Math.min(255,Math.round(v)));}
    static int[] render(long handle,int[] src,int w,int h,int left,int top,int cw,int ch,
                        Upscaler.Options o,Selection.Mask mask,int ox,int oy,int[] baseline)throws UpscaleException{
        int scale=o.scale,ow=cw*scale,oh=ch*scale;
        boolean skip=mask!=null&&mask.skip(ox,oy,ow,oh);
        int[] neural;
        if(skip)neural=new int[ow*oh];
        else if(o.model==Upscaler.Model.RETOUCH_AI){
            // Request a margin of reconstructed pixels for filtering across tile boundaries.
            int x0=Math.max(0,left-AiRetouch.MARGIN),y0=Math.max(0,top-AiRetouch.MARGIN);
            int pw=Math.min(w,left+cw+AiRetouch.MARGIN)-x0,ph=Math.min(h,top+ch+AiRetouch.MARGIN)-y0;
            int[] predicted=NativeBridge.infer(handle,src,w,h,x0,y0,pw,ph,scale,o.noiseSigma);
            if(predicted==null||predicted.length!=pw*ph*scale*scale)throw new UpscaleException("AI retouch inference failed");
            neural=AiRetouch.fuse(src,w,h,left,top,cw,ch,scale,o.plan,predicted,x0,y0,pw,ph);
        }
        else if(o.model==Upscaler.Model.RETOUCH_FINE)
            neural=NaturalHd.render(src,w,h,left,top,cw,ch,scale,o.plan);
        else if(o.model==Upscaler.Model.RETOUCH_HD){
            // Leave the original halo untouched for masks, live strength, and 0% output.
            int[] toned=o.plan.render(src,w,h,0,0,w,h);
            for(int i=0;i<toned.length;i++)toned[i]=ExtraStrength.apply(src[i],toned[i],119,o.plan);
            neural=NativeBridge.infer(handle,toned,w,h,left,top,cw,ch,scale,o.noiseSigma);
            if(neural==null||neural.length!=ow*oh)throw new UpscaleException("HD inference failed");
            for(int y=0,i=0;y<oh;y++)for(int x=0;x<ow;x++,i++){
                int tone=sample(toned,w,h,left,top,x,y,scale);
                neural[i]=fuse(tone,neural[i],o.plan.denoise,scale);
            }
        }else neural=o.plan!=null?o.plan.render(src,w,h,left,top,cw,ch):NativeBridge.infer(handle,src,w,h,left,top,cw,ch,scale,o.noiseSigma);
        if(neural==null||neural.length!=ow*oh)throw new UpscaleException("Tile inference failed");
        if(mask==null&&o.strength==100&&baseline==null)return neural;
        for(int y=0,i=0;y<oh;y++)for(int x=0;x<ow;x++,i++){
            int raw=sample(src,w,h,left,top,x,y,scale);
            if(baseline!=null)baseline[i]=raw;
            else if(skip)neural[i]=raw;
            else neural[i]=mix(raw,neural[i],mask==null?o.strength:mask.amount(ox+x,oy+y,o.strength));
        }
        return neural;
    }
}

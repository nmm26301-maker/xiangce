package com.flipyear.album;

/** Optional, explicit reference transfer. Only a luminance detail band may cross frames. */
final class PairedTexture {
    private static int chan(int v){return Math.max(0,Math.min(255,v));}
    private static float unit(float t){return Math.max(0,Math.min(1,t));}
    private static int y(int c){return ((c>>16&255)*54+(c>>8&255)*183+(c&255)*19+128)>>8;}
    private static int at(int p,int size){return Math.max(0,Math.min(size-1,p));}
    private static void check(FabricDetail.Stop cancel)throws InterruptedException{
        if(cancel.stopped()||Thread.currentThread().isInterrupted())throw new InterruptedException("已停止处理");
    }
    // Reject mismatched crops and views using coarse luminance & gradient agreement.
    static void apply(int[] src,int[] ref,int w,int h,FabricDetail.Stop cancel)throws InterruptedException{
        if(src.length!=w*h||ref.length!=w*h||w<32||h<32)throw new IllegalArgumentException("参考图尺寸不匹配");
        long n=0,poor=0,edges=0,bad=0;
        for(int j=4;j<h-4;j+=4)for(int i=4;i<w-4;i+=4){
            int k=j*w+i;
            n++;
            if(Math.abs(y(src[k])-y(ref[k]))>30)poor++;
            for(int a=4;a<=4*w;a*=w){
                int d=y(src[k+a])-y(src[k-a]);
                if(Math.abs(d)>32){
                    edges++;
                    if(d*(y(ref[k+a])-y(ref[k-a]))<=0)bad++;
                }
            }
        }
        if(poor>.16*n || edges<10 || bad>.25*edges)
            throw new IllegalArgumentException("两图构图或明暗差异过大。请选同一照片的精修版，或清除参考图。");
        // Horizontal and vertical box sums of Yref - Ysrc. Keep the source's low frequencies.
        int r=5,side=r*2+1;
        short[] line=new short[w*h];
        for(int j=0;j<h;j++){
            check(cancel);
            int sum=0;
            for(int i=-r;i<w;i++){
                int add=j*w+at(i+r,w);
                sum+=y(ref[add])-y(src[add]);
                if(i>=0){
                    line[j*w+i]=(short)sum;
                    int sub=j*w+at(i-r,w);
                    sum-=y(ref[sub])-y(src[sub]);
                }
            }
        }
        int used=0;
        for(int i=0;i<w;i++){
            check(cancel);
            int sum=0;
            for(int j=-r;j<h;j++){
                sum+=line[at(j+r,h)*w+i];
                if(j<0)continue;
                int k=j*w+i,c=src[k],a=y(c),b=y(ref[k]);
                float low=sum/(float)(side*side);
                sum-=line[at(j-r,h)*w+i];
                float diff=b-a-low;
                int red=(c>>16)&255,green=(c>>8)&255,blue=c&255;
                float mask=unit((a-145)/52f)*unit((46-Math.abs(red-blue))/24f)
                         *unit((26-Math.abs(low))/17f)*unit((38-Math.abs(diff))/20f);
                int shift=Math.round(diff*mask*.92f);
                if(shift!=0)used++;
                src[k]=(c&0xff000000)|(chan(red+shift)<<16)|(chan(green+shift)<<8)|chan(blue+shift);
            }
        }
        if(used<20)throw new IllegalArgumentException("未找到可融合的浅色纹理，请清除参考图后重试。");
    }
}

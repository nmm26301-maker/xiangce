package com.flipyear.album;

import java.util.Arrays;
import java.util.Random;

/** Desktop ORT regression test for the exact production tile kernel. No private fixtures. */
public final class FabricCheck {
    static final int W=69,H=47;
    private static int[] run(String path,int[] src,int scale,int tile)throws Exception{
        int[] out=new int[W*H*scale*scale];
        FabricDetail.run(path,src,W,H,scale,.85f,tile,2,(rgba,x,y,w,h,done,count)->{
            for(int j=0;j<h;j++)System.arraycopy(rgba,j*w,out,(j+y)*W*scale+x,w);
        },()->false);
        for(int c:out)if(c>>>24!=255)throw new AssertionError("alpha or tile hole");
        return out;
    }
    public static void main(String[] args)throws Exception{
        int[] src=new int[W*H];
        Random random=new Random(55);
        for(int i=0;i<src.length;i++){
            int x=i%W,y=i/W;
            int v=(x<16||y<15)?65+random.nextInt(115):205+((x+y)%7==0?22:0);
            src[i]=0xff000000|v*65793;
        }
        int[] copy=src.clone();
        for(int scale:new int[]{2,4}){
            int[] tiled=run(args[0],src,scale,44),whole=run(args[0],src,scale,96);
            int max=0;
            for(int i=0;i<tiled.length;i++)for(int j=0;j<=16;j+=8)
                max=Math.max(max,Math.abs(((tiled[i]>>j)&255)-((whole[i]>>j)&255)));
            if(max>2 || !Arrays.equals(src,copy))throw new AssertionError("seam or source mutation "+max);
            System.out.println(scale+"x tile vs whole max difference "+max);
        }
        try{
            PairedTexture.apply(copy,new int[src.length],W,H,()->false);
            throw new AssertionError("bad guide accepted");
        }catch(IllegalArgumentException expected){}
        try{
            FabricDetail.run(args[0],src,W,H,2,.85f,96,1,(p,x,y,w,h,n,t)->{throw new AssertionError();},()->true);
            throw new AssertionError("cancellation ignored");
        }catch(InterruptedException expected){}
        System.out.println("PASS");
    }
}

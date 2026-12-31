package com.flipyear.album;
public final class PhotoToneMathTest {
    private static int count;
    private static void check(boolean x,String msg){count++;if(!x)throw new AssertionError(msg);}
    private static float y(int x){return PhotoToneMath.y(((x>>16)&255)/255f,((x>>8)&255)/255f,(x&255)/255f);}
    public static void main(String[] args){
        float[] p={.2f,.3f,.4f},q={.4f,.5f,.6f};
        for(int k=0;k<256;k+=3){
            int x=(127<<24)|(k<<16)|((255-k)<<8)|(k/2);
            check(PhotoToneMath.tone(x,p,q,0,true)==x,"zero tone identity");
            int stable=PhotoToneMath.tone(x,p,p,1,true);
            check(Math.abs(((stable>>16)&255)-k)<=1&&Math.abs(((stable>>8)&255)-(255-k))<=1&&Math.abs((stable&255)-k/2)<=1,"equal predicted tone");
            check((PhotoToneMath.tone(x,p,q,.8f,true)>>>24)==127,"tone alpha");
            float[] current=new float[3],scratch=new float[3],after=new float[3];
            check(PhotoToneMath.color(x,current,80,-80,0,scratch)==x,"zero color identity");
            PhotoToneMath.lab(x,current);float L=current[0];
            int z=PhotoToneMath.color(x,current,80,-80,.9f,scratch);
            PhotoToneMath.lab(z,after);check(Math.abs(after[0]-L)<.8f,"preserve original L within quantisation");
            check((z>>>24)==127,"color alpha");
        }
        float[] v={0,1,1,0};check(Math.abs(PhotoToneMath.sample(v,0,2,2,.5f,.5f)-.5f)<1e-6,"sample interpolation");
        check(y(PhotoToneMath.tone(0xff303030,new float[]{.2f,.2f,.2f},new float[]{.6f,.6f,.6f},.7f,true))>y(0xff303030),"brighten");
        System.out.println("PhotoToneMath: "+count+" assertions passed");
    }
}

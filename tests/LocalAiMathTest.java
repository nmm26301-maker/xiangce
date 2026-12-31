package com.flipyear.album;
public final class LocalAiMathTest {
    public static void main(String[] args){
        for(int i=0;i<256;i++) {
            if(LocalAiMath.skin(i,.5f,1)!=i || LocalAiMath.skin(i,.9f,0)!=i)throw new AssertionError("identity");
            if(LocalAiMath.mix(i,255,0)!=i)throw new AssertionError("unmasked");
        }
        if(LocalAiMath.mix(0,200,.5f)!=100 || LocalAiMath.skin(128,.8f,1)<=128)throw new AssertionError("blend");
        int[] r=LocalAiMath.cropBounds(1000,1000,960,940,1000,1000);
        if(r[0]>960||r[1]>940||r[2]!=1000||r[3]!=1000)throw new AssertionError("edge");
        if(Math.abs(LocalAiMath.sample(new float[]{0,1,2,3},0,2,.5f,.5f)-1.5f)>.001f)throw new AssertionError("bilinear");
        System.out.println("LOCAL_AI_MATH_PASS");
    }
}

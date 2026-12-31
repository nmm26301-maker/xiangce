package com.flipyear.album;

final class LocalAiMath {
    private LocalAiMath(){}
    static float clamp(float x,float a,float b){return Math.max(a,Math.min(b,x));}
    static int mix(int old,float value,float alpha){return Math.round(clamp(old+(value-old)*clamp(alpha,0,1),0,255));}
    /** ABPN predicted blend layer: identity at 0.5, no modification when strength=0. */
    static int skin(int old,float blend,float strength){
        float x=old/255f,mg=.5f+(clamp(blend,0,1)-.5f)*clamp(strength,0,1);
        return Math.round(255*clamp((1-2*mg)*x*x+2*mg*x,0,1));
    }
    static float sample(float[] a,int offset,int n,float x,float y){
        x=clamp(x,0,n-1);y=clamp(y,0,n-1);int i=(int)x,j=(int)y,k=Math.min(i+1,n-1),m=Math.min(j+1,n-1);
        float dx=x-i,dy=y-j;
        return (a[offset+j*n+i]*(1-dx)+a[offset+j*n+k]*dx)*(1-dy)+(a[offset+m*n+i]*(1-dx)+a[offset+m*n+k]*dx)*dy;
    }
    static int[] cropBounds(int w,int h,int l,int t,int r,int b){
        if(l<0||t<0||r>w||b>h||r<=l||b<=t)throw new IllegalArgumentException("Invalid crop");
        int edge=Math.max(64,(int)Math.ceil(Math.max(r-l,b-t)*1.6));
        int cw=Math.min(w,edge),ch=Math.min(h,edge);int x=Math.max(0,Math.min(w-cw,(l+r-cw)/2)),y=Math.max(0,Math.min(h-ch,(t+b-ch)/2));
        return new int[]{x,y,x+cw,y+ch};
    }
}

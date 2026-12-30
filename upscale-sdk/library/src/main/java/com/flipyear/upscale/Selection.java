package com.flipyear.upscale;

/** A single rectangle on the upright image. Coordinates are fractions of width and height. */
public final class Selection {
    public final float left,top,right,bottom;
    public final boolean protect;
    public final int feather;
    /** Feather width is 0..50 percent of the shorter side of the box. */
    public Selection(float left,float top,float right,float bottom,boolean protect,int feather){
        if(!(left>=0&&top>=0&&left<right&&top<bottom&&right<=1&&bottom<=1))
            throw new IllegalArgumentException("Expected an ordered rectangle in [0,1]");
        if(feather<0||feather>50)throw new IllegalArgumentException("Feather must be 0..50");
        this.left=left;this.top=top;this.right=right;this.bottom=bottom;
        this.protect=protect;this.feather=feather;
    }
    String key(){return "rect1:"+left+","+top+","+right+","+bottom+","+protect+","+feather;}
    static Mask mask(Selection s,int w,int h){return s==null?null:new Mask(s,w,h);}
    static final class Mask {
        final float l,t,r,b,fade;
        final int width,height;
        final boolean protect;
        Mask(Selection s,int w,int h){
            width=w;height=h;l=s.left*w;r=s.right*w;t=s.top*h;b=s.bottom*h;
            protect=s.protect;fade=Math.min(r-l,b-t)*s.feather/100f;
        }
        boolean skip(int x,int y,int w,int h){
            return protect?x>=l&&y>=t&&x+w<=r&&y+h<=b:x+w<=l||x>=r||y+h<=t||y>=b;
        }
        // Feather on the enhanced side only. Exact pixel centres in the untouched area always get zero.
        int amount(int x,int y,int strength){
            float u=x+.5f,v=y+.5f;
            boolean inside=u>=l&&u<r&&v>=t&&v<b;
            if(inside==protect)return 0;
            if(fade==0)return strength;
            float distance;
            if(protect){
                float dx=Math.max(0,Math.max(l-u,u-r)),dy=Math.max(0,Math.max(t-v,v-b));
                if(dx>=fade||dy>=fade)return strength;
                distance=(float)Math.sqrt(dx*dx+dy*dy);
            }else{
                distance=fade;
                if(l>0)distance=Math.min(distance,u-l);
                if(t>0)distance=Math.min(distance,v-t);
                if(r<width)distance=Math.min(distance,r-u);
                if(b<height)distance=Math.min(distance,b-v);
            }
            if(distance>=fade)return strength;
            float f=distance/fade;
            return Math.round(strength*f*f*(3-2*f));
        }
    }
}

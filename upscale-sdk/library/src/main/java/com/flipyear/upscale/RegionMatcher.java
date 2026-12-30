package com.flipyear.upscale;

import java.util.concurrent.CancellationException;

/**
 * Local translation of upright rectangles in a short burst. Input is packed ARGB,
 * row major. Match all regions or return no proposal for that photo.
 */
public final class RegionMatcher {
    private RegionMatcher(){}
    public enum Status { MATCHED, ASPECT, TOO_SMALL, FLAT, WEAK, AMBIGUOUS, EDGE, INCONSISTENT }
    public static final class Result {
        public final Status status;
        /** Null on rejection. Never silently substitute a full-frame preset. */
        public final SelectionPreset preset;
        private Result(Status s,SelectionPreset p){status=s;preset=p;}
    }
    public static final class Frame {
        private final int width,height;
        private final float[] luma;
        /** Use small, upright software previews up to 1024 pixels per side. */
        public Frame(int width,int height,int[] argb){
            if(width<1||height<1||width>1024||height>1024||argb.length!=width*height)
                throw new IllegalArgumentException("Invalid preview");
            this.width=width;this.height=height;luma=new float[argb.length];
            for(int i=0;i<argb.length;i++){
                int c=argb[i];
                luma[i]=(((c>>16)&255)*77+((c>>8)&255)*150+(c&255)*29)*(c>>>24)/(255f*256);
            }
        }
        private float[] sample(int w,int h){
            if(width==w&&height==h)return luma;
            float[] result=new float[w*h];
            for(int y=0;y<h;y++){
                float y0=(y+.5f)*height/h-.5f;int iy=(int)y0;float dy=y0-iy;
                int a=iy*width,b=Math.min(height-1,iy+1)*width;
                for(int x=0;x<w;x++){
                    float x0=(x+.5f)*width/w-.5f;int i=(int)x0,j=Math.min(width-1,i+1);float dx=x0-i;
                    result[y*w+x]=(1-dy)*(luma[a+i]*(1-dx)+luma[a+j]*dx)+dy*(luma[b+i]*(1-dx)+luma[b+j]*dx);
                }
            }
            return result;
        }
    }
    private static final class Shift {
        int x,y; Status status=Status.MATCHED;
        Shift fail(Status s){status=s;return this;}
    }
    private static Shift locate(float[] a,float[] b,int w,int h,int l,int t,int r,int bottom){
        Shift best=new Shift();
        if(r-l<12||bottom-t<12)return best.fail(Status.TOO_SMALL);
        int nx=Math.min(r-l,24),ny=Math.min(bottom-t,24),n=nx*ny;
        int[] index=new int[n];float[] values=new float[n];double mean=0,var=0;
        for(int y=0,k=0;y<ny;y++){
            int iy=t+(2*y+1)*(bottom-t)/(2*ny);
            for(int x=0;x<nx;x++,k++){
                index[k]=iy*w+l+(2*x+1)*(r-l)/(2*nx);
                mean+=a[index[k]];
            }
        }
        mean/=n;
        for(int i=0;i<n;i++){values[i]=(float)(a[index[i]]-mean);var+=values[i]*values[i];}
        if(var<64*n)return best.fail(Status.FLAT);
        int rx=Math.round(w*.12f),ry=Math.round(h*.12f);
        int x1=Math.max(-l,-rx),x2=Math.min(w-r,rx),y1=Math.max(-t,-ry),y2=Math.min(h-bottom,ry);
        double[] scores=new double[(x2-x1+1)*(y2-y1+1)];int k=0;
        double peak=-2;
        for(int y=y1;y<=y2;y++){
            if(Thread.currentThread().isInterrupted())throw new CancellationException();
            for(int x=x1;x<=x2;x++){
                double sum=0,sq=0,cov=0;int move=y*w+x;
                for(int j=0;j<n;j++){
                    double v=b[index[j]+move];sum+=v;sq+=v*v;cov+=v*values[j];
                }
                double energy=sq-sum*sum/n;
                double score=energy<36*n?-1:cov/Math.sqrt(var*energy);
                scores[k++]=score;
                if(score>peak){peak=score;best.x=x;best.y=y;}
            }
        }
        if(peak<.82)return best.fail(Status.WEAK);
        // Nearby samples on a smooth contour can still correlate strongly.
        // For a nearly exact match require a clearly smaller residual, with a
        // minimum gap to reject ties. Retain the wider gap for noisy images.
        double margin=Math.min(.055,Math.max(.015,2*(1-Math.min(1,peak))));
        k=0;
        for(int y=y1;y<=y2;y++)for(int x=x1;x<=x2;x++){
            double score=scores[k++];
            if((Math.abs(x-best.x)>2||Math.abs(y-best.y)>2)&&peak-score<margin)
                return best.fail(Status.AMBIGUOUS);
        }
        if(Math.abs(best.x)==rx||Math.abs(best.y)==ry)return best.fail(Status.EDGE);
        return best;
    }
    /** Searches about 12 percent in each direction, validating a reverse match for each box. */
    public static Result match(Frame source,Frame target,SelectionPreset preset){
        if(preset.size()==0)throw new IllegalArgumentException("No regions");
        double ratio=(double)source.width*target.height/(target.width*source.height);
        if(ratio<.97||ratio>1.03)return new Result(Status.ASPECT,null);
        int w=Math.min(source.width,target.width),h=Math.min(source.height,target.height);
        double scale=Math.min(1,192d/Math.max(w,h));w=(int)Math.round(w*scale);h=(int)Math.round(h*scale);
        if(Math.min(w,h)<20)return new Result(Status.TOO_SMALL,null);
        float[] a=source.sample(w,h),b=target.sample(w,h);
        Selection[] regions=preset.selections();
        for(int i=0;i<regions.length;i++){
            Selection q=regions[i];
            int l=(int)(q.left*w),t=(int)(q.top*h),r=(int)Math.ceil(q.right*w),d=(int)Math.ceil(q.bottom*h);
            Shift p=locate(a,b,w,h,l,t,r,d);
            if(p.status!=Status.MATCHED)return new Result(p.status,null);
            Shift reverse=locate(b,a,w,h,l+p.x,t+p.y,r+p.x,d+p.y);
            if(reverse.status!=Status.MATCHED||Math.abs(reverse.x+p.x)>1||Math.abs(reverse.y+p.y)>1)
                return new Result(Status.INCONSISTENT,null);
            float dx=p.x/(float)w,dy=p.y/(float)h;
            if(q.left+dx<0||q.top+dy<0||q.right+dx>1||q.bottom+dy>1)return new Result(Status.EDGE,null);
            regions[i]=new Selection(q.left+dx,q.top+dy,q.right+dx,q.bottom+dy,q.protect,q.feather);
        }
        return new Result(Status.MATCHED,new SelectionPreset(regions));
    }
}

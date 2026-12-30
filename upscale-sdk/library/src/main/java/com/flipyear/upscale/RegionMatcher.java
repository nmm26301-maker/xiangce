package com.flipyear.upscale;

import java.util.concurrent.CancellationException;

/**
 * Local translation and optional scaling of upright rectangles in a short burst. Input is packed ARGB,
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
        int x,y; float zoom=1; double peak=-2; Status status=Status.MATCHED;
        Shift fail(Status s){status=s;return this;}
    }
    private static Shift locate(float[] a,float[] b,int w,int h,int l,int t,int r,int bottom,float cx,float cy,float zoom){
        Shift best=new Shift();best.zoom=zoom;
        if(r-l<12||bottom-t<12)return best.fail(Status.TOO_SMALL);
        int nx=Math.min(r-l,24),ny=Math.min(bottom-t,24),n=nx*ny;
        int[] index=new int[n];float[] values=new float[n];double mean=0,var=0;
        for(int y=0,k=0;y<ny;y++){
            int iy=t+(2*y+1)*(bottom-t)/(2*ny);
            for(int x=0;x<nx;x++,k++){
                index[k]=iy*w+l+(2*x+1)*(r-l)/(2*nx);
                int ix=index[k]-iy*w;
                values[k]=zoom==1?a[index[k]]:value(a,w,h,cx-.5f+(ix+.5f-cx)/zoom,cy-.5f+(iy+.5f-cy)/zoom);
                mean+=values[k];
            }
        }
        mean/=n;
        for(int i=0;i<n;i++){values[i]=(float)(values[i]-mean);var+=values[i]*values[i];}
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
        best.peak=peak;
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
    // Resample only the few hundred template points used in each candidate.
    private static float value(float[] a,int w,int h,float x,float y){
        x=Math.max(0,Math.min(w-1,x));y=Math.max(0,Math.min(h-1,y));
        int l=(int)x,r=Math.min(w-1,l+1),t=(int)y*w,b=Math.min((h-1)*w,t+w);
        float u=x-l,v=y-(int)y;
        return (1-v)*(a[t+l]*(1-u)+a[t+r]*u)+v*(a[b+l]*(1-u)+a[b+r]*u);
    }
    private static final float[] ZOOM={.95f,1.05f,.90f,1.10f};
    private static Shift search(float[] a,float[] b,int w,int h,Selection q,boolean resize){
        int l=(int)(q.left*w),t=(int)(q.top*h),r=(int)Math.ceil(q.right*w),d=(int)Math.ceil(q.bottom*h);
        float cx=(q.left+q.right)*w*.5f,cy=(q.top+q.bottom)*h*.5f;
        Shift base=locate(a,b,w,h,l,t,r,d,cx,cy,1);
        if(!resize||base.peak>.996||base.status==Status.FLAT||base.status==Status.TOO_SMALL||
           Math.min(r-l,d-t)<20)return base;
        float hw=(q.right-q.left)*w*.5f,hh=(q.bottom-q.top)*h*.5f;
        Shift[] trials=new Shift[ZOOM.length+1];trials[0]=base;
        Shift best=base;
        for(int i=0;i<ZOOM.length;i++){
            float z=ZOOM[i];
            int x1=(int)Math.floor(cx-z*hw),x2=(int)Math.ceil(cx+z*hw);
            int y1=(int)Math.floor(cy-z*hh),y2=(int)Math.ceil(cy+z*hh);
            if(x1<0||y1<0||x2>w||y2>h)continue;
            Shift s=locate(a,b,w,h,x1,y1,x2,y2,cx,cy,z);
            trials[i+1]=s;
            if(s.peak>best.peak&&s.peak>=.86&&s.peak-base.peak>.012)best=s;
        }
        if(best.status!=Status.MATCHED)return best;
        for(Shift s:trials)if(s!=null&&s!=best&&s.peak>=best.peak-.024&&
                (Math.abs(s.x-best.x)>2||Math.abs(s.y-best.y)>2||
                 (Math.abs(best.zoom-s.zoom)>.075f&&s.peak>=best.peak-.01)))
            return best.fail(Status.AMBIGUOUS);
        return best;
    }
    /** Retains translation-only behavior for existing callers. */
    public static Result match(Frame source,Frame target,SelectionPreset preset){
        return matchInternal(source,target,preset,false);
    }
    /** Also compares uniform scales 90, 95, 105 and 110 percent for each rectangle. */
    public static Result matchWithScale(Frame source,Frame target,SelectionPreset preset){
        return matchInternal(source,target,preset,true);
    }
    private static Result matchInternal(Frame source,Frame target,SelectionPreset preset,boolean resize){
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
            Shift p=search(a,b,w,h,q,resize);
            if(p.status!=Status.MATCHED)return new Result(p.status,null);
            float cx=(q.left+q.right)*w*.5f+p.x,cy=(q.top+q.bottom)*h*.5f+p.y;
            if(l+p.x<0||r+p.x>w||t+p.y<0||d+p.y>h)return new Result(Status.EDGE,null);
            Shift reverse=locate(b,a,w,h,l+p.x,t+p.y,r+p.x,d+p.y,cx,cy,1f/p.zoom);
            if(reverse.status!=Status.MATCHED||Math.abs(reverse.x+p.x)>1||Math.abs(reverse.y+p.y)>1)
                return new Result(Status.INCONSISTENT,null);
            float dx=p.x/(float)w,dy=p.y/(float)h;
            float gx=(q.right-q.left)*(p.zoom-1)*.5f,gy=(q.bottom-q.top)*(p.zoom-1)*.5f;
            float left=q.left+dx-gx,top=q.top+dy-gy,right=q.right+dx+gx,bottom=q.bottom+dy+gy;
            if(left<0||top<0||right>1||bottom>1)return new Result(Status.EDGE,null);
            regions[i]=new Selection(left,top,right,bottom,q.protect,q.feather);
        }
        return new Result(Status.MATCHED,new SelectionPreset(regions));
    }
}

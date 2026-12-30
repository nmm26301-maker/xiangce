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
        /** Clockwise rotation of the source relative to the upright target coordinates. Zero on rejection. */
        public final int rotationDegrees;
        private final double quality;
        private Result(Status s,SelectionPreset p){this(s,p,0,-1);}
        private Result(Status s,SelectionPreset p,int angle,double score){
            status=s;preset=p;rotationDegrees=angle;quality=score;
        }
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
        return locate(a,b,w,h,l,t,r,bottom,cx,cy,zoom,24);
    }
    private static Shift locate(float[] a,float[] b,int w,int h,int l,int t,int r,int bottom,float cx,float cy,float zoom,int samples){
        Shift best=new Shift();best.zoom=zoom;
        if(r-l<12||bottom-t<12)return best.fail(Status.TOO_SMALL);
        int nx=Math.min(r-l,samples),ny=Math.min(bottom-t,samples),n=nx*ny;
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
    private static final int[] TILTS={-3,3,-6,6,-9,9};
    /** Try quarter turns and slight camera roll. Images are never modified.
     *  All rectangles share the same angle but retain their own translation/scale.
     *  An inclined rectangle is returned as its enclosing upright rectangle.
     */
    public static Result matchWithRotation(Frame source,Frame target,SelectionPreset preset){
        if(preset.size()==0)throw new IllegalArgumentException("No regions");
        Result failure=new Result(Status.ASPECT,null),winner=null;
        for(int turn=0;turn<4;turn++){
            checkCancelled();
            boolean swap=(turn&1)!=0;
            int sw=swap?source.height:source.width,sh=swap?source.width:source.height;
            double ratio=(double)sw*target.height/(target.width*sh);
            if(ratio<.97||ratio>1.03)continue;
            int w=Math.min(sw,target.width),h=Math.min(sh,target.height);
            double scale=Math.min(1,192d/Math.max(w,h));w=(int)Math.round(w*scale);h=(int)Math.round(h*scale);
            if(Math.min(w,h)<20)return new Result(Status.TOO_SMALL,null);
            int iw=swap?h:w,ih=swap?w:h;
            float[] a=source.sample(iw,ih),b=target.sample(w,h);
            float[] oriented=turn==0?a:new float[w*h];
            if(turn!=0)for(int y=0;y<ih;y++)for(int x=0;x<iw;x++){
                int dst=turn==1?x*w+ih-1-y:turn==2?(ih-1-y)*w+iw-1-x:(iw-1-x)*w+y;
                oriented[dst]=a[y*iw+x];
            }
            Selection[] areas=preset.selections();
            for(int i=0;i<areas.length;i++){
                Selection q=areas[i];
                float l=q.left,t=q.top,r=q.right,d=q.bottom;
                if(turn==1){l=1-q.bottom;t=q.left;r=1-q.top;d=q.right;}
                if(turn==2){l=1-q.right;t=1-q.bottom;r=1-q.left;d=1-q.top;}
                if(turn==3){l=q.top;t=1-q.right;r=q.bottom;d=1-q.left;}
                if(!(l<r&&t<d))return new Result(Status.TOO_SMALL,null);
                areas[i]=new Selection(l,t,r,d,q.protect,q.feather);
            }
            int degrees=turn==3?-90:turn*90;
            Result straight=verify(oriented,b,w,h,areas.clone(),true,degrees);
            if(failure.status==Status.ASPECT)failure=straight;
            Result best=straight;
            // Rank small angles using a sparse patch before expensive multi-scale verification.
            if(straight.quality<.994&&straight.status!=Status.TOO_SMALL&&straight.status!=Status.FLAT){
                int anchor=0;
                for(int i=1;i<areas.length;i++)if(area(areas[i])>area(areas[anchor]))anchor=i;
                float[] warped=new float[w*h];
                for(int tilt:TILTS){
                    checkCancelled();
                    double theta=Math.toRadians(tilt);
                    float c=(float)Math.cos(theta),s=(float)Math.sin(theta);
                    Selection[] shifted=incline(areas,w,h,c,s);
                    if(shifted==null)continue;
                    Selection q=shifted[anchor];
                    int l=(int)(q.left*w),t=(int)(q.top*h),r=(int)Math.ceil(q.right*w),d=(int)Math.ceil(q.bottom*h);
                    if(Math.min(r-l,d-t)<20)continue;
                    for(int y=0;y<h;y++)for(int x=0;x<w;x++){
                        float u=x+.5f-w*.5f,v=y+.5f-h*.5f;
                        warped[y*w+x]=value(oriented,w,h,c*u+s*v+(w-1)*.5f,c*v-s*u+(h-1)*.5f);
                    }
                    Shift initial=locate(warped,b,w,h,l,t,r,d,0,0,1,12);
                    if(initial.peak<.73||initial.peak<best.quality-.08)continue;
                    int angle=degrees+tilt;if(angle>180)angle-=360;
                    Result candidate=verify(warped,b,w,h,shifted,true,angle);
                    if(candidate.quality>=(straight.status==Status.AMBIGUOUS?.98:.87)&&candidate.quality>best.quality+.012)best=candidate;
                }
            }
            if(best.status!=Status.MATCHED)continue;
            if(winner!=null&&Math.abs(winner.quality-best.quality)<.035)return new Result(Status.AMBIGUOUS,null);
            if(winner==null||best.quality>winner.quality)winner=best;
        }
        return winner!=null?winner:failure;
    }
    private static void checkCancelled(){
        if(Thread.currentThread().isInterrupted())throw new CancellationException();
    }
    private static float area(Selection q){return (q.right-q.left)*(q.bottom-q.top);}
    private static Selection[] incline(Selection[] input,int w,int h,float c,float s){
        Selection[] out=new Selection[input.length];
        for(int i=0;i<input.length;i++){
            Selection q=input[i];
            float x=(q.left+q.right-1)*w*.5f,y=(q.top+q.bottom-1)*h*.5f;
            float cx=(c*x-s*y)/w+.5f,cy=(s*x+c*y)/h+.5f;
            float hw=(q.right-q.left)*w*.5f,hh=(q.bottom-q.top)*h*.5f;
            float dx=(c*hw+Math.abs(s)*hh)/w,dy=(Math.abs(s)*hw+c*hh)/h;
            if(cx-dx<0||cy-dy<0||cx+dx>1||cy+dy>1)return null;
            out[i]=new Selection(cx-dx,cy-dy,cx+dx,cy+dy,q.protect,q.feather);
        }
        return out;
    }
    private static Result matchInternal(Frame source,Frame target,SelectionPreset preset,boolean resize){
        if(preset.size()==0)throw new IllegalArgumentException("No regions");
        double ratio=(double)source.width*target.height/(target.width*source.height);
        if(ratio<.97||ratio>1.03)return new Result(Status.ASPECT,null);
        int w=Math.min(source.width,target.width),h=Math.min(source.height,target.height);
        double scale=Math.min(1,192d/Math.max(w,h));w=(int)Math.round(w*scale);h=(int)Math.round(h*scale);
        if(Math.min(w,h)<20)return new Result(Status.TOO_SMALL,null);
        float[] a=source.sample(w,h),b=target.sample(w,h);
        return verify(a,b,w,h,preset.selections(),resize,0);
    }
    private static Result verify(float[] a,float[] b,int w,int h,Selection[] regions,boolean resize,int angle){
        double quality=1;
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
            quality=Math.min(quality,Math.min(p.peak,reverse.peak));
            float dx=p.x/(float)w,dy=p.y/(float)h;
            float gx=(q.right-q.left)*(p.zoom-1)*.5f,gy=(q.bottom-q.top)*(p.zoom-1)*.5f;
            float left=q.left+dx-gx,top=q.top+dy-gy,right=q.right+dx+gx,bottom=q.bottom+dy+gy;
            if(left<0||top<0||right>1||bottom>1)return new Result(Status.EDGE,null);
            regions[i]=new Selection(left,top,right,bottom,q.protect,q.feather);
        }
        return new Result(Status.MATCHED,new SelectionPreset(regions),angle,quality);
    }
}

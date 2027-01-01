package com.flipyear.album;

import ai.onnxruntime.*;
import java.nio.FloatBuffer;
import java.util.Collections;

/** Output tiles share the same sampling lattice. No reference image or remote service required. */
final class FabricDetail {
    interface Sink { void write(int[] rgba,int left,int top,int w,int h,int done,int count) throws Exception; }
    interface Stop { boolean stopped(); }
    private static final int PAD=34;
    private static final float[] encode=new float[256],decode=new float[4097];
    static {
        for(int i=0;i<256;i++){
            float t=i/255f;
            encode[i]=.37f*t+.63f*t*t*t*t;
        }
        int j=0;
        for(int i=0;i<decode.length;i++){
            float t=i/4096f;
            while(j<254 && encode[j+1]<t)j++;
            decode[i]=j+(t-encode[j])/(encode[j+1]-encode[j]);
        }
    }
    private static int clamp(int x,int n){return Math.max(0,Math.min(n-1,x));}
    private static float unit(float x){return Math.max(0f,Math.min(1f,x));}
    private static float luma(int c){return ((c>>16&255)*54+(c>>8&255)*183+(c&255)*19)/256f;}
    private static float sample(float[] a,int i,float x,float y,int w){
        return (1-y)*(a[i]*(1-x)+a[i+1]*x)+y*(a[i+w]*(1-x)+a[i+w+1]*x);
    }
    private static float cross(float[] a,int i,int r,int w){
        return .25f*(a[i-r]+a[i+r]+a[i-w*r]+a[i+w*r]);
    }
    private static int mix(float a,float b,float amount){return clamp(Math.round(a+amount*(b-a)),256);}
    // Pull implausible high-contrast predictions back toward the source, especially in
    // dark and warm areas. Work on the same lattice for both whole-image and tiled use.
    static void protect(int[] src,int width,int height,int[] out,int left,int top,int ow,int oh,int s){
        for(int j=0;j<oh;j++)for(int i=0;i<ow;i++){
            float u=(left+i+.5f)/s-.5f,v=(top+j+.5f)/s-.5f;
            int ix=(int)Math.floor(u),iy=(int)Math.floor(v);
            u-=ix;v-=iy;
            int x0=clamp(ix,width),x1=clamp(ix+1,width);
            int a=clamp(iy,height)*width,b=clamp(iy+1,height)*width;
            int c00=src[a+x0],c10=src[a+x1],c01=src[b+x0],c11=src[b+x1];
            int k=j*ow+i,model=out[k];
            float r=bilinear(c00,c10,c01,c11,16,u,v);
            float g=bilinear(c00,c10,c01,c11,8,u,v);
            float blue=bilinear(c00,c10,c01,c11,0,u,v);
            float y=.2126f*r+.7152f*g+.0722f*blue;
            float difference=Math.abs(luma(model)-y);
            float pale=unit((y-134)/61)*unit((50-Math.abs(r-blue))/27);
            float base=.42f+.23f*unit((y-30)/90);
            float trust=(base+(1-base)*pale)/(1+difference*difference/1640);
            out[k]=(model&0xff000000)|(mix(r,model>>16&255,trust)<<16)
                |(mix(g,model>>8&255,trust)<<8)|mix(blue,model&255,trust);
        }
    }
    private static float bilinear(int a,int b,int c,int d,int shift,float u,float v){
        return ((a>>shift&255)*(1-u)+(b>>shift&255)*u)*(1-v)
             + ((c>>shift&255)*(1-u)+(d>>shift&255)*u)*v;
    }
    // Directional enhancement follows the protected neural output.
    // Compare opposing samples along each thread and across it. Work from a source halo
    // so that lines crossing an output tile do not receive a different correction.
    static void threads(int[] src,int width,int height,int[] out,int left,int top,int w,int h,int s,float amount){
        int nx=w/s+6,ny=h/s+6;
        float[] y=new float[nx*ny],gain=new float[nx*ny];
        for(int j=0;j<ny;j++)for(int i=0;i<nx;i++)
            y[j*nx+i]=luma(src[clamp(top/s+j-3,height)*width+clamp(left/s+i-3,width)]);
        int[] across={nx,1,nx+1,nx-1},along={1,nx,nx-1,nx+1};
        for(int j=2;j<ny-2;j++)for(int i=2;i<nx-2;i++){
            int k=j*nx+i;
            float center=y[k];if(center<147)continue;
            float detail=0,weight=0;
            for(int q=0;q<4;q++){
                int a=along[q],b=across[q];
                float near=.5f*(y[k-a]+y[k+a]);
                float side=.5f*(y[k-b]+y[k+b]);
                float far=.5f*(y[k-2*b]+y[k+2*b]);
                float step=Math.abs(y[k-b]-y[k+b]),hop=Math.abs(y[k-a]-y[k+a]);
                float ridge=center-.55f*side-.45f*far;
                float flow=near-.25f*(y[k-a-b]+y[k+a-b]+y[k-a+b]+y[k+a+b]);
                float score=1f/(1f+(step*step+hop*hop+3*(near-center)*(near-center))/135f);
                float same=unit((flow*ridge+2)/10);
                float value=(.75f+.25f*same)*ridge+same*.46f*flow;
                detail+=score*value;weight+=score;
            }
            gain[k]=detail/(weight+.65f);
        }
        for(int j=0;j<h;j++)for(int i=0;i<w;i++){
            int p=j*w+i,c=out[p],r=c>>16&255,g=c>>8&255,b=c&255;
            float v=luma(c),mask=unit((v-157)/41)*unit((46-Math.abs(r-b))/22);
            if(mask==0)continue;
            float fx=3+(i+.5f)/s-.5f,fy=3+(j+.5f)/s-.5f;
            int k=(int)fy*nx+(int)fx;
            fx-=(int)fx;fy-=(int)fy;
            float line=sample(gain,k,fx,fy,nx),original=sample(y,k,fx,fy,nx);
            float boost=1.8f*line/(1+line*line/70);
            float hot=unit((v-231)/19)*unit((v-original)/12);
            float change=boost*(boost>0?unit((249-v)/19):1)-hot*Math.min(9,(v-original)*.48f);
            int add=Math.round(mask*amount*change);
            out[p]=(c&0xff000000)|(clamp(r+add,256)<<16)|(clamp(g+add,256)<<8)|clamp(b+add,256);
        }
    }
    static void run(String model,int[] src,int width,int height,int scale,float amount,int tile,int threads,
                    Sink output,Stop stop)throws Exception{
        runSelected(model,src,width,height,scale,amount,tile,threads,output,stop,null);
    }
    static void runSelected(String model,int[] src,int width,int height,int scale,float amount,int tile,int threads,
                    Sink output,Stop stop,int[] selected)throws Exception{
        if((scale!=2&&scale!=4)||width<1||height<1||src.length!=width*height||tile<8||tile>256)
            throw new IllegalArgumentException("尺寸无效");
        OrtEnvironment env=OrtEnvironment.getEnvironment();
        int columns=(width+tile-1)/tile;
        int count=selected==null?columns*((height+tile-1)/tile):selected.length;
        if(count==0)return;
        try(OrtSession.SessionOptions opt=new OrtSession.SessionOptions()){
            opt.setIntraOpNumThreads(threads);opt.setInterOpNumThreads(1);
            opt.setCPUArenaAllocator(false);
            try(OrtSession session=env.createSession(model,opt)){
                for(int index=0;index<count;index++){
                    int id=selected==null?index:selected[index];
                    int x=(id%columns)*tile,y=(id/columns)*tile;
                    if(stop.stopped()||Thread.currentThread().isInterrupted())throw new InterruptedException("已停止处理");
                    int halo=selected==null?0:12;
                    int right=Math.min(width,x+tile+halo),bottom=Math.min(height,y+tile+halo);
                    x=Math.max(0,x-halo);y=Math.max(0,y-halo);
                    int w=right-x,h=bottom-y;
                    int[] pixels=block(env,session,src,width,height,x,y,w,h,scale,amount);
                    protect(src,width,height,pixels,x*scale,y*scale,w*scale,h*scale,scale);
                    threads(src,width,height,pixels,x*scale,y*scale,w*scale,h*scale,scale,amount);
                    output.write(pixels,x*scale,y*scale,w*scale,h*scale,index+1,count);
                }
            }
        }
    }
    private static int[] block(OrtEnvironment env,OrtSession session,int[] src,int width,int height,
                               int x,int y,int w,int h,int s,float amount)throws Exception{
        int nx=w+2*PAD,ny=h+2*PAD,n=nx*ny;
        float[] input=new float[3*n],lum=new float[n],rgb=new float[3*n],detail=new float[n];
        for(int j=0;j<ny;j++)for(int i=0;i<nx;i++){
            int k=j*nx+i,c=src[clamp(y+j-PAD,height)*width+clamp(x+i-PAD,width)];
            lum[k]=luma(c);
            for(int t=0;t<3;t++)rgb[t*n+k]=c>>(16-8*t)&255;
        }
        // Protect thin, pale structures from the model's denoising. Keep step edges bounded.
        for(int k=0;k<n;k++){
            float d=0;
            if(k>=nx*3 && k<n-nx*3 && k%nx>=3 && k%nx<nx-3){
                float a=lum[k]-cross(lum,k,1,nx),b=lum[k]-cross(lum,k,3,nx);
                float neutral=unit((50-Math.abs(rgb[k]-rgb[k+2*n]))/29);
                float mask=unit((lum[k]-138)/60)*(.2f+.8f*neutral);
                d=mask*(.73f*a+.38f*b)/(1f+(a*a+b*b)/170f);
            }
            detail[k]=d;
            for(int t=0;t<3;t++)input[k+t*n]=encode[clamp(Math.round(rgb[k+t*n]+d),256)];
        }
        int border=4,ow=w*s,oh=h*s,stride=ow+2*border,plane=stride*(oh+2*border);
        float[] sr=new float[3*plane],sy=new float[plane];
        try(OnnxTensor tensor=OnnxTensor.createTensor(env,FloatBuffer.wrap(input),new long[]{1,3,ny,nx});
            OrtSession.Result result=session.run(Collections.singletonMap("input",tensor))){
            OnnxTensor value=(OnnxTensor)result.get(0);
            long[] shape=value.getInfo().getShape();
            if(shape.length!=4||shape[1]!=3||shape[2]!=ny*4||shape[3]!=nx*4)throw new IllegalStateException("超分模型尺寸异常");
            FloatBuffer raw=value.getFloatBuffer();
            for(int j=0;j<oh+2*border;j++)for(int i=0;i<stride;i++){
                int p=(4*PAD+(j-border)*(4/s))*nx*4+4*PAD+(i-border)*(4/s),k=j*stride+i;
                for(int t=0;t<3;t++,p+=n*16){
                    float v=raw.get(p);
                    if(s==2)v=(v+raw.get(p+1)+raw.get(p+4*nx)+raw.get(p+4*nx+1))*.25f;
                    sr[k+t*plane]=decode[clamp(Math.round(v*4096),4097)];
                }
                sy[k]=.2126f*sr[k]+.7152f*sr[k+plane]+.0722f*sr[k+2*plane];
            }
        }
        int[] out=new int[ow*oh];
        for(int j=0;j<oh;j++)for(int i=0;i<ow;i++){
            int k=(j+border)*stride+i+border;
            float u=(i+.5f)/s+PAD-.5f,v=(j+.5f)/s+PAD-.5f;
            int l=(int)v*nx+(int)u;u-=(int)u;v-=(int)v;
            float fine=sy[k]-cross(sy,k,s/2,stride),mid=sy[k]-cross(sy,k,s,stride);
            float guard=unit((sy[k]-132)/65)*unit((51-Math.abs(sr[k]-sr[k+2*plane]))/27);
            float boost=(.52f*fine+.29f*mid)*(.4f+guard)/(1f+(fine*fine+mid*mid)/185f);
            float delta=boost+.16f*sample(detail,l,u,v,nx);
            int color=src[(y+j/s)*width+x+i/s]&0xff000000;
            for(int t=0;t<3;t++){
                float base=sample(rgb,l+n*t,u,v,nx);
                color|=mix(base,sr[k+plane*t]+delta,amount)<<(16-t*8);
            }
            out[j*ow+i]=color;
        }
        return out;
    }
}

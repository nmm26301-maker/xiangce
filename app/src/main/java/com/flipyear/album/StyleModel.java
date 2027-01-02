package com.flipyear.album;

import java.io.*;
import java.util.*;

/** Small trainable regression models. Each exemplar is a learned transform, not a stored photograph. */
final class StyleModel {
    static final int FEATURES=5, BINS=9, LIMIT=64, OLD_MAGIC=0x46595332, CURVE_MAGIC=0x46595333, MAGIC=0x46595334;
    static final class Sample {
        final float[] stats;
        final float[][] coeff,tone;
        final float detail;
        final float[] groups;
        final boolean paired;
        final long id;
        Sample(float[] s,float[][] c,float d,boolean p,long id){this(s,c,new float[3][BINS],d,p,id);}
        Sample(float[] s,float[][] c,float[][] t,float d,boolean p,long id){this(s,c,t,d,uniform(d),p,id);}
        Sample(float[] s,float[][] c,float[][] t,float d,float[] g,boolean p,long id){stats=s;coeff=c;tone=t;detail=d;groups=g;paired=p;this.id=id;}
    }
    private static float[] uniform(float d){float[] a=new float[TexturePolicy.GROUPS];Arrays.fill(a,d);return a;}
    static float clamp(float x,float a,float b){return Math.max(a,Math.min(b,x));}
    static float[] stats(int[] p,int w,int h){
        double sum=0,sq=0,chroma=0,edge=0;int n=0,kstep=Math.max(1,Math.max(w,h)/200);
        for(int y=1;y<h-1;y+=kstep)for(int x=1;x<w-1;x+=kstep){
            int k=y*w+x,q=p[k];if((q>>>24)<220)continue;
            float a=AutoPlan.y(q)/255f;sum+=a;sq+=a*a;chroma+=AutoPlan.spread(q)/255f;
            edge+=(Math.abs(AutoPlan.y(p[k-1])-AutoPlan.y(p[k+1]))+Math.abs(AutoPlan.y(p[k-w])-AutoPlan.y(p[k+w])))/510f;n++;
        }
        if(n<16)throw new IllegalArgumentException("可用于学习的图像像素不足");
        float m=(float)(sum/n);return new float[]{m,(float)Math.sqrt(Math.max(0,sq/n-m*m)),(float)(chroma/n),(float)(edge/n)};
    }
    private static float channel(int c,int ch){return (c>>>(16-8*ch)&255)/255f;}
    private static void vector(int p,float[] v){v[0]=1;v[1]=channel(p,0);v[2]=channel(p,1);v[3]=channel(p,2);float y=AutoPlan.y(p)/255f;v[4]=y*y;}
    private static int smooth(int[] p,int k,int w){
        int a=p[k],l=p[k-1],r=p[k+1],t=p[k-w],b=p[k+w],out=0xff000000;
        for(int b0=0;b0<=16;b0+=8)out|=(((a>>b0&255)*4+(l>>b0&255)+(r>>b0&255)+(t>>b0&255)+(b>>b0&255)+4)/8)<<b0;return out;
    }
    static Sample fit(int[] src,int[] ref,int w,int h,boolean paired){
        if(src.length!=w*h||(paired&&(ref==null||ref.length!=src.length)))throw new IllegalArgumentException("样本尺寸不一致");
        float[] s=stats(src,w,h);long id=1469598103934665603L;
        for(int i=0;i<src.length;i+=Math.max(1,src.length/8192)){id=(id^src[i])*1099511628211L;if(paired)id=(id^ref[i])*1099511628211L;}
        float[][] out=new float[3][FEATURES];for(int c=0;c<3;c++)out[c][c+1]=1;
        if(!paired)return new Sample(s,out,1,false,id);
        // Compare coarse luminance structure before estimating changes. Strongly mismatched scenes must not train.
        float[] t=stats(ref,w,h);double corr=0,xx=0,yy=0,local=0,localX=0,localY=0;
        double[][] matrix=new double[FEATURES][FEATURES],rhs=new double[3][FEATURES];
        float[] v=new float[FEATURES];double ea=0,eb=0;int n=0;double[] localA=new double[TexturePolicy.GROUPS],localB=new double[TexturePolicy.GROUPS];
        int step=Math.max(1,Math.max(w,h)/200);
        for(int y=2;y<h-2;y+=step)for(int x=2;x<w-2;x+=step){
            int k=y*w+x;if((src[k]>>>24)<220||(ref[k]>>>24)<220)continue;
            int a=smooth(src,k,w),b=smooth(ref,k,w);
            double u=AutoPlan.y(a)/255.0-s[0],q=AutoPlan.y(b)/255.0-t[0];corr+=u*q;xx+=u*u;yy+=q*q;
            int ax=AutoPlan.y(src[k+2])-AutoPlan.y(src[k-2]), ay=AutoPlan.y(src[k+2*w])-AutoPlan.y(src[k-2*w]);
            int bx=AutoPlan.y(ref[k+2])-AutoPlan.y(ref[k-2]), by=AutoPlan.y(ref[k+2*w])-AutoPlan.y(ref[k-2*w]);
            local+=ax*bx+ay*by;localX+=ax*ax+ay*ay;localY+=bx*bx+by*by;
            vector(a,v);
            for(int i=0;i<FEATURES;i++){
                for(int j=0;j<FEATURES;j++)matrix[i][j]+=v[i]*v[j];
                for(int c=0;c<3;c++)rhs[c][i]+=v[i]*channel(b,c);
            }
            float da=AutoPlan.y(src[k])-AutoPlan.y(a),db=AutoPlan.y(ref[k])-AutoPlan.y(b);
            if(Math.abs(da)>2&&Math.abs(da)<35&&Math.signum(da)==Math.signum(db)){
                ea+=Math.abs(da);eb+=Math.min(45,Math.abs(db));

            }
            // Integer source pixels can hide a fractional curvature after smoothing.
            // Measure the signed four-neighbour ridge directly for the local material gains.
            float ca=AutoPlan.y(src[k])-.25f*(AutoPlan.y(src[k-1])+AutoPlan.y(src[k+1])+AutoPlan.y(src[k-w])+AutoPlan.y(src[k+w]));
            float cb=AutoPlan.y(ref[k])-.25f*(AutoPlan.y(ref[k-1])+AutoPlan.y(ref[k+1])+AutoPlan.y(ref[k-w])+AutoPlan.y(ref[k+w]));
            if(Math.abs(ca)>1.1f&&Math.abs(ca)<32&&(Math.signum(ca)==Math.signum(cb)||Math.abs(cb)<1)){
                int type=TexturePolicy.group(src[k]);localA[type]+=Math.abs(ca);localB[type]+=Math.min(45,Math.abs(cb));
            }
            n++;
        }
        if(n<80||corr/Math.sqrt(Math.max(1e-9,xx*yy))<.79 || local/Math.sqrt(Math.max(1,localX*localY))<.36)
            throw new IllegalArgumentException("原图和精修图的构图或纹理位置差异过大，请选择同一张照片的前后版本");
        // Regularize toward identity to avoid extreme color casts on unseen colors.
        double reg=n*.006;
        for(int i=0;i<FEATURES;i++){matrix[i][i]+=reg;for(int c=0;c<3;c++)rhs[c][i]+=reg*(i==c+1?1:0);}
        for(int c=0;c<3;c++){
            double[][] a=new double[FEATURES][FEATURES+1];
            for(int i=0;i<FEATURES;i++){System.arraycopy(matrix[i],0,a[i],0,FEATURES);a[i][FEATURES]=rhs[c][i];}
            for(int i=0;i<FEATURES;i++){
                int p=i;for(int j=i+1;j<FEATURES;j++)if(Math.abs(a[j][i])>Math.abs(a[p][i]))p=j;
                double[] swap=a[p];a[p]=a[i];a[i]=swap;double d=a[i][i];for(int j=i;j<=FEATURES;j++)a[i][j]/=d;
                for(int r=0;r<FEATURES;r++)if(r!=i){double m=a[r][i];for(int j=i;j<=FEATURES;j++)a[r][j]-=m*a[i][j];}
            }
            for(int i=0;i<FEATURES;i++)out[c][i]=clamp((float)a[i][FEATURES],-1.5f,2.5f);
        }
        // Learn remaining nonlinear tone differences in overlapping luminance bins.
        // The regression is kept as the stable base; sparse bins shrink back to zero.
        double[][] residual=new double[3][BINS];double[] counts=new double[BINS];
        for(int y=2;y<h-2;y+=step)for(int x=2;x<w-2;x+=step){
            int k=y*w+x;if((src[k]>>>24)<220||(ref[k]>>>24)<220)continue;
            int a=smooth(src,k,w),b=smooth(ref,k,w);vector(a,v);
            float f=AutoPlan.y(a)*(BINS-1)/255f;int left=Math.min(BINS-2,(int)f);float blend=f-left;
            counts[left]+=1-blend;counts[left+1]+=blend;
            for(int ch=0;ch<3;ch++){
                float prediction=0;for(int i=0;i<FEATURES;i++)prediction+=out[ch][i]*v[i];
                double err=clamp(channel(b,ch)-prediction,-.12f,.12f);
                residual[ch][left]+=(1-blend)*err;residual[ch][left+1]+=blend*err;
            }
        }
        float[][] tone=new float[3][BINS];double shrink=Math.max(15,n*.008);
        for(int ch=0;ch<3;ch++)for(int i=0;i<BINS;i++){
            int l=Math.max(0,i-1),r=Math.min(BINS-1,i+1);
            tone[ch][i]=clamp((float)((residual[ch][i]+.25*(residual[ch][l]+residual[ch][r]))/(counts[i]+.25*(counts[l]+counts[r])+shrink)),-.09f,.09f);
        }
        float detail=ea>80?clamp((float)(eb/ea),.55f,1.8f):1f;
        float[] gains=uniform(detail);
        // Sparse texture classes return toward the globally learned gain instead of overfitting.
        for(int i=0;i<gains.length;i++)gains[i]=clamp((float)((localB[i]+180*detail)/(localA[i]+180)),.55f,1.8f);
        return new Sample(s,out,tone,detail,gains,true,id);
    }
    static final class Transform {
        final float[][] c=new float[3][FEATURES],tone=new float[3][BINS];
        final float detail,weight; final boolean paired;
        final float[] groups;
        Transform(float[][] coeff,float d,float w,boolean p){this(coeff,new float[3][BINS],d,w,p);}
        Transform(float[][] coeff,float[][] curve,float d,float w,boolean p){this(coeff,curve,d,uniform(d),w,p);}
        Transform(float[][] coeff,float[][] curve,float d,float[] g,float w,boolean p){for(int i=0;i<3;i++){System.arraycopy(coeff[i],0,c[i],0,FEATURES);System.arraycopy(curve[i],0,tone[i],0,BINS);}detail=d;groups=g.clone();weight=w;paired=p;}
        float detailFor(int pixel){return clamp(1+weight*(TexturePolicy.gain(groups,detail,pixel)-1),.55f,1.8f);}
        int apply(int pixel){
            float r=channel(pixel,0),g=channel(pixel,1),b=channel(pixel,2),y=AutoPlan.y(pixel)/255f;
            int rgb=pixel&0xff000000;float f=y*(BINS-1);int left=Math.min(BINS-2,(int)f);float t=f-left;
            for(int k=0;k<3;k++){
                float base=k==0?r:k==1?g:b;float[] row=c[k];
                float next=row[0]+row[1]*r+row[2]*g+row[3]*b+row[4]*y*y+tone[k][left]*(1-t)+tone[k][left+1]*t;
                int ch=Math.round(clamp(base+weight*clamp(next-base,-.18f,.18f),0,1)*255);
                rgb|=ch<<(16-8*k);
            }
            return rgb;
        }
    }
    static Transform choose(List<Sample> samples,float[] s){
        if(samples.isEmpty())return null;
        List<Sample> pairs=new ArrayList<>();for(Sample x:samples)if(x.paired)pairs.add(x);
        if(!pairs.isEmpty()){
            pairs.sort(Comparator.comparingDouble(x->distance(x.stats,s)));
            float[][] c=new float[3][FEATURES],tone=new float[3][BINS];float[] groups=new float[TexturePolicy.GROUPS];double total=0,detail=0;
            for(int i=0;i<Math.min(4,pairs.size());i++){
                Sample q=pairs.get(i);double dist=distance(q.stats,s),w=1/Math.pow(.018+dist,2);total+=w;detail+=w*q.detail;for(int j=0;j<groups.length;j++)groups[j]+=q.groups[j]*w;
                for(int k=0;k<3;k++){for(int j=0;j<FEATURES;j++)c[k][j]+=q.coeff[k][j]*w;for(int j=0;j<BINS;j++)tone[k][j]+=q.tone[k][j]*w;}
            }
            for(int k=0;k<3;k++){for(int j=0;j<FEATURES;j++)c[k][j]/=total;for(int j=0;j<BINS;j++)tone[k][j]/=total;}
            for(int j=0;j<groups.length;j++)groups[j]/=total;
            return new Transform(c,tone,(float)(detail/total),groups,(float)clamp((float)(.80/(1+distance(pairs.get(0).stats,s)*5)),.2f,.8f),true);
        }
        // Unpaired references convey a restrained global brightness and saturation target only.
        float target=0,chroma=0,contrast=0;for(Sample q:samples){target+=q.stats[0];chroma+=q.stats[2];contrast+=q.stats[1];}
        target/=samples.size();chroma/=samples.size();contrast/=samples.size();float gain=clamp(contrast/Math.max(.08f,s[1]),.88f,1.12f);float sat=clamp(chroma/Math.max(.08f,s[2]),.86f,1.14f),offset=clamp(target-s[0],-.09f,.09f);
        float[][] c=new float[3][FEATURES];float[] l={.2126f,.7152f,.0722f};
        for(int k=0;k<3;k++){c[k][0]=offset+(1-gain)*s[0];for(int j=0;j<3;j++)c[k][j]=gain*((1-sat)*l[j]+(k==j?sat:0));}
        return new Transform(c,1,.45f,false);
    }
    private static double distance(float[] a,float[] b){
        double d=0;for(int i=0;i<4;i++){double q=(a[i]-b[i])*(i==3?3:1);d+=q*q;}return d;
    }
    static List<Sample> read(InputStream raw)throws IOException{
        DataInputStream in=new DataInputStream(new BufferedInputStream(raw));int version=in.readInt();if(version!=MAGIC&&version!=CURVE_MAGIC&&version!=OLD_MAGIC)throw new IOException("学习备份版本不支持");
        int n=in.readInt();if(n<0||n>LIMIT)throw new IOException("学习样本数量无效");List<Sample> result=new ArrayList<>();
        for(int i=0;i<n;i++){
            long id=in.readLong();boolean paired=in.readBoolean();float[] s=new float[4];float[][] c=new float[3][FEATURES];
            for(int j=0;j<4;j++){s[j]=in.readFloat();if(!Float.isFinite(s[j])||s[j]<0||s[j]>1)throw new IOException("样本特征无效");}
            for(float[] row:c)for(int j=0;j<FEATURES;j++){row[j]=in.readFloat();if(!Float.isFinite(row[j])||Math.abs(row[j])>3)throw new IOException("样本参数无效");}
            float d=in.readFloat();if(!Float.isFinite(d)||d<.5f||d>2)throw new IOException("细节参数无效");float[][] tone=new float[3][BINS];if(version!=OLD_MAGIC)for(float[] row:tone)for(int j=0;j<BINS;j++){
                row[j]=in.readFloat();if(!Float.isFinite(row[j])||Math.abs(row[j])>.10f)throw new IOException("色阶参数无效");}
            float[] groups=uniform(d);if(version==MAGIC)for(int j=0;j<groups.length;j++){
                groups[j]=in.readFloat();if(!Float.isFinite(groups[j])||groups[j]<.5f||groups[j]>2f)throw new IOException("纹理学习参数无效");}
            result.add(new Sample(s,c,tone,d,groups,paired,id));
        }
        if(in.read()!=-1)throw new IOException("学习备份存在额外数据");return result;
    }
    static void write(OutputStream raw,List<Sample> samples)throws IOException{
        DataOutputStream out=new DataOutputStream(new BufferedOutputStream(raw));out.writeInt(MAGIC);out.writeInt(samples.size());
        for(Sample q:samples){out.writeLong(q.id);out.writeBoolean(q.paired);for(float x:q.stats)out.writeFloat(x);for(float[] row:q.coeff)for(float x:row)out.writeFloat(x);out.writeFloat(q.detail);for(float[] row:q.tone)for(float x:row)out.writeFloat(x);for(float g:q.groups)out.writeFloat(g);}
        out.flush();
    }
    static synchronized List<Sample> load(File file)throws IOException{if(!file.isFile())return new ArrayList<>();try(InputStream in=new FileInputStream(file)){return read(in);}}
    static synchronized void merge(File file,List<Sample> incoming)throws IOException{
        List<Sample> existing=load(file);for(Sample q:incoming){existing.removeIf(x->x.id==q.id);existing.add(q);}
        while(existing.size()>LIMIT)existing.remove(0);
        File parent=file.getParentFile();if(!parent.isDirectory()&&!parent.mkdirs())throw new IOException("学习目录不可用");
        File tmp=File.createTempFile("style-",".part",parent);
        try{try(FileOutputStream out=new FileOutputStream(tmp)){write(out,existing);out.getFD().sync();}if(!tmp.renameTo(file))throw new IOException("无法保存学习参数");}finally{tmp.delete();}
    }
}

package com.flipyear.album;

/** Compare against the aligned, color-corrected input, not a guessed ground truth.
 * The candidate is read and written in rows; only native-sized arrays are allocated.
 */
final class PhotoQuality {
    interface Rows {void read(int y,int[] row);}
    interface Write {void write(int y,int[] row);}
    interface Status {void post(String text);}
    interface Check {void run() throws InterruptedException;}
    static final int TILE=80;
    static final class Report {
        final int checked,protectedRegions,textureRegions;
        final float beforeDrift,afterDrift;
        Report(int all,int guarded,int detail,float a,float b){checked=all;protectedRegions=guarded;textureRegions=detail;beforeDrift=a;afterDrift=b;}
        String label(){return "质量自检 "+checked+" 区 · "+protectedRegions+" 区限制失真 · "+textureRegions+" 区细纹保护";}
    }
    private static int cap(int v){return Math.max(0,Math.min(255,v));}
    private static int lum(int c){return AutoPlan.y(c);}
    private static float unit(float v){return TexturePolicy.unit(v);}
    private static int channelError(int a,int b){return (Math.abs((a>>16&255)-(b>>16&255))+Math.abs((a>>8&255)-(b>>8&255))+Math.abs((a&255)-(b&255)))/3;}
    private static final class Cell {
        double error,edgeA,edgeB,aa,bb,ab,rough,texture;int n;
    }
    private static int average(int a,int b,int c,int d){
        int out=0;for(int bit=0;bit<=24;bit+=8)out|=(((a>>>bit&255)+(b>>>bit&255)+(c>>>bit&255)+(d>>>bit&255)+2)/4)<<bit;return out;
    }
    static Report run(int[] src,int w,int h,int scale,Rows reader,Write writer,boolean noisy,StyleModel.Transform style,Status status,Check check)throws InterruptedException{
        if(w<1||h<1||src.length!=(long)w*h||(scale!=1&&scale!=2))throw new IllegalArgumentException("尺寸不匹配");
        int ow=w*scale,oh=h*scale,cols=(w+TILE-1)/TILE,rows=(h+TILE-1)/TILE;
        Cell[] cells=new Cell[cols*rows];for(int i=0;i<cells.length;i++)cells[i]=new Cell();
        int[] reduced=new int[w*h],a=new int[ow],b=new int[ow];
        byte[] evidence=new byte[w*h];
        for(int y=0;y<h;y++){
            check.run();
            reader.read(y*scale,a);if(scale==2)reader.read(y*2+1,b);
            for(int x=0;x<w;x++){
                int k=y*w+x;
                reduced[k]=scale==1?a[x]:average(a[x*2],a[x*2+1],b[x*2],b[x*2+1]);
                if((src[k]>>>24)<220)continue;
                int l=src[x==0?k:k-1],r=src[x==w-1?k:k+1],t=src[y==0?k:k-w],d=src[y==h-1?k:k+w];
                float support=TexturePolicy.evidence(src[k],l,r,t,d,noisy);
                evidence[k]=(byte)Math.round(support*255);
                if(scale==2&&x%2==0&&y%2==0){
                    int v=lum(reduced[k]),spread=Math.max(Math.max(Math.abs(lum(a[x*2])-v),Math.abs(lum(a[x*2+1])-v)),Math.max(Math.abs(lum(b[x*2])-v),Math.abs(lum(b[x*2+1])-v)));
                    int sourceRange=Math.abs(lum(src[k])-lum(l))+Math.abs(lum(src[k])-lum(r))+Math.abs(lum(src[k])-lum(t))+Math.abs(lum(src[k])-lum(d));
                    cells[(y/TILE)*cols+x/TILE].rough+=Math.max(0,spread-4-sourceRange*.7);
                }
            }
            if((y&127)==0)status.post("核对全图输出 · "+y+" / "+h);
        }
        int guarded=0,textured=0,total=0;double drift=0;
        for(int y=1;y<h-1;y+=2)for(int x=1;x<w-1;x+=2){
            int k=y*w+x;if((src[k]>>>24)<220)continue;
            Cell c=cells[(y/TILE)*cols+x/TILE];c.n++;
            c.error+=channelError(src[k],reduced[k]);
            int ax=lum(src[k+1])-lum(src[k-1]),ay=lum(src[k+w])-lum(src[k-w]);
            int bx=lum(reduced[k+1])-lum(reduced[k-1]),by=lum(reduced[k+w])-lum(reduced[k-w]);
            c.edgeA+=Math.abs(ax)+Math.abs(ay);c.edgeB+=Math.abs(bx)+Math.abs(by);
            c.aa+=ax*(double)ax+ay*(double)ay;c.bb+=bx*(double)bx+by*(double)by;c.ab+=ax*(double)bx+ay*(double)by;
            c.texture+=(evidence[k]&255)/255.0;
        }
        int[] trust=new int[cells.length];
        float[] boost=new float[cells.length];
        for(int i=0;i<cells.length;i++){
            Cell c=cells[i];int n=Math.max(1,c.n);double e=c.error/n;
            double corr=c.ab/Math.sqrt(Math.max(1,c.aa*c.bb));
            double edge=c.edgeA/n,ratio=(c.edgeB+3*n)/(c.edgeA+3*n);
            double rough=c.rough/n,detail=c.texture/n;
            float risk=.0f;
            if(c.n>=8){
                risk+=.74f*unit((float)((e-5)/24));
                if(edge>4)risk+=.65f*unit((float)((.87-corr)/.65));
                risk+=.54f*unit((float)((ratio-1.48)/1.5));
                if(detail>.04)risk+=.28f*unit((float)((.65-ratio)/.35));
                risk+=.45f*unit((float)((rough-1.25)/6));
            }
            trust[i]=Math.round(256*(1-.80f*unit(risk)));
            if(trust[i]<218)guarded++;
            boost[i]=detail>.035&&!noisy?(.45f+.45f*unit((float)(detail*4)))*(trust[i]/256f):0;
            if(boost[i]>0)textured++;
            total+=c.n;drift+=c.error;
        }
        // All output is blended on the actual pixel lattice, never on a shrunken preview.
        LargePng.Axis xx=new LargePng.Axis(w,ow),yy=new LargePng.Axis(h,oh);
        int[] leftCell=new int[ow],rightCell=new int[ow],cellMix=new int[ow];
        for(int x=0;x<ow;x++){
            float q=(x+.5f)/(scale*TILE)-.5f;int l=(int)Math.floor(q);
            leftCell[x]=LargePng.cl(l,cols);rightCell[x]=LargePng.cl(l+1,cols);cellMix[x]=Math.round((q-l)*256);
        }
        int[] previous=new int[ow],current=new int[ow],next=new int[ow],out=new int[ow];reader.read(0,current);System.arraycopy(current,0,previous,0,ow);
        if(oh>1)reader.read(1,next);else System.arraycopy(current,0,next,0,ow);
        double after=0;long changedCount=0;
        for(int y=0;y<oh;y++){
            check.run();
            float cellY=(y+.5f)/(scale*TILE)-.5f;int top=(int)Math.floor(cellY),fy=Math.round((cellY-top)*256);
            int rowA=LargePng.cl(top,rows)*cols,rowB=LargePng.cl(top+1,rows)*cols;
            int y0=yy.left[y]*w,y1=yy.right[y]*w,sy=Math.min(h-1,y/scale)*w;
            for(int x=0;x<ow;x++){
                int base=LargePng.mix(LargePng.mix(src[y0+xx.left[x]],src[y0+xx.right[x]],xx.frac[x]),
                    LargePng.mix(src[y1+xx.left[x]],src[y1+xx.right[x]],xx.frac[x]),yy.frac[y]);
                int k=sy+x/scale,original=src[k],candidate=current[x];
                int l=leftCell[x],r=rightCell[x],fx=cellMix[x];
                int t0=(trust[rowA+l]*(256-fx)+trust[rowA+r]*fx+128)>>8,t1=(trust[rowB+l]*(256-fx)+trust[rowB+r]*fx+128)>>8;
                int amount=(t0*(256-fy)+t1*fy+128)>>8;
                int d=channelError(base,candidate),support=evidence[k]&255;
                // Unexpected chromatic/brightness shifts on smooth source areas are restricted locally.
                if(d>18&&support<45)amount=Math.min(amount,Math.max(72,256-(d-18)*3));
                if((original>>>24)<220)amount=0;
                int c=LargePng.mix(base,candidate,amount),v=lum(c);
                if(support>18&&amount>165&&v>16&&v<247){
                    float tx=(boost[rowA+l]*(256-fx)+boost[rowA+r]*fx)/256f,ty=(boost[rowB+l]*(256-fx)+boost[rowB+r]*fx)/256f;
                    float strength=(tx*(256-fy)+ty*fy)/256f*(support/255f);
                    if(style!=null)strength*=style.detailFor(original);
                    int p=lum(current[x]),horizontal=(lum(current[Math.max(0,x-1)])+lum(current[Math.min(ow-1,x+1)]))/2,
                        vertical=(lum(previous[x])+lum(next[x]))/2;
                    int dh=p-horizontal,dv=p-vertical;
                    int narrow=Math.abs(dh)>Math.abs(dv)?dh:dv;
                    float delta=strength*narrow/(1+Math.abs(narrow)*.10f);
                    int add=Math.round(Math.max(-5,Math.min(5,delta)));
                    c=(c&0xff000000)|cap((c>>16&255)+add)<<16|cap((c>>8&255)+add)<<8|cap((c&255)+add);
                }
                out[x]=c;
                if((x&3)==0&&(y&3)==0){after+=channelError(base,c);changedCount++;}
            }
            writer.write(y,out);
            int[] old=previous;previous=current;current=next;next=old;
            if(y+2<oh)reader.read(y+2,next);else System.arraycopy(current,0,next,0,ow);
            if((y&127)==0)status.post("自适应细纹保护 · "+y+" / "+oh);
        }
        return new Report(cells.length,guarded,textured,(float)(drift/Math.max(1,total)),(float)(after/Math.max(1,changedCount)));
    }
}

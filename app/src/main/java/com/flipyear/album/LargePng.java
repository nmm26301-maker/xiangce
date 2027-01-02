package com.flipyear.album;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Scanline PNG transport for the application's own non-interlaced RGB(A) intermediates. */
final class LargePng {
    static final byte[] SIG={(byte)137,80,78,71,13,10,26,10};
    static final long LIMIT=2600L*1024*1024;
    static void chunk(DataOutputStream out,String name,byte[] data,int len)throws IOException{
        byte[] tag=name.getBytes("US-ASCII");CRC32 crc=new CRC32();crc.update(tag);crc.update(data,0,len);
        out.writeInt(len);out.write(tag);out.write(data,0,len);out.writeInt((int)crc.getValue());
    }
    static final class Writer implements Closeable {
        final DataOutputStream out;final Deflater def=new Deflater(2);
        final DeflaterOutputStream zip;final byte[] row;final int w,h;int n;boolean done;long bytes;
        final byte[] buffer=new byte[65536];int count;
        Writer(File file,int w,int h)throws IOException{
            if(w<1||h<1||w>32768||h>32768)throw new IOException("输出尺寸超限");
            this.w=w;this.h=h;row=new byte[w*4+1];
            out=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(file),65536));
            out.write(SIG);ByteArrayOutputStream b=new ByteArrayOutputStream();DataOutputStream a=new DataOutputStream(b);
            a.writeInt(w);a.writeInt(h);a.write(new byte[]{8,6,0,0,0});chunk(out,"IHDR",b.toByteArray(),13);
            zip=new DeflaterOutputStream(new OutputStream(){
                public void write(int b)throws IOException{buffer[count++]=(byte)b;if(count==buffer.length)flushChunk();}
                public void write(byte[] b,int off,int len)throws IOException{while(len>0){int q=Math.min(len,buffer.length-count);System.arraycopy(b,off,buffer,count,q);off+=q;len-=q;count+=q;if(count==buffer.length)flushChunk();}}
            },def,65536);
        }
        private void flushChunk()throws IOException{if(count>0){bytes+=count+12;if(bytes>LIMIT)throw new IOException("PNG 超过单文件导出安全容量");chunk(out,"IDAT",buffer,count);count=0;}}
        void row(int[] argb,int off)throws IOException{
            if(n>=h||argb.length-off<w)throw new IOException("PNG 行数或宽度错误");
            row[0]=1;int r=0,g=0,b=0,a=0;for(int i=0,j=1;i<w;i++){
                int p=argb[off+i],nr=p>>16&255,ng=p>>8&255,nb=p&255,na=p>>>24;
                row[j++]=(byte)(nr-r);row[j++]=(byte)(ng-g);row[j++]=(byte)(nb-b);row[j++]=(byte)(na-a);r=nr;g=ng;b=nb;a=na;
            }zip.write(row);n++;
        }
        void finish()throws IOException{
            if(n!=h)throw new IOException("PNG 未完成");zip.finish();flushChunk();chunk(out,"IEND",new byte[0],0);out.flush();done=true;
        }
        public void close()throws IOException{try{out.close();}finally{def.end();}}
    }
    static int cl(int x,int n){return Math.max(0,Math.min(n-1,x));}
    static int mix(int a,int b,int t){
        int u=256-t,m=0x00ff00ff;
        int rb=(((a&m)*u+(b&m)*t+0x00800080)>>>8)&m;
        int ag=((((a>>>8)&m)*u+((b>>>8)&m)*t+0x00800080)>>>8)&m;
        return rb|(ag<<8);
    }
    /** Horizontal interpolation is reused for vertically adjacent rows in a smart skip tile. */
    static void interpolateCore(java.util.List<int[]> rows,int first,int[] output,int stride,
                                int gx,int gy,int width,int height,Axis x,Axis y,Runnable check){
        int[] upper=new int[width],lower=new int[width];int a=-1,b=-1;
        for(int j=0;j<height;j++){
            if((j&63)==0)check.run();
            int yy=gy+j,top=y.left[yy],bottom=y.right[yy];
            if(top!=a){
                if(top==b){int[] swap=upper;upper=lower;lower=swap;a=b;b=-1;}
                else{horizontal(rows.get(top-first),upper,gx,width,x);a=top;}
            }
            if(bottom!=b&&bottom!=a){horizontal(rows.get(bottom-first),lower,gx,width,x);b=bottom;}
            int[] bottomRow=bottom==a?upper:lower;int f=y.frac[yy],offset=j*stride+gx;
            for(int i=0;i<width;i++)output[offset+i]=mix(upper[i],bottomRow[i],f);
        }
    }
    private static void horizontal(int[] source,int[] out,int gx,int width,Axis axis){
        for(int i=0;i<width;i++){int xx=gx+i;out[i]=mix(source[axis.left[xx]],source[axis.right[xx]],axis.frac[xx]);}
    }
    static final class Axis {
        final int[] left,right,frac;
        Axis(int src,int dst){
            left=new int[dst];right=new int[dst];frac=new int[dst];
            for(int x=0;x<dst;x++){double q=(x+.5)*src/dst-.5;int l=(int)Math.floor(q);left[x]=cl(l,src);right[x]=cl(l+1,src);frac[x]=(int)Math.round((q-l)*256);}
        }
    }
    static int paeth(int a,int b,int c){int p=a+b-c,da=Math.abs(p-a),db=Math.abs(p-b),dc=Math.abs(p-c);return da<=db&&da<=dc?a:db<=dc?b:c;}
    static final class Reader implements Closeable {
        final DataInputStream in;final InflaterInputStream zip;final Inflater inflater=new Inflater();final int w,h,bpp;byte[] previous,current;int n;
        int remaining;final CRC32 crc=new CRC32();boolean end;
        Reader(File file)throws IOException{
            in=new DataInputStream(new BufferedInputStream(new FileInputStream(file),65536));
            try{
                byte[] sig=new byte[8];in.readFully(sig);if(!Arrays.equals(sig,SIG)||in.readInt()!=13||in.readInt()!=0x49484452)throw new IOException("中间图 PNG 头无效");
                w=in.readInt();h=in.readInt();int depth=in.readUnsignedByte(),color=in.readUnsignedByte();
                bpp=color==6?4:color==2?3:0;
                if(w<1||h<1||w>32768||h>32768||depth!=8||bpp==0||in.readUnsignedByte()!=0||in.readUnsignedByte()!=0||in.readUnsignedByte()!=0)
                    throw new IOException("不支持的中间 PNG");
                int expected=in.readInt();CRC32 header=new CRC32();
                header.update(new byte[]{73,72,68,82,(byte)(w>>>24),(byte)(w>>>16),(byte)(w>>>8),(byte)w,(byte)(h>>>24),(byte)(h>>>16),(byte)(h>>>8),(byte)h,(byte)depth,(byte)color,0,0,0});
                if(expected!=(int)header.getValue())throw new IOException("PNG 尺寸校验失败");
                previous=new byte[w*bpp];current=new byte[w*bpp];
                InputStream idat=new InputStream(){
                    public int read()throws IOException{byte[] b=new byte[1];int n=read(b,0,1);return n<0?-1:b[0]&255;}
                    public int read(byte[] b,int off,int len)throws IOException{
                        if(len==0)return 0;
                        if(!nextData())return -1;
                        int q=Math.min(len,remaining);in.readFully(b,off,q);crc.update(b,off,q);remaining-=q;
                        if(remaining==0){if(in.readInt()!=(int)crc.getValue())throw new IOException("中间 PNG 校验失败");}
                        return q;
                    }
                };
                zip=new InflaterInputStream(idat,inflater,65536);
            }catch(IOException|RuntimeException e){inflater.end();in.close();throw e;}
        }
        private boolean nextData()throws IOException{
            while(remaining==0&&!end){
                int len=in.readInt(),tag=in.readInt();if(len<0||len>64*1024*1024)throw new IOException("PNG 数据块无效");
                if(tag==0x49444154){crc.reset();crc.update(new byte[]{73,68,65,84});remaining=len;if(len==0&&in.readInt()!=(int)crc.getValue())throw new IOException("PNG 校验失败");}
                else if(tag==0x49454e44){if(len!=0||in.readInt()!=0xae426082)throw new IOException("PNG 结束无效");end=true;}
                else{for(int left=len;left>0;){int q=Math.min(left,8192);byte[] skip=new byte[q];in.readFully(skip);left-=q;}in.readInt();}
            }return !end;
        }
        void row(int[] dst)throws IOException{
            if(n>=h||dst.length<w)throw new IOException("PNG 行读取超界");
            int filter=zip.read();if(filter<0||filter>4)throw new IOException("PNG 行损坏");
            for(int i=0;i<current.length;){int r=zip.read(current,i,current.length-i);if(r<0)throw new EOFException("PNG 提前结束");i+=r;}
            for(int i=0;i<current.length;i++){
                int a=i>=bpp?current[i-bpp]&255:0,b=previous[i]&255,c=i>=bpp?previous[i-bpp]&255:0;
                int add=filter==1?a:filter==2?b:filter==3?(a+b)/2:filter==4?paeth(a,b,c):0;current[i]=(byte)((current[i]&255)+add);
            }
            for(int x=0,i=0;x<w;x++,i+=bpp)dst[x]=((bpp==4?current[i+3]&255:255)<<24)|((current[i]&255)<<16)|((current[i+1]&255)<<8)|(current[i+2]&255);
            byte[] old=previous;previous=current;current=old;n++;
        }
        void finish()throws IOException{if(n!=h||zip.read()!=-1||remaining!=0||inflater.getRemaining()!=0||nextData()||in.read()!=-1)throw new IOException("PNG 解码长度不正确或文件未完成");}
        public void close()throws IOException{try{zip.close();}finally{inflater.end();in.close();}}
    }
    interface Rows{void accept(int y,int[] row)throws IOException;}
    // Two source scanlines and two horizontally scaled scanlines, regardless of final photo size.
    static void resize(File input,int ow,int oh,Rows output,Runnable check)throws IOException{
        resize(input,ow,oh,output,check,null);
    }
    static void resize(File input,int ow,int oh,Rows output,Runnable check,java.util.function.IntUnaryOperator color)throws IOException{
        try(Reader r=new Reader(input)){
            if(r.w==ow&&r.h==oh){
                int[] row=new int[ow];
                for(int j=0;j<oh;j++){check.run();r.row(row);if(color!=null)for(int i=0;i<ow;i++)row[i]=color.applyAsInt(row[i]);output.accept(j,row);}
                r.finish();return;
            }
            Axis x=new Axis(r.w,ow),y=new Axis(r.h,oh);
            int[] raw=new int[r.w],prev=new int[ow],next=new int[ow],out=new int[ow];int index=-1;
            for(int j=0;j<oh;j++){
                check.run();
                while(index<y.right[j]){
                    int[] temp=prev;prev=next;next=temp;r.row(raw);index++;
                    if(color!=null)for(int i=0;i<r.w;i++)raw[i]=color.applyAsInt(raw[i]);
                    if(r.w==ow)System.arraycopy(raw,0,next,0,ow);
                    else for(int i=0;i<ow;i++)next[i]=mix(raw[x.left[i]],raw[x.right[i]],x.frac[i]);
                }
                int[] left=y.left[j]==index?next:prev;
                if(left==next||y.frac[j]==256)output.accept(j,next);
                else if(y.frac[j]==0)output.accept(j,left);
                else{for(int i=0;i<ow;i++)out[i]=mix(left[i],next[i],y.frac[j]);output.accept(j,out);}
            }
            while(index<r.h-1){check.run();r.row(raw);index++;}r.finish();
        }
    }
}

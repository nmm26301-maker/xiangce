package com.flipyear.upscale;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.media.ExifInterface;
import android.net.Uri;
import java.io.*;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/** Region decoding + bounded row strips + incremental RGBA PNG encoding. */
final class RegionPng {
    private RegionPng(){}
    static Upscaler.StreamResult render(ContentResolver resolver,Uri source,File output,File cacheDirectory,Upscaler.Options o,Upscaler.Backend backend,
                                        long handle,Upscaler.Progress progress,Runnable check)throws IOException,UpscaleException{
        int orientation=1;
        try(InputStream in=resolver.openInputStream(source)){
            if(in!=null)orientation=new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION,1);
        }catch(IOException|RuntimeException ignored){}
        if(orientation<1||orientation>8)orientation=1;
        boolean owns=false,success=false;
        try(InputStream original=resolver.openInputStream(source)){
            if(original==null)throw new IOException("Cannot read source");
            BitmapRegionDecoder decoder=BitmapRegionDecoder.newInstance(original,false);
            if(decoder==null)throw new IOException("Region decoding unsupported for this image format");
            try{
                int rw=decoder.getWidth(),rh=decoder.getHeight();
                int w=orientation>=5?rh:rw,h=orientation>=5?rw:rh;
                long owLong=(long)w*o.scale,ohLong=(long)h*o.scale;
                if(w<=0||h<=0||owLong>32768||ohLong>32768||owLong*ohLong>o.maxOutputPixels)
                    throw new UpscaleException("Output exceeds pixel limit; select a lower scale");
                int ow=(int)owLong,oh=(int)ohLong;
                int tile=(o.plan!=null?o.tileSize:backend==Upscaler.Backend.CPU?Math.min(o.tileSize,64):o.tileSize)&~1;
                final int stripHeight=Math.max(2,Math.min(tile,(8*1024*1024/(ow*o.scale*4))&~1));
                int total=((w+tile-1)/tile)*((h+stripHeight-1)/stripHeight),done=0,reused=0;
                try(StripJournal journal=StripJournal.open(cacheDirectory,resolver,source,o,backend,w,h,orientation,tile,stripHeight,check)){
                    check.run();
                    if(!output.createNewFile())throw new IOException("Destination exists");
                    owns=true;
                    try(FileOutputStream file=new FileOutputStream(output); BufferedOutputStream buffered=new BufferedOutputStream(file,65536);
                        Png png=new Png(buffered,ow,oh)){
                        if(progress!=null)progress.onProgress(0,total,backend);
                        int[] strip=new int[ow*stripHeight*o.scale];
                        for(int y=0;y<h;y+=stripHeight){
                            check.run();
                            int ch=Math.min(stripHeight,h-y),rows=ch*o.scale;
                            if(rows*ow!=strip.length)strip=new int[ow*rows];
                            if(journal!=null&&journal.read(y,strip)){
                                int count=(w+tile-1)/tile;
                                done+=count;reused+=count;
                                if(progress!=null)progress.onProgress(done,total,backend);
                            }else{
                                // Decode a bounded horizontal band once. PNG otherwise replays rows for every column.
                                int pad=Upscaler.padding(o.model),top=Math.max(0,y-pad),bottom=Math.min(h,y+ch+pad);
                                Bitmap band=null;
                                if((o.model==Upscaler.Model.RETOUCH_AI||o.model==Upscaler.Model.RETOUCH_FINE||o.model==Upscaler.Model.RETOUCH_HD)&&w>tile&&(long)w*(bottom-top)<=1_600_000L){
                                    try{band=decode(decoder,orientation,rw,rh,0,top,w,bottom);}
                                    catch(IOException|RuntimeException|OutOfMemoryError retry){band=null;}
                                }
                                try{
                                for(int x=0;x<w;x+=tile){
                                    check.run();
                                    int cw=Math.min(tile,w-x),rowWidth=cw*o.scale;
                                    int[] out;
                                    if(band==null)out=tilePixels(decoder,orientation,rw,rh,x,y,cw,ch,handle,o,null,null);
                                    else{
                                        int left=Math.max(0,x-pad),pw=Math.min(w,x+cw+pad)-left,ph=bottom-top;
                                        int[] src=new int[pw*ph];
                                        band.getPixels(src,0,pw,left,0,pw,ph);
                                        out=DetailBlend.render(handle,src,pw,ph,x-left,y-top,cw,ch,o,
                                            Selection.mask(o.selections,ow,oh),x*o.scale,y*o.scale,null);
                                    }
                                    for(int row=0;row<rows;row++)System.arraycopy(out,row*rowWidth,strip,row*ow+x*o.scale,rowWidth);
                                    if(progress!=null)progress.onProgress(++done,total,backend);
                                }
                                }finally{if(band!=null)band.recycle();}
                                if(journal!=null)journal.append(y,strip);
                            }
                            for(int row=0;row<rows;row++){check.run();png.row(strip,row*ow);}
                        }
                        check.run();png.finish();buffered.flush();file.getFD().sync();
                    }
                    if(journal!=null)journal.complete();
                    success=true;return new Upscaler.StreamResult(ow,oh,o,backend,reused);
                }
            }finally{decoder.recycle();}
        }finally{if(owns&&!success)output.delete();}
    }
    static int[] tilePixels(BitmapRegionDecoder decoder,int orientation,int rw,int rh,int x,int y,int cw,int ch,
                            long handle,Upscaler.Options o,Bitmap before,int[] baseline)throws IOException,UpscaleException{
        int w=orientation>=5?rh:rw,h=orientation>=5?rw:rh,pad=Upscaler.padding(o.model);
        int x0=Math.max(0,x-pad),y0=Math.max(0,y-pad);
        int x1=Math.min(w,x+cw+pad),y1=Math.min(h,y+ch+pad),pw=x1-x0,ph=y1-y0;
        Bitmap part=decode(decoder,orientation,rw,rh,x0,y0,x1,y1);
        int[] src=new int[pw*ph];
        try{
            if(part.getWidth()!=pw||part.getHeight()!=ph)throw new IOException("Region dimensions inconsistent");
            part.getPixels(src,0,pw,0,0,pw,ph);
        }finally{part.recycle();}
        if(before!=null)before.setPixels(src,(y-y0)*pw+x-x0,pw,0,0,cw,ch);
        return DetailBlend.render(handle,src,pw,ph,x-x0,y-y0,cw,ch,o,
            Selection.mask(o.selections,w*o.scale,h*o.scale),x*o.scale,y*o.scale,baseline);
    }
    static Upscaler.Preview preview(ContentResolver resolver,Uri source,float fx,float fy,Upscaler.Options o,
            Upscaler.Backend backend,long handle,Runnable check)throws IOException,UpscaleException{
        int orientation=1;
        try(InputStream in=resolver.openInputStream(source)){
            if(in!=null)orientation=new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION,1);
        }catch(IOException|RuntimeException ignored){}
        if(orientation<1||orientation>8)orientation=1;
        check.run();
        try(InputStream raw=resolver.openInputStream(source)){
            if(raw==null)throw new IOException("Unable to read original");
            BitmapRegionDecoder d=BitmapRegionDecoder.newInstance(raw,false);
            if(d==null)throw new IOException("Region decoding unavailable");
            Bitmap a=null,b=null;boolean success=false;
            try{
                int rw=d.getWidth(),rh=d.getHeight(),w=orientation>=5?rh:rw,h=orientation>=5?rw:rh;
                int tile=(o.plan!=null?o.tileSize:backend==Upscaler.Backend.CPU?Math.min(o.tileSize,64):o.tileSize)&~1;
                int cw=Math.min(w,tile),ch=Math.min(h,tile);
                int x=Math.max(0,Math.min(w-cw,Math.round(fx*w-cw*.5f)));
                int y=Math.max(0,Math.min(h-ch,Math.round(fy*h-ch*.5f)));
                // Keep FFDNet pixel pairs aligned, including odd-sized images at the far edge.
                if(o.model==Upscaler.Model.DENOISE){if((x&1)!=0){x--;cw++;}if((y&1)!=0){y--;ch++;}}
                if((long)cw*ch*o.scale*o.scale>o.maxOutputPixels)throw new IllegalArgumentException("Preview exceeds pixel limit");
                check.run();a=Bitmap.createBitmap(cw,ch,Bitmap.Config.ARGB_8888);
                int[] original=new int[cw*ch*o.scale*o.scale];
                int[] enhanced=tilePixels(d,orientation,rw,rh,x,y,cw,ch,handle,o,a,original);
                check.run();b=Bitmap.createBitmap(cw*o.scale,ch*o.scale,Bitmap.Config.ARGB_8888);
                Upscaler.Preview preview=new Upscaler.Preview(a,b,backend,o,x,y,w,h,original,enhanced);
                success=true;return preview;
            }finally{d.recycle();if(!success){if(a!=null)a.recycle();if(b!=null)b.recycle();}}
        }
    }

    static Rect rawRect(int orientation,int w,int h,int x0,int y0,int x1,int y1){
        switch(orientation){
            case 2:return new Rect(w-x1,y0,w-x0,y1);
            case 3:return new Rect(w-x1,h-y1,w-x0,h-y0);
            case 4:return new Rect(x0,h-y1,x1,h-y0);
            case 5:return new Rect(y0,x0,y1,x1);
            case 6:return new Rect(y0,h-x1,y1,h-x0);
            case 7:return new Rect(w-y1,h-x1,w-y0,h-x0);
            case 8:return new Rect(w-y1,x0,w-y0,x1);
            default:return new Rect(x0,y0,x1,y1);
        }
    }
    static Bitmap decode(BitmapRegionDecoder decoder,int orientation,int w,int h,int x0,int y0,int x1,int y1)throws IOException{
        BitmapFactory.Options opts=new BitmapFactory.Options();opts.inPreferredConfig=Bitmap.Config.ARGB_8888;opts.inScaled=false;
        Bitmap src=decoder.decodeRegion(rawRect(orientation,w,h,x0,y0,x1,y1),opts);
        if(src==null)throw new IOException("Unable to decode region");
        Matrix m=new Matrix();
        switch(orientation){
            case 2:m.setScale(-1,1);break;
            case 3:m.setRotate(180);break;
            case 4:m.setScale(1,-1);break;
            case 5:m.setRotate(90);m.postScale(-1,1);break;
            case 6:m.setRotate(90);break;
            case 7:m.setRotate(270);m.postScale(-1,1);break;
            case 8:m.setRotate(270);break;
        }
        try{
            if(m.isIdentity())return src;
            Bitmap next=Bitmap.createBitmap(src,0,0,src.getWidth(),src.getHeight(),m,false);
            if(next!=src)src.recycle();return next;
        }catch(RuntimeException|OutOfMemoryError failure){src.recycle();throw failure;}
    }
    private static final class Png implements Closeable{
        private final DataOutputStream destination;
        private final Deflater deflater=new Deflater(3);
        private final Idat idat;
        private final DeflaterOutputStream compressed;
        private final byte[] row;
        private final int width,height;
        private int rows;private boolean finished;
        Png(OutputStream out,int width,int height)throws IOException{
            this.width=width;this.height=height;destination=new DataOutputStream(out);row=new byte[1+width*4];
            destination.write(new byte[]{(byte)137,80,78,71,13,10,26,10});
            ByteArrayOutputStream bytes=new ByteArrayOutputStream(13);DataOutputStream header=new DataOutputStream(bytes);
            header.writeInt(width);header.writeInt(height);header.write(new byte[]{8,6,0,0,0});
            chunk(destination,"IHDR",bytes.toByteArray(),13);
            idat=new Idat(destination);compressed=new DeflaterOutputStream(idat,deflater,32768);
        }
        void row(int[] data,int offset)throws IOException{
            if(rows>=height)throw new IOException("Too many PNG rows");
            row[0]=1;int r=0,g=0,b=0,a=0;
            for(int x=0,i=1;x<width;x++){
                int p=data[offset+x],nr=(p>>>16)&255,ng=(p>>>8)&255,nb=p&255,na=p>>>24;
                row[i++]=(byte)(nr-r);row[i++]=(byte)(ng-g);row[i++]=(byte)(nb-b);row[i++]=(byte)(na-a);
                r=nr;g=ng;b=nb;a=na;
            }
            compressed.write(row);rows++;
        }
        void finish()throws IOException{
            if(rows!=height)throw new IOException("Incomplete PNG");
            compressed.finish();idat.flushChunk();chunk(destination,"IEND",new byte[0],0);finished=true;
        }
        @Override public void close(){deflater.end();}
    }
    private static final class Idat extends OutputStream {
        private final DataOutputStream out;private final byte[] buffer=new byte[65536];private int count;
        Idat(DataOutputStream out){this.out=out;}
        @Override public void write(int value)throws IOException{buffer[count++]=(byte)value;if(count==buffer.length)flushChunk();}
        @Override public void write(byte[] data,int off,int len)throws IOException{
            while(len>0){int n=Math.min(len,buffer.length-count);System.arraycopy(data,off,buffer,count,n);count+=n;off+=n;len-=n;if(count==buffer.length)flushChunk();}
        }
        void flushChunk()throws IOException{if(count>0){chunk(out,"IDAT",buffer,count);count=0;}}
    }
    private static void chunk(DataOutputStream out,String name,byte[] data,int len)throws IOException{
        byte[] type=name.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        CRC32 crc=new CRC32();crc.update(type);crc.update(data,0,len);
        out.writeInt(len);out.write(type);out.write(data,0,len);out.writeInt((int)crc.getValue());
    }
}

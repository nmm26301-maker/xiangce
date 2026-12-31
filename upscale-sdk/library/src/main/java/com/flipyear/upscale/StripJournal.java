package com.flipyear.upscale;

import android.content.ContentResolver;
import android.net.Uri;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.zip.CRC32;

/** Private, disposable strip records. Called under Upscaler's process-wide render lock. */
final class StripJournal implements Closeable {
    private static final long MB=1048576L, LIMIT=320*MB, TTL=72*3600000L;
    private final byte[] buf=new byte[32768];
    private RandomAccessFile io;
    private File file;
    private long reserve;
    private boolean writing;
    private StripJournal(){}
    private static boolean owned(File f){
        return f.isFile()&&f.getName().matches("fy16-[a-f0-9]{64}\\.rows");
    }
    static int clear(File dir){
        File[] list=dir.listFiles();int count=0;
        if(list!=null)for(File f:list)if(owned(f)&&f.delete())count++;
        return count;
    }
    private static String name(byte[] data){
        StringBuilder b=new StringBuilder("fy16-");
        for(byte v:data)b.append(Character.forDigit((v>>>4)&15,16)).append(Character.forDigit(v&15,16));
        return b.append(".rows").toString();
    }
    static StripJournal open(File dir,ContentResolver resolver,Uri uri,Upscaler.Options o,
            Upscaler.Backend backend,int w,int h,int orientation,int tile,int strip,Runnable check){
        if(dir==null||h<=strip)return null;
        StripJournal j=new StripJournal();
        try{
            if(!dir.isDirectory()&&!dir.mkdirs())return null;
            MessageDigest hash=MessageDigest.getInstance("SHA-256");
            String config="fy16|"+o.model.name()+"|"+o.scale+"|"+o.noiseSigma+"|"+backend.name()+"|"+o.threads+"|"+w+"|"+h+"|"+orientation+"|"+tile+"|"+strip+"|";
            // Keep existing 100% journals compatible. Every mixed result has its own cache key.
            if(o.plan!=null)config+=o.plan.cacheKey();
            if(o.model==Upscaler.Model.RETOUCH_FINE)config+="fine2|";
            if(o.strength!=100)config+="blend1="+o.strength+"|";
            for(Selection area:o.selections)config+=area.key()+"|";
            hash.update(config.getBytes(StandardCharsets.UTF_8));
            try(InputStream in=resolver.openInputStream(uri)){
                if(in==null)return null;
                int n;while((n=in.read(j.buf))!=-1){check.run();hash.update(j.buf,0,n);}
            }
            byte[] key=hash.digest();
            j.file=new File(dir,name(key));
            long output=4L*w*h*o.scale*o.scale;
            long estimate=output+12L*((h+strip-1)/strip)+key.length;
            j.reserve=64*MB+output;
            File[] list=dir.listFiles();if(list==null)return null;
            long now=System.currentTimeMillis(),size=estimate;
            if(estimate>LIMIT)return null;
            for(File f:list)if(owned(f)){
                if(now-f.lastModified()>TTL&&f.delete())continue;
                if(!f.equals(j.file))size+=f.length();
            }
            if(size>LIMIT){
                Arrays.sort(list,(a,b)->Long.compare(a.lastModified(),b.lastModified()));
                for(File f:list)if(owned(f)&&!f.equals(j.file)){
                    long bytes=f.length();if(f.delete())size-=bytes;
                    if(size<=LIMIT)break;
                }
                if(size>LIMIT)return null;
            }
            if(!j.file.exists()&&dir.getUsableSpace()<estimate+j.reserve)return null;
            j.io=new RandomAccessFile(j.file,"rw");
            byte[] id=new byte[key.length];
            if(j.io.length()<key.length||j.io.length()>estimate||j.io.read(id)!=key.length||!Arrays.equals(id,key)){
                j.io.setLength(0);j.io.write(key);
            }
            return j;
        }catch(NoSuchAlgorithmException|IOException|SecurityException e){j.close();return null;}
    }
    /** A partial write or checksum mismatch invalidates that strip and all that follow. */
    boolean read(int y,int[] pixels){
        if(io==null||writing)return false;
        long pos;
        try{pos=io.getFilePointer();}catch(IOException ex){close();return false;}
        try{
            if(io.length()-pos>=12L+4L*pixels.length&&io.readInt()==y&&io.readInt()==pixels.length){
                CRC32 crc=new CRC32();
                for(int i=0;i<pixels.length;){
                    int count=Math.min(pixels.length-i,buf.length/4);
                    io.readFully(buf,0,4*count);crc.update(buf,0,4*count);
                    ByteBuffer.wrap(buf).asIntBuffer().get(pixels,i,count);i+=count;
                }
                if(io.readInt()==(int)crc.getValue())return true;
            }
            io.setLength(pos);io.seek(pos);writing=true;
        }catch(IOException ex){close();}
        return false;
    }
    void append(int y,int[] pixels){
        if(io==null||!writing)return;
        try{
            if(file.getUsableSpace()<reserve+pixels.length*4L){close();return;}
            io.writeInt(y);io.writeInt(pixels.length);CRC32 crc=new CRC32();
            for(int i=0;i<pixels.length;){
                int count=Math.min(pixels.length-i,buf.length/4);
                ByteBuffer.wrap(buf).asIntBuffer().put(pixels,i,count);
                crc.update(buf,0,4*count);io.write(buf,0,4*count);i+=count;
            }
            io.writeInt((int)crc.getValue());io.getFD().sync();
        }catch(IOException|SecurityException e){close();}
    }
    void complete(){close();if(file!=null)file.delete();}
    @Override public void close(){
        if(io!=null)try{io.close();}catch(IOException ignored){}finally{io=null;}
    }
}

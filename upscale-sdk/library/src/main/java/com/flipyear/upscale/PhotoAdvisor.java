package com.flipyear.upscale;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapRegionDecoder;
import android.media.ExifInterface;
import android.net.Uri;
import java.io.IOException;
import java.io.InputStream;

/** Lightweight, deterministic selection from a native-resolution sample, without cloud access. */
public final class PhotoAdvisor {
    private PhotoAdvisor(){}
    public static Upscaler.Model suggest(Bitmap source,int scale){
        int w=Math.min(256,source.getWidth()),h=Math.min(256,source.getHeight());
        int[] p=new int[w*h];
        source.getPixels(p,0,w,(source.getWidth()-w)/2,(source.getHeight()-h)/2,w,h);
        return classify(p,w,h,scale);
    }
    public static Upscaler.Model suggest(ContentResolver resolver,Uri source,int scale)throws IOException{
        Bitmap patch=readPatch(resolver,source,.5f,.5f,256,256);
        try{return suggest(patch,scale);}finally{patch.recycle();}
    }
    private static int luma(int p){return (77*((p>>16)&255)+150*((p>>8)&255)+29*(p&255))>>8;}
    static Upscaler.Model classify(int[] p,int w,int h,int scale){
        int n=0,flat=0,edges=0,rough=0,eligible=0,palette=0;
        boolean[] colors=new boolean[4096];
        for(int y=1;y<h-1;y++)for(int x=1;x<w-1;x++){
            int i=y*w+x,c=p[i];
            if((c>>>24)<200)continue;
            int key=((c>>>12)&0xf00)|((c>>>8)&0xf0)|((c>>>4)&15);
            if(!colors[key]){colors[key]=true;palette++;}
            int v=luma(c),l=luma(p[i-1]),r=luma(p[i+1]),u=luma(p[i-w]),d=luma(p[i+w]);
            int delta=Math.abs(l-v)+Math.abs(r-v)+Math.abs(u-v)+Math.abs(d-v);
            if(delta<=5)flat++;
            if(delta>=128)edges++;
            if(Math.abs(l-r)+Math.abs(u-d)<56){
                eligible++;
                if(Math.abs(4*v-l-r-u-d)>44)rough++;
            }
            n++;
        }
        if(n<128)return Upscaler.Model.FAST_PHOTO;
        // Fine grids and line art can contain many edge pixels even with fully flat fills.
        boolean fineLineArt=palette<=16 && flat>.35*n && edges>.07*n;
        if(fineLineArt||(flat>.63*n && edges>.012*n && palette<160))return Upscaler.Model.ANIME;
        if(eligible>.3*n && rough>.32*eligible && flat<.12*n)
            return scale==1?Upscaler.Model.DENOISE:Upscaler.Model.FAST_PHOTO;
        if(flat>.28*n || (eligible>.55*n && rough<.07*eligible))return Upscaler.Model.GENTLE_PHOTO;
        return Upscaler.Model.FAST_PHOTO;
    }
    /** Centered native pixels in upright image coordinates. Caller recycles the new bitmap. */
    public static Bitmap readPatch(ContentResolver resolver,Uri source,float x,float y,int width,int height)throws IOException{
        if(width<1||height<1||width>2048||height>2048)throw new IllegalArgumentException("Invalid patch size");
        int orientation=1;
        try(InputStream in=resolver.openInputStream(source)){
            if(in!=null)orientation=new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION,1);
        }catch(IOException|RuntimeException ignored){}
        if(orientation<1||orientation>8)orientation=1;
        try(InputStream in=resolver.openInputStream(source)){
            if(in==null)throw new IOException("Unable to read original");
            BitmapRegionDecoder decoder=BitmapRegionDecoder.newInstance(in,false);
            if(decoder==null)throw new IOException("Region decoding unavailable");
            try{
                int rw=decoder.getWidth(),rh=decoder.getHeight(),w=orientation>=5?rh:rw,h=orientation>=5?rw:rh;
                int pw=Math.min(w,width),ph=Math.min(h,height);
                int left=Math.max(0,Math.min(w-pw,Math.round(x*w-pw*.5f)));
                int top=Math.max(0,Math.min(h-ph,Math.round(y*h-ph*.5f)));
                return RegionPng.decode(decoder,orientation,rw,rh,left,top,left+pw,top+ph);
            }finally{decoder.recycle();}
        }
    }
}

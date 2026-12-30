package com.flipyear.upscale;

import android.graphics.Bitmap;
import android.graphics.PointF;
import android.media.FaceDetector;
import java.util.concurrent.CancellationException;

/** Conservative face-local detail filter, not a generative face restoration model. */
final class PortraitDetail {
    private PortraitDetail() {}
    static int enhance(Bitmap input, Bitmap output,int strength,Selection.Mask mask) {
        Bitmap reduced=null, rgb=null;
        int count=0;
        try {
            int iw=input.getWidth(), ih=input.getHeight();
            if(iw<32||ih<32)return 0;
            double scale=Math.min(1.0,720.0/Math.max(iw,ih));
            int w=Math.max(2,((int)(iw*scale))&~1), h=Math.max(2,(int)(ih*scale));
            reduced=Bitmap.createScaledBitmap(input,w,h,true);
            rgb=reduced.copy(Bitmap.Config.RGB_565,false);
            if(rgb==null)return 0;
            FaceDetector.Face[] faces=new FaceDetector.Face[3];
            int found=new FaceDetector(w,h,faces.length).findFaces(rgb,faces);
            for(int f=0;f<found;f++){
                if(Thread.currentThread().isInterrupted())throw new CancellationException();
                FaceDetector.Face face=faces[f];
                if(face==null||face.confidence()<0.55f)continue;
                PointF center=new PointF();face.getMidPoint(center);
                float sx=(float)output.getWidth()/w, sy=(float)output.getHeight()/h;
                float cx=center.x*sx, cy=(center.y+face.eyesDistance()*.35f)*sy;
                float rx=face.eyesDistance()*1.15f*sx, ry=face.eyesDistance()*1.50f*sy;
                if(rx<8||ry<8||rx>600||ry>600)continue;
                if(apply(output,cx,cy,rx,ry,strength,mask))count++;
            }
        }catch(CancellationException cancelled){throw cancelled;}
        catch(RuntimeException|OutOfMemoryError unavailable){/* Retain the already enhanced photo. */}
        finally{if(rgb!=null&&rgb!=reduced&&rgb!=input)rgb.recycle();if(reduced!=null&&reduced!=input)reduced.recycle();}
        return count;
    }
    private static boolean apply(Bitmap target,float cx,float cy,float rx,float ry,int strength,Selection.Mask mask){
        int l=Math.max(0,(int)Math.floor(cx-rx)-1),t=Math.max(0,(int)Math.floor(cy-ry)-1);
        int r=Math.min(target.getWidth(),(int)Math.ceil(cx+rx)+2),b=Math.min(target.getHeight(),(int)Math.ceil(cy+ry)+2);
        int w=r-l,h=b-t;if(w<3||h<3)return false;
        if(mask!=null&&mask.skip(l,t,w,h))return false;
        int[] src=new int[w*h], dst=new int[w*h];
        target.getPixels(src,0,w,l,t,w,h);System.arraycopy(src,0,dst,0,src.length);
        for(int y=1;y<h-1;y++){
            if(Thread.currentThread().isInterrupted())throw new CancellationException();
            for(int x=1;x<w-1;x++){
                int i=y*w+x,p=src[i],a=p>>>24;if(a==0)continue;
                float dx=(x+l-cx)/rx,dy=(y+t-cy)/ry,d=dx*dx+dy*dy;
                if(d>=1f)continue;
                int local=mask==null?strength:mask.amount(x+l,y+t,strength);
                if(local==0)continue;
                float gain=.30f*(local/100f)*Math.min(1f,(1f-d)*2.5f);
                int value=p&0xff000000;
                for(int shift=0;shift<=16;shift+=8){
                    int c=(p>>>shift)&255;
                    int avg=(((src[i-1]>>>shift)&255)+((src[i+1]>>>shift)&255)+((src[i-w]>>>shift)&255)+((src[i+w]>>>shift)&255)+4*c+4)/8;
                    int delta=Math.max(-12,Math.min(12,Math.round((c-avg)*gain)));
                    value|=Math.max(0,Math.min(255,c+delta))<<shift;
                }
                dst[i]=value;
            }
        }
        target.setPixels(dst,0,w,l,t,w,h);
        return true;
    }
}

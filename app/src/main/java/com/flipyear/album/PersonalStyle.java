package com.flipyear.album;
import android.content.Context;
import android.graphics.Bitmap;
import java.io.*;
import java.util.*;
final class PersonalStyle {
    static File file(Context c){return new File(c.getFilesDir(),"personal-style/learned.fys");}
    static int count(Context c){try{return StyleModel.load(file(c)).size();}catch(IOException e){return 0;}}
    static StyleModel.Transform choose(Context c,int[] p,int w,int h){
        try{return StyleModel.choose(StyleModel.load(file(c)),StyleModel.stats(p,w,h));}catch(IOException|IllegalArgumentException e){return null;}
    }
    static StyleModel.Sample sample(Bitmap source,Bitmap reference){
        Bitmap a=null,b=null;
        try{
            Bitmap input=source==null?reference:source;
            int w=input.getWidth(),h=input.getHeight();
            if(source!=null&&Math.abs((double)reference.getWidth()*h/(reference.getHeight()*(double)w)-1)>.025)
                throw new IllegalArgumentException("两张照片比例差异过大");
            double ratio=Math.min(1,512.0/Math.max(w,h));w=Math.max(1,(int)Math.round(w*ratio));h=Math.max(1,(int)Math.round(h*ratio));
            a=Bitmap.createScaledBitmap(input,w,h,true);
            int[] p=new int[w*h],q=null;a.getPixels(p,0,w,0,0,w,h);
            if(source!=null){b=Bitmap.createScaledBitmap(reference,w,h,true);q=new int[w*h];b.getPixels(q,0,w,0,0,w,h);}
            return StyleModel.fit(p,q,w,h,source!=null);
        }finally{if(a!=null&&a!=source&&a!=reference)a.recycle();if(b!=null&&b!=a&&b!=source&&b!=reference)b.recycle();}
    }
}

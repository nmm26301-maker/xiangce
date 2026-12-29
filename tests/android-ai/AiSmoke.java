package com.flipyear.album.tests;

import android.app.Instrumentation;
import android.os.Bundle;
import android.graphics.Bitmap;
import com.flipyear.upscale.Upscaler;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.CancellationException;

public final class AiSmoke extends Instrumentation {
    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments);start(); }
    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            smoke();
            result.putString("stream","\nAI_SMOKE_PASS\n");
            finish(-1,result);
        } catch(Throwable error) {
            result.putString("stream",android.util.Log.getStackTraceString(error));
            finish(0,result);
        }
    }
    private static void require(boolean check,String message){if(!check)throw new AssertionError(message);}
    private static int[] pixels(Bitmap b){int[] result=new int[b.getWidth()*b.getHeight()];b.getPixels(result,0,b.getWidth(),0,0,b.getWidth(),b.getHeight());return result;}
    private static double mse(int[] input,int[] reference){
        double sum=0;
        for(int i=0;i<input.length;i++)for(int k=0;k<24;k+=8){int d=((input[i]>>>k)&255)-((reference[i]>>>k)&255);sum+=d*d;}
        return sum/input.length/3;
    }
    private void smoke() throws Exception {
        int w=65,h=35;
        Bitmap input=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        int[] clean=new int[w*h],noisy=new int[w*h];Random random=new Random(41);
        for(int i=0;i<noisy.length;i++){
            int base=75+i%w/4;int a=255;
            clean[i]=(a<<24)|(base<<16)|((base+42)<<8)|(base+77);
            int p=a<<24;
            for(int k=0;k<24;k+=8){int n=((clean[i]>>>k)&255)+(int)Math.round(random.nextGaussian()*25);p|=Math.min(255,Math.max(0,n))<<k;}
            noisy[i]=p;
        }
        input.setPixels(noisy,0,w,0,0,w,h);
        try(Upscaler sdk=new Upscaler(getTargetContext())){
            int[] progress={0,0};
            Upscaler.Result denoise=sdk.enhance(input,new Upscaler.Options(Upscaler.Model.DENOISE,Upscaler.Backend.CPU,1,32,2,100000,25),(done,total,backend)->{progress[0]=done;progress[1]=total;});
            try{
                require(denoise.bitmap.getWidth()==w&&denoise.bitmap.getHeight()==h,"FFDNet odd dimensions");
                require(progress[0]==progress[1]&&progress[0]>1,"multi-tile progress");
                double before=mse(noisy,clean),after=mse(pixels(denoise.bitmap),clean);
                require(after<before,"FFDNet actual noise reduction "+before+" -> "+after);
                android.util.Log.i("FlipYearAiSmoke","FFDNet MSE "+before+" -> "+after);
                require(Arrays.equals(pixels(input),noisy),"source mutated");
            }finally{denoise.bitmap.recycle();}
            Bitmap small=Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888);small.eraseColor(0xff8a6245);
            try{
                for(Upscaler.Model model:new Upscaler.Model[]{Upscaler.Model.FAST_PHOTO,Upscaler.Model.ANIME,Upscaler.Model.PORTRAIT}){
                    Upscaler.Result r=sdk.enhance(small,new Upscaler.Options(model,Upscaler.Backend.CPU,2,32,2,100000),null);
                    try{
                        require(r.bitmap.getWidth()==64&&r.bitmap.getHeight()==64,"upscale dimensions "+model);
                        require(r.model==model&&r.backend==Upscaler.Backend.CPU,"result identity");
                    }finally{r.bitmap.recycle();}
                }
                Bitmap transparent=Bitmap.createBitmap(9,7,Bitmap.Config.ARGB_8888);
                transparent.eraseColor(0x808a6245);
                int sourceAlpha=transparent.getPixel(0,0)>>>24;
                try{
                    Upscaler.Result r=sdk.enhance(transparent,new Upscaler.Options(Upscaler.Model.DENOISE,Upscaler.Backend.CPU,1,32,2,100000,10),null);
                    try{require((r.bitmap.getPixel(0,0)>>>24)==sourceAlpha,"alpha preservation");}
                    finally{r.bitmap.recycle();}
                }finally{transparent.recycle();}
                try{
                    sdk.enhance(small,new Upscaler.Options(Upscaler.Model.DENOISE,Upscaler.Backend.CPU,1,32,2,100000),(done,total,backend)->{throw new CancellationException();});
                    throw new AssertionError("cancellation not propagated");
                }catch(CancellationException expected){}
            }finally{small.recycle();}
        }finally{input.recycle();}
    }
}

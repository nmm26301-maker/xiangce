package com.flipyear.album;
import java.io.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.util.*;
public final class LargeCheck {
    static void require(boolean b,String m){if(!b)throw new AssertionError(m);}
    static int pixel(int x,int y){return 0xff000000|((x*11+y*3)&255)<<16|((x*5+y*7)&255)<<8|((x+y*9)&255);}
    public static void main(String[] args)throws Exception{
        File dir=java.nio.file.Files.createTempDirectory("fy-large").toFile();
        File base=new File(dir,"base.png");int w=61,h=45;
        try(LargePng.Writer writer=new LargePng.Writer(base,w,h)){
            int[] row=new int[w];for(int y=0;y<h;y++){for(int x=0;x<w;x++)row[x]=pixel(x,y);writer.row(row,0);}writer.finish();
        }
        BufferedImage img=ImageIO.read(base);require(img.getWidth()==w&&img.getHeight()==h,"PNG compatibility");
        try(LargePng.Reader r=new LargePng.Reader(base)){int[] row=new int[w];for(int y=0;y<h;y++){r.row(row);for(int x=0;x<w;x++)require(row[x]==pixel(x,y)&&row[x]==img.getRGB(x,y),"PNG fidelity");}r.finish();}
        for(int f:new int[]{8,10,12,16,20}){
            int ow=w*f,oh=h*f;File target=new File(dir,"out.png");int[] count={0};
            try(LargePng.Writer out=new LargePng.Writer(target,ow,oh)){
                LargePng.resize(base,ow,oh,(y,row)->{require(row.length==ow&&count[0]++==y,"stream sequence");out.row(row,0);},()->{});out.finish();
            }
            img=ImageIO.read(target);require(img.getWidth()==ow&&img.getHeight()==oh,"exact scale "+f);
            require(img.getRGB(0,0)==pixel(0,0)&&img.getRGB(ow-1,oh-1)==pixel(w-1,h-1),"edge fidelity");
            target.delete();
        }
        try{LargePng.resize(base,200,300,(y,row)->{},()->{throw new java.util.concurrent.CancellationException();});throw new AssertionError("stopped");}
        catch(java.util.concurrent.CancellationException ok){}
        int[] identity={0};
        LargePng.resize(base,w,h,(y,row)->{for(int x=0;x<w;x++)require(row[x]==pixel(x,y),"identity fast path");identity[0]++;},()->{});
        require(identity[0]==h,"identity rows");
        try(RandomAccessFile corrupt=new RandomAccessFile(base,"rw")){corrupt.setLength(corrupt.length()-12);}
        try{LargePng.resize(base,w,h,(y,row)->{},()->{});throw new AssertionError("truncated PNG accepted");}catch(IOException expected){}
        base.delete();dir.delete();
        require(LargePng.mix(0xffffffff,0xffffffff,128)==0xffffffff,"mix white");
        require(LargePng.mix(0xff000000,0xffffffff,128)==0xff808080,"mix midpoint");
        System.out.println("PASS PNG read/write, exact 8/10/12/16/20 dimensions, alpha, edges, cancellation");
    }
}

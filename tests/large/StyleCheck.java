package com.flipyear.album;
import java.io.*;
import java.util.*;
public final class StyleCheck{
    static void require(boolean value,String msg){if(!value)throw new AssertionError(msg);}
    static int cap(int x){return Math.min(255,Math.max(0,x));}
    static int target(int x){return 0xff000000|cap((int)((x>>16&255)*.93+19))<<16|cap((int)((x>>8&255)*1.03+8))<<8|cap((int)((x&255)*.89+12));}
    static double error(StyleModel.Transform t,int[] a){double e=0;for(int p:a){int x=t==null?p:t.apply(p),y=target(p);for(int b=0;b<24;b+=8)e+=Math.abs((x>>b&255)-(y>>b&255));}return e/a.length;}
    public static void main(String[] args)throws Exception{
        int w=160,h=120;int[] a=new int[w*h],b=new int[a.length],bad=new int[a.length];Random rand=new Random(44);
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){int i=y*w+x;
            a[i]=0xff000000|((40+x*170/w)+(int)(10*Math.sin(y*.17)))<<16|((35+y*160/h)+(int)(10*Math.sin(x*.22)))<<8|((x+y)%180+25);
            b[i]=target(a[i]);bad[i]=0xff000000|rand.nextInt(0xffffff);
        }
        StyleModel.Sample q=StyleModel.fit(a,b,w,h,true);ArrayList<StyleModel.Sample> samples=new ArrayList<>();samples.add(q);
        StyleModel.Transform t=StyleModel.choose(samples,StyleModel.stats(a,w,h));
        require(error(t,a)<error(null,a)*.6,"learning reduces error "+error(t,a)+" vs "+error(null,a));
        try{StyleModel.fit(a,bad,w,h,true);throw new AssertionError("mismatched accepted");}catch(IllegalArgumentException expected){}
        File folder=java.nio.file.Files.createTempDirectory("style-test").toFile(),f=new File(folder,"learn.fys");
        StyleModel.merge(f,samples);StyleModel.merge(f,samples);require(StyleModel.load(f).size()==1,"dedupe");
        StyleModel.Transform stored=StyleModel.choose(StyleModel.load(f),StyleModel.stats(a,w,h));require(stored.apply(a[100])==t.apply(a[100]),"persist");
        StyleModel.Sample unpaired=StyleModel.fit(b,null,w,h,false);
        require(StyleModel.choose(Collections.singletonList(unpaired),StyleModel.stats(a,w,h))!=null,"unpaired");
        try(InputStream in=new ByteArrayInputStream(new byte[]{0,1,2})){try{StyleModel.read(in);throw new AssertionError("bad backup");}catch(IOException good){}}
        f.delete();folder.delete();
        System.out.println("PASS learned color error "+error(null,a)+" -> "+error(t,a)+", mismatch rejection, unpaired, persistence, dedupe, backup validation");
    }
}

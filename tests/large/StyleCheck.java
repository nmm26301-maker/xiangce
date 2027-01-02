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
        // Legacy FYS2 file must be read without losing earlier paired samples.
        ByteArrayOutputStream legacy=new ByteArrayOutputStream();DataOutputStream old=new DataOutputStream(legacy);
        old.writeInt(StyleModel.OLD_MAGIC);old.writeInt(1);old.writeLong(q.id);old.writeBoolean(q.paired);
        for(float v:q.stats)old.writeFloat(v);for(float[] row:q.coeff)for(float v:row)old.writeFloat(v);old.writeFloat(q.detail);old.flush();
        StyleModel.Sample previous=StyleModel.read(new ByteArrayInputStream(legacy.toByteArray())).get(0);
        require(previous.id==q.id&&previous.paired&&previous.tone[0][0]==0,"legacy read");
        // Train a nonlinear midtone correction, which a single color matrix cannot match exactly.
        int[] gray=new int[w*h],curve=new int[w*h];
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            int v=16+220*x/(w-1);gray[y*w+x]=0xff000000|v*65793;
            int target=cap(v+(int)(20*Math.sin(v/255.0*3*Math.PI)));curve[y*w+x]=0xff000000|target*65793;
        }
        StyleModel.Sample nonlinear=StyleModel.fit(gray,curve,w,h,true);
        double amount=0;for(float[] rr:nonlinear.tone)for(float v:rr)amount+=Math.abs(v);
        require(amount>.02,"tone curve learned");
        StyleModel.Transform with=StyleModel.choose(Collections.singletonList(nonlinear),StyleModel.stats(gray,w,h));
        StyleModel.Transform without=new StyleModel.Transform(nonlinear.coeff,nonlinear.detail,with.weight,true);
        double e1=0,e2=0;for(int i=0;i<gray.length;i++){e1+=Math.abs((with.apply(gray[i])&255)-(curve[i]&255));e2+=Math.abs((without.apply(gray[i])&255)-(curve[i]&255));}
        require(e1<e2,"nonlinear curve improves error "+e1+" < "+e2);
        System.out.println("PASS nonlinear curve "+e2/gray.length+" -> "+e1/gray.length+"; legacy FYS2 preserved");
        // Learn separate texture responses in pale and dark areas while retaining old curve files.
        int tw=200,th=120;int[] tex=new int[tw*th],ref=new int[tex.length];
        for(int y=0;y<th;y++)for(int x=0;x<tw;x++){
            boolean pale=x<100;int level=pale?207:65;double wave=Math.sin(x*1.25)+.55*Math.cos(y*1.33);
            int a0=cap(level+(int)(9*wave)),b0=cap(level+(int)((pale?14:5)*wave));
            tex[y*tw+x]=0xff000000|a0*65793;ref[y*tw+x]=0xff000000|b0*65793;
        }
        StyleModel.Sample material=StyleModel.fit(tex,ref,tw,th,true);
        require(material.groups[1]>material.groups[2]+.24f,"separate material gains "+Arrays.toString(material.groups));
        ByteArrayOutputStream curveOld=new ByteArrayOutputStream();DataOutputStream v3=new DataOutputStream(curveOld);
        v3.writeInt(StyleModel.CURVE_MAGIC);v3.writeInt(1);v3.writeLong(material.id);v3.writeBoolean(true);
        for(float v:material.stats)v3.writeFloat(v);for(float[] row:material.coeff)for(float v:row)v3.writeFloat(v);v3.writeFloat(material.detail);
        for(float[] row:material.tone)for(float v:row)v3.writeFloat(v);v3.flush();
        StyleModel.Sample restoredV3=StyleModel.read(new ByteArrayInputStream(curveOld.toByteArray())).get(0);
        require(restoredV3.groups[1]==material.detail&&restoredV3.tone[0][2]==material.tone[0][2],"v3 compatibility");
        StyleModel.merge(f,Collections.singletonList(material));StyleModel.Sample saved=StyleModel.load(f).get(1);
        require(Arrays.equals(saved.groups,material.groups),"material learning persisted");
        System.out.println("PASS pale/dark texture gains "+Arrays.toString(material.groups)+"; FYS3 curve data preserved");
        f.delete();folder.delete();
        System.out.println("PASS learned color error "+error(null,a)+" -> "+error(t,a)+", mismatch rejection, unpaired, persistence, dedupe, backup validation");
    }
}

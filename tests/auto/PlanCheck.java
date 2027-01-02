package com.flipyear.album;
import java.util.*;
public final class PlanCheck{
    static void check(boolean b){if(!b)throw new AssertionError();}
    static AutoPlan plan(int[] p){return new AutoPlan(p,320,240,80,3);}
    static int grey(int g){return 0xff000000|g*65793;}
    public static void main(String[] args){
        int[] p=new int[320*240];Random rnd=new Random(4);
        Arrays.fill(p,grey(150));AutoPlan a=plan(p);check(a.flat&&a.focus.length==0&&!a.color(true));
        for(int i=0;i<p.length;i++)p[i]=grey(12+(i%320)/8);
        a=plan(p);check(a.light==AutoPlan.VERY_DARK);
        for(int i=0;i<p.length;i++)p[i]=grey(64+(i%320)/6);
        check(plan(p).light==AutoPlan.DARK);
        for(int i=0;i<p.length;i++)p[i]=grey(i%320*240/320);
        a=plan(p);check(a.color(true)&&!a.color(false)&&!a.faces(false,400));
        for(int i=0;i<p.length;i++)p[i]=grey(i%320%12<2&&i/320%15<9?0:255);
        a=plan(p);check(a.document&&!a.color(true)&&a.focus.length==0&&a.scale(320,240,500)==1);check(FullPhotoPolicy.scale(a,320,240,500)==0);
        for(int i=0;i<p.length;i++)p[i]=grey(120+rnd.nextInt(55)-27);
        a=plan(p);check(a.noisy&&a.focus.length==0);
        for(int i=0;i<p.length;i++)p[i]=grey(202+(int)(9*Math.sin(i%320*.9)+7*Math.cos(i/320*.76)))+0x90000;
        a=plan(p);check(a.focus.length==3&&!a.gray&&a.scale(320,240,500)==2);
        check(FullPhotoPolicy.scale(a,1024,1536,256)==2&&FullPhotoPolicy.scale(a,1024,1536,128)==0&&FullPhotoPolicy.scale(a,4096,3072,512)==0);
        check(FullPhotoPolicy.strength(true,false,1)<FullPhotoPolicy.strength(false,true,1));
        check(a.scale(2048,1536,256)==1&&a.scale(320,240,128)==1);
        for(int i=0;i<p.length;i++)p[i]=grey(108+(int)(38*Math.sin(i%320*.12)))+0x150000;
        a=plan(p);check(a.soft&&a.deblur(true,false,320,240,320)&&!a.deblur(true,true,320,240,320));
        check(!a.deblur(true,false,1600,1200,320)&&!a.deblur(false,false,320,240,320));
        int[] patch=new int[100],bg=new int[100];
        Arrays.fill(patch,grey(240));Arrays.fill(bg,grey(200));
        QuickFinish.blend(patch,bg,10,10,10,10,30,30,3,true);
        check(patch[0]==grey(200)&&patch[55]==grey(240)&&patch[59]==grey(200));
        check(QuickFinish.pixel(grey(173),grey(173),grey(173),grey(173),grey(173),false,true,false)==grey(173));
        System.out.println("PASS flat / night / dim / gray / missing models / document / noise / texture / memory / deblur / feathering");
    }
}

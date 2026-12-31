package com.flipyear.upscale;

/** Soft tone extension for the HD pipeline before neural processing.
 * Computed from the original and the same-size tone correction. */
final class ExtraStrength {
    private ExtraStrength(){}
    private static float unit(float v){return Math.max(0,Math.min(1,v));}
    private static int soft(float base,float extra){
        float room=extra>0?255-base:base;
        if(room<=0)return (int)base;
        return Math.round(base+extra*room/(room+Math.abs(extra)));
    }
    static int apply(int raw,int edited,int strength,AutoRetouch plan){
        if(raw==edited||(raw>>>24)==0)return raw;
        float t=(strength-100)/80f;
        float r=edited>>>16&255,g=edited>>>8&255,b=edited&255;
        float rr=raw>>>16&255,gg=raw>>>8&255,bb=raw&255;
        t*=unit((Math.abs(r-rr)+Math.abs(g-gg)+Math.abs(b-bb))/18f);
        float light=(54*r+183*g+19*b)/256;
        float input=(54*rr+183*gg+19*bb)/256;
        float warm=unit((r-b-8)/32)*unit((r-g+4)/23)*unit((g-b+12)/27);
        float clean=1-plan.denoise*.008f;
        float delta=light-input;
        float lift=delta*32/(32+Math.abs(delta));
        float mid=unit(light/54)*unit((255-light)/66);
        float shadow=unit((130-light)/90)*unit(light/38);
        float local=(light-116)*.21f*mid;
        float exposure=lift*(.58f+.48f*clean)+local+shadow*(plan.lowLight||plan.backlit?19:9);
        if(light>185&&exposure>0)exposure*=unit((248-light)/63);
        float shift=t*exposure*(1-.55f*warm);
        float span=Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b));
        float colour=t*mid*unit((166-span)/120)*unit(span/23)*(.22f+.25f*clean)*(1-.72f*warm);
        int red=soft(r,shift+(r-light)*colour);
        int green=soft(g,shift+(g-light)*colour);
        int blue=soft(b,shift+(b-light)*colour);
        return (raw&0xff000000)|(red<<16)|(green<<8)|blue;
    }
}

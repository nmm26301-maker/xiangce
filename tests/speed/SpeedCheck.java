package com.flipyear.album;
import java.util.*;
public class SpeedCheck {
    public static void main(String[] args){
        if(!RepairSpeedPolicy.recentGpuFailure(1000,2000)||RepairSpeedPolicy.recentGpuFailure(1000,1000+RepairSpeedPolicy.GPU_COOLDOWN)||RepairSpeedPolicy.recentGpuFailure(2000,1000))throw new AssertionError("cooldown");
        RepairSpeedPolicy.ProgressGate gate=new RepairSpeedPolicy.ProgressGate();int sent=0;
        for(int i=0;i<10000;i++)if(gate.send(i,i,10000))sent++;
        if(sent!=40||!gate.send(10000,10000,10000)||!gate.send(10001,0,100))throw new AssertionError("progress "+sent);
        Random rand=new Random(42);
        for(int scale=2;scale<=5;scale++){
            int w=43,h=39,ow=w*scale,oh=h*scale;ArrayList<int[]> rows=new ArrayList<>();
            for(int j=0;j<h;j++){int[] row=new int[w];for(int i=0;i<w;i++)row[i]=rand.nextInt();rows.add(row);}
            LargePng.Axis x=new LargePng.Axis(w,ow),y=new LargePng.Axis(h,oh);
            for(int gy=0;gy<oh;gy+=9){int height=Math.min(9,oh-gy);
                for(int gx=0;gx<ow;gx+=17){int width=Math.min(17,ow-gx);
                    int[] actual=new int[ow*height];LargePng.interpolateCore(rows,0,actual,ow,gx,gy,width,height,x,y,()->{});
                    for(int j=0;j<height;j++)for(int i=0;i<width;i++){
                        int xx=gx+i,yy=gy+j;int[] top=rows.get(y.left[yy]),bottom=rows.get(y.right[yy]);
                        int expected=LargePng.mix(LargePng.mix(top[x.left[xx]],top[x.right[xx]],x.frac[xx]),LargePng.mix(bottom[x.left[xx]],bottom[x.right[xx]],x.frac[xx]),y.frac[yy]);
                        if(actual[j*ow+xx]!=expected)throw new AssertionError("pixel mismatch");
                    }
                }
            }
        }
        System.out.println("PASS speed policy, 10000/40 progress coalescing, exact smart-tile pixels 2x-5x");
    }
}

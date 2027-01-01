package com.flipyear.album;

/** Elapsed monotonic time since a real progress event, never since the last UI repaint. */
final class FourXPolicy {
    static final long GPU_START=25000, GPU_STALL=45000, CPU_STALL=90000;
    static boolean fits(int w,int h){
        return w>0&&h>0&&w<=8192&&h<=8192&&(long)w*h<=4_000_000L;
    }
    static long limit(boolean cpu,int done){
        return cpu?CPU_STALL:done>0?GPU_STALL:GPU_START;
    }
    static boolean retry(boolean cpu,boolean stopped,boolean inputError){
        return !cpu&&!stopped&&!inputError;
    }
}

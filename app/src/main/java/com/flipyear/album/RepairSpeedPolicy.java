package com.flipyear.album;

/** Conservative, monotonic progress coalescing and a limited GPU failure cooldown. */
final class RepairSpeedPolicy {
    static final long GPU_COOLDOWN=20*60*1000L;
    static boolean recentGpuFailure(long last,long now){return last>0&&now>=last&&now-last<GPU_COOLDOWN;}
    static final class ProgressGate {
        private long last=-1;
        private int previousTotal=-1;
        boolean send(long now,int done,int total){
            if(last<0||now<last||total!=previousTotal||done==total||now-last>=250){
                last=now;previousTotal=total;return true;
            }
            return false;
        }
    }
}

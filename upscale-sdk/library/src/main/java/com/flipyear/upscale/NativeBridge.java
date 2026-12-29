package com.flipyear.upscale;

import android.content.res.AssetManager;

final class NativeBridge {
    static { System.loadLibrary("flipyear_upscale"); }
    private NativeBridge() {}
    static native long open(AssetManager assets, String model, boolean gpu, int threads);
    static native int[] infer(long handle, int[] pixels, int w, int h,
                              int x, int y, int coreW, int coreH, int scale, int noiseSigma);
    static native void close(long handle);
}

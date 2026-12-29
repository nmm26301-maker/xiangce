package com.flipyear.upscale;

/** A failed enhancement. No output bitmap is returned and the source remains untouched. */
public final class UpscaleException extends Exception {
    public UpscaleException(String message) { super(message); }
    public UpscaleException(String message, Throwable cause) { super(message, cause); }
}

// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl.atak;

import me.radiomesh.rfdl.atak.plugin.PluginNativeLoader;

/** Codec2 through librfdlcodec2.so (native/android). One instance per encode or decode job; not thread safe. */
public final class Codec2 implements AutoCloseable {
    private static Boolean loaded;

    private long handle;
    public final int mode;
    public final int samplesPerFrame;
    public final int bytesPerFrame;

    public static synchronized boolean available() {
        if (loaded == null) {
            try {
                loaded = PluginNativeLoader.load("rfdlcodec2");
            } catch (Throwable t) {
                loaded = false;
            }
        }
        return loaded;
    }

    public Codec2(int mode) {
        if (!available()) {
            throw new IllegalStateException("Codec2 library not loaded");
        }
        handle = nativeCreate(mode);
        if (handle == 0) {
            throw new IllegalArgumentException("Codec2 mode " + mode + " not available");
        }
        this.mode = mode;
        samplesPerFrame = nativeSamplesPerFrame(handle);
        bytesPerFrame = nativeBytesPerFrame(handle);
    }

    public void encode(short[] pcm, byte[] bits) {
        nativeEncode(handle, pcm, bits);
    }

    public void decode(byte[] bits, short[] pcm) {
        nativeDecode(handle, bits, pcm);
    }

    @Override
    public synchronized void close() {
        if (handle != 0) {
            nativeDestroy(handle);
            handle = 0;
        }
    }

    private static native long nativeCreate(int mode);

    private static native void nativeDestroy(long h);

    private static native int nativeSamplesPerFrame(long h);

    private static native int nativeBytesPerFrame(long h);

    private static native void nativeEncode(long h, short[] pcm, byte[] bits);

    private static native void nativeDecode(long h, byte[] bits, short[] pcm);
}

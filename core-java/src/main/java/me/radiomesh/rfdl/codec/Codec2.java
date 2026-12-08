// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl.codec;

/**
 * Codec2 through the rfdlcodec2 JNI library (native/jni): librfdlcodec2.so on Android and Linux,
 * rfdlcodec2.dll on Windows. One instance per encode or decode job; not thread safe.
 *
 * <p>Hosts that can't use System.loadLibrary (an ATAK plugin, whose libraries aren't on ATAK's path) set a
 * {@link Loader} first.
 */
public final class Codec2 implements AutoCloseable {
    /** Loads the library; true when it did. */
    public interface Loader {
        boolean load() throws Exception;
    }

    private static Loader loader = () -> {
        System.loadLibrary("rfdlcodec2");
        return true;
    };
    private static Boolean loaded;
    private static String loadError;

    private long handle;
    public final int mode;
    public final int samplesPerFrame;
    public final int bytesPerFrame;

    public static synchronized void setLoader(Loader l) {
        loader = l;
        loaded = null;
    }

    public static synchronized boolean available() {
        if (loaded == null) {
            try {
                loaded = loader.load();
                if (!loaded) {
                    loadError = "rfdlcodec2 library not found";
                }
            } catch (Throwable t) {
                loaded = false;
                loadError = t.toString();
            }
        }
        return loaded;
    }

    /** Why the library didn't load, or null. */
    public static synchronized String loadError() {
        return loadError;
    }

    public Codec2(int mode) {
        if (!available()) {
            throw new IllegalStateException("Codec2 library not loaded: " + loadError);
        }
        handle = nativeCreate(mode);
        if (handle == 0) {
            throw new IllegalArgumentException("Codec2 mode " + mode + " not available");
        }
        this.mode = mode;
        samplesPerFrame = nativeSamplesPerFrame(handle);
        bytesPerFrame = nativeBytesPerFrame(handle);
    }

    /** One frame: samplesPerFrame samples of 8 kHz audio to bytesPerFrame bytes. */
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

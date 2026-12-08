// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * A recorded voice message (TYPE_VOICE): Codec2 frames with who sent it.
 *
 * <pre>
 * version 1 | codec2 mode | frames (2) | bytes per frame | unix time (4) | callsign | uid | to | frames...
 * </pre>
 * Strings are one length octet and UTF-8. Modes are Codec2's numbers (CODEC2_MODE_1200 = 5 and so on).
 */
public final class VoiceMessage {
    public static final int VERSION = 1;
    public static final int MODE_3200 = 0, MODE_2400 = 1, MODE_1600 = 2, MODE_1400 = 3, MODE_1300 = 4,
            MODE_1200 = 5, MODE_700C = 8;

    public final int mode;
    public final int frameCount;
    public final int bytesPerFrame;
    public final long unixTime;
    public final String callsign;
    public final String uid;
    public final String to;
    public final byte[] frames;

    public VoiceMessage(int mode, int bytesPerFrame, long unixTime, String callsign, String uid, String to, byte[] frames) {
        if (bytesPerFrame <= 0 || frames.length % bytesPerFrame != 0) {
            throw new IllegalArgumentException("frames aren't a whole number of " + bytesPerFrame + "-byte frames");
        }
        this.mode = mode;
        this.bytesPerFrame = bytesPerFrame;
        this.frameCount = frames.length / bytesPerFrame;
        this.unixTime = unixTime;
        this.callsign = callsign == null ? "" : callsign;
        this.uid = uid == null ? "" : uid;
        this.to = to == null ? "" : to;
        this.frames = frames;
    }

    /** Samples (8 kHz) per frame of a mode: 160 (20 ms) for 3200 and 2400, 320 (40 ms) for the others. */
    public static int samplesPerFrame(int mode) {
        return mode == MODE_3200 || mode == MODE_2400 ? 160 : 320;
    }

    /** Codec2's bits per frame of a mode, as bytes. */
    public static int bytesPerFrame(int mode) {
        switch (mode) {
            case MODE_3200: return 8;
            case MODE_2400: return 6;
            case MODE_1600: return 8;
            case MODE_1400: return 7;
            case MODE_1300: return 7;
            case MODE_1200: return 6;
            case MODE_700C: return 4;
            default: throw new IllegalArgumentException("unknown Codec2 mode " + mode);
        }
    }

    public static String modeName(int mode) {
        switch (mode) {
            case MODE_3200: return "3200";
            case MODE_2400: return "2400";
            case MODE_1600: return "1600";
            case MODE_1400: return "1400";
            case MODE_1300: return "1300";
            case MODE_1200: return "1200";
            case MODE_700C: return "700C";
            default: return "mode " + mode;
        }
    }

    public long durationMs() {
        return (long) frameCount * samplesPerFrame(mode) / 8;
    }

    public byte[] encode() {
        ByteArrayOutputStream out = new ByteArrayOutputStream(frames.length + 64);
        out.write(VERSION);
        out.write(mode);
        out.write(frameCount >>> 8);
        out.write(frameCount);
        out.write(bytesPerFrame);
        out.write((int) (unixTime >>> 24));
        out.write((int) (unixTime >>> 16));
        out.write((int) (unixTime >>> 8));
        out.write((int) unixTime);
        str(out, callsign);
        str(out, uid);
        str(out, to);
        out.write(frames, 0, frames.length);
        return out.toByteArray();
    }

    public static VoiceMessage decode(byte[] b) {
        if (b.length < 9 || b[0] != VERSION) {
            throw new IllegalArgumentException("not a version 1 voice message");
        }
        int mode = b[1] & 0xFF;
        int frames = ((b[2] & 0xFF) << 8) | (b[3] & 0xFF);
        int bpf = b[4] & 0xFF;
        long t = ((long) (b[5] & 0xFF) << 24) | ((b[6] & 0xFF) << 16) | ((b[7] & 0xFF) << 8) | (b[8] & 0xFF);
        int[] pos = {9};
        String callsign = str(b, pos), uid = str(b, pos), to = str(b, pos);
        int n = frames * bpf;
        if (bpf == 0 || pos[0] + n > b.length) {
            throw new IllegalArgumentException("voice message is short");
        }
        byte[] f = new byte[n];
        System.arraycopy(b, pos[0], f, 0, n);
        return new VoiceMessage(mode, bpf, t, callsign, uid, to, f);
    }

    private static void str(ByteArrayOutputStream out, String s) {
        byte[] u = s.getBytes(StandardCharsets.UTF_8);
        int n = Math.min(u.length, 255);
        out.write(n);
        out.write(u, 0, n);
    }

    private static String str(byte[] b, int[] pos) {
        if (pos[0] >= b.length) {
            throw new IllegalArgumentException("voice message is short");
        }
        int n = b[pos[0]++] & 0xFF;
        if (pos[0] + n > b.length) {
            throw new IllegalArgumentException("voice message is short");
        }
        String s = new String(b, pos[0], n, StandardCharsets.UTF_8);
        pos[0] += n;
        return s;
    }
}

// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl;

import java.nio.charset.StandardCharsets;

/**
 * Text messages other DMR radios understand, as RadioFoundry's gateway carries them
 * (docs/spec/dmr-data.md 5.1 and 5.3): ETSI IP text on UDP 5016 (UTF-16BE) and Motorola TMS on UDP 4007.
 */
public final class DmrText {
    public static final int PORT_ETSI = 5016;
    public static final int PORT_TMS = 4007;
    public static final int MAX_CHARS = 140;

    private DmrText() {}

    /** ETSI IP text: UTF-16BE, no byte order mark, no terminator; Latin-1 only on the radio side. */
    public static byte[] encodeEtsi(String text) {
        return clip(text).getBytes(StandardCharsets.UTF_16BE);
    }

    public static String decodeEtsi(byte[] p) {
        int off = 0;
        boolean le = false;
        if (p.length >= 2) {
            int bom = ((p[0] & 0xFF) << 8) | (p[1] & 0xFF);
            if (bom == 0xFEFF) {
                off = 2;
            } else if (bom == 0xFFFE) {
                off = 2;
                le = true;
            }
        }
        int n = (p.length - off) / 2 * 2;
        String s = new String(p, off, n, le ? StandardCharsets.UTF_16LE : StandardCharsets.UTF_16BE);
        int z = s.indexOf('\0');
        return trim(z >= 0 ? s.substring(0, z) : s);
    }

    /** A Motorola TMS simple text message without an ACK request (sequence number seq). */
    public static byte[] encodeTms(String text, int seq) {
        String t = clip(text);
        byte[] u = t.getBytes(StandardCharsets.UTF_16LE);
        byte[] p = new byte[6 + u.length];
        int len = p.length - 2;
        p[0] = (byte) (len >>> 8);
        p[1] = (byte) len;
        p[2] = (byte) 0xA0;
        p[3] = 0x00;
        p[4] = (byte) (0x80 | (seq & 0x1F));
        p[5] = 0x04;
        System.arraycopy(u, 0, p, 6, u.length);
        return p;
    }

    /** The text of a TMS simple text message, or null (an ACK, a control PDU, malformed). */
    public static String decodeTms(byte[] p) {
        if (p.length < 4) {
            return null;
        }
        int h = p[2] & 0xFF;
        int end = Math.min((((p[0] & 0xFF) << 8) | (p[1] & 0xFF)) + 2, p.length);
        int idx = 4 + (p[3] & 0xFF);
        if ((h & 0x1F) == 0x1F || (h & 0x10) != 0 || (h & 0x0F) != 0) {
            return null;
        }
        if ((h & 0x80) != 0) {
            while (idx < end) {
                if ((p[idx++] & 0x80) == 0) {
                    break;
                }
            }
        }
        StringBuilder sb = new StringBuilder();
        for (; idx + 1 < end; idx += 2) {
            char c = (char) ((p[idx] & 0xFF) | ((p[idx + 1] & 0xFF) << 8));
            if (c == 0) {
                break;
            }
            sb.append(c);
        }
        return trim(sb.toString());
    }

    private static String clip(String text) {
        String t = text == null ? "" : text;
        return t.length() > MAX_CHARS ? t.substring(0, MAX_CHARS) : t;
    }

    private static String trim(String s) {
        int a = 0, b = s.length();
        while (a < b && (s.charAt(a) == '\r' || s.charAt(a) == '\n')) {
            a++;
        }
        while (b > a && (s.charAt(b - 1) == '\r' || s.charAt(b - 1) == '\n')) {
            b--;
        }
        return s.substring(a, b);
    }
}

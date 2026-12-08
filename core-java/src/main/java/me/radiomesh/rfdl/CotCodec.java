// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import java.util.zip.Adler32;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * CoT XML in a TYPE_COT message: one format octet, then zlib (RFC 1950) with a preset dictionary of the
 * strings ATAK and WinTAK put in nearly every event, or the plain UTF-8 XML. The dictionary is part of
 * the protocol: both ends must have it byte for byte (its Adler-32 is in PROTOCOL.md and the tests).
 */
public final class CotCodec {
    public static final int FORMAT_XML = 0;
    public static final int FORMAT_ZLIB_DICT = 1;

    /** Version 1 of the dictionary. Never change it: add a new format with a new one instead. */
    public static final String DICTIONARY_V1 =
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<__serverdestination destinations=\"\"/><archive/><color argb=\"-1\"/>"
            + "<link uid=\"\" production_time=\"\" type=\"a-f-G-U-C\" parent_callsign=\"\" relation=\"p-p\"/>"
            + "<usericon iconsetpath=\"COT_MAPPING_2525B/a-f/a-f-G\"/>"
            + "<__chat parent=\"RootContactGroup\" groupOwner=\"false\" messageId=\"\" chatroom=\"All Chat Rooms\" "
            + "id=\"All Chat Rooms\" senderCallsign=\"\"><chatgrp uid0=\"\" uid1=\"All Chat Rooms\" id=\"All Chat Rooms\"/></__chat>"
            + "<remarks source=\"BAO.F.ATAK.\" to=\"All Chat Rooms\" time=\"\"></remarks>"
            + "<marti><dest callsign=\"\"/></marti>"
            + "type=\"b-t-f\" GeoChat.ANDROID-"
            + "<takv device=\"\" platform=\"ATAK-CIV\" os=\"\" version=\"\"/><takv platform=\"WinTAK-CIV\" "
            + "<precisionlocation geopointsrc=\"GPS\" altsrc=\"GPS\"/><precisionlocation altsrc=\"DTED0\"/>"
            + "<status battery=\"\"/><track course=\"\" speed=\"0.0\"/><uid Droid=\"\"/>"
            + "<__group name=\"Cyan\" role=\"Team Member\"/>"
            + "<contact endpoint=\"*:-1:stcp\" callsign=\"\"/>"
            + "</detail></event>"
            + "<event version=\"2.0\" uid=\"\" type=\"a-f-G-U-C\" time=\"2026-01-01T00:00:00.000Z\" "
            + "start=\"2026-01-01T00:00:00.000Z\" stale=\"2026-01-01T00:00:00.000Z\" how=\"h-g-i-g-o\">"
            + "<event version=\"2.0\" uid=\"\" type=\"a-f-G-U-C\" time=\"\" start=\"\" stale=\"\" how=\"m-g\">"
            + "<point lat=\"\" lon=\"\" hae=\"\" ce=\"9999999.0\" le=\"9999999.0\"/><detail>";

    private static final byte[] DICT = DICTIONARY_V1.getBytes(StandardCharsets.US_ASCII);

    private static final Pattern NOISE = Pattern.compile(
            "<(takv|precisionlocation|__serverdestination)\\b[^>]*/>");
    private static final Pattern DECL = Pattern.compile("^\\s*<\\?xml[^>]*\\?>\\s*");

    private CotCodec() {}

    public static long dictionaryAdler32() {
        Adler32 a = new Adler32();
        a.update(DICT);
        return a.getValue();
    }

    /** Drop what other ends don't need from an event (the XML declaration, takv, precisionlocation). */
    public static String slim(String xml) {
        String s = DECL.matcher(xml).replaceFirst("");
        return NOISE.matcher(s).replaceAll("").trim();
    }

    public static byte[] encode(String xml) {
        byte[] raw = xml.getBytes(StandardCharsets.UTF_8);
        Deflater d = new Deflater(Deflater.BEST_COMPRESSION);
        try {
            d.setDictionary(DICT);
            d.setInput(raw);
            d.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream(raw.length / 2 + 16);
            out.write(FORMAT_ZLIB_DICT);
            byte[] buf = new byte[1024];
            while (!d.finished()) {
                int n = d.deflate(buf);
                out.write(buf, 0, n);
            }
            byte[] z = out.toByteArray();
            if (z.length >= raw.length + 1) {
                byte[] plain = new byte[raw.length + 1];
                plain[0] = FORMAT_XML;
                System.arraycopy(raw, 0, plain, 1, raw.length);
                return plain;
            }
            return z;
        } finally {
            d.end();
        }
    }

    public static String decode(byte[] body) throws DataFormatException {
        if (body.length < 1) {
            throw new DataFormatException("empty");
        }
        if (body[0] == FORMAT_XML) {
            return new String(body, 1, body.length - 1, StandardCharsets.UTF_8);
        }
        if (body[0] != FORMAT_ZLIB_DICT) {
            throw new DataFormatException("unknown CoT format " + (body[0] & 0xFF));
        }
        Inflater inf = new Inflater();
        try {
            inf.setInput(body, 1, body.length - 1);
            ByteArrayOutputStream out = new ByteArrayOutputStream(body.length * 4);
            byte[] buf = new byte[2048];
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0) {
                    if (inf.needsDictionary()) {
                        inf.setDictionary(DICT);
                    } else if (inf.needsInput()) {
                        throw new DataFormatException("truncated");
                    }
                }
                out.write(buf, 0, n);
                if (out.size() > 256 * 1024) {
                    throw new DataFormatException("too long");
                }
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            inf.end();
        }
    }
}

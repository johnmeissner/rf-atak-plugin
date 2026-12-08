// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;

/** CoT events the plugins make themselves: a GeoChat line in All Chat Rooms (DMR texts, voice message notices). */
public final class CotBuilder {
    public static final String ALL_CHAT = "All Chat Rooms";

    private CotBuilder() {}

    public static String time(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }

    public static String escape(String s) {
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': b.append("&amp;"); break;
                case '<': b.append("&lt;"); break;
                case '>': b.append("&gt;"); break;
                case '"': b.append("&quot;"); break;
                case '\'': b.append("&apos;"); break;
                default:
                    if (c >= 0x20 || c == '\n' || c == '\t') {
                        b.append(c);
                    }
            }
        }
        return b.toString();
    }

    /** UID for a DMR radio without a TAK identity of its own. */
    public static String dmrUid(int dmrId) {
        return "DMR-" + dmrId;
    }

    /**
     * A GeoChat message to All Chat Rooms from senderUid / callsign, as ATAK makes one, marked as from the radio
     * (so it is never sent back over it).
     */
    public static String geoChat(String senderUid, String callsign, String text, long now, int senderId) {
        String id = UUID.randomUUID().toString();
        String t = time(now), stale = time(now + 86_400_000L);
        String uid = escape(senderUid), cs = escape(callsign);
        return "<event version=\"2.0\" uid=\"GeoChat." + uid + "." + ALL_CHAT + "." + id + "\" type=\"b-t-f\" time=\"" + t
                + "\" start=\"" + t + "\" stale=\"" + stale + "\" how=\"h-g-i-g-o\">"
                + "<point lat=\"0.0\" lon=\"0.0\" hae=\"9999999.0\" ce=\"9999999.0\" le=\"9999999.0\"/><detail>"
                + "<__chat parent=\"RootContactGroup\" groupOwner=\"false\" messageId=\"" + id + "\" chatroom=\"" + ALL_CHAT
                + "\" id=\"" + ALL_CHAT + "\" senderCallsign=\"" + cs + "\"><chatgrp uid0=\"" + uid + "\" uid1=\"" + ALL_CHAT
                + "\" id=\"" + ALL_CHAT + "\"/></__chat><link uid=\"" + uid + "\" type=\"a-f-G-U-C\" relation=\"p-p\"/>"
                + "<remarks source=\"BAO.F.ATAK." + uid + "\" to=\"" + ALL_CHAT + "\" time=\"" + t + "\">" + escape(text)
                + "</remarks><" + CotPolicy.MARKER + " id=\"" + senderId + "\"/></detail></event>";
    }

    /** The callsign in an event's contact detail, or null. */
    public static String callsign(String xml) {
        int c = xml.indexOf("<contact ");
        if (c < 0) {
            return null;
        }
        int a = xml.indexOf("callsign=\"", c);
        int end = xml.indexOf('>', c);
        if (a < 0 || (end >= 0 && a > end)) {
            return null;
        }
        int b = xml.indexOf('"', a + 10);
        return b < 0 ? null : xml.substring(a + 10, b);
    }
}

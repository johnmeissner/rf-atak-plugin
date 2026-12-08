// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which outgoing CoT events go over the radio. The DMR channel carries about 200 bytes a second, so our
 * own position goes at most every {@code pliIntervalS} seconds (sooner after a move of {@code pliMoveM}
 * metres), the same event isn't sent twice within {@code repeatS} seconds, and events that came from the
 * radio are never sent back to it (they carry the {@code <__rfdl/>} detail we add on receive).
 */
public final class CotPolicy {
    public static final String MARKER = "__rfdl";
    private static final Pattern UID = Pattern.compile("<event\\b[^>]*?\\buid=\"([^\"]*)\"");
    private static final Pattern TYPE = Pattern.compile("<event\\b[^>]*?\\btype=\"([^\"]*)\"");
    private static final Pattern POINT_LAT = Pattern.compile("<point\\b[^>]*?\\blat=\"([^\"]*)\"");
    private static final Pattern POINT_LON = Pattern.compile("<point\\b[^>]*?\\blon=\"([^\"]*)\"");
    private static final Pattern DETAIL_OPEN = Pattern.compile("<detail\\s*>|<detail\\s*/>");

    public volatile boolean sendPli = true;
    public volatile int pliIntervalS = 120;
    public volatile int pliMoveM = 100;
    public volatile boolean sendChat = true;
    public volatile boolean sendOther = true;
    public volatile int repeatS = 20;

    private final Map<String, Long> lastSent = new HashMap<>();
    private long lastPli = Long.MIN_VALUE / 2;
    private double pliLat = Double.NaN, pliLon = Double.NaN;

    public static String uid(String xml) {
        Matcher m = UID.matcher(xml);
        return m.find() ? m.group(1) : "";
    }

    public static String type(String xml) {
        Matcher m = TYPE.matcher(xml);
        return m.find() ? m.group(1) : "";
    }

    public static boolean isChat(String type) {
        return type.startsWith("b-t-f");
    }

    public static boolean fromRadio(String xml) {
        return xml.contains("<" + MARKER);
    }

    /** The event with our marker detail, so it is never sent back over the radio. */
    public static String mark(String xml, int senderId) {
        String tag = "<" + MARKER + " id=\"" + senderId + "\"/>";
        Matcher m = DETAIL_OPEN.matcher(xml);
        if (m.find()) {
            String found = m.group();
            String rep = found.endsWith("/>") ? "<detail>" + tag + "</detail>" : found + tag;
            return xml.substring(0, m.start()) + rep + xml.substring(m.end());
        }
        int end = xml.lastIndexOf("</event>");
        return end < 0 ? xml : xml.substring(0, end) + "<detail>" + tag + "</detail>" + xml.substring(end);
    }

    /** Whether to send this event now. selfUid: our own marker's UID (our position reports). */
    public synchronized boolean shouldSend(String xml, String selfUid, long now) {
        if (fromRadio(xml)) {
            return false;
        }
        String uid = uid(xml), type = type(xml);
        if (uid.isEmpty()) {
            return false;
        }
        if (isChat(type)) {
            return sendChat && fresh(uid, now);
        }
        if (uid.equals(selfUid) && type.startsWith("a-")) {
            if (!sendPli) {
                return false;
            }
            double lat = num(POINT_LAT, xml), lon = num(POINT_LON, xml);
            boolean moved = !Double.isNaN(pliLat) && !Double.isNaN(lat)
                    && metres(pliLat, pliLon, lat, lon) >= pliMoveM && now - lastPli >= 15_000;
            if (now - lastPli >= pliIntervalS * 1000L || moved || Double.isNaN(pliLat)) {
                lastPli = now;
                pliLat = lat;
                pliLon = lon;
                return true;
            }
            return false;
        }
        if (type.startsWith("t-x-")) {
            return false;   // takPong, takRequest and the like: chatter for TAK servers
        }
        return sendOther && fresh(uid + "|" + type + "|" + xml.hashCode(), now);
    }

    private boolean fresh(String key, long now) {
        Long t = lastSent.get(key);
        if (t != null && now - t < repeatS * 1000L) {
            return false;
        }
        lastSent.put(key, now);
        if (lastSent.size() > 500) {
            Iterator<Map.Entry<String, Long>> it = lastSent.entrySet().iterator();
            while (it.hasNext()) {
                if (now - it.next().getValue() > repeatS * 1000L) {
                    it.remove();
                }
            }
        }
        return true;
    }

    private static double num(Pattern p, String xml) {
        Matcher m = p.matcher(xml);
        if (!m.find()) {
            return Double.NaN;
        }
        try {
            return Double.parseDouble(m.group(1));
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    static double metres(double lat1, double lon1, double lat2, double lon2) {
        double r = 6371000, p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dp = p2 - p1, dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * r * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }
}

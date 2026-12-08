// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System;
using System.Globalization;
using System.Text;

namespace RfDatalink.Core
{
    /// <summary>CoT events the plugins make themselves (port of core-java CotBuilder).</summary>
    public static class CotBuilder
    {
        public const string AllChat = "All Chat Rooms";

        public static string Time(long ms) =>
            DateTimeOffset.FromUnixTimeMilliseconds(ms).UtcDateTime.ToString("yyyy-MM-dd'T'HH:mm:ss.fff'Z'", CultureInfo.InvariantCulture);

        public static string Escape(string s)
        {
            var b = new StringBuilder(s.Length + 16);
            foreach (char c in s)
            {
                switch (c)
                {
                    case '&': b.Append("&amp;"); break;
                    case '<': b.Append("&lt;"); break;
                    case '>': b.Append("&gt;"); break;
                    case '"': b.Append("&quot;"); break;
                    case '\'': b.Append("&apos;"); break;
                    default:
                        if (c >= 0x20 || c == '\n' || c == '\t')
                        {
                            b.Append(c);
                        }
                        break;
                }
            }
            return b.ToString();
        }

        public static string DmrUid(int dmrId) => "DMR-" + dmrId;

        public static string GeoChat(string senderUid, string callsign, string text, long now, int senderId)
        {
            string id = Guid.NewGuid().ToString();
            string t = Time(now), stale = Time(now + 86_400_000L);
            string uid = Escape(senderUid), cs = Escape(callsign);
            return "<event version=\"2.0\" uid=\"GeoChat." + uid + "." + AllChat + "." + id + "\" type=\"b-t-f\" time=\"" + t
                + "\" start=\"" + t + "\" stale=\"" + stale + "\" how=\"h-g-i-g-o\">"
                + "<point lat=\"0.0\" lon=\"0.0\" hae=\"9999999.0\" ce=\"9999999.0\" le=\"9999999.0\"/><detail>"
                + "<__chat parent=\"RootContactGroup\" groupOwner=\"false\" messageId=\"" + id + "\" chatroom=\"" + AllChat
                + "\" id=\"" + AllChat + "\" senderCallsign=\"" + cs + "\"><chatgrp uid0=\"" + uid + "\" uid1=\"" + AllChat
                + "\" id=\"" + AllChat + "\"/></__chat><link uid=\"" + uid + "\" type=\"a-f-G-U-C\" relation=\"p-p\"/>"
                + "<remarks source=\"BAO.F.ATAK." + uid + "\" to=\"" + AllChat + "\" time=\"" + t + "\">" + Escape(text)
                + "</remarks><" + CotPolicy.Marker + " id=\"" + senderId + "\"/></detail></event>";
        }

        public static string Callsign(string xml)
        {
            int c = xml.IndexOf("<contact ", StringComparison.Ordinal);
            if (c < 0)
            {
                return null;
            }
            int a = xml.IndexOf("callsign=\"", c, StringComparison.Ordinal);
            int end = xml.IndexOf('>', c);
            if (a < 0 || (end >= 0 && a > end))
            {
                return null;
            }
            int b = xml.IndexOf('"', a + 10);
            return b < 0 ? null : xml.Substring(a + 10, b - a - 10);
        }
    }
}

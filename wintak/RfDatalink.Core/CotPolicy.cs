// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Text.RegularExpressions;

namespace RfDatalink.Core
{
    /// <summary>Which outgoing CoT events go over the radio (port of core-java CotPolicy).</summary>
    public sealed class CotPolicy
    {
        public const string Marker = "__rfdl";
        private static readonly Regex UidRx = new Regex("<event\\b[^>]*?\\buid=\"([^\"]*)\"");
        private static readonly Regex TypeRx = new Regex("<event\\b[^>]*?\\btype=\"([^\"]*)\"");
        private static readonly Regex LatRx = new Regex("<point\\b[^>]*?\\blat=\"([^\"]*)\"");
        private static readonly Regex LonRx = new Regex("<point\\b[^>]*?\\blon=\"([^\"]*)\"");
        private static readonly Regex DetailOpen = new Regex("<detail\\s*>|<detail\\s*/>");

        public volatile bool SendPli = true;
        public volatile int PliIntervalS = 120;
        public volatile int PliMoveM = 100;
        public volatile bool SendChat = true;
        public volatile bool SendOther = true;
        public volatile int RepeatS = 20;

        private readonly object _lock = new object();
        private readonly Dictionary<string, long> _lastSent = new Dictionary<string, long>();
        private long _lastPli = long.MinValue / 2;
        private double _pliLat = double.NaN, _pliLon = double.NaN;

        public static string Uid(string xml)
        {
            var m = UidRx.Match(xml);
            return m.Success ? m.Groups[1].Value : "";
        }

        public static string Type(string xml)
        {
            var m = TypeRx.Match(xml);
            return m.Success ? m.Groups[1].Value : "";
        }

        public static bool IsChat(string type) => type.StartsWith("b-t-f", StringComparison.Ordinal);

        public static bool FromRadio(string xml) => xml.Contains("<" + Marker);

        public static string Mark(string xml, int senderId)
        {
            string tag = "<" + Marker + " id=\"" + senderId + "\"/>";
            var m = DetailOpen.Match(xml);
            if (m.Success)
            {
                string rep = m.Value.EndsWith("/>", StringComparison.Ordinal) ? "<detail>" + tag + "</detail>" : m.Value + tag;
                return xml.Substring(0, m.Index) + rep + xml.Substring(m.Index + m.Length);
            }
            int end = xml.LastIndexOf("</event>", StringComparison.Ordinal);
            return end < 0 ? xml : xml.Substring(0, end) + "<detail>" + tag + "</detail>" + xml.Substring(end);
        }

        public bool ShouldSend(string xml, string selfUid, long now)
        {
            lock (_lock)
            {
                if (FromRadio(xml))
                {
                    return false;
                }
                string uid = Uid(xml), type = Type(xml);
                if (uid.Length == 0)
                {
                    return false;
                }
                if (IsChat(type))
                {
                    return SendChat && Fresh(uid, now);
                }
                if (uid == selfUid && type.StartsWith("a-", StringComparison.Ordinal))
                {
                    if (!SendPli)
                    {
                        return false;
                    }
                    double lat = Num(LatRx, xml), lon = Num(LonRx, xml);
                    bool moved = !double.IsNaN(_pliLat) && !double.IsNaN(lat)
                        && Metres(_pliLat, _pliLon, lat, lon) >= PliMoveM && now - _lastPli >= 15_000;
                    if (now - _lastPli >= PliIntervalS * 1000L || moved || double.IsNaN(_pliLat))
                    {
                        _lastPli = now;
                        _pliLat = lat;
                        _pliLon = lon;
                        return true;
                    }
                    return false;
                }
                if (type.StartsWith("t-x-", StringComparison.Ordinal))
                {
                    return false;
                }
                return SendOther && Fresh(uid + "|" + type + "|" + xml.GetHashCode(), now);
            }
        }

        private bool Fresh(string key, long now)
        {
            if (_lastSent.TryGetValue(key, out long t) && now - t < RepeatS * 1000L)
            {
                return false;
            }
            _lastSent[key] = now;
            if (_lastSent.Count > 500)
            {
                foreach (var k in _lastSent.Where(e => now - e.Value > RepeatS * 1000L).Select(e => e.Key).ToList())
                {
                    _lastSent.Remove(k);
                }
            }
            return true;
        }

        private static double Num(Regex rx, string xml)
        {
            var m = rx.Match(xml);
            return m.Success && double.TryParse(m.Groups[1].Value, NumberStyles.Float, CultureInfo.InvariantCulture, out double v)
                ? v : double.NaN;
        }

        internal static double Metres(double lat1, double lon1, double lat2, double lon2)
        {
            double r = 6371000, p1 = lat1 * Math.PI / 180, p2 = lat2 * Math.PI / 180;
            double dp = p2 - p1, dl = (lon2 - lon1) * Math.PI / 180;
            double a = Math.Sin(dp / 2) * Math.Sin(dp / 2) + Math.Cos(p1) * Math.Cos(p2) * Math.Sin(dl / 2) * Math.Sin(dl / 2);
            return 2 * r * Math.Atan2(Math.Sqrt(a), Math.Sqrt(1 - a));
        }
    }
}

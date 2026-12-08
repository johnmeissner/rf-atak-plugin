// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;
using System.Threading;
using RfDatalink.Core;

namespace RfDatalink.Core.Tests
{
    /// <summary>
    /// The C# core's tests: the same cases as core-java's CoreTests, and the vectors core-java wrote
    /// (testvectors/vectors.txt), so both ends speak the same protocol byte for byte.
    /// Usage: RfDatalink.Core.Tests [path to vectors.txt]
    /// </summary>
    internal static class Program
    {
        private static int _passed, _failed;
        private static Dictionary<string, string> _v = new Dictionary<string, string>();

        private static int Main(string[] args)
        {
            string path = args.Length > 0 ? args[0] : FindVectors();
            foreach (var line in File.ReadAllLines(path, Encoding.UTF8))
            {
                if (line.StartsWith("#") || line.Length == 0)
                {
                    continue;
                }
                int tab = line.IndexOf('\t');
                _v[line.Substring(0, tab)] = line.Substring(tab + 1);
            }
            Test("dictionary is core-java's", DictionaryAdler);
            Test("FCS check value", () => Eq((Hdlc.Fcs16(Encoding.ASCII.GetBytes("123456789"), 0, 9, 0xFFFF) ^ 0xFFFF).ToString("x"), _v["fcs_123456789"], "fcs"));
            Test("HDLC frame like core-java's", HdlcFrame);
            Test("UDP packet like core-java's", UdpPacket);
            Test("CoT bodies from core-java decode", CotFromJava);
            Test("CoT round trip and slim", CotRoundTrip);
            Test("CoT mark like core-java's", () => Eq(CotPolicy.Mark(_v["cot_chat_slim"], 3100001), _v["cot_chat_marked"], "marked"));
            Test("voice message like core-java's", VoiceVector);
            Test("fragments like core-java's", Fragments);
            Test("repair request like core-java's", () => Eq(Hex(Rfdl.RepairRequest(3100001, 0xBEEF, new List<int> { 0, 2 })), _v["repair"], "repair"));
            Test("DMR text like core-java's", Texts);
            Test("air time like core-java's", () =>
            {
                Eq(AirScheduler.AirtimeMs(540).ToString(), _v["airtime_540"], "540");
                Eq(AirScheduler.AirtimeMs(50).ToString(), _v["airtime_50"], "50");
            });
            Test("CoT policy", Policy);
            Test("GeoChat builder", () =>
            {
                string g = CotBuilder.GeoChat(CotBuilder.DmrUid(3100002), "DMR 3100002", "a < b & \"c\"", 1796700000000L, 3100002);
                Check(g.Contains(">a &lt; b &amp; &quot;c&quot;</remarks>"), "escaped");
                Check(g.Contains("time=\"2026-12-08T"), "time: " + g);
                Check(CotPolicy.FromRadio(g), "marked");
                Check(CotPolicy.Uid(g).StartsWith("GeoChat.DMR-3100002.All Chat Rooms."), "uid");
                Eq(CotBuilder.Callsign(_v["cot_pli_slim"]), "KD9XYZ", "callsign");
            });
            Test("reassembler gaps", Gaps);
            Test("two datalinks over a fake air", EndToEnd);
            Test("a lost piece is asked for again", RepairEndToEnd);
            Console.WriteLine(_passed + " passed, " + _failed + " failed");
            return _failed > 0 ? 1 : 0;
        }

        private static string FindVectors()
        {
            var dir = new DirectoryInfo(AppContext.BaseDirectory);
            while (dir != null)
            {
                var f = Path.Combine(dir.FullName, "testvectors", "vectors.txt");
                if (File.Exists(f))
                {
                    return f;
                }
                dir = dir.Parent;
            }
            throw new FileNotFoundException("testvectors/vectors.txt not found above " + AppContext.BaseDirectory);
        }

        private static void Test(string name, Action body)
        {
            try
            {
                body();
                _passed++;
                Console.WriteLine("ok   " + name);
            }
            catch (Exception e)
            {
                _failed++;
                Console.WriteLine("FAIL " + name + ": " + e);
            }
        }

        private static void Check(bool c, string what)
        {
            if (!c)
            {
                throw new Exception(what);
            }
        }

        private static void Eq<T>(T a, T b, string what)
        {
            if (!EqualityComparer<T>.Default.Equals(a, b))
            {
                throw new Exception(what + ": expected <" + b + "> got <" + a + ">");
            }
        }

        private static string Hex(byte[] b) => string.Concat(b.Select(x => x.ToString("x2")));

        private static byte[] Bytes(string hex)
        {
            var b = new byte[hex.Length / 2];
            for (int i = 0; i < b.Length; i++)
            {
                b[i] = Convert.ToByte(hex.Substring(i * 2, 2), 16);
            }
            return b;
        }

        private static void DictionaryAdler() => Eq(CotCodec.DictionaryAdler32().ToString(), _v["dict_adler32"], "Adler-32");

        private static void HdlcFrame()
        {
            var info = Bytes(_v["hdlc_ip_info"]);
            Eq(Hex(Hdlc.Encode(Ppp.ProtoIp, info)), _v["hdlc_ip_frame"], "frame");
            var got = new List<byte[]>();
            var d = new Hdlc.Decoder(700, (p, data) => got.Add(data));
            var f = Bytes(_v["hdlc_ip_frame"]);
            d.Input(f, 0, f.Length);
            Eq(got.Count, 1, "decoded");
            Check(got[0].SequenceEqual(info), "info");
        }

        private static void UdpPacket()
        {
            var p = Ipv4.Udp(0x0D2F4D61, Ipv4.GroupIp(91), 17400, 17400, Encoding.ASCII.GetBytes("hello radio"), 0x1234);
            Eq(Hex(p), _v["udp_packet"], "packet");
            var u = Ipv4.ParseUdp(p);
            Eq(Ipv4.Str(u.Src), "13.47.77.97", "source");
            Eq(Encoding.ASCII.GetString(u.Payload), "hello radio", "payload");
            Eq(Ipv4.Str(Ipv4.RadioIp(9991234)), "12.152.116.66", "radio address");
        }

        private static void CotFromJava()
        {
            Eq(CotCodec.Decode(Bytes(_v["cot_pli_body"])), _v["cot_pli_slim"], "PLI");
            Eq(CotCodec.Decode(Bytes(_v["cot_chat_body"])), _v["cot_chat_slim"], "chat");
        }

        private static void CotRoundTrip()
        {
            foreach (var key in new[] { "cot_pli_slim", "cot_chat_slim" })
            {
                string xml = _v[key];
                var z = CotCodec.Encode(xml);
                Eq(CotCodec.Decode(z), xml, "round trip");
                Check(z.Length < xml.Length / 2, "compressed: " + z.Length);
                Console.WriteLine("     " + key + ": " + xml.Length + " -> " + z.Length + " bytes (core-java: " + _v[key.Replace("slim", "body")].Length / 2 + ")");
            }
            string full = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><event uid=\"a\"><detail><takv platform=\"WinTAK-CIV\"/><contact callsign=\"X\"/></detail></event>";
            Eq(CotCodec.Slim(full), "<event uid=\"a\"><detail><contact callsign=\"X\"/></detail></event>", "slim");
        }

        private static void VoiceVector()
        {
            var frames = new byte[6 * 20];
            for (int i = 0; i < frames.Length; i++)
            {
                frames[i] = (byte)(i * 7 + 1);
            }
            var v = new VoiceMessage(VoiceMessage.Mode1200, 6, 1796700000L, "KD9XYZ", "ANDROID-1", "TG 9", frames);
            Eq(Hex(v.Encode()), _v["voice_message"], "encoded");
            var b = VoiceMessage.Decode(Bytes(_v["voice_message"]));
            Eq(b.Callsign, "KD9XYZ", "callsign");
            Eq(b.DurationMs, 800L, "20 frames of 40 ms");
        }

        private static void Fragments()
        {
            var msg = Bytes(_v["frag_message"]);
            var parts = Rfdl.Fragment(Rfdl.TypeVoice, 0xBEEF, msg);
            for (int i = 0; i < parts.Count; i++)
            {
                Eq(Hex(parts[i].Encode()), _v["frag_" + i], "fragment " + i);
            }
            Check(!_v.ContainsKey("frag_" + parts.Count), "same count");
            var ra = new Rfdl.Reassembler(5000, 60000, 2);
            Rfdl.Complete c = null;
            for (int i = parts.Count - 1; i >= 0; i--)
            {
                c = ra.Add(5, Rfdl.Datagram.Decode(Bytes(_v["frag_" + i])), 0) ?? c;
            }
            Check(c != null && c.Message.SequenceEqual(msg), "reassembled");
        }

        private static void Texts()
        {
            Eq(Hex(DmrText.EncodeEtsi("Hi 73")), _v["etsi_text"], "ETSI");
            Eq(Hex(DmrText.EncodeTms("Test", 10)), _v["tms_text"], "TMS");
            Eq(DmrText.DecodeTms(Bytes(_v["tms_text"])), "Test", "TMS back");
            Eq(DmrText.DecodeEtsi(new byte[] { 0xFF, 0xFE, (byte)'O', 0, (byte)'K', 0 }), "OK", "BOM");
            Eq(DmrText.DecodeTms(new byte[] { 0, 3, 0xBF, 0, 0x0A }), null, "ACK");
        }

        private static void Policy()
        {
            var p = new CotPolicy();
            string self = "ANDROID-1a2b3c4d5e6f7a8b";
            string pli = _v["cot_pli_slim"];
            Check(p.ShouldSend(pli, self, 0), "first PLI");
            Check(!p.ShouldSend(pli, self, 30_000), "rate limited");
            Check(p.ShouldSend(pli.Replace("44.8113371", "44.8133371"), self, 40_000), "moved");
            Check(p.ShouldSend(_v["cot_chat_slim"], self, 0), "chat");
            Check(!p.ShouldSend(_v["cot_chat_marked"], self, 0), "never back to the radio");
        }

        private static void Gaps()
        {
            var parts = Rfdl.Fragment(Rfdl.TypeVoice, 5, new byte[2000]);
            var ra = new Rfdl.Reassembler(5000, 60000, 2);
            ra.Add(7, parts[0], 0);
            ra.Add(7, parts[2], 100);
            Check(ra.Gaps(3000).Count == 0, "quiet first");
            var g = ra.Gaps(5200);
            Eq(g.Count, 1, "one gap");
            Eq(string.Join(",", g[0].Missing), "1,3", "missing");
        }

        // ── link ──

        private sealed class FakeRadio : ISerialIo
        {
            public readonly int DmrId;
            private readonly Action<FakeRadio, uint, int, int, byte[]> _air;
            private readonly BlockingCollection<byte[]> _toHost = new BlockingCollection<byte[]>();
            private readonly Hdlc.Decoder _decoder;
            private bool _lcpOpen, _ipcpOpen, _lcpOurs, _lcpTheirs, _ipcpOurs, _ipcpTheirs;
            private int _ident = 40;
            private byte[] _pending = new byte[0];
            private int _pendingOff;
            public volatile bool Closed;
            public Func<byte[], bool> DropToAir = p => false;

            public FakeRadio(int id, Action<FakeRadio, uint, int, int, byte[]> air)
            {
                DmrId = id;
                _air = air;
                _decoder = new Hdlc.Decoder(700, Frame);
            }

            private uint RadioIp => Ipv4.RadioIp(DmrId);
            private uint HostIp => (13u << 24) | (uint)DmrId;
            public bool Up => _lcpOpen && _ipcpOpen;

            public int Read(byte[] buf, int timeoutMs)
            {
                if (Closed)
                {
                    throw new IOException("closed");
                }
                if (_pendingOff >= _pending.Length)
                {
                    if (!_toHost.TryTake(out var next, timeoutMs))
                    {
                        return 0;
                    }
                    _pending = next;
                    _pendingOff = 0;
                }
                int n = Math.Min(buf.Length, _pending.Length - _pendingOff);
                Buffer.BlockCopy(_pending, _pendingOff, buf, 0, n);
                _pendingOff += n;
                return n;
            }

            public void Write(byte[] data)
            {
                lock (_decoder)
                {
                    _decoder.Input(data, 0, data.Length);
                }
            }

            public void Close() => Closed = true;

            private void Send(int proto, byte[] info) => _toHost.Add(Hdlc.Encode(proto, info));

            private static byte[] Ctl(int code, int id, byte[] data)
            {
                var p = new byte[4 + data.Length];
                p[0] = (byte)code;
                p[1] = (byte)id;
                p[2] = (byte)(p.Length >> 8);
                p[3] = (byte)p.Length;
                Buffer.BlockCopy(data, 0, p, 4, data.Length);
                return p;
            }

            private static byte[] Addr(uint ip) => new byte[] { 3, 6, (byte)(ip >> 24), (byte)(ip >> 16), (byte)(ip >> 8), (byte)ip };

            private void Frame(int proto, byte[] info)
            {
                int code = info[0], id = info[1];
                var data = info.Skip(4).Take(((info[2] << 8) | info[3]) - 4).ToArray();
                if (proto == Ppp.ProtoLcp)
                {
                    if (code == 1)
                    {
                        Send(Ppp.ProtoLcp, Ctl(2, id, data));
                        _lcpTheirs = true;
                        if (!_lcpOurs)
                        {
                            Send(Ppp.ProtoLcp, Ctl(1, ++_ident, new byte[] { 1, 4, 0x02, 0x48, 2, 6, 0, 0, 0, 0, 5, 6, 0x12, 0x34, 0x56, 0x78 }));
                        }
                    }
                    else if (code == 2)
                    {
                        _lcpOurs = true;
                    }
                    else if (code == 5)
                    {
                        Send(Ppp.ProtoLcp, Ctl(6, id, new byte[0]));
                        _lcpOpen = _ipcpOpen = _lcpOurs = _lcpTheirs = _ipcpOurs = _ipcpTheirs = false;
                        return;
                    }
                    bool was = _lcpOpen;
                    _lcpOpen = _lcpOurs && _lcpTheirs;
                    if (_lcpOpen && !was)
                    {
                        Send(Ppp.ProtoIpcp, Ctl(1, ++_ident, Addr(RadioIp)));
                    }
                }
                else if (proto == Ppp.ProtoIpcp && _lcpOpen)
                {
                    if (code == 1)
                    {
                        uint asked = data.Length >= 6 ? Ipv4.GetUInt(data, 2) : 0;
                        if (asked == HostIp)
                        {
                            Send(Ppp.ProtoIpcp, Ctl(2, id, data));
                            _ipcpTheirs = true;
                        }
                        else
                        {
                            Send(Ppp.ProtoIpcp, Ctl(3, id, Addr(HostIp)));
                        }
                    }
                    else if (code == 2)
                    {
                        _ipcpOurs = true;
                    }
                    _ipcpOpen = _ipcpOurs && _ipcpTheirs;
                }
                else if (proto == Ppp.ProtoIp && Up)
                {
                    var u = Ipv4.ParseUdp(info);
                    if (u == null || u.Src != HostIp || info.Length > 584)
                    {
                        throw new Exception("bad packet from the host");
                    }
                    if (!DropToAir(u.Payload))
                    {
                        _air(this, u.Dst, u.SrcPort, u.DstPort, u.Payload);
                    }
                }
            }

            public void Heard(int fromId, uint dstIp, int srcPort, int dstPort, byte[] payload)
            {
                if (!Up)
                {
                    return;
                }
                uint src = (13u << 24) | (uint)fromId;
                uint dst = Ipv4.IsGroup(dstIp) ? dstIp : (dstIp == RadioIp ? HostIp : dstIp);
                Send(Ppp.ProtoIp, Ipv4.Udp(src, dst, srcPort, dstPort, payload, 7));
            }
        }

        private sealed class Recorder : IDatalinkListener
        {
            public readonly ConcurrentQueue<string> Cots = new ConcurrentQueue<string>();
            public readonly ConcurrentQueue<VoiceMessage> Voices = new ConcurrentQueue<VoiceMessage>();
            public readonly ConcurrentQueue<string> Texts = new ConcurrentQueue<string>();
            public readonly ConcurrentQueue<string> Logs = new ConcurrentQueue<string>();
            public volatile LinkState Now = LinkState.Disconnected;

            public void State(LinkState state, string detail)
            {
                Now = state;
                Logs.Enqueue("state " + state + " " + detail);
            }

            public void Cot(string xml, int senderId) => Cots.Enqueue(xml);
            public void Voice(VoiceMessage m, int senderId) => Voices.Enqueue(m);
            public void Text(string text, int senderId, uint dstIp, bool tms) => Texts.Enqueue(senderId + ">" + Ipv4.Str(dstIp) + (tms ? " tms " : " etsi ") + text);
            public void Incoming(int senderId, int type, int have, int count) => Logs.Enqueue("incoming " + have + "/" + count);
            public void Log(string line) => Logs.Enqueue(line);
        }

        private static void Await(string what, int ms, Func<bool> c)
        {
            var end = DateTime.UtcNow.AddMilliseconds(ms);
            while (!c())
            {
                if (DateTime.UtcNow > end)
                {
                    throw new Exception("timed out waiting for " + what);
                }
                Thread.Sleep(20);
            }
        }

        private static (FakeRadio, FakeRadio) Pair()
        {
            var radios = new List<FakeRadio>();
            Action<FakeRadio, uint, int, int, byte[]> air = (from, dst, sp, dp, payload) =>
            {
                foreach (var r in radios)
                {
                    if (r != from)
                    {
                        r.Heard(from.DmrId, dst, sp, dp, payload);
                    }
                }
            };
            var a = new FakeRadio(3100001, air);
            var b = new FakeRadio(3100002, air);
            radios.Add(a);
            radios.Add(b);
            return (a, b);
        }

        private static void EndToEnd()
        {
            var (ra, rb) = Pair();
            var a = new Recorder();
            var b = new Recorder();
            using (var da = new Datalink(a, 50))
            using (var db = new Datalink(b, 50))
            {
                da.Destination = new Destination(true, 31337);
                db.Destination = new Destination(true, 31337);
                da.Connect(ra);
                db.Connect(rb);
                Await("connected", 5000, () => a.Now == LinkState.Connected && b.Now == LinkState.Connected);
                Eq(da.RadioId, 3100001, "radio ID");
                Check(da.SendCot(_v["cot_pli_slim"], "ANDROID-1a2b3c4d5e6f7a8b"), "PLI accepted");
                Await("PLI at B", 5000, () => b.Cots.Count == 1);
                b.Cots.TryPeek(out var got);
                Eq(got, _v["cot_pli_slim"], "PLI");
                var frames = new byte[6 * 400];
                new Random(5).NextBytes(frames);
                Check(db.SendVoice(new VoiceMessage(VoiceMessage.Mode1200, 6, 1, "B", "b", "", frames)), "voice accepted");
                Await("voice at A", 20000, () => a.Voices.Count == 1);
                a.Voices.TryPeek(out var v);
                Check(v.Frames.SequenceEqual(frames), "frames");
                Check(da.SendText("Hello from A", new Destination(false, 3100002), false), "text");
                Await("text at B", 5000, () => b.Texts.Count == 1);
                b.Texts.TryPeek(out var t);
                Eq(t, "3100001>13.47.77.98 etsi Hello from A", "ETSI text");
                Console.WriteLine("     A: " + da.Stats() + "; B: " + db.Stats());
            }
        }

        private static void RepairEndToEnd()
        {
            var (ra, rb) = Pair();
            var a = new Recorder();
            var b = new Recorder();
            using (var da = new Datalink(a, 50))
            using (var db = new Datalink(b, 50))
            {
                da.Connect(ra);
                db.Connect(rb);
                Await("connected", 5000, () => a.Now == LinkState.Connected && b.Now == LinkState.Connected);
                bool lost = false;
                ra.DropToAir = p =>
                {
                    var d = Rfdl.Datagram.Decode(p);
                    if (d != null && d.Type == Rfdl.TypeVoice && d.Index == 1 && !lost)
                    {
                        lost = true;
                        return true;
                    }
                    return false;
                };
                var frames = new byte[6 * 300];
                new Random(9).NextBytes(frames);
                da.SendVoice(new VoiceMessage(VoiceMessage.Mode1200, 6, 1, "A", "a", "", frames));
                Await("voice at B after repair", 30000, () => b.Voices.Count == 1);
                Check(lost, "lost one");
                b.Voices.TryPeek(out var v);
                Check(v.Frames.SequenceEqual(frames), "whole");
                Check(a.Logs.Any(s => s.Contains("asked for 1 piece")), "A resent");
            }
        }
    }
}

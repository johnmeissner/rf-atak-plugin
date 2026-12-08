// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System;
using System.IO;
using System.Text;

namespace RfDatalink.Core
{
    /// <summary>A recorded voice message: Codec2 frames with who sent it (port of core-java VoiceMessage).</summary>
    public sealed class VoiceMessage
    {
        public const int Version = 1;
        public const int Mode3200 = 0, Mode2400 = 1, Mode1600 = 2, Mode1400 = 3, Mode1300 = 4, Mode1200 = 5, Mode700C = 8;

        public int Mode { get; }
        public int FrameCount { get; }
        public int BytesPerFrame { get; }
        public long UnixTime { get; }
        public string Callsign { get; }
        public string Uid { get; }
        public string To { get; }
        public byte[] Frames { get; }

        public VoiceMessage(int mode, int bytesPerFrame, long unixTime, string callsign, string uid, string to, byte[] frames)
        {
            if (bytesPerFrame <= 0 || frames.Length % bytesPerFrame != 0)
            {
                throw new ArgumentException("frames aren't a whole number of " + bytesPerFrame + "-byte frames");
            }
            Mode = mode;
            BytesPerFrame = bytesPerFrame;
            FrameCount = frames.Length / bytesPerFrame;
            UnixTime = unixTime;
            Callsign = callsign ?? "";
            Uid = uid ?? "";
            To = to ?? "";
            Frames = frames;
        }

        public static int SamplesPerFrame(int mode) => mode == Mode3200 || mode == Mode2400 ? 160 : 320;

        public static int BytesPerFrameOf(int mode)
        {
            switch (mode)
            {
                case Mode3200: return 8;
                case Mode2400: return 6;
                case Mode1600: return 8;
                case Mode1400: return 7;
                case Mode1300: return 7;
                case Mode1200: return 6;
                case Mode700C: return 4;
                default: throw new ArgumentException("unknown Codec2 mode " + mode);
            }
        }

        public static string ModeName(int mode)
        {
            switch (mode)
            {
                case Mode3200: return "3200";
                case Mode2400: return "2400";
                case Mode1600: return "1600";
                case Mode1400: return "1400";
                case Mode1300: return "1300";
                case Mode1200: return "1200";
                case Mode700C: return "700C";
                default: return "mode " + mode;
            }
        }

        public long DurationMs => (long)FrameCount * SamplesPerFrame(Mode) / 8;

        public byte[] Encode()
        {
            var output = new MemoryStream(Frames.Length + 64);
            output.WriteByte(Version);
            output.WriteByte((byte)Mode);
            output.WriteByte((byte)(FrameCount >> 8));
            output.WriteByte((byte)FrameCount);
            output.WriteByte((byte)BytesPerFrame);
            output.WriteByte((byte)(UnixTime >> 24));
            output.WriteByte((byte)(UnixTime >> 16));
            output.WriteByte((byte)(UnixTime >> 8));
            output.WriteByte((byte)UnixTime);
            Str(output, Callsign);
            Str(output, Uid);
            Str(output, To);
            output.Write(Frames, 0, Frames.Length);
            return output.ToArray();
        }

        public static VoiceMessage Decode(byte[] b)
        {
            if (b.Length < 9 || b[0] != Version)
            {
                throw new ArgumentException("not a version 1 voice message");
            }
            int mode = b[1];
            int frames = (b[2] << 8) | b[3];
            int bpf = b[4];
            long t = ((long)b[5] << 24) | ((long)b[6] << 16) | ((long)b[7] << 8) | b[8];
            int pos = 9;
            string callsign = Str(b, ref pos), uid = Str(b, ref pos), to = Str(b, ref pos);
            int n = frames * bpf;
            if (bpf == 0 || pos + n > b.Length)
            {
                throw new ArgumentException("voice message is short");
            }
            var f = new byte[n];
            Buffer.BlockCopy(b, pos, f, 0, n);
            return new VoiceMessage(mode, bpf, t, callsign, uid, to, f);
        }

        private static void Str(Stream output, string s)
        {
            byte[] u = Encoding.UTF8.GetBytes(s);
            int n = Math.Min(u.Length, 255);
            output.WriteByte((byte)n);
            output.Write(u, 0, n);
        }

        private static string Str(byte[] b, ref int pos)
        {
            if (pos >= b.Length)
            {
                throw new ArgumentException("voice message is short");
            }
            int n = b[pos++];
            if (pos + n > b.Length)
            {
                throw new ArgumentException("voice message is short");
            }
            string s = Encoding.UTF8.GetString(b, pos, n);
            pos += n;
            return s;
        }
    }
}

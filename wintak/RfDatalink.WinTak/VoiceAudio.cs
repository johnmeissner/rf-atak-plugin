// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System;
using System.IO;
using System.Threading;
using NAudio.Wave;
using RfDatalink.Core;

namespace RfDatalink.Plugin
{
    /// <summary>Records voice messages into Codec2 frames and plays them, at 8 kHz, with NAudio.</summary>
    public static class VoiceAudio
    {
        public const int Rate = 8000;
        public const int MaxSeconds = 30;
        private static readonly object Playing = new object();

        public sealed class Recording : IDisposable
        {
            private readonly WaveInEvent _in;
            private readonly Codec2Native _c2;
            private readonly MemoryStream _frames = new MemoryStream();
            private readonly short[] _pcm;
            private int _have;
            private readonly DateTime _started = DateTime.UtcNow;
            public int Mode { get; }
            public int BytesPerFrame => _c2.BytesPerFrame;
            public double ElapsedS => (DateTime.UtcNow - _started).TotalSeconds;
            public bool Full => ElapsedS >= MaxSeconds;

            public Recording(int mode)
            {
                Mode = mode;
                _c2 = new Codec2Native(mode);
                _pcm = new short[_c2.SamplesPerFrame];
                _in = new WaveInEvent { WaveFormat = new WaveFormat(Rate, 16, 1), BufferMilliseconds = 40, NumberOfBuffers = 4 };
                _in.DataAvailable += OnData;
                _in.StartRecording();
            }

            private void OnData(object sender, WaveInEventArgs e)
            {
                lock (_frames)
                {
                    if (Full)
                    {
                        return;
                    }
                    var bits = new byte[_c2.BytesPerFrame];
                    for (int i = 0; i + 1 < e.BytesRecorded; i += 2)
                    {
                        _pcm[_have++] = (short)(e.Buffer[i] | (e.Buffer[i + 1] << 8));
                        if (_have == _pcm.Length)
                        {
                            _c2.Encode(_pcm, bits);
                            _frames.Write(bits, 0, bits.Length);
                            _have = 0;
                        }
                    }
                }
            }

            public byte[] Stop()
            {
                _in.StopRecording();
                Thread.Sleep(80);
                lock (_frames)
                {
                    return _frames.ToArray();
                }
            }

            public void Dispose()
            {
                _in.Dispose();
                lock (_frames)
                {
                    _c2.Dispose();
                }
            }
        }

        public static void Play(VoiceMessage m)
        {
            lock (Playing)
            {
                byte[] pcmBytes;
                using (var c2 = new Codec2Native(m.Mode))
                {
                    if (c2.BytesPerFrame != m.BytesPerFrame)
                    {
                        throw new ArgumentException("frame size doesn't match Codec2 " + VoiceMessage.ModeName(m.Mode));
                    }
                    var bits = new byte[c2.BytesPerFrame];
                    var pcm = new short[c2.SamplesPerFrame];
                    pcmBytes = new byte[m.FrameCount * pcm.Length * 2];
                    for (int f = 0; f < m.FrameCount; f++)
                    {
                        Buffer.BlockCopy(m.Frames, f * bits.Length, bits, 0, bits.Length);
                        c2.Decode(bits, pcm);
                        Buffer.BlockCopy(pcm, 0, pcmBytes, f * pcm.Length * 2, pcm.Length * 2);
                    }
                }
                using (var done = new ManualResetEventSlim())
                using (var stream = new RawSourceWaveStream(new MemoryStream(pcmBytes), new WaveFormat(Rate, 16, 1)))
                using (var output = new WaveOutEvent())
                {
                    output.PlaybackStopped += (s, e) => done.Set();
                    output.Init(stream);
                    output.Play();
                    done.Wait(TimeSpan.FromSeconds(MaxSeconds + 10));
                }
            }
        }
    }
}

// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System;
using System.IO;
using System.Runtime.InteropServices;

namespace RfDatalink.Plugin
{
    /// <summary>Codec2 from libcodec2.dll next to the plugin (scripts/build-codec2.sh mingw).</summary>
    public sealed class Codec2Native : IDisposable
    {
        private const string Lib = "libcodec2.dll";
        private static bool? _available;
        private IntPtr _h;

        public int Mode { get; }
        public int SamplesPerFrame { get; }
        public int BytesPerFrame { get; }

        [DllImport("kernel32", SetLastError = true, CharSet = CharSet.Unicode)]
        private static extern IntPtr LoadLibrary(string path);

        [DllImport(Lib, CallingConvention = CallingConvention.Cdecl)]
        private static extern IntPtr codec2_create(int mode);

        [DllImport(Lib, CallingConvention = CallingConvention.Cdecl)]
        private static extern void codec2_destroy(IntPtr c);

        [DllImport(Lib, CallingConvention = CallingConvention.Cdecl)]
        private static extern int codec2_samples_per_frame(IntPtr c);

        [DllImport(Lib, CallingConvention = CallingConvention.Cdecl)]
        private static extern int codec2_bytes_per_frame(IntPtr c);

        [DllImport(Lib, CallingConvention = CallingConvention.Cdecl)]
        private static extern void codec2_encode(IntPtr c, byte[] bits, short[] speech);

        [DllImport(Lib, CallingConvention = CallingConvention.Cdecl)]
        private static extern void codec2_decode(IntPtr c, short[] speech, byte[] bits);

        /// <summary>Loads libcodec2.dll from the plugin's folder (WinTAK's own folder isn't searched for it).</summary>
        public static bool Available
        {
            get
            {
                if (_available == null)
                {
                    string dir = Path.GetDirectoryName(typeof(Codec2Native).Assembly.Location) ?? "";
                    string path = Path.Combine(dir, Lib);
                    _available = File.Exists(path) && LoadLibrary(path) != IntPtr.Zero;
                }
                return _available.Value;
            }
        }

        public Codec2Native(int mode)
        {
            if (!Available)
            {
                throw new InvalidOperationException("libcodec2.dll isn't next to the plugin");
            }
            _h = codec2_create(mode);
            if (_h == IntPtr.Zero)
            {
                throw new ArgumentException("Codec2 mode " + mode + " not available");
            }
            Mode = mode;
            SamplesPerFrame = codec2_samples_per_frame(_h);
            BytesPerFrame = codec2_bytes_per_frame(_h);
        }

        public void Encode(short[] pcm, byte[] bits) => codec2_encode(_h, bits, pcm);

        public void Decode(byte[] bits, short[] pcm) => codec2_decode(_h, pcm, bits);

        public void Dispose()
        {
            if (_h != IntPtr.Zero)
            {
                codec2_destroy(_h);
                _h = IntPtr.Zero;
            }
        }
    }
}

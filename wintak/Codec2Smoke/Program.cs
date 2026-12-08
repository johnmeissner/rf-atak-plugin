// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
using System;
using RfDatalink.Plugin;

internal static class Program
{
    private static int Main()
    {
        if (!Codec2Native.Available)
        {
            Console.WriteLine("FAIL libcodec2.dll didn't load");
            return 1;
        }
        foreach (int mode in new[] { 5, 8, 2, 1 })
        {
            using (var enc = new Codec2Native(mode))
            using (var dec = new Codec2Native(mode))
            {
                var pcm = new short[enc.SamplesPerFrame];
                var bits = new byte[enc.BytesPerFrame];
                var outPcm = new short[dec.SamplesPerFrame];
                double energy = 0;
                int n = 0;
                for (int f = 0; f < 50; f++)
                {
                    for (int i = 0; i < pcm.Length; i++, n++)
                    {
                        // a voice-like buzz: 150 Hz with harmonics
                        double t = n / 8000.0;
                        pcm[i] = (short)(4000 * (Math.Sin(2 * Math.PI * 150 * t) + 0.5 * Math.Sin(2 * Math.PI * 450 * t)
                            + 0.3 * Math.Sin(2 * Math.PI * 900 * t)));
                    }
                    enc.Encode(pcm, bits);
                    dec.Decode(bits, outPcm);
                    if (f >= 10)
                    {
                        foreach (short s in outPcm)
                        {
                            energy += (double)s * s;
                        }
                    }
                }
                double rms = Math.Sqrt(energy / (40.0 * outPcm.Length));
                Console.WriteLine("mode " + mode + ": " + enc.SamplesPerFrame + " samples, " + enc.BytesPerFrame
                    + " bytes a frame, output RMS " + rms.ToString("0"));
                if (rms < 300)
                {
                    Console.WriteLine("FAIL decoded audio is silent");
                    return 1;
                }
            }
        }
        Console.WriteLine("codec2 ok");
        return 0;
    }
}

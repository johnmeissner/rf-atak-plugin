// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl.codec;

/**
 * Checks a built rfdlcodec2 library through the real JNI class: a buzz through each voice mode and back.
 * java -Djava.library.path=DIR -cp ... me.radiomesh.rfdl.codec.Codec2Smoke
 */
public final class Codec2Smoke {
    private Codec2Smoke() {}

    public static void main(String[] args) {
        if (!Codec2.available()) {
            System.out.println("FAIL the library didn't load: " + Codec2.loadError());
            System.exit(1);
        }
        int n = 0;
        for (int mode : new int[] {5, 8, 2, 1}) {
            try (Codec2 enc = new Codec2(mode); Codec2 dec = new Codec2(mode)) {
                short[] pcm = new short[enc.samplesPerFrame];
                byte[] bits = new byte[enc.bytesPerFrame];
                short[] out = new short[dec.samplesPerFrame];
                double energy = 0;
                for (int f = 0; f < 50; f++) {
                    for (int i = 0; i < pcm.length; i++, n++) {
                        double t = n / 8000.0;
                        pcm[i] = (short) (4000 * (Math.sin(2 * Math.PI * 150 * t) + 0.5 * Math.sin(2 * Math.PI * 450 * t)
                                + 0.3 * Math.sin(2 * Math.PI * 900 * t)));
                    }
                    enc.encode(pcm, bits);
                    dec.decode(bits, out);
                    if (f >= 10) {
                        for (short s : out) {
                            energy += (double) s * s;
                        }
                    }
                }
                double rms = Math.sqrt(energy / (40.0 * out.length));
                System.out.printf("mode %d: %d samples, %d bytes a frame, output RMS %.0f%n", mode, enc.samplesPerFrame,
                        enc.bytesPerFrame, rms);
                if (rms < 300) {
                    System.out.println("FAIL decoded audio is silent");
                    System.exit(1);
                }
            }
        }
        System.out.println("codec2 ok");
    }
}

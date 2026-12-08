// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl.takx;

import java.io.ByteArrayOutputStream;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;
import javax.sound.sampled.TargetDataLine;

import me.radiomesh.rfdl.VoiceMessage;
import me.radiomesh.rfdl.codec.Codec2;

/**
 * Records voice messages into Codec2 frames and plays them, with Java Sound. Codec2 wants 8 kHz; sound cards that
 * won't do 8 kHz are run at 48 kHz and the audio is filtered and decimated (or interpolated) by 6.
 */
final class DesktopVoice {
    static final int RATE = 8000;
    static final int MAX_SECONDS = 30;
    private static final Object PLAYING = new Object();

    private DesktopVoice() {}

    private static AudioFormat format(float rate) {
        return new AudioFormat(rate, 16, 1, true, false);
    }

    /** A recording in progress; frames are encoded as audio comes in. */
    static final class Recording {
        private final TargetDataLine line;
        private final int factor;
        private final Thread thread;
        private final ByteArrayOutputStream frames = new ByteArrayOutputStream();
        private final long started = System.currentTimeMillis();
        private volatile boolean running = true;
        private volatile String error;
        final int mode;
        final int bytesPerFrame;

        Recording(int mode) throws LineUnavailableException {
            this.mode = mode;
            Codec2 c2 = new Codec2(mode);
            bytesPerFrame = c2.bytesPerFrame;
            TargetDataLine l;
            int f = 1;
            try {
                l = AudioSystem.getTargetDataLine(format(RATE));
                l.open(format(RATE), RATE / 5);
            } catch (LineUnavailableException | IllegalArgumentException e) {
                f = 6;
                l = AudioSystem.getTargetDataLine(format(RATE * 6));
                l.open(format(RATE * 6), RATE * 6 / 5);
            }
            line = l;
            factor = f;
            line.start();
            thread = new Thread(() -> loop(c2), "rfdl-record");
            thread.setDaemon(true);
            thread.start();
        }

        private void loop(Codec2 c2) {
            short[] pcm = new short[c2.samplesPerFrame];
            byte[] bits = new byte[c2.bytesPerFrame];
            byte[] raw = new byte[pcm.length * factor * 2];
            try {
                while (running && System.currentTimeMillis() - started < MAX_SECONDS * 1000L) {
                    int got = 0;
                    while (got < raw.length && running) {
                        int n = line.read(raw, got, raw.length - got);
                        if (n < 0) {
                            error = "microphone read error";
                            return;
                        }
                        got += n;
                    }
                    if (got < raw.length) {
                        break;
                    }
                    for (int i = 0; i < pcm.length; i++) {
                        int sum = 0;   // a box filter over the decimated samples: enough below 4 kHz for speech
                        for (int k = 0; k < factor; k++) {
                            int j = (i * factor + k) * 2;
                            sum += (short) ((raw[j] & 0xFF) | (raw[j + 1] << 8));
                        }
                        pcm[i] = (short) (sum / factor);
                    }
                    c2.encode(pcm, bits);
                    synchronized (frames) {
                        frames.write(bits, 0, bits.length);
                    }
                }
            } finally {
                c2.close();
            }
        }

        long elapsedMs() {
            return System.currentTimeMillis() - started;
        }

        boolean done() {
            return !thread.isAlive();
        }

        byte[] stop() throws InterruptedException {
            running = false;
            thread.join(2000);
            line.stop();
            line.close();
            if (error != null) {
                throw new IllegalStateException(error);
            }
            synchronized (frames) {
                return frames.toByteArray();
            }
        }
    }

    /** Decode and play a message; blocks until it has played. One at a time. */
    static void play(VoiceMessage m) throws LineUnavailableException {
        synchronized (PLAYING) {
            short[] all;
            try (Codec2 c2 = new Codec2(m.mode)) {
                if (c2.bytesPerFrame != m.bytesPerFrame) {
                    throw new IllegalArgumentException("frame size doesn't match Codec2 " + VoiceMessage.modeName(m.mode));
                }
                all = new short[m.frameCount * c2.samplesPerFrame];
                byte[] bits = new byte[c2.bytesPerFrame];
                short[] pcm = new short[c2.samplesPerFrame];
                for (int i = 0; i < m.frameCount; i++) {
                    System.arraycopy(m.frames, i * bits.length, bits, 0, bits.length);
                    c2.decode(bits, pcm);
                    System.arraycopy(pcm, 0, all, i * pcm.length, pcm.length);
                }
            }
            SourceDataLine line;
            int factor = 1;
            try {
                line = (SourceDataLine) AudioSystem.getLine(new DataLine.Info(SourceDataLine.class, format(RATE)));
                line.open(format(RATE));
            } catch (LineUnavailableException | IllegalArgumentException e) {
                factor = 6;
                line = (SourceDataLine) AudioSystem.getLine(new DataLine.Info(SourceDataLine.class, format(RATE * 6)));
                line.open(format(RATE * 6));
            }
            byte[] out = new byte[all.length * factor * 2];
            for (int i = 0; i < all.length; i++) {
                int next = i + 1 < all.length ? all[i + 1] : all[i];
                for (int k = 0; k < factor; k++) {
                    int s = all[i] + (next - all[i]) * k / factor;   // linear interpolation up to 48 kHz
                    int j = (i * factor + k) * 2;
                    out[j] = (byte) s;
                    out[j + 1] = (byte) (s >> 8);
                }
            }
            try {
                line.start();
                line.write(out, 0, out.length);
                line.drain();
            } finally {
                line.stop();
                line.close();
            }
        }
    }
}

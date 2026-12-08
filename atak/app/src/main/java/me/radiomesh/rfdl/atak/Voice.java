// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl.atak;

import me.radiomesh.rfdl.codec.Codec2;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;

import java.io.ByteArrayOutputStream;

import me.radiomesh.rfdl.VoiceMessage;

/** Records voice messages into Codec2 frames and plays them back, at Codec2's 8 kHz. */
public final class Voice {
    public static final int RATE = 8000;
    public static final int MAX_SECONDS = 30;

    private Voice() {}

    /** A recording in progress; frames are encoded as they come in. */
    public static final class Recording {
        private final AudioRecord rec;
        private final Thread thread;
        private final ByteArrayOutputStream frames = new ByteArrayOutputStream();
        private volatile boolean running = true;
        private volatile String error;
        public final int mode;
        public final int bytesPerFrame;
        private final long started = System.currentTimeMillis();

        Recording(int mode) {
            this.mode = mode;
            final Codec2 c2 = new Codec2(mode);
            this.bytesPerFrame = c2.bytesPerFrame;
            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, c2.samplesPerFrame * 2 * 8));
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                c2.close();
                rec.release();
                throw new IllegalStateException("the microphone isn't available (is ATAK allowed to record audio?)");
            }
            rec.startRecording();
            thread = new Thread(() -> {
                short[] pcm = new short[c2.samplesPerFrame];
                byte[] bits = new byte[c2.bytesPerFrame];
                try {
                    while (running && System.currentTimeMillis() - started < MAX_SECONDS * 1000L) {
                        int got = 0;
                        while (got < pcm.length && running) {
                            int n = rec.read(pcm, got, pcm.length - got);
                            if (n < 0) {
                                error = "microphone read error " + n;
                                return;
                            }
                            got += n;
                        }
                        if (got < pcm.length) {
                            break;
                        }
                        c2.encode(pcm, bits);
                        synchronized (frames) {
                            frames.write(bits, 0, bits.length);
                        }
                    }
                } finally {
                    c2.close();
                }
            }, "rfdl-record");
            thread.start();
        }

        public long elapsedMs() {
            return System.currentTimeMillis() - started;
        }

        public boolean done() {
            return !thread.isAlive();
        }

        /** Stop and return the Codec2 frames. */
        public byte[] stop() throws InterruptedException {
            running = false;
            thread.join(2000);
            rec.stop();
            rec.release();
            if (error != null) {
                throw new IllegalStateException(error);
            }
            synchronized (frames) {
                return frames.toByteArray();
            }
        }
    }

    public static Recording record(int mode) {
        return new Recording(mode);
    }

    private static final Object PLAYING = new Object();

    /** Decode and play a message; blocks until it has played. One at a time. */
    public static void play(VoiceMessage m) {
        synchronized (PLAYING) {
            short[] all;
            try (Codec2 c2 = new Codec2(m.mode)) {
                if (c2.bytesPerFrame != m.bytesPerFrame) {
                    throw new IllegalArgumentException("frame size " + m.bytesPerFrame + " doesn't match Codec2 "
                            + VoiceMessage.modeName(m.mode));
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
            AudioTrack t = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(Math.max(all.length * 2, 4096))
                    .build();
            try {
                t.write(all, 0, all.length);
                t.play();
                long ms = all.length * 1000L / RATE + 300;
                Thread.sleep(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                t.stop();
                t.release();
            }
        }
    }
}

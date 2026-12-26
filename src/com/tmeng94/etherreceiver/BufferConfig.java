package com.tmeng94.etherreceiver;

/**
 * Custom buffer/latency configuration for EtherReceiver (80 - 2000 ms).
 */
final class BufferConfig {
    static final int MIN_BUFFER_MS = 80;
    static final int MAX_BUFFER_MS = 2000;
    static final int DEFAULT_BUFFER_MS = 300;
    static final int[] QUICK_PRESETS_MS = new int[] { 150, 300, 500, 800 };

    final int bufferMs;
    final String label;
    final int prebufferPackets;
    final int resendWaitMs;
    final int audioTrackBufMult;
    final int audioLatencySamples;

    private BufferConfig(int bufferMs, int prebufferPackets, int resendWaitMs,
                         int audioTrackBufMult, int audioLatencySamples) {
        this.bufferMs = bufferMs;
        this.label = bufferMs + " ms";
        this.prebufferPackets = prebufferPackets;
        this.resendWaitMs = resendWaitMs;
        this.audioTrackBufMult = audioTrackBufMult;
        this.audioLatencySamples = audioLatencySamples;
    }

    static int clampMs(int ms) {
        if (ms < MIN_BUFFER_MS) {
            return MIN_BUFFER_MS;
        }
        if (ms > MAX_BUFFER_MS) {
            return MAX_BUFFER_MS;
        }
        return ms;
    }

    static BufferConfig fromMs(int ms) {
        int clamped = clampMs(ms);
        int prebuf = Math.round(clamped * 44100f / (352f * 1000f));
        if (prebuf < 10) {
            prebuf = 10;
        } else if (prebuf > 250) {
            prebuf = 250;
        }
        int resendWait = clamped / 2;
        if (resendWait < 50) {
            resendWait = 50;
        } else if (resendWait > 800) {
            resendWait = 800;
        }
        int bufMult = clamped >= 700 ? 4 : (clamped >= 450 ? 3 : 2);
        int latencySamples = Math.round(clamped * 44.1f) + 4410;
        return new BufferConfig(clamped, prebuf, resendWait, bufMult, latencySamples);
    }
}

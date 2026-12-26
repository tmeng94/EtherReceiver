package com.tmeng94.etherreceiver;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Process;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.security.GeneralSecurityException;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Manages a single AirPlay 1 (RAOP) UDP audio session:
 * - audioSocket: RTP audio packets (0x60 / 0xE0)
 * - controlSocket: sync (0xD4), resend responses (0xD6), resend requests (0xD5)
 * - timingSocket: NTP timing requests (0xD2) -> replies (0xD3)
 * - Pre-allocated 512-slot ring jitter buffer + zero-alloc decode path
 * - AudioTrack output (44100 Hz, 16-bit stereo PCM)
 */
final class RaopAudioSession {
    static final int CODEC_PCM = 0;
    static final int CODEC_ALAC = 1;

    private static final int BUFFER_SLOTS = 512;
    private static final int BUFFER_MASK = BUFFER_SLOTS - 1;
    private static final int SLOT_BYTES = 2048;
    private static final int EMPTY_WAIT_TIMEOUT_MS = 500;
    private static final int WAIT_SLICE_MS = 15;
    private static final long NTP_EPOCH_OFFSET = 2208988800L;

    interface Listener {
        void onLog(String message);
        void onStats(long packetsReceived, long packetsPlayed, long packetsLost);
    }

    private final int codec;
    private final int[] fmtp;
    private final byte[] aesKey;
    private final byte[] aesIv;
    private final InetAddress clientAddress;
    private final int clientControlPort;
    private final int clientTimingPort;
    private final Listener listener;

    private volatile int prebufferPackets;
    private volatile int resendWaitMs;
    private final int audioTrackBufMult;

    private final DatagramSocket audioSocket;
    private final DatagramSocket controlSocket;
    private final DatagramSocket timingSocket;

    private final AlacDecoder alacDecoder;
    private final Object decodeLock = new Object();
    private final byte[] aesOutBuf = new byte[4096];
    private final byte[] decodeScratch = new byte[SLOT_BYTES];
    private final byte[] playChunk = new byte[SLOT_BYTES];

    private final byte[][] ringPcm = new byte[BUFFER_SLOTS][SLOT_BYTES];
    private final int[] ringLen = new int[BUFFER_SLOTS];
    private final int[] ringSeq = new int[BUFFER_SLOTS];
    private final boolean[] ringValid = new boolean[BUFFER_SLOTS];
    private final Object bufferLock = new Object();

    private volatile boolean running;
    private volatile boolean active;
    private volatile boolean flushRequested;
    private volatile int expectedSeq = -1;
    private volatile int highestSeq = -1;
    private volatile float volumeDb = 0.0f;

    private volatile long packetsReceived;
    private volatile long packetsPlayed;
    private volatile long packetsLost;

    private AudioTrack audioTrack;
    private Thread audioThread;
    private Thread controlThread;
    private Thread timingThread;
    private Thread playbackThread;

    private Cipher aesCipher;
    private SecretKeySpec aesKeySpec;
    private IvParameterSpec aesIvSpec;

    RaopAudioSession(int codec, int[] fmtp, byte[] aesKey, byte[] aesIv,
                     InetAddress clientAddress, int clientControlPort, int clientTimingPort,
                     BufferConfig config, Listener listener) throws IOException {
        this.codec = codec;
        this.fmtp = fmtp;
        this.aesKey = aesKey;
        this.aesIv = aesIv;
        this.clientAddress = clientAddress;
        this.clientControlPort = clientControlPort;
        this.clientTimingPort = clientTimingPort;
        this.listener = listener;

        BufferConfig p = config != null ? config : BufferConfig.fromMs(BufferConfig.DEFAULT_BUFFER_MS);
        this.prebufferPackets = p.prebufferPackets;
        this.resendWaitMs = p.resendWaitMs;
        this.audioTrackBufMult = p.audioTrackBufMult;

        this.alacDecoder = (codec == CODEC_ALAC) ? new AlacDecoder(fmtp) : null;
        this.audioSocket = new DatagramSocket(0);
        this.controlSocket = new DatagramSocket(0);
        this.timingSocket = new DatagramSocket(0);
        this.audioSocket.setReceiveBufferSize(256 * 1024);
        this.controlSocket.setReceiveBufferSize(128 * 1024);
        this.audioSocket.setSoTimeout(500);
        this.controlSocket.setSoTimeout(500);
        this.timingSocket.setSoTimeout(500);

        if (aesKey != null && aesKey.length == 16 && aesIv != null && aesIv.length == 16) {
            try {
                this.aesCipher = Cipher.getInstance("AES/CBC/NoPadding");
                this.aesKeySpec = new SecretKeySpec(aesKey, "AES");
                this.aesIvSpec = new IvParameterSpec(aesIv);
            } catch (GeneralSecurityException e) {
                throw new IOException("Failed to initialize AES cipher", e);
            }
        }
    }

    int getServerAudioPort() {
        return audioSocket.getLocalPort();
    }

    int getServerControlPort() {
        return controlSocket.getLocalPort();
    }

    int getServerTimingPort() {
        return timingSocket.getLocalPort();
    }

    float getVolumeDb() {
        return volumeDb;
    }

    void updateBufferConfig(BufferConfig config) {
        if (config == null) {
            return;
        }
        this.prebufferPackets = config.prebufferPackets;
        this.resendWaitMs = config.resendWaitMs;
        log("Buffer updated live: " + config.label);
    }

    void start() {
        if (running) {
            return;
        }
        running = true;

        int minBuf = AudioTrack.getMinBufferSize(
                44100, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        int bufBytes = Math.max(minBuf * audioTrackBufMult, 16384 * audioTrackBufMult);
        audioTrack = new AudioTrack(
                AudioManager.STREAM_MUSIC,
                44100,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufBytes,
                AudioTrack.MODE_STREAM);
        applyVolume(volumeDb);
        log("AudioTrack ready (44100 Hz stereo 16-bit, buf=" + bufBytes + " bytes, prebuf="
                + prebufferPackets + ", resendWait=" + resendWaitMs + "ms, codec="
                + (codec == CODEC_ALAC ? "ALAC" : "PCM") + ", enc=" + (aesCipher != null) + ")");

        audioThread = new Thread(this::audioLoop, "AirPlay-AudioRecv");
        controlThread = new Thread(this::controlLoop, "AirPlay-Control");
        timingThread = new Thread(this::timingLoop, "AirPlay-Timing");
        playbackThread = new Thread(this::playbackLoop, "AirPlay-Playback");
        audioThread.setPriority(Thread.MAX_PRIORITY);
        playbackThread.setPriority(Thread.MAX_PRIORITY);

        audioThread.start();
        controlThread.start();
        timingThread.start();
        playbackThread.start();
    }

    void activate() {
        active = true;
    }

    void setVolumeDb(float db) {
        volumeDb = db;
        applyVolume(db);
    }

    void flush(int nextSeq) {
        synchronized (bufferLock) {
            Arrays.fill(ringValid, false);
            expectedSeq = (nextSeq >= 0) ? (nextSeq & 0xFFFF) : -1;
            highestSeq = -1;
            flushRequested = true;
            bufferLock.notifyAll();
        }
        log("Session flushed (nextSeq=" + nextSeq + ")");
    }

    void stop() {
        if (!running) {
            return;
        }
        running = false;
        active = false;
        synchronized (bufferLock) {
            bufferLock.notifyAll();
        }
        closeQuietly(audioSocket);
        closeQuietly(controlSocket);
        closeQuietly(timingSocket);

        joinQuietly(audioThread);
        joinQuietly(controlThread);
        joinQuietly(timingThread);
        joinQuietly(playbackThread);

        if (audioTrack != null) {
            try {
                audioTrack.pause();
                audioTrack.flush();
                audioTrack.release();
            } catch (IllegalStateException ignored) {
            }
            audioTrack = null;
        }
        log("Audio session stopped (rx=" + packetsReceived
                + ", played=" + packetsPlayed + ", lost=" + packetsLost + ")");
    }

    private void applyVolume(float db) {
        AudioTrack track = audioTrack;
        if (track == null) {
            return;
        }
        float gain;
        if (db <= -144.0f) {
            gain = 0.0f;
        } else {
            gain = (float) Math.pow(10.0, db / 20.0);
            if (gain < 0.0f) {
                gain = 0.0f;
            } else if (gain > 1.0f) {
                gain = 1.0f;
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= 21) {
                VolumeHelper21.setVolume(track, gain);
            } else {
                setStereoVolumeLegacy(track, gain);
            }
        } catch (IllegalStateException ignored) {
        }
    }

    @SuppressWarnings("deprecation")
    private static void setStereoVolumeLegacy(AudioTrack track, float gain) {
        track.setStereoVolume(gain, gain);
    }

    private void audioLoop() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        } catch (Throwable ignored) {
        }
        byte[] buf = new byte[4096];
        DatagramPacket pkt = new DatagramPacket(buf, buf.length);
        while (running) {
            try {
                audioSocket.receive(pkt);
                int len = pkt.getLength();
                if (len < 12) {
                    continue;
                }
                int pt = buf[1] & 0x7F;
                if (pt == 0x60) {
                    handleRtpPacket(buf, 0, len);
                }
            } catch (SocketTimeoutException ignored) {
            } catch (IOException e) {
                if (running) {
                    log("Audio recv error: " + e.getMessage());
                }
            }
        }
    }

    private void controlLoop() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        } catch (Throwable ignored) {
        }
        byte[] buf = new byte[4096];
        DatagramPacket pkt = new DatagramPacket(buf, buf.length);
        while (running) {
            try {
                controlSocket.receive(pkt);
                int len = pkt.getLength();
                if (len < 4) {
                    continue;
                }
                int pt = buf[1] & 0x7F;
                if (pt == 0x56 && len >= 16) {
                    // Retransmitted RTP packet (0xD6): 4-byte header precedes original RTP packet
                    handleRtpPacket(buf, 4, len - 4);
                }
                // Sync packet (0x54 / 0xD4) accepted silently
            } catch (SocketTimeoutException ignored) {
            } catch (IOException e) {
                if (running) {
                    log("Control recv error: " + e.getMessage());
                }
            }
        }
    }

    private void timingLoop() {
        byte[] buf = new byte[64];
        byte[] reply = new byte[32];
        DatagramPacket pkt = new DatagramPacket(buf, buf.length);
        while (running) {
            try {
                timingSocket.receive(pkt);
                if (pkt.getLength() < 32) {
                    continue;
                }
                int pt = buf[1] & 0x7F;
                if (pt == 0x52) {
                    // NTP Timing Request (0xD2) -> Response (0xD3)
                    long nowNtp = currentNtpTimestamp();
                    reply[0] = (byte) 0x80;
                    reply[1] = (byte) 0xD3;
                    reply[2] = 0x00;
                    reply[3] = 0x07;
                    reply[4] = 0x00;
                    reply[5] = 0x00;
                    reply[6] = 0x00;
                    reply[7] = 0x00;
                    System.arraycopy(buf, 24, reply, 8, 8);
                    writeU64(reply, 16, nowNtp);
                    writeU64(reply, 24, nowNtp);
                    int targetPort = clientTimingPort > 0 ? clientTimingPort : pkt.getPort();
                    DatagramPacket resp = new DatagramPacket(reply, 32, pkt.getAddress(), targetPort);
                    timingSocket.send(resp);
                }
            } catch (SocketTimeoutException ignored) {
            } catch (IOException e) {
                if (running) {
                    log("Timing error: " + e.getMessage());
                }
            }
        }
    }

    private void handleRtpPacket(byte[] data, int offset, int length) {
        if (length <= 12) {
            return;
        }
        int seq = ((data[offset + 2] & 0xFF) << 8) | (data[offset + 3] & 0xFF);
        int payloadOff = offset + 12;
        int payloadLen = length - 12;

        int pcmLen;
        synchronized (decodeLock) {
            if (aesCipher != null) {
                int encLen = payloadLen & ~15;
                if (encLen > 0) {
                    try {
                        aesCipher.init(Cipher.DECRYPT_MODE, aesKeySpec, aesIvSpec);
                        aesCipher.doFinal(data, payloadOff, encLen, aesOutBuf, 0);
                        System.arraycopy(aesOutBuf, 0, data, payloadOff, encLen);
                    } catch (GeneralSecurityException e) {
                        log("AES decrypt error: " + e.getMessage());
                        return;
                    }
                }
            }

            if (codec == CODEC_ALAC) {
                pcmLen = alacDecoder.decode(data, payloadOff, payloadLen, decodeScratch);
            } else {
                // L16 big-endian -> little-endian 16-bit PCM
                int samples = Math.min(payloadLen / 2, SLOT_BYTES / 2);
                pcmLen = samples * 2;
                for (int i = 0; i < samples; i++) {
                    byte hi = data[payloadOff + i * 2];
                    byte lo = data[payloadOff + i * 2 + 1];
                    decodeScratch[i * 2] = lo;
                    decodeScratch[i * 2 + 1] = hi;
                }
            }
            if (pcmLen <= 0 || pcmLen > SLOT_BYTES) {
                return;
            }

            long rx;
            synchronized (bufferLock) {
                if (expectedSeq < 0) {
                    expectedSeq = seq;
                }
                if (highestSeq < 0 || seqDiff(seq, highestSeq) > 0) {
                    highestSeq = seq;
                }
                int diff = seqDiff(seq, expectedSeq);
                if (diff < -10) {
                    // Too late; ignore
                    return;
                }
                if (diff >= BUFFER_SLOTS) {
                    // Sender jumped ahead; reset expected window
                    Arrays.fill(ringValid, false);
                    expectedSeq = seq;
                }
                int slot = seq & BUFFER_MASK;
                System.arraycopy(decodeScratch, 0, ringPcm[slot], 0, pcmLen);
                ringLen[slot] = pcmLen;
                ringSeq[slot] = seq;
                ringValid[slot] = true;
                rx = ++packetsReceived;
                bufferLock.notifyAll();
            }
            if (rx == 1) {
                log("First audio packet decoded (seq=" + seq + ", pcmBytes=" + pcmLen + ")");
            }
            if (rx % 200 == 0 && listener != null) {
                listener.onStats(packetsReceived, packetsPlayed, packetsLost);
            }
        }
    }

    private void playbackLoop() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        } catch (Throwable ignored) {
        }
        boolean prebuffering = true;
        boolean trackPlaying = false;
        long missingSinceMs = 0L;
        boolean resendRetried = false;
        long emptySinceMs = 0L;
        byte[] silence = new byte[352 * 4];

        while (running) {
            byte[] chunk = null;
            int chunkLen = 0;
            int seqToRequest = -1;
            boolean doFlush = false;
            boolean doPauseForIdle = false;

            synchronized (bufferLock) {
                if (flushRequested) {
                    flushRequested = false;
                    prebuffering = true;
                    missingSinceMs = 0L;
                    resendRetried = false;
                    emptySinceMs = 0L;
                    doFlush = true;
                }
                if (doFlush) {
                    // pause & flush AudioTrack outside lock
                } else if (!active || expectedSeq < 0) {
                    try {
                        bufferLock.wait(50);
                    } catch (InterruptedException ignored) {
                    }
                    continue;
                } else if (prebuffering) {
                    int buffered = countBufferedLocked();
                    if (buffered >= prebufferPackets) {
                        prebuffering = false;
                        missingSinceMs = 0L;
                        resendRetried = false;
                        emptySinceMs = 0L;
                    } else {
                        try {
                            bufferLock.wait(20);
                        } catch (InterruptedException ignored) {
                        }
                        continue;
                    }
                } else {
                    int slot = expectedSeq & BUFFER_MASK;
                    if (ringValid[slot] && ringSeq[slot] == expectedSeq) {
                        int len = ringLen[slot];
                        System.arraycopy(ringPcm[slot], 0, playChunk, 0, len);
                        chunk = playChunk;
                        chunkLen = len;
                        ringValid[slot] = false;
                        expectedSeq = (expectedSeq + 1) & 0xFFFF;
                        missingSinceMs = 0L;
                        resendRetried = false;
                        emptySinceMs = 0L;
                    } else {
                        int buffered = countBufferedLocked();
                        long now = System.currentTimeMillis();
                        if (buffered == 0) {
                            if (emptySinceMs == 0L) {
                                emptySinceMs = now;
                            }
                            if (now - emptySinceMs >= EMPTY_WAIT_TIMEOUT_MS) {
                                // Stream genuinely paused/stopped; pause AudioTrack cleanly
                                prebuffering = true;
                                missingSinceMs = 0L;
                                resendRetried = false;
                                emptySinceMs = 0L;
                                doPauseForIdle = true;
                            } else {
                                try {
                                    bufferLock.wait(WAIT_SLICE_MS);
                                } catch (InterruptedException ignored) {
                                }
                                continue;
                            }
                        } else {
                            emptySinceMs = 0L;
                            int waitBudget = resendWaitMs;
                            if (missingSinceMs == 0L) {
                                missingSinceMs = now;
                                resendRetried = false;
                                seqToRequest = expectedSeq;
                            } else if (!resendRetried && (now - missingSinceMs) >= (waitBudget / 2)) {
                                resendRetried = true;
                                seqToRequest = expectedSeq;
                            }
                            if ((now - missingSinceMs) >= waitBudget) {
                                // Give up waiting on lost packet
                                packetsLost++;
                                expectedSeq = (expectedSeq + 1) & 0xFFFF;
                                missingSinceMs = 0L;
                                resendRetried = false;
                                chunk = silence;
                                chunkLen = silence.length;
                            } else {
                                try {
                                    bufferLock.wait(8);
                                } catch (InterruptedException ignored) {
                                }
                                continue;
                            }
                        }
                    }
                }
            }

            if (doFlush || doPauseForIdle) {
                if (trackPlaying || doFlush) {
                    pauseAndFlushTrack();
                    trackPlaying = false;
                }
                continue;
            }
            if (seqToRequest >= 0) {
                sendResendRequest(seqToRequest, 1);
            }
            if (chunk != null && chunkLen > 0 && audioTrack != null && running) {
                if (!trackPlaying) {
                    try {
                        audioTrack.play();
                        trackPlaying = true;
                    } catch (IllegalStateException ignored) {
                        continue;
                    }
                }
                audioTrack.write(chunk, 0, chunkLen);
                packetsPlayed++;
            }
        }
    }

    private void pauseAndFlushTrack() {
        AudioTrack track = audioTrack;
        if (track != null) {
            try {
                track.pause();
                track.flush();
            } catch (IllegalStateException ignored) {
            }
        }
    }

    private int countBufferedLocked() {
        if (expectedSeq < 0 || highestSeq < 0) {
            return 0;
        }
        int diff = seqDiff(highestSeq, expectedSeq);
        return diff >= 0 ? diff + 1 : 0;
    }

    private void sendResendRequest(int seq, int count) {
        if (clientControlPort <= 0 || clientAddress == null) {
            return;
        }
        byte[] req = new byte[] {
            (byte) 0x80,
            (byte) 0xD5,
            0x00,
            0x01,
            (byte) ((seq >> 8) & 0xFF),
            (byte) (seq & 0xFF),
            (byte) ((count >> 8) & 0xFF),
            (byte) (count & 0xFF)
        };
        try {
            controlSocket.send(new DatagramPacket(req, req.length, clientAddress, clientControlPort));
        } catch (IOException ignored) {
        }
    }

    private static int seqDiff(int a, int b) {
        return (short) ((a - b) & 0xFFFF);
    }

    private static long currentNtpTimestamp() {
        long ms = System.currentTimeMillis();
        long sec = (ms / 1000L) + NTP_EPOCH_OFFSET;
        long frac = ((ms % 1000L) << 32) / 1000L;
        return (sec << 32) | (frac & 0xFFFFFFFFL);
    }

    private static void writeU64(byte[] out, int off, long val) {
        for (int i = 7; i >= 0; i--) {
            out[off + i] = (byte) (val & 0xFF);
            val >>>= 8;
        }
    }

    private static void closeQuietly(DatagramSocket s) {
        if (s != null && !s.isClosed()) {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static void joinQuietly(Thread t) {
        if (t != null) {
            try {
                t.join(1000);
            } catch (InterruptedException ignored) {
            }
        }
    }

    private void log(String msg) {
        if (listener != null) {
            listener.onLog(msg);
        }
    }

    /** Isolated helper so Dalvik API 16 never tries to resolve AudioTrack.setVolume. */
    private static final class VolumeHelper21 {
        static void setVolume(AudioTrack track, float gain) {
            track.setVolume(gain);
        }
    }
}

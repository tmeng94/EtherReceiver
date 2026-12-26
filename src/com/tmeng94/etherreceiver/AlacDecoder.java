package com.tmeng94.etherreceiver;

import java.util.Arrays;

/**
 * Pure Java ALAC decoder for AirPlay 1 (RAOP) 16-bit mono/stereo frames.
 * Follows the Apple ALAC bitstream, adaptive Rice entropy decoder,
 * adaptive FIR predictor, and stereo mid/side un-mixing.
 */
final class AlacDecoder {
    private static final int ID_SCE = 0;
    private static final int ID_CPE = 1;
    private static final int ID_END = 7;

    private static final int QBSHIFT = 9;
    private static final int QB = 1 << QBSHIFT;
    private static final int MMULSHIFT = 2;
    private static final int MDENSHIFT = QBSHIFT - MMULSHIFT - 1;
    private static final int MOFF = 1 << (MDENSHIFT - 2);
    private static final int N_MAX_MEAN_CLAMP = 0xFFFF;
    private static final int N_MEAN_CLAMP_VAL = 0xFFFF;
    private static final int REPORT_LEN = 16384;
    private static final int BITOFF = 24;
    private static final int MAX_SEARCH = 16;

    private final int frameLength;
    private final int bitDepth;
    private final int pb;
    private final int mb;
    private final int kb;
    private final int numChannels;
    private final int maxRun;

    private final int[] mixBuf0;
    private final int[] mixBuf1;
    private final int[] predBuf0;
    private final int[] predBuf1;
    private final short[] coefs0 = new short[32];
    private final short[] coefs1 = new short[32];
    private final short[] activeCoefs = new short[32];
    private final BitReader bitReader = new BitReader();

    AlacDecoder(int[] fmtp) {
        if (fmtp != null && fmtp.length >= 11) {
            this.frameLength = fmtp[0] > 0 ? fmtp[0] : 352;
            this.bitDepth = fmtp[2] > 0 ? fmtp[2] : 16;
            this.pb = fmtp[3] > 0 ? fmtp[3] : 40;
            this.mb = fmtp[4] > 0 ? fmtp[4] : 10;
            this.kb = fmtp[5] > 0 ? fmtp[5] : 14;
            this.numChannels = fmtp[6] > 0 ? fmtp[6] : 2;
            this.maxRun = fmtp[7] > 0 ? fmtp[7] : 255;
        } else {
            this.frameLength = 352;
            this.bitDepth = 16;
            this.pb = 40;
            this.mb = 10;
            this.kb = 14;
            this.numChannels = 2;
            this.maxRun = 255;
        }
        int cap = Math.max(this.frameLength, 4096);
        this.mixBuf0 = new int[cap];
        this.mixBuf1 = new int[cap];
        this.predBuf0 = new int[cap];
        this.predBuf1 = new int[cap];
    }

    int getFrameLength() {
        return frameLength;
    }

    int getNumChannels() {
        return numChannels;
    }

    /**
     * Decodes a single ALAC frame into little-endian 16-bit stereo PCM bytes.
     * Returns the number of bytes written to outPcm.
     */
    int decode(byte[] in, int inOffset, int inLen, byte[] outPcm) {
        BitReader bits = bitReader;
        bits.reset(in, inOffset, inLen);
        int outPos = 0;

        while (bits.remaining() >= 3) {
            int tag = bits.read(3);
            if (tag == ID_END) {
                break;
            }
            if (tag == ID_SCE) {
                bits.read(4); // elementInstanceTag
                bits.read(12); // unused
                int headerByte = bits.read(4);
                int hasSize = (headerByte >> 3) & 1;
                int bytesShifted = (headerByte >> 1) & 3;
                int escapeFlag = headerByte & 1;

                int numSamples = hasSize != 0 ? bits.read(32) : frameLength;
                if (numSamples <= 0 || numSamples > mixBuf0.length) {
                    return 0;
                }
                if (escapeFlag == 0) {
                    bits.read(8); // mixBits
                    bits.read(8); // mixRes
                    int predByte = bits.read(8);
                    int mode = (predByte >> 4) & 0x0F;
                    int denShift = predByte & 0x0F;
                    int pbAndNum = bits.read(8);
                    int pbFactor = (pbAndNum >> 5) & 0x07;
                    int num = pbAndNum & 0x1F;
                    for (int i = 0; i < num; i++) {
                        coefs0[i] = (short) bits.read(16);
                    }
                    int chanBits = bitDepth - bytesShifted * 8;
                    dynDecomp(bits, predBuf0, numSamples, chanBits, pbFactor);
                    if (mode == 0) {
                        unpcBlock(predBuf0, mixBuf0, numSamples, coefs0, num, chanBits, denShift);
                    } else {
                        unpcBlock(predBuf0, predBuf0, numSamples, null, 31, chanBits, 0);
                        unpcBlock(predBuf0, mixBuf0, numSamples, coefs0, num, chanBits, denShift);
                    }
                } else {
                    for (int i = 0; i < numSamples; i++) {
                        mixBuf0[i] = signExtend(bits.read(bitDepth), bitDepth);
                    }
                }
                if (outPos + numSamples * 4 > outPcm.length) {
                    return outPos;
                }
                for (int i = 0; i < numSamples; i++) {
                    short s = clamp16(mixBuf0[i]);
                    outPcm[outPos++] = (byte) (s & 0xFF);
                    outPcm[outPos++] = (byte) ((s >> 8) & 0xFF);
                    outPcm[outPos++] = (byte) (s & 0xFF);
                    outPcm[outPos++] = (byte) ((s >> 8) & 0xFF);
                }
            } else if (tag == ID_CPE) {
                bits.read(4); // elementInstanceTag
                bits.read(12); // unused
                int headerByte = bits.read(4);
                int hasSize = (headerByte >> 3) & 1;
                int bytesShifted = (headerByte >> 1) & 3;
                int escapeFlag = headerByte & 1;

                int numSamples = hasSize != 0 ? bits.read(32) : frameLength;
                if (numSamples <= 0 || numSamples > mixBuf0.length) {
                    return 0;
                }
                if (escapeFlag == 0) {
                    int mixBits = bits.read(8);
                    int mixRes = (byte) bits.read(8);

                    int predByte0 = bits.read(8);
                    int mode0 = (predByte0 >> 4) & 0x0F;
                    int denShift0 = predByte0 & 0x0F;
                    int pbAndNum0 = bits.read(8);
                    int pbFactor0 = (pbAndNum0 >> 5) & 0x07;
                    int num0 = pbAndNum0 & 0x1F;
                    for (int i = 0; i < num0; i++) {
                        coefs0[i] = (short) bits.read(16);
                    }

                    int predByte1 = bits.read(8);
                    int mode1 = (predByte1 >> 4) & 0x0F;
                    int denShift1 = predByte1 & 0x0F;
                    int pbAndNum1 = bits.read(8);
                    int pbFactor1 = (pbAndNum1 >> 5) & 0x07;
                    int num1 = pbAndNum1 & 0x1F;
                    for (int i = 0; i < num1; i++) {
                        coefs1[i] = (short) bits.read(16);
                    }

                    int chanBits = bitDepth - bytesShifted * 8 + 1;
                    dynDecomp(bits, predBuf0, numSamples, chanBits, pbFactor0);
                    if (mode0 == 0) {
                        unpcBlock(predBuf0, mixBuf0, numSamples, coefs0, num0, chanBits, denShift0);
                    } else {
                        unpcBlock(predBuf0, predBuf0, numSamples, null, 31, chanBits, 0);
                        unpcBlock(predBuf0, mixBuf0, numSamples, coefs0, num0, chanBits, denShift0);
                    }

                    dynDecomp(bits, predBuf1, numSamples, chanBits, pbFactor1);
                    if (mode1 == 0) {
                        unpcBlock(predBuf1, mixBuf1, numSamples, coefs1, num1, chanBits, denShift1);
                    } else {
                        unpcBlock(predBuf1, predBuf1, numSamples, null, 31, chanBits, 0);
                        unpcBlock(predBuf1, mixBuf1, numSamples, coefs1, num1, chanBits, denShift1);
                    }

                    if (outPos + numSamples * 4 > outPcm.length) {
                        return outPos;
                    }
                    if (mixRes != 0) {
                        for (int i = 0; i < numSamples; i++) {
                            int l = mixBuf0[i] + mixBuf1[i] - ((mixRes * mixBuf1[i]) >> mixBits);
                            int r = l - mixBuf1[i];
                            short sl = clamp16(l);
                            short sr = clamp16(r);
                            outPcm[outPos++] = (byte) (sl & 0xFF);
                            outPcm[outPos++] = (byte) ((sl >> 8) & 0xFF);
                            outPcm[outPos++] = (byte) (sr & 0xFF);
                            outPcm[outPos++] = (byte) ((sr >> 8) & 0xFF);
                        }
                    } else {
                        for (int i = 0; i < numSamples; i++) {
                            short sl = clamp16(mixBuf0[i]);
                            short sr = clamp16(mixBuf1[i]);
                            outPcm[outPos++] = (byte) (sl & 0xFF);
                            outPcm[outPos++] = (byte) ((sl >> 8) & 0xFF);
                            outPcm[outPos++] = (byte) (sr & 0xFF);
                            outPcm[outPos++] = (byte) ((sr >> 8) & 0xFF);
                        }
                    }
                } else {
                    if (outPos + numSamples * 4 > outPcm.length) {
                        return outPos;
                    }
                    for (int i = 0; i < numSamples; i++) {
                        short sl = clamp16(signExtend(bits.read(bitDepth), bitDepth));
                        short sr = clamp16(signExtend(bits.read(bitDepth), bitDepth));
                        outPcm[outPos++] = (byte) (sl & 0xFF);
                        outPcm[outPos++] = (byte) ((sl >> 8) & 0xFF);
                        outPcm[outPos++] = (byte) (sr & 0xFF);
                        outPcm[outPos++] = (byte) ((sr >> 8) & 0xFF);
                    }
                }
            } else {
                break;
            }
        }
        return outPos;
    }

    private void dynDecomp(BitReader bits, int[] out, int numSamples, int maxSize, int pbFactor) {
        int pbLocal = (pb * pbFactor) >> 2;
        int mbLocal = mb;
        int wb = (1 << kb) - 1;
        int zmode = 0;
        int c = 0;

        while (c < numSamples) {
            int m = (mbLocal >> QBSHIFT) & 0xFFFFFFFF;
            int k = lg3a(m);
            if (k > kb) {
                k = kb;
            }
            int mParam = (1 << k) - 1;
            int n = dynGet32Bit(bits, mParam, k, maxSize);
            int ndecode = n + zmode;
            int multiplier = -((ndecode & 1));
            multiplier |= 1;
            int del = ((ndecode + 1) >> 1) * multiplier;
            out[c++] = del;

            mbLocal = pbLocal * (n + zmode) + mbLocal - ((pbLocal * mbLocal) >> QBSHIFT);
            if (n > N_MAX_MEAN_CLAMP) {
                mbLocal = N_MEAN_CLAMP_VAL;
            }
            zmode = 0;

            if (((mbLocal << MMULSHIFT) < QB) && (c < numSamples)) {
                zmode = 1;
                int kz = lead(mbLocal) - BITOFF + ((mbLocal + MOFF) >> MDENSHIFT);
                if (kz < 0) {
                    kz = 0;
                } else if (kz > kb) {
                    kz = kb;
                }
                int mz = ((1 << kz) - 1) & wb;
                int nZero = dynGet(bits, mz, kz);
                if (nZero > 0) {
                    int end = Math.min(c + nZero, numSamples);
                    Arrays.fill(out, c, end, 0);
                    c = end;
                }
                if (nZero >= N_MAX_MEAN_CLAMP) {
                    zmode = 0;
                }
                mbLocal = 0;
            }
        }
    }

    private static int dynGet(BitReader bits, int m, int k) {
        int v = bits.peek(9);
        int pre = 0;
        for (int i = 8; i >= 0; i--) {
            if ((v & (1 << i)) != 0) {
                pre++;
            } else {
                break;
            }
        }
        if (pre == 9) {
            bits.advance(9);
            return bits.read(16);
        }
        bits.advance(pre + 1);
        if (k <= 1) {
            return pre;
        }
        int extra = bits.peek(k);
        if (extra < 2) {
            bits.advance(k - 1);
            return pre * m;
        }
        bits.advance(k);
        return pre * m + extra - 1;
    }

    private static int dynGet32Bit(BitReader bits, int m, int k, int maxBits) {
        int v = bits.peek(9);
        int offs = 0;
        for (int i = 8; i >= 0; i--) {
            if ((v & (1 << i)) != 0) {
                offs++;
            } else {
                break;
            }
        }
        if (offs == 9) {
            bits.advance(9);
            return bits.read(maxBits);
        }
        bits.advance(offs + 1);
        if (k == 1) {
            return offs;
        }
        int result = offs * m;
        int extra = bits.peek(k);
        if (extra < 2) {
            bits.advance(k - 1);
            return result;
        }
        bits.advance(k);
        return result + extra - 1;
    }

    private static int lg3a(int x) {
        return 31 - Integer.numberOfLeadingZeros(x + 3);
    }

    private static int lead(int m) {
        return Integer.numberOfLeadingZeros(m);
    }

    private void unpcBlock(int[] pc1, int[] out, int num, short[] coefs, int numActive, int chanBits, int denShift) {
        int chanShift = 32 - chanBits;
        if (numActive == 31) {
            int prev = out[0] = pc1[0];
            for (int j = 1; j < num; j++) {
                int del = pc1[j] + prev;
                prev = (del << chanShift) >> chanShift;
                out[j] = prev;
            }
            return;
        }
        if (numActive == 0) {
            System.arraycopy(pc1, 0, out, 0, num);
            return;
        }
        int denHalf = 1 << (denShift - 1);
        out[0] = pc1[0];
        int warmup = Math.min(numActive + 1, num);
        for (int j = 1; j < warmup; j++) {
            int val = pc1[j] + out[j - 1];
            out[j] = (val << chanShift) >> chanShift;
        }
        short[] c = activeCoefs;
        System.arraycopy(coefs, 0, c, 0, numActive);

        for (int j = numActive + 1; j < num; j++) {
            int top = out[j - numActive - 1];
            int sum = denHalf;
            for (int i = 0; i < numActive; i++) {
                sum += (out[j - 1 - i] - top) * c[i];
            }
            int del = pc1[j];
            int predicted = top + (sum >> denShift);
            int val = predicted + del;
            val = (val << chanShift) >> chanShift;
            out[j] = val;

            int del0 = del;
            if (del0 > 0) {
                for (int i = numActive - 1; i >= 0 && del0 > 0; i--) {
                    int dd = top - out[j - 1 - i];
                    int sgn = dd > 0 ? 1 : (dd < 0 ? -1 : 0);
                    c[i] -= (short) sgn;
                    del0 -= ((numActive - i) * ((sgn * dd) >> denShift));
                }
            } else if (del0 < 0) {
                for (int i = numActive - 1; i >= 0 && del0 < 0; i--) {
                    int dd = top - out[j - 1 - i];
                    int sgn = dd > 0 ? 1 : (dd < 0 ? -1 : 0);
                    c[i] += (short) sgn;
                    del0 -= ((numActive - i) * ((-sgn * dd) >> denShift));
                }
            }
        }
        // Suppress unused warning
        if (REPORT_LEN < 0) {
            throw new IllegalStateException();
        }
    }

    private static int signExtend(int val, int bits) {
        int shift = 32 - bits;
        return (val << shift) >> shift;
    }

    private static short clamp16(int v) {
        if (v > 32767) {
            return 32767;
        }
        if (v < -32768) {
            return -32768;
        }
        return (short) v;
    }

    private static final class BitReader {
        private byte[] buf;
        private int startBit;
        private int endBit;
        private int bitPos;

        void reset(byte[] buf, int offset, int length) {
            this.buf = buf;
            this.startBit = offset * 8;
            this.endBit = (offset + length) * 8;
            this.bitPos = startBit;
        }

        int remaining() {
            return Math.max(0, endBit - bitPos);
        }

        int peek(int count) {
            int val = 0;
            int p = bitPos;
            for (int i = 0; i < count; i++) {
                val <<= 1;
                if (p < endBit) {
                    int b = buf[p >> 3] & 0xFF;
                    val |= (b >> (7 - (p & 7))) & 1;
                }
                p++;
            }
            return val;
        }

        int read(int count) {
            int val = peek(count);
            bitPos += count;
            if (bitPos > endBit) {
                bitPos = endBit;
            }
            return val;
        }

        void advance(int count) {
            bitPos += count;
            if (bitPos > endBit) {
                bitPos = endBit;
            }
        }

        void rewind(int count) {
            bitPos -= count;
            if (bitPos < startBit) {
                bitPos = startBit;
            }
        }
    }
}

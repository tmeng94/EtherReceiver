package com.tmeng94.etherreceiver;

import java.util.Arrays;

/**
 * Self-contained Base64 helper (avoids java.util.Base64 which requires API 26,
 * and allows PC JVM unit tests without android.util.Base64).
 */
final class Base64Util {
    private static final char[] ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
    private static final int[] DECODE = new int[128];

    static {
        Arrays.fill(DECODE, -1);
        for (int i = 0; i < ALPHABET.length; i++) {
            DECODE[ALPHABET[i]] = i;
        }
    }

    private Base64Util() {
    }

    static String encode(byte[] data, boolean pad) {
        StringBuilder sb = new StringBuilder((data.length * 4 + 2) / 3);
        int i = 0;
        while (i < data.length) {
            int b0 = data[i++] & 0xFF;
            int b1 = i < data.length ? data[i++] & 0xFF : -1;
            int b2 = i < data.length ? data[i++] & 0xFF : -1;

            sb.append(ALPHABET[b0 >> 2]);
            if (b1 >= 0) {
                sb.append(ALPHABET[((b0 & 0x03) << 4) | (b1 >> 4)]);
                if (b2 >= 0) {
                    sb.append(ALPHABET[((b1 & 0x0F) << 2) | (b2 >> 6)]);
                    sb.append(ALPHABET[b2 & 0x3F]);
                } else {
                    sb.append(ALPHABET[(b1 & 0x0F) << 2]);
                    if (pad) {
                        sb.append('=');
                    }
                }
            } else {
                sb.append(ALPHABET[(b0 & 0x03) << 4]);
                if (pad) {
                    sb.append("==");
                }
            }
        }
        return sb.toString();
    }

    static byte[] decode(String input) {
        if (input == null) {
            return new byte[0];
        }
        int[] buf = new int[input.length()];
        int len = 0;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == '=' || c == '\r' || c == '\n' || c == ' ' || c == '\t') {
                continue;
            }
            if (c >= 128 || DECODE[c] < 0) {
                throw new IllegalArgumentException("Invalid Base64 character: " + c);
            }
            buf[len++] = DECODE[c];
        }

        int fullGroups = len / 4;
        int rem = len % 4;
        int outLen = fullGroups * 3 + (rem == 2 ? 1 : (rem == 3 ? 2 : 0));
        byte[] out = new byte[outLen];
        int p = 0;
        int idx = 0;
        for (int g = 0; g < fullGroups; g++) {
            int v0 = buf[idx++];
            int v1 = buf[idx++];
            int v2 = buf[idx++];
            int v3 = buf[idx++];
            out[p++] = (byte) ((v0 << 2) | (v1 >> 4));
            out[p++] = (byte) (((v1 & 0x0F) << 4) | (v2 >> 2));
            out[p++] = (byte) (((v2 & 0x03) << 6) | v3);
        }
        if (rem == 2) {
            int v0 = buf[idx++];
            int v1 = buf[idx];
            out[p] = (byte) ((v0 << 2) | (v1 >> 4));
        } else if (rem == 3) {
            int v0 = buf[idx++];
            int v1 = buf[idx++];
            int v2 = buf[idx];
            out[p++] = (byte) ((v0 << 2) | (v1 >> 4));
            out[p] = (byte) (((v1 & 0x0F) << 4) | (v2 >> 2));
        }
        return out;
    }
}

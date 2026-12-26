package com.tmeng94.etherreceiver;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAPrivateCrtKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * AirPlay 1 (RAOP) RSA challenge signing, RSA-OAEP AES key decryption,
 * and AES-128-CBC audio packet decryption.
 *
 * No proprietary key is bundled. Users may optionally import their own
 * 2048-bit RSA private key (PKCS#1 or PKCS#8 PEM) to enable encrypted
 * AirPlay 1 (et=1) handshakes required by Apple senders.
 */
final class AirPlayCrypto {
    private static final int KEY_BYTES = 256; // 2048-bit RSA
    private static final String KEY_FILE_NAME = "airplay_rsa.pem";
    private static final String BUNDLED_ASSET_NAME = "default_rsa.pem";

    private static volatile RSAPrivateCrtKey privateKey;
    private static volatile RSAPublicKey publicKey;

    private AirPlayCrypto() {
    }

    static boolean hasKey() {
        return privateKey != null && publicKey != null;
    }

    static RSAPublicKey getPublicKey() {
        return publicKey;
    }

    static synchronized boolean loadFromStorage(Context context) {
        if (context == null) {
            return false;
        }
        // 1. Prefer user-imported key in app private storage
        File f = new File(context.getFilesDir(), KEY_FILE_NAME);
        if (f.exists() && f.length() > 0 && f.length() <= 32768) {
            try {
                byte[] buf = readFileBytes(f);
                setKeyFromPem(new String(buf, "UTF-8"));
                return true;
            } catch (Exception ignored) {
            }
        }
        // 2. Fallback to optional build-time bundled asset (absent in FOSS BYOK builds)
        InputStream is = null;
        try {
            is = context.getAssets().open(BUNDLED_ASSET_NAME);
            byte[] buf = readStreamBytes(is, 32768);
            setKeyFromPem(new String(buf, "UTF-8"));
            return true;
        } catch (IOException ignored) {
            // Asset not bundled (normal for FOSS BYOK build)
        } catch (Exception ignored) {
        } finally {
            if (is != null) {
                try {
                    is.close();
                } catch (IOException ignored) {
                }
            }
        }
        return hasKey();
    }

    static synchronized void importPem(Context context, String pem)
            throws IllegalArgumentException, GeneralSecurityException, IOException {
        setKeyFromPem(pem);
        if (context != null) {
            File f = new File(context.getFilesDir(), KEY_FILE_NAME);
            FileOutputStream fos = new FileOutputStream(f);
            try {
                fos.write(pem.trim().getBytes("UTF-8"));
                fos.write('\n');
                fos.flush();
            } finally {
                try {
                    fos.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    static synchronized void clearKey(Context context) {
        privateKey = null;
        publicKey = null;
        if (context != null) {
            File f = new File(context.getFilesDir(), KEY_FILE_NAME);
            if (f.exists()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    /**
     * Parses and activates a PKCS#1 or PKCS#8 2048-bit RSA private key PEM string.
     */
    static synchronized void setKeyFromPem(String pem)
            throws IllegalArgumentException, GeneralSecurityException {
        RSAPrivateCrtKeySpec spec = parsePemPrivateKey(pem);
        KeyFactory kf = KeyFactory.getInstance("RSA");
        RSAPrivateCrtKey priv = (RSAPrivateCrtKey) kf.generatePrivate(spec);
        RSAPublicKey pub = (RSAPublicKey) kf.generatePublic(
                new RSAPublicKeySpec(spec.getModulus(), spec.getPublicExponent()));
        privateKey = priv;
        publicKey = pub;
    }

    static RSAPrivateCrtKeySpec parsePemPrivateKey(String pem) throws IllegalArgumentException {
        if (pem == null) {
            throw new IllegalArgumentException("Empty PEM input");
        }
        String trimmed = pem.trim();
        boolean isPkcs1 = trimmed.contains("BEGIN RSA PRIVATE KEY");
        boolean isPkcs8 = trimmed.contains("BEGIN PRIVATE KEY");
        if (!isPkcs1 && !isPkcs8) {
            throw new IllegalArgumentException("Missing PEM PRIVATE KEY header");
        }
        StringBuilder b64 = new StringBuilder();
        String[] lines = trimmed.split("\r?\n");
        boolean inBlock = false;
        for (String line : lines) {
            String l = line.trim();
            if (l.startsWith("-----BEGIN ")) {
                inBlock = true;
                continue;
            }
            if (l.startsWith("-----END ")) {
                break;
            }
            if (inBlock && !l.isEmpty()) {
                b64.append(l);
            }
        }
        byte[] der = Base64Util.decode(b64.toString());
        if (isPkcs8 && !isPkcs1) {
            der = unwrapPkcs8ToPkcs1(der);
        }
        return parsePkcs1RsaPrivateKey(der);
    }

    private static byte[] unwrapPkcs8ToPkcs1(byte[] der) {
        DerReader r = new DerReader(der, 0, der.length);
        DerReader seq = r.readSequence();
        BigInteger ver = seq.readInteger();
        if (ver.intValue() != 0) {
            throw new IllegalArgumentException("Unsupported PKCS#8 version: " + ver);
        }
        seq.readSequence(); // AlgorithmIdentifier
        return seq.readOctetString();
    }

    private static RSAPrivateCrtKeySpec parsePkcs1RsaPrivateKey(byte[] der) {
        DerReader r = new DerReader(der, 0, der.length);
        DerReader seq = r.readSequence();
        BigInteger ver = seq.readInteger();
        if (ver.intValue() != 0) {
            throw new IllegalArgumentException("Unsupported PKCS#1 RSA key version: " + ver);
        }
        BigInteger n = seq.readInteger();
        BigInteger e = seq.readInteger();
        BigInteger d = seq.readInteger();
        BigInteger p = seq.readInteger();
        BigInteger q = seq.readInteger();
        BigInteger dp = seq.readInteger();
        BigInteger dq = seq.readInteger();
        BigInteger qinv = seq.readInteger();

        if (n.bitLength() != 2048) {
            throw new IllegalArgumentException("Expected 2048-bit RSA key, got " + n.bitLength());
        }
        if (!p.multiply(q).equals(n)) {
            throw new IllegalArgumentException("Invalid RSA primes (p*q != n)");
        }
        BigInteger pMinus1 = p.subtract(BigInteger.ONE);
        BigInteger qMinus1 = q.subtract(BigInteger.ONE);
        if (!e.multiply(d).mod(pMinus1).equals(BigInteger.ONE)
                || !e.multiply(d).mod(qMinus1).equals(BigInteger.ONE)) {
            throw new IllegalArgumentException("Invalid RSA exponent pair");
        }
        return new RSAPrivateCrtKeySpec(n, e, d, p, q, dp, dq, qinv);
    }

    static String signAppleChallenge(String challengeBase64, byte[] localIpBytes, byte[] mac6) {
        RSAPrivateCrtKey priv = privateKey;
        if (priv == null) {
            throw new IllegalStateException("No RSA key imported");
        }
        BigInteger modulus = priv.getModulus();
        BigInteger privateExp = priv.getPrivateExponent();

        byte[] challenge = Base64Util.decode(challengeBase64.trim());
        byte[] ip = normalizeIp(localIpBytes);
        byte[] mac = (mac6 != null && mac6.length == 6) ? mac6 : new byte[6];

        int rawLen = challenge.length + ip.length + mac.length;
        int dataLen = Math.max(32, rawLen);
        if (dataLen > KEY_BYTES - 11) {
            dataLen = KEY_BYTES - 11;
        }
        byte[] data = new byte[dataLen];
        int pos = 0;
        int copy = Math.min(challenge.length, dataLen - pos);
        System.arraycopy(challenge, 0, data, pos, copy);
        pos += copy;
        copy = Math.min(ip.length, dataLen - pos);
        System.arraycopy(ip, 0, data, pos, copy);
        pos += copy;
        copy = Math.min(mac.length, dataLen - pos);
        System.arraycopy(mac, 0, data, pos, copy);

        // PKCS#1 v1.5 type-1 padding: 0x00 0x01 0xFF...0xFF 0x00 <data>
        byte[] block = new byte[KEY_BYTES];
        block[0] = 0x00;
        block[1] = 0x01;
        int sep = KEY_BYTES - data.length - 1;
        Arrays.fill(block, 2, sep, (byte) 0xFF);
        block[sep] = 0x00;
        System.arraycopy(data, 0, block, sep + 1, data.length);

        BigInteger m = new BigInteger(1, block);
        BigInteger sig = m.modPow(privateExp, modulus);
        byte[] sigBytes = toFixedLength(sig.toByteArray(), KEY_BYTES);
        return Base64Util.encode(sigBytes, false);
    }

    static byte[] decryptRsaAesKey(byte[] encryptedKey) throws GeneralSecurityException {
        RSAPrivateCrtKey priv = privateKey;
        if (priv == null) {
            throw new IllegalStateException("No RSA key imported");
        }
        Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding");
        cipher.init(Cipher.DECRYPT_MODE, priv);
        return cipher.doFinal(encryptedKey);
    }

    static void decryptAudioPacket(byte[] aesKey, byte[] aesIv, byte[] data, int offset, int length)
            throws GeneralSecurityException {
        int encryptedLen = length & ~15;
        if (encryptedLen <= 0) {
            return;
        }
        Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(aesKey, "AES"), new IvParameterSpec(aesIv));
        byte[] decrypted = cipher.doFinal(data, offset, encryptedLen);
        System.arraycopy(decrypted, 0, data, offset, encryptedLen);
    }

    static byte[] normalizeIp(byte[] ip) {
        if (ip == null) {
            return new byte[4];
        }
        if (ip.length == 16) {
            boolean mapped = true;
            for (int i = 0; i < 10; i++) {
                if (ip[i] != 0) {
                    mapped = false;
                    break;
                }
            }
            if (mapped && (ip[10] & 0xFF) == 0xFF && (ip[11] & 0xFF) == 0xFF) {
                return Arrays.copyOfRange(ip, 12, 16);
            }
        }
        return ip;
    }

    private static byte[] toFixedLength(byte[] src, int len) {
        if (src.length == len) {
            return src;
        }
        byte[] out = new byte[len];
        if (src.length > len) {
            System.arraycopy(src, src.length - len, out, 0, len);
        } else {
            System.arraycopy(src, 0, out, len - src.length, src.length);
        }
        return out;
    }

    private static byte[] readFileBytes(File f) throws IOException {
        FileInputStream fis = new FileInputStream(f);
        try {
            return readStreamBytes(fis, (int) Math.min(f.length(), 32768));
        } finally {
            try {
                fis.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static byte[] readStreamBytes(InputStream is, int maxBytes) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int n;
        int total = 0;
        while ((n = is.read(buf)) != -1) {
            total += n;
            if (total > maxBytes) {
                throw new IOException("PEM data too large");
            }
            baos.write(buf, 0, n);
        }
        return baos.toByteArray();
    }

    private static final class DerReader {
        private final byte[] data;
        private final int end;
        private int pos;

        DerReader(byte[] data, int offset, int length) {
            this.data = data;
            this.pos = offset;
            this.end = offset + length;
        }

        private int readTag() {
            if (pos >= end) {
                throw new IllegalArgumentException("Unexpected end of DER data");
            }
            return data[pos++] & 0xFF;
        }

        private int readLength() {
            if (pos >= end) {
                throw new IllegalArgumentException("Unexpected end of DER length");
            }
            int first = data[pos++] & 0xFF;
            if (first < 0x80) {
                return first;
            }
            int numBytes = first & 0x7F;
            if (numBytes == 0 || numBytes > 4 || pos + numBytes > end) {
                throw new IllegalArgumentException("Invalid DER length");
            }
            int len = 0;
            for (int i = 0; i < numBytes; i++) {
                len = (len << 8) | (data[pos++] & 0xFF);
            }
            return len;
        }

        DerReader readSequence() {
            int tag = readTag();
            if (tag != 0x30) {
                throw new IllegalArgumentException("Expected DER SEQUENCE (0x30), got 0x" + Integer.toHexString(tag));
            }
            int len = readLength();
            if (pos + len > end) {
                throw new IllegalArgumentException("DER SEQUENCE exceeds buffer");
            }
            DerReader sub = new DerReader(data, pos, len);
            pos += len;
            return sub;
        }

        BigInteger readInteger() {
            int tag = readTag();
            if (tag != 0x02) {
                throw new IllegalArgumentException("Expected DER INTEGER (0x02), got 0x" + Integer.toHexString(tag));
            }
            int len = readLength();
            if (len <= 0 || pos + len > end) {
                throw new IllegalArgumentException("Invalid DER INTEGER length");
            }
            byte[] bytes = Arrays.copyOfRange(data, pos, pos + len);
            pos += len;
            return new BigInteger(bytes);
        }

        byte[] readOctetString() {
            int tag = readTag();
            if (tag != 0x04) {
                throw new IllegalArgumentException("Expected DER OCTET STRING (0x04), got 0x" + Integer.toHexString(tag));
            }
            int len = readLength();
            if (pos + len > end) {
                throw new IllegalArgumentException("Invalid DER OCTET STRING length");
            }
            byte[] bytes = Arrays.copyOfRange(data, pos, pos + len);
            pos += len;
            return bytes;
        }
    }
}

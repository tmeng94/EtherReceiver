package com.tmeng94.etherreceiver;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Minimal RTSP/1.0 server for AirPlay 1 (RAOP / AirTunes) on TCP port 5000.
 */
final class RtspServer {
    interface Listener {
        void onLog(String message);
        void onClientChanged(String client, String codec, boolean playing);
        void onVolumeChanged(float db);
        void onStats(long packetsReceived, long packetsPlayed, long packetsLost);
    }

    private static final Pattern CONTROL_PORT_PAT = Pattern.compile("control_port=(\\d+)");
    private static final Pattern TIMING_PORT_PAT = Pattern.compile("timing_port=(\\d+)");
    private static final Pattern FLUSH_SEQ_PAT = Pattern.compile("seq=(\\d+)");

    private final int port;
    private final byte[] localIp4;
    private final byte[] mac6;
    private final Listener listener;

    private volatile boolean running;
    private ServerSocket serverSocket;
    private Thread acceptThread;
    private final Object sessionLock = new Object();
    private RaopAudioSession activeSession;
    private volatile BufferConfig bufferConfig = BufferConfig.fromMs(BufferConfig.DEFAULT_BUFFER_MS);

    RtspServer(int port, byte[] localIp4, byte[] mac6, BufferConfig config, Listener listener) {
        this.port = port;
        this.localIp4 = localIp4;
        this.mac6 = mac6;
        if (config != null) {
            this.bufferConfig = config;
        }
        this.listener = listener;
    }

    void setBufferConfig(BufferConfig config) {
        if (config == null) {
            return;
        }
        this.bufferConfig = config;
        RaopAudioSession s;
        synchronized (sessionLock) {
            s = activeSession;
        }
        if (s != null) {
            s.updateBufferConfig(config);
        }
    }

    void start() throws IOException {
        if (running) {
            return;
        }
        serverSocket = new ServerSocket();
        serverSocket.setReuseAddress(true);
        serverSocket.bind(new InetSocketAddress(port));
        running = true;

        acceptThread = new Thread(this::acceptLoop, "AirPlay-RTSP-Accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        log("RTSP server listening on port " + port);
    }

    void stop() {
        running = false;
        stopActiveSession();
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
        }
        if (acceptThread != null) {
            try {
                acceptThread.join(1000);
            } catch (InterruptedException ignored) {
            }
        }
        log("RTSP server stopped");
    }

    private void stopActiveSession() {
        RaopAudioSession old;
        synchronized (sessionLock) {
            old = activeSession;
            activeSession = null;
        }
        if (old != null) {
            old.stop();
            if (listener != null) {
                listener.onClientChanged("Idle", "-", false);
            }
        }
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket client = serverSocket.accept();
                client.setTcpNoDelay(true);
                Thread t = new Thread(() -> handleClient(client),
                        "AirPlay-RTSP-" + client.getRemoteSocketAddress());
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (running) {
                    log("RTSP accept error: " + e.getMessage());
                }
            }
        }
    }

    private void handleClient(Socket socket) {
        String remoteIp = socket.getInetAddress().getHostAddress();
        log("RTSP client connected: " + remoteIp);

        int codec = RaopAudioSession.CODEC_ALAC;
        int[] fmtp = null;
        byte[] aesKey = null;
        byte[] aesIv = null;
        RaopAudioSession mySession = null;

        try {
            InputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = socket.getOutputStream();

            while (running && !socket.isClosed()) {
                String requestLine = readLineAscii(in);
                if (requestLine == null) {
                    break;
                }
                if (requestLine.isEmpty()) {
                    continue;
                }
                String[] parts = requestLine.split(" ");
                if (parts.length < 2) {
                    break;
                }
                String method = parts[0].trim().toUpperCase(Locale.US);
                String uri = parts[1].trim();

                Map<String, String> headers = new HashMap<String, String>();
                String line;
                while ((line = readLineAscii(in)) != null && !line.isEmpty()) {
                    int colon = line.indexOf(':');
                    if (colon > 0) {
                        String k = line.substring(0, colon).trim().toLowerCase(Locale.US);
                        String v = line.substring(colon + 1).trim();
                        headers.put(k, v);
                    }
                }

                int contentLength = 0;
                String clHeader = headers.get("content-length");
                if (clHeader != null) {
                    try {
                        contentLength = Integer.parseInt(clHeader);
                    } catch (NumberFormatException ignored) {
                    }
                }
                byte[] body = contentLength > 0 ? readExact(in, contentLength) : new byte[0];
                String cseq = headers.get("cseq");
                if (cseq == null) {
                    cseq = "0";
                }

                log("RTSP " + method + " " + uri + " (CSeq=" + cseq + ", len=" + body.length + ")");

                if (method.equals("OPTIONS")) {
                    Map<String, String> respHeaders = new HashMap<String, String>();
                    respHeaders.put("Public",
                            "ANNOUNCE, SETUP, RECORD, PAUSE, FLUSH, TEARDOWN, OPTIONS, GET_PARAMETER, SET_PARAMETER, POST");
                    String challenge = headers.get("apple-challenge");
                    if (challenge != null && !challenge.isEmpty()) {
                        if (AirPlayCrypto.hasKey()) {
                            byte[] ipBytes = socket.getLocalAddress().getAddress();
                            if (ipBytes == null || ipBytes.length == 0) {
                                ipBytes = localIp4;
                            }
                            String response = AirPlayCrypto.signAppleChallenge(challenge, ipBytes, mac6);
                            respHeaders.put("Apple-Response", response);
                        } else {
                            log("Apple-Challenge received, but no RSA key is imported (plaintext mode)");
                        }
                    }
                    sendResponse(out, 200, "OK", cseq, respHeaders, null, null);
                } else if (method.equals("ANNOUNCE")) {
                    String sdp = new String(body, "UTF-8");
                    codec = RaopAudioSession.CODEC_PCM;
                    fmtp = null;
                    aesKey = null;
                    aesIv = null;

                    String[] lines = sdp.split("\r?\n");
                    boolean keyMissing = false;
                    for (String s : lines) {
                        String trimmed = s.trim();
                        if (trimmed.startsWith("a=rtpmap:")) {
                            String lower = trimmed.toLowerCase(Locale.US);
                            if (lower.contains("applelossless")) {
                                codec = RaopAudioSession.CODEC_ALAC;
                            } else if (lower.contains("l16")) {
                                codec = RaopAudioSession.CODEC_PCM;
                            }
                        } else if (trimmed.startsWith("a=fmtp:")) {
                            int sp = trimmed.indexOf(' ');
                            if (sp > 0) {
                                String[] nums = trimmed.substring(sp + 1).trim().split("\\s+");
                                fmtp = new int[nums.length];
                                for (int i = 0; i < nums.length; i++) {
                                    try {
                                        fmtp[i] = Integer.parseInt(nums[i]);
                                    } catch (NumberFormatException ignored) {
                                    }
                                }
                            }
                        } else if (trimmed.startsWith("a=rsaaeskey:")) {
                            if (!AirPlayCrypto.hasKey()) {
                                log("Encrypted stream requires an imported RSA key");
                                sendResponse(out, 403, "Forbidden", cseq, null, null, null);
                                keyMissing = true;
                                break;
                            }
                            String b64 = trimmed.substring("a=rsaaeskey:".length()).trim();
                            try {
                                byte[] enc = Base64Util.decode(b64);
                                aesKey = AirPlayCrypto.decryptRsaAesKey(enc);
                            } catch (GeneralSecurityException e) {
                                log("Failed to decrypt rsaaeskey: " + e.getMessage());
                                sendResponse(out, 400, "Bad Request", cseq, null, null, null);
                                keyMissing = true;
                                break;
                            }
                        } else if (trimmed.startsWith("a=aesiv:")) {
                            String b64 = trimmed.substring("a=aesiv:".length()).trim();
                            aesIv = Base64Util.decode(b64);
                        }
                    }
                    if (!keyMissing) {
                        log("ANNOUNCE parsed: codec=" + (codec == RaopAudioSession.CODEC_ALAC ? "ALAC" : "PCM")
                                + ", encrypted=" + (aesKey != null));
                        sendResponse(out, 200, "OK", cseq, null, null, null);
                    }
                } else if (method.equals("SETUP")) {
                    String transport = headers.get("transport");
                    if (transport == null) {
                        transport = "";
                    }
                    int clientControlPort = parsePort(CONTROL_PORT_PAT, transport);
                    int clientTimingPort = parsePort(TIMING_PORT_PAT, transport);

                    stopActiveSession();
                    InetAddress clientAddr = socket.getInetAddress();
                    final String codecName = codec == RaopAudioSession.CODEC_ALAC ? "ALAC" : "PCM";
                    mySession = new RaopAudioSession(
                            codec, fmtp, aesKey, aesIv,
                            clientAddr, clientControlPort, clientTimingPort,
                            bufferConfig,
                            new RaopAudioSession.Listener() {
                                @Override
                                public void onLog(String message) {
                                    log(message);
                                }

                                @Override
                                public void onStats(long rx, long played, long lost) {
                                    if (listener != null) {
                                        listener.onStats(rx, played, lost);
                                    }
                                }
                            });
                    synchronized (sessionLock) {
                        activeSession = mySession;
                    }
                    mySession.start();
                    if (listener != null) {
                        listener.onClientChanged(remoteIp, codecName, false);
                    }

                    String respTransport = "RTP/AVP/UDP;unicast;interleaved=0-1;mode=record;"
                            + "control_port=" + clientControlPort + ";"
                            + "timing_port=" + clientTimingPort + ";"
                            + "server_port=" + mySession.getServerAudioPort() + ";"
                            + "server_control_port=" + mySession.getServerControlPort() + ";"
                            + "server_timing_port=" + mySession.getServerTimingPort();
                    // Also include standard Shairport header format keys
                    Map<String, String> respHeaders = new HashMap<String, String>();
                    respHeaders.put("Transport",
                            "RTP/AVP/UDP;unicast;mode=record;"
                                    + "server_port=" + mySession.getServerAudioPort() + ";"
                                    + "control_port=" + mySession.getServerControlPort() + ";"
                                    + "timing_port=" + mySession.getServerTimingPort());
                    respHeaders.put("Session", "1");
                    respHeaders.put("Audio-Jack-Status", "connected; type=analog");
                    log("SETUP ports: audio=" + mySession.getServerAudioPort()
                            + ", ctrl=" + mySession.getServerControlPort()
                            + ", time=" + mySession.getServerTimingPort()
                            + " (client ctrl=" + clientControlPort + ", time=" + clientTimingPort + ")");
                    // Suppress unused warning
                    if (respTransport.isEmpty()) {
                        log("");
                    }
                    sendResponse(out, 200, "OK", cseq, respHeaders, null, null);
                } else if (method.equals("RECORD")) {
                    if (mySession != null) {
                        mySession.activate();
                        if (listener != null) {
                            listener.onClientChanged(remoteIp,
                                    codec == RaopAudioSession.CODEC_ALAC ? "ALAC" : "PCM", true);
                        }
                    }
                    Map<String, String> respHeaders = new HashMap<String, String>();
                    respHeaders.put("Audio-Latency", String.valueOf(bufferConfig.audioLatencySamples));
                    sendResponse(out, 200, "OK", cseq, respHeaders, null, null);
                } else if (method.equals("SET_PARAMETER")) {
                    String ct = headers.get("content-type");
                    if (ct != null && ct.toLowerCase(Locale.US).startsWith("text/parameters")) {
                        String text = new String(body, "UTF-8");
                        for (String l : text.split("\r?\n")) {
                            if (l.startsWith("volume:")) {
                                try {
                                    float db = Float.parseFloat(l.substring("volume:".length()).trim());
                                    if (mySession != null) {
                                        mySession.setVolumeDb(db);
                                    }
                                    if (listener != null) {
                                        listener.onVolumeChanged(db);
                                    }
                                    log("Volume set to " + db + " dB");
                                } catch (NumberFormatException ignored) {
                                }
                            }
                        }
                    }
                    sendResponse(out, 200, "OK", cseq, null, null, null);
                } else if (method.equals("GET_PARAMETER")) {
                    float db = mySession != null ? mySession.getVolumeDb() : 0.0f;
                    byte[] respBody = ("volume: " + db + "\r\n").getBytes("UTF-8");
                    sendResponse(out, 200, "OK", cseq, null, "text/parameters", respBody);
                } else if (method.equals("FLUSH")) {
                    int nextSeq = -1;
                    String rtpInfo = headers.get("rtp-info");
                    if (rtpInfo != null) {
                        Matcher m = FLUSH_SEQ_PAT.matcher(rtpInfo);
                        if (m.find()) {
                            try {
                                nextSeq = Integer.parseInt(m.group(1));
                            } catch (NumberFormatException ignored) {
                            }
                        }
                    }
                    if (mySession != null) {
                        mySession.flush(nextSeq);
                    }
                    sendResponse(out, 200, "OK", cseq, null, null, null);
                } else if (method.equals("TEARDOWN")) {
                    sendResponse(out, 200, "OK", cseq, null, null, null);
                    break;
                } else if (method.equals("POST") || method.equals("GET")) {
                    sendResponse(out, 200, "OK", cseq, null, null, null);
                } else {
                    sendResponse(out, 200, "OK", cseq, null, null, null);
                }
            }
        } catch (IOException e) {
            if (running) {
                log("RTSP client error (" + remoteIp + "): " + e.getMessage());
            }
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            synchronized (sessionLock) {
                if (mySession != null && activeSession == mySession) {
                    activeSession = null;
                }
            }
            if (mySession != null) {
                mySession.stop();
                if (listener != null) {
                    listener.onClientChanged("Idle", "-", false);
                }
            }
            log("RTSP client disconnected: " + remoteIp);
        }
    }

    private static int parsePort(Pattern pat, String text) {
        Matcher m = pat.matcher(text);
        if (m.find()) {
            try {
                return Integer.parseInt(m.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }

    private static void sendResponse(OutputStream out, int code, String reason, String cseq,
                                     Map<String, String> headers, String contentType, byte[] body)
            throws IOException {
        StringBuilder sb = new StringBuilder(256);
        sb.append("RTSP/1.0 ").append(code).append(' ').append(reason).append("\r\n");
        sb.append("Server: AirTunes/130.14\r\n");
        sb.append("CSeq: ").append(cseq).append("\r\n");
        if (headers != null) {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
            }
        }
        if (body != null && body.length > 0) {
            if (contentType != null) {
                sb.append("Content-Type: ").append(contentType).append("\r\n");
            }
            sb.append("Content-Length: ").append(body.length).append("\r\n");
        }
        sb.append("\r\n");
        out.write(sb.toString().getBytes("UTF-8"));
        if (body != null && body.length > 0) {
            out.write(body);
        }
        out.flush();
    }

    private static String readLineAscii(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(128);
        int b;
        boolean gotAny = false;
        while ((b = in.read()) != -1) {
            gotAny = true;
            if (b == '\n') {
                break;
            }
            if (b != '\r') {
                baos.write(b);
            }
        }
        if (!gotAny) {
            return null;
        }
        return new String(baos.toByteArray(), "UTF-8");
    }

    private static byte[] readExact(InputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) {
                throw new IOException("Unexpected EOF reading body (" + off + "/" + len + ")");
            }
            off += n;
        }
        return buf;
    }

    private void log(String msg) {
        if (listener != null) {
            listener.onLog(msg);
        }
    }
}

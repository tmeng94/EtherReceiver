package com.tmeng94.etherreceiver;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure Java mDNS responder on 224.0.0.251:5353 advertising _raop._tcp.local.
 * Needed because Android 4.1 NsdManager does not support TXT records.
 */
final class MdnsResponder {
    private static final String MDNS_GROUP = "224.0.0.251";
    private static final int MDNS_PORT = 5353;

    private static final int TYPE_A = 1;
    private static final int TYPE_PTR = 12;
    private static final int TYPE_TXT = 16;
    private static final int TYPE_SRV = 33;
    private static final int TYPE_ANY = 255;

    private static final int CLASS_IN = 1;
    private static final int CLASS_FLUSH = 0x8001;
    private static final int CLASS_QU = 0x8000;

    private static final String SERVICES_NAME = "_services._dns-sd._udp.local";
    private static final String RAOP_TYPE = "_raop._tcp.local";

    interface Logger {
        void log(String message);
    }

    private final String deviceName;
    private final String macHex;
    private final byte[] ip4;
    private final int port;
    private final String instanceName;
    private final String hostName;
    private final String[] txtRecords;
    private final Logger logger;

    private volatile boolean running;
    private MulticastSocket socket;
    private InetAddress group;
    private Thread thread;

    MdnsResponder(String deviceName, byte[] mac6, byte[] ip4, int port,
                  boolean encryptionSupported, Logger logger) {
        this.deviceName = deviceName;
        this.macHex = toHexUpper(mac6);
        this.ip4 = ip4;
        this.port = port;
        this.instanceName = macHex + "@" + deviceName + "." + RAOP_TYPE;
        String safeHost = deviceName.replaceAll("[^A-Za-z0-9-]", "-");
        if (safeHost.isEmpty()) {
            safeHost = "EtherReceiver";
        }
        this.hostName = safeHost + "-" + macHex.substring(8) + ".local";
        this.txtRecords = new String[] {
            "txtvers=1",
            "ch=2",
            "cn=0,1",
            encryptionSupported ? "et=0,1" : "et=0",
            "md=0,1,2",
            "pw=false",
            "sr=44100",
            "ss=16",
            "tp=UDP",
            "vs=130.14",
            "am=AirPort4,107",
            "ek=1",
            "sm=false",
            "sv=false",
            "da=true",
            "vn=65537"
        };
        this.logger = logger;
    }

    String getInstanceName() {
        return instanceName;
    }

    String getHostName() {
        return hostName;
    }

    void start() throws IOException {
        if (running) {
            return;
        }
        group = InetAddress.getByName(MDNS_GROUP);
        socket = new MulticastSocket(null);
        socket.setReuseAddress(true);
        socket.bind(new InetSocketAddress(MDNS_PORT));
        try {
            NetworkInterface nif = findInterfaceForIp(ip4);
            if (nif != null) {
                socket.setNetworkInterface(nif);
            }
        } catch (IOException ignored) {
        }
        socket.joinGroup(group);
        socket.setTimeToLive(255);
        running = true;

        thread = new Thread(this::runLoop, "AirPlay-mDNS");
        thread.setDaemon(true);
        thread.start();

        log("mDNS advertising: " + instanceName + " -> " + hostName + ":" + port
                + " (" + txtRecords[3] + ")");
    }

    void stop() {
        if (!running) {
            return;
        }
        running = false;
        final MulticastSocket sock = socket;
        final InetAddress grp = group;
        socket = null;
        final Thread t = thread;
        thread = null;

        Thread closer = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    if (sock != null && !sock.isClosed() && grp != null) {
                        byte[] goodbye = buildResponse(0, 0, true, true, true, true, true);
                        sock.send(new DatagramPacket(goodbye, goodbye.length, grp, MDNS_PORT));
                    }
                } catch (IOException ignored) {
                }
                try {
                    if (sock != null) {
                        if (grp != null) {
                            sock.leaveGroup(grp);
                        }
                        sock.close();
                    }
                } catch (IOException ignored) {
                }
                if (t != null) {
                    try {
                        t.join(1000);
                    } catch (InterruptedException ignored) {
                    }
                }
                log("mDNS stopped");
            }
        }, "AirPlay-mDNS-Stop");
        closer.setDaemon(true);
        closer.start();
    }

    private void runLoop() {
        // Send 3 startup announcement bursts
        for (int i = 0; i < 3 && running; i++) {
            try {
                byte[] ann = buildResponse(0, 120, true, true, true, true, true);
                socket.send(new DatagramPacket(ann, ann.length, group, MDNS_PORT));
                Thread.sleep(i == 0 ? 400 : 1000);
            } catch (IOException | InterruptedException ignored) {
            }
        }

        byte[] buf = new byte[4096];
        while (running) {
            try {
                DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                socket.receive(pkt);
                handlePacket(pkt);
            } catch (IOException e) {
                if (running) {
                    log("mDNS recv error: " + e.getMessage());
                }
            }
        }
    }

    private void handlePacket(DatagramPacket pkt) throws IOException {
        byte[] data = pkt.getData();
        int len = pkt.getLength();
        if (len < 12) {
            return;
        }
        int id = u16(data, 0);
        int flags = u16(data, 2);
        // Ignore responses (QR == 1)
        if ((flags & 0x8000) != 0) {
            return;
        }
        int qdCount = u16(data, 4);
        int offset = 12;

        boolean sendServicesPtr = false;
        boolean sendRaopPtr = false;
        boolean sendSrv = false;
        boolean sendTxt = false;
        boolean sendA = false;
        boolean unicastReply = false;

        for (int i = 0; i < qdCount && offset < len; i++) {
            StringBuilder nameOut = new StringBuilder();
            offset = readDnsName(data, len, offset, nameOut);
            if (offset + 4 > len) {
                return;
            }
            int qType = u16(data, offset);
            int qClass = u16(data, offset + 2);
            offset += 4;
            if ((qClass & CLASS_QU) != 0) {
                unicastReply = true;
            }
            String qName = nameOut.toString().toLowerCase();

            if (qName.equals(SERVICES_NAME) && (qType == TYPE_PTR || qType == TYPE_ANY)) {
                sendServicesPtr = true;
            } else if (qName.equals(RAOP_TYPE) && (qType == TYPE_PTR || qType == TYPE_ANY)) {
                sendRaopPtr = true;
                sendSrv = true;
                sendTxt = true;
                sendA = true;
            } else if (qName.equals(instanceName.toLowerCase())) {
                if (qType == TYPE_SRV || qType == TYPE_ANY) {
                    sendSrv = true;
                    sendA = true;
                }
                if (qType == TYPE_TXT || qType == TYPE_ANY) {
                    sendTxt = true;
                }
            } else if (qName.equals(hostName.toLowerCase()) && (qType == TYPE_A || qType == TYPE_ANY)) {
                sendA = true;
            }
        }

        if (!sendServicesPtr && !sendRaopPtr && !sendSrv && !sendTxt && !sendA) {
            return;
        }

        byte[] resp = buildResponse(unicastReply ? id : 0, 120, sendServicesPtr, sendRaopPtr, sendSrv, sendTxt, sendA);
        if (unicastReply || pkt.getPort() != MDNS_PORT) {
            socket.send(new DatagramPacket(resp, resp.length, pkt.getAddress(), pkt.getPort()));
        } else {
            socket.send(new DatagramPacket(resp, resp.length, group, MDNS_PORT));
        }
    }

    private byte[] buildResponse(int txId, int ttl, boolean servicesPtr, boolean raopPtr,
                                 boolean srv, boolean txt, boolean aRec) throws IOException {
        List<byte[]> answers = new ArrayList<byte[]>();
        int rrTtl = ttl;

        if (servicesPtr) {
            answers.add(buildPtrRecord(SERVICES_NAME, RAOP_TYPE, rrTtl));
        }
        if (raopPtr) {
            answers.add(buildPtrRecord(RAOP_TYPE, instanceName, rrTtl));
        }
        if (srv) {
            answers.add(buildSrvRecord(instanceName, hostName, port, rrTtl));
        }
        if (txt) {
            answers.add(buildTxtRecord(instanceName, txtRecords, rrTtl));
        }
        if (aRec) {
            answers.add(buildARecord(hostName, ip4, rrTtl));
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream(512);
        writeU16(out, txId);
        writeU16(out, 0x8400); // QR=1, AA=1
        writeU16(out, 0);      // QDCOUNT
        writeU16(out, answers.size()); // ANCOUNT
        writeU16(out, 0);      // NSCOUNT
        writeU16(out, 0);      // ARCOUNT
        for (byte[] rr : answers) {
            out.write(rr);
        }
        return out.toByteArray();
    }

    private static byte[] buildPtrRecord(String name, String target, int ttl) throws IOException {
        ByteArrayOutputStream rdata = new ByteArrayOutputStream();
        writeDnsName(rdata, target);
        return buildRecord(name, TYPE_PTR, CLASS_IN, ttl, rdata.toByteArray());
    }

    private static byte[] buildSrvRecord(String name, String target, int port, int ttl) throws IOException {
        ByteArrayOutputStream rdata = new ByteArrayOutputStream();
        writeU16(rdata, 0); // priority
        writeU16(rdata, 0); // weight
        writeU16(rdata, port);
        writeDnsName(rdata, target);
        return buildRecord(name, TYPE_SRV, CLASS_FLUSH, ttl, rdata.toByteArray());
    }

    private static byte[] buildTxtRecord(String name, String[] kv, int ttl) throws IOException {
        ByteArrayOutputStream rdata = new ByteArrayOutputStream();
        for (String s : kv) {
            byte[] b = s.getBytes("UTF-8");
            rdata.write(b.length);
            rdata.write(b);
        }
        return buildRecord(name, TYPE_TXT, CLASS_FLUSH, ttl, rdata.toByteArray());
    }

    private static byte[] buildARecord(String name, byte[] ip4, int ttl) throws IOException {
        return buildRecord(name, TYPE_A, CLASS_FLUSH, ttl, ip4);
    }

    private static byte[] buildRecord(String name, int type, int cls, int ttl, byte[] rdata) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeDnsName(out, name);
        writeU16(out, type);
        writeU16(out, cls);
        writeU32(out, ttl);
        writeU16(out, rdata.length);
        out.write(rdata);
        return out.toByteArray();
    }

    private static void writeDnsName(ByteArrayOutputStream out, String name) throws IOException {
        String[] labels = name.split("\\.");
        for (String label : labels) {
            if (label.isEmpty()) {
                continue;
            }
            byte[] b = label.getBytes("UTF-8");
            out.write(b.length);
            out.write(b);
        }
        out.write(0);
    }

    private static int readDnsName(byte[] data, int len, int offset, StringBuilder out) {
        int cur = offset;
        int next = -1;
        int jumps = 0;
        while (cur < len && jumps < 16) {
            int l = data[cur] & 0xFF;
            if (l == 0) {
                cur++;
                break;
            }
            if ((l & 0xC0) == 0xC0) {
                if (cur + 1 >= len) {
                    return len;
                }
                int ptr = ((l & 0x3F) << 8) | (data[cur + 1] & 0xFF);
                if (next < 0) {
                    next = cur + 2;
                }
                cur = ptr;
                jumps++;
                continue;
            }
            cur++;
            if (cur + l > len) {
                return len;
            }
            if (out.length() > 0) {
                out.append('.');
            }
            for (int i = 0; i < l; i++) {
                out.append((char) (data[cur + i] & 0xFF));
            }
            cur += l;
        }
        return next >= 0 ? next : cur;
    }

    private static int u16(byte[] b, int off) {
        return ((b[off] & 0xFF) << 8) | (b[off + 1] & 0xFF);
    }

    private static void writeU16(ByteArrayOutputStream out, int v) {
        out.write((v >> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    private static void writeU32(ByteArrayOutputStream out, int v) {
        out.write((v >> 24) & 0xFF);
        out.write((v >> 16) & 0xFF);
        out.write((v >> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    private static NetworkInterface findInterfaceForIp(byte[] ip4) {
        try {
            InetAddress target = Inet4Address.getByAddress(ip4);
            return NetworkInterface.getByInetAddress(target);
        } catch (IOException e) {
            return null;
        }
    }

    static String toHexUpper(byte[] bytes) {
        char[] hex = "0123456789ABCDEF".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = hex[v >>> 4];
            out[i * 2 + 1] = hex[v & 0x0F];
        }
        return new String(out);
    }

    private void log(String msg) {
        if (logger != null) {
            logger.log(msg);
        }
    }
}

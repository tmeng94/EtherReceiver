package com.tmeng94.etherreceiver;

import android.app.Service;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;

/**
 * Foreground service hosting the mDNS responder and RTSP/RAOP audio receiver.
 */
public class AirPlayService extends Service {
    static final String TAG = "EtherReceiver";
    static final String PREFS = "ether_receiver_prefs";
    static final String KEY_NAME = "device_name";
    static final String KEY_BUFFER_MS = "buffer_ms";
    static final String DEFAULT_NAME = "EtherReceiver";
    static final int RTSP_PORT = 5000;

    static final String ACTION_START = "com.tmeng94.etherreceiver.START";
    static final String ACTION_STOP = "com.tmeng94.etherreceiver.STOP";
    static final String ACTION_SET_BUFFER = "com.tmeng94.etherreceiver.SET_BUFFER";
    static final String ACTION_REFRESH_LANG = "com.tmeng94.etherreceiver.REFRESH_LANG";
    static final String ACTION_RELOAD_KEY = "com.tmeng94.etherreceiver.RELOAD_KEY";
    static final String ACTION_STATUS = "com.tmeng94.etherreceiver.STATUS";

    static final int STATE_STOPPED = 0;
    static final int STATE_LISTENING = 1;
    static final int STATE_CONNECTED = 2;
    static final int STATE_PLAYING = 3;
    static final int STATE_ERROR = 4;

    private static final int NOTIF_ID = 1001;
    private static final int MAX_LOGS = 80;

    // Shared in-process state for MainActivity
    static volatile boolean isRunning;
    static volatile String statusIp = "-";
    static volatile String statusDeviceName = DEFAULT_NAME;
    static volatile int statusStateCode = STATE_STOPPED;
    static volatile String statusErrorMsg = "";
    static volatile String statusClient = "Idle";
    static volatile String statusCodec = "-";
    static volatile int statusBufferMs = BufferConfig.DEFAULT_BUFFER_MS;
    static volatile float statusVolumeDb = 0.0f;
    static volatile long statusRxPackets;
    static volatile long statusPlayedPackets;
    static volatile long statusLostPackets;
    private static final List<String> LOG_LINES = new ArrayList<String>();

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private WifiManager.MulticastLock multicastLock;

    private MdnsResponder mdns;
    private RtspServer rtsp;
    private byte[] currentIp4;
    private byte[] currentMac6;

    static String getLogsText() {
        synchronized (LOG_LINES) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < LOG_LINES.size(); i++) {
                if (i > 0) {
                    sb.append('\n');
                }
                sb.append(LOG_LINES.get(i));
            }
            return sb.toString();
        }
    }

    static void appendLog(String msg) {
        Log.i(TAG, msg);
        synchronized (LOG_LINES) {
            if (LOG_LINES.size() >= MAX_LOGS) {
                LOG_LINES.remove(0);
            }
            LOG_LINES.add(msg);
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    static String resolveDefaultDeviceName(Context context) {
        ContentResolver cr = context != null ? context.getContentResolver() : null;
        String name;
        if (cr != null && Build.VERSION.SDK_INT >= 17) {
            name = cleanName(Api17.getGlobalDeviceName(cr));
            if (name != null) {
                return name;
            }
        }
        if (cr != null) {
            try {
                name = cleanName(Settings.Secure.getString(cr, "bluetooth_name"));
                if (name != null) {
                    return name;
                }
            } catch (Throwable ignored) {
            }
            try {
                name = cleanName(Settings.System.getString(cr, "device_name"));
                if (name != null) {
                    return name;
                }
            } catch (Throwable ignored) {
            }
        }
        name = cleanName(Build.MODEL);
        if (name != null) {
            return name;
        }
        return DEFAULT_NAME;
    }

    private static String cleanName(String s) {
        if (s == null) {
            return null;
        }
        String trimmed = s.trim();
        if (trimmed.isEmpty() || "unknown".equalsIgnoreCase(trimmed)) {
            return null;
        }
        return trimmed;
    }

    private static final class Api17 {
        static String getGlobalDeviceName(ContentResolver cr) {
            try {
                return Settings.Global.getString(cr, "device_name");
            } catch (Throwable ignored) {
                return null;
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            stopReceiver();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_SET_BUFFER.equals(action)) {
            int ms = intent.getIntExtra(KEY_BUFFER_MS, BufferConfig.DEFAULT_BUFFER_MS);
            applyBufferMs(ms);
            return isRunning ? START_STICKY : START_NOT_STICKY;
        }
        if (ACTION_REFRESH_LANG.equals(action)) {
            if (isRunning) {
                updateActiveNotification();
            }
            return isRunning ? START_STICKY : START_NOT_STICKY;
        }
        if (ACTION_RELOAD_KEY.equals(action)) {
            AirPlayCrypto.loadFromStorage(this);
            if (isRunning) {
                restartMdns();
            }
            broadcastStatus();
            return isRunning ? START_STICKY : START_NOT_STICKY;
        }
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        statusBufferMs = BufferConfig.clampMs(prefs.getInt(KEY_BUFFER_MS, BufferConfig.DEFAULT_BUFFER_MS));
        String name = intent != null ? intent.getStringExtra(KEY_NAME) : null;
        if (name == null || name.trim().isEmpty()) {
            name = prefs.getString(KEY_NAME, null);
        }
        if (name == null || name.trim().isEmpty()) {
            name = resolveDefaultDeviceName(this);
        } else {
            name = name.trim();
        }
        startReceiver(name);
        return START_STICKY;
    }

    private void applyBufferMs(int ms) {
        BufferConfig config = BufferConfig.fromMs(ms);
        statusBufferMs = config.bufferMs;
        getSharedPreferences(PREFS, MODE_PRIVATE)
                .edit()
                .putInt(KEY_BUFFER_MS, config.bufferMs)
                .commit();
        if (rtsp != null) {
            rtsp.setBufferConfig(config);
        }
        appendLog("Buffer set to " + config.label);
        broadcastStatus();
    }

    @Override
    public void onDestroy() {
        stopReceiver();
        super.onDestroy();
    }

    private void updateActiveNotification() {
        Context loc = LocaleHelper.wrapContext(this);
        String title = loc.getString(R.string.app_name);
        String text;
        if (statusStateCode == STATE_PLAYING) {
            text = loc.getString(R.string.notif_playing, statusClient, statusCodec);
        } else {
            text = loc.getString(R.string.notif_listening, statusDeviceName, statusIp, RTSP_PORT);
        }
        NotificationHelper.updateNotification(this, NOTIF_ID, title, text);
    }

    private void restartMdns() {
        if (mdns != null) {
            mdns.stop();
            mdns = null;
        }
        if (currentIp4 == null || currentMac6 == null) {
            return;
        }
        try {
            mdns = new MdnsResponder(statusDeviceName, currentMac6, currentIp4, RTSP_PORT,
                    AirPlayCrypto.hasKey(), new MdnsResponder.Logger() {
                        @Override
                        public void log(String message) {
                            appendLog(message);
                            broadcastStatus();
                        }
                    });
            mdns.start();
        } catch (IOException e) {
            appendLog("Failed to restart mDNS: " + e.getMessage());
        }
    }

    private void startReceiver(String deviceName) {
        if (isRunning) {
            broadcastStatus();
            return;
        }
        AirPlayCrypto.loadFromStorage(this);
        statusDeviceName = deviceName;
        Context loc = LocaleHelper.wrapContext(this);
        NotificationHelper.startForegroundCompat(
                this, NOTIF_ID,
                loc.getString(R.string.app_name),
                loc.getString(R.string.notif_starting, deviceName));

        acquireLocks();

        byte[] ip4 = findLocalIpv4();
        byte[] mac6 = findMacAddress(deviceName);
        if (ip4 == null) {
            ip4 = new byte[] { 127, 0, 0, 1 };
            appendLog("Warning: no Wi-Fi IPv4 found, using 127.0.0.1");
        }
        final String ipStr = (ip4[0] & 0xFF) + "." + (ip4[1] & 0xFF) + "."
                + (ip4[2] & 0xFF) + "." + (ip4[3] & 0xFF);
        currentIp4 = ip4;
        currentMac6 = mac6;
        statusIp = ipStr;
        statusRxPackets = 0;
        statusPlayedPackets = 0;
        statusLostPackets = 0;
        statusClient = "Idle";
        statusCodec = "-";
        statusVolumeDb = 0.0f;
        statusErrorMsg = "";

        appendLog("Starting AirPlay receiver '" + deviceName + "' at " + ipStr + ":" + RTSP_PORT
                + " MAC=" + MdnsResponder.toHexUpper(mac6));

        try {
            BufferConfig config = BufferConfig.fromMs(statusBufferMs);
            rtsp = new RtspServer(RTSP_PORT, ip4, mac6, config, new RtspServer.Listener() {
                @Override
                public void onLog(String message) {
                    appendLog(message);
                    broadcastStatus();
                }

                @Override
                public void onClientChanged(String client, String codec, boolean playing) {
                    statusClient = client;
                    statusCodec = codec;
                    statusStateCode = playing ? STATE_PLAYING
                            : (client.equals("Idle") ? STATE_LISTENING : STATE_CONNECTED);
                    updateActiveNotification();
                    broadcastStatus();
                }

                @Override
                public void onVolumeChanged(float db) {
                    statusVolumeDb = db;
                    broadcastStatus();
                }

                @Override
                public void onStats(long rx, long played, long lost) {
                    statusRxPackets = rx;
                    statusPlayedPackets = played;
                    statusLostPackets = lost;
                    broadcastStatus();
                }
            });
            rtsp.start();

            mdns = new MdnsResponder(deviceName, mac6, ip4, RTSP_PORT,
                    AirPlayCrypto.hasKey(), new MdnsResponder.Logger() {
                @Override
                public void log(String message) {
                    appendLog(message);
                    broadcastStatus();
                }
            });
            mdns.start();

            isRunning = true;
            statusStateCode = STATE_LISTENING;
            updateActiveNotification();
        } catch (IOException e) {
            appendLog("Failed to start: " + e.getMessage());
            statusErrorMsg = e.getMessage() != null ? e.getMessage() : "";
            statusStateCode = STATE_ERROR;
            stopReceiver();
        }
        broadcastStatus();
    }

    private void stopReceiver() {
        isRunning = false;
        if (mdns != null) {
            mdns.stop();
            mdns = null;
        }
        if (rtsp != null) {
            rtsp.stop();
            rtsp = null;
        }
        releaseLocks();
        if (statusStateCode != STATE_ERROR) {
            statusStateCode = STATE_STOPPED;
        }
        statusClient = "Idle";
        statusCodec = "-";
        broadcastStatus();
    }

    private void broadcastStatus() {
        Intent i = new Intent(ACTION_STATUS);
        i.setPackage(getPackageName());
        sendBroadcast(i);
    }

    @SuppressWarnings("deprecation")
    private void acquireLocks() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null && wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "EtherReceiver:WakeLock");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire();
            }
        } catch (Exception e) {
            appendLog("WakeLock error: " + e.getMessage());
        }
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                if (wifiLock == null) {
                    wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "EtherReceiver:WifiLock");
                    wifiLock.setReferenceCounted(false);
                    wifiLock.acquire();
                }
                if (multicastLock == null) {
                    multicastLock = wm.createMulticastLock("EtherReceiver:MulticastLock");
                    multicastLock.setReferenceCounted(false);
                    multicastLock.acquire();
                }
            }
        } catch (Exception e) {
            appendLog("Wifi/Multicast lock error: " + e.getMessage());
        }
    }

    private void releaseLocks() {
        if (multicastLock != null) {
            try {
                if (multicastLock.isHeld()) {
                    multicastLock.release();
                }
            } catch (Exception ignored) {
            }
            multicastLock = null;
        }
        if (wifiLock != null) {
            try {
                if (wifiLock.isHeld()) {
                    wifiLock.release();
                }
            } catch (Exception ignored) {
            }
            wifiLock = null;
        }
        if (wakeLock != null) {
            try {
                if (wakeLock.isHeld()) {
                    wakeLock.release();
                }
            } catch (Exception ignored) {
            }
            wakeLock = null;
        }
    }

    @SuppressWarnings("deprecation")
    private byte[] findLocalIpv4() {
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                WifiInfo info = wm.getConnectionInfo();
                if (info != null) {
                    int ip = info.getIpAddress();
                    if (ip != 0) {
                        return new byte[] {
                            (byte) (ip & 0xFF),
                            (byte) ((ip >> 8) & 0xFF),
                            (byte) ((ip >> 16) & 0xFF),
                            (byte) ((ip >> 24) & 0xFF)
                        };
                    }
                }
            }
        } catch (Exception ignored) {
        }
        try {
            Enumeration<NetworkInterface> nifs = NetworkInterface.getNetworkInterfaces();
            if (nifs != null) {
                for (NetworkInterface nif : Collections.list(nifs)) {
                    if (nif.isLoopback() || !nif.isUp()) {
                        continue;
                    }
                    for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                        if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                            return addr.getAddress();
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private byte[] findMacAddress(String fallbackSeed) {
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                WifiInfo info = wm.getConnectionInfo();
                if (info != null) {
                    byte[] m = parseMac(info.getMacAddress());
                    if (m != null) {
                        return m;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        try {
            Enumeration<NetworkInterface> nifs = NetworkInterface.getNetworkInterfaces();
            if (nifs != null) {
                for (NetworkInterface nif : Collections.list(nifs)) {
                    String name = nif.getName();
                    if (name != null && name.startsWith("wlan")) {
                        byte[] hw = nif.getHardwareAddress();
                        if (hw != null && hw.length == 6 && !isZeroMac(hw)) {
                            return hw;
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        // Deterministic fallback MAC for Android 11+ where hardware address is restricted
        try {
            byte[] h = MessageDigest.getInstance("SHA-1").digest(fallbackSeed.getBytes("UTF-8"));
            byte[] mac = new byte[6];
            System.arraycopy(h, 0, mac, 0, 6);
            mac[0] = (byte) ((mac[0] | 0x02) & 0xFE);
            return mac;
        } catch (Exception e) {
            return new byte[] { 0x02, 0x11, 0x22, 0x33, 0x44, 0x55 };
        }
    }

    private static byte[] parseMac(String s) {
        if (s == null || s.equals("02:00:00:00:00:00")) {
            return null;
        }
        String[] parts = s.split(":");
        if (parts.length != 6) {
            return null;
        }
        byte[] out = new byte[6];
        for (int i = 0; i < 6; i++) {
            try {
                out[i] = (byte) Integer.parseInt(parts[i], 16);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return isZeroMac(out) ? null : out;
    }

    private static boolean isZeroMac(byte[] mac) {
        for (byte b : mac) {
            if (b != 0) {
                return false;
            }
        }
        return true;
    }
}

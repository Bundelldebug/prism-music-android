package com.oneuibook.prism;

import android.content.Context;
import android.net.wifi.WifiManager;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.util.Enumeration;

/** Opens the ways other devices reach Override: a TCP port, the discovery broadcast and Bluetooth. */
final class OverrideListener {
    private OverrideListener() {}

    static void start(Context c) {
        holdMulticastLock(c);

        if (startTcpLoop()) return;

        startUdpLoop();

        OverrideService.scheduler = OverrideService.SCHED;
        OverrideService.registerScreenOnReceiver(c);
        OverrideService.scheduleNextTick(400L);
        try {
            String firstTag;
            synchronized (OverrideService.LOCK) { firstTag = OverrideService.primaryBleTagLocked(); }
            BleOverride.registerPassiveWake(c);
            BleOverride.startServerAndAdvertise(c, firstTag, OverrideService.deviceId, OverrideService.activePlaying, OverrideService.detectFormFactor(c));
            OverrideService.scanBleForPeers(c);
        } catch (Throwable ignored) {}
    }

    private static void holdMulticastLock(Context c) {
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null && OverrideService.multicastLock == null) {
                OverrideService.multicastLock = wm.createMulticastLock("prism-override");
                OverrideService.multicastLock.setReferenceCounted(false);
                OverrideService.multicastLock.acquire();
            }
        } catch (Throwable ignored) {}
    }

    private static boolean startTcpLoop() {
        try {
            try {
                OverrideService.tcpServer = new ServerSocket(OverrideService.DEFAULT_TCP_PORT);
            } catch (Throwable busy) {
                OverrideService.tcpServer = new ServerSocket(0);
            }
            OverrideService.tcpPort = OverrideService.tcpServer.getLocalPort();
            OverrideService.diag("listening tcp " + OverrideService.tcpPort + (OverrideService.tcpPort != OverrideService.DEFAULT_TCP_PORT ? " (" + OverrideService.DEFAULT_TCP_PORT + " busy!)" : ""));
            Thread t = new Thread(OverrideService::tcpAcceptLoop, "prism-override-tcp");
            t.setDaemon(true);
            t.start();
        } catch (Throwable t) {
            OverrideService.diag("tcp listen failed: " + OverrideService.errText(t));
            OverrideService.stop();
            return true;
        }
        return false;
    }

    private static void startUdpLoop() {
        try {
            OverrideService.udpSocket = new MulticastSocket(null);
            OverrideService.udpSocket.setReuseAddress(true);
            OverrideService.udpSocket.bind(new InetSocketAddress(OverrideService.DISCOVERY_PORT));
            InetAddress group = InetAddress.getByName(OverrideService.MULTICAST_ADDR);
            try { OverrideService.udpSocket.joinGroup(group); } catch (Throwable ignored) {}
            try {
                Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
                while (nis != null && nis.hasMoreElements()) {
                    NetworkInterface ni = nis.nextElement();
                    if (!ni.isUp() || ni.isLoopback() || !ni.supportsMulticast()) continue;
                    try { OverrideService.udpSocket.joinGroup(new InetSocketAddress(group, OverrideService.DISCOVERY_PORT), ni); } catch (Throwable ignored) {}
                }
            } catch (Throwable ignored) {}
            Thread u = new Thread(OverrideService::udpListenLoop, "prism-override-udp");
            u.setDaemon(true);
            u.start();
        } catch (Throwable ignored) {}
    }
}

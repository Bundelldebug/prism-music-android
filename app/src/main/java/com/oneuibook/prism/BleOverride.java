package com.oneuibook.prism;

import android.app.PendingIntent;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.ParcelUuid;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Wi-Fi-independent Bluetooth Low Energy (BLE) wake + encrypted GATT transport for Override.
 * Shares wire constants 1:1 with Windows PC (BleOverride.cs) and Wear OS (WearBleOverride.java).
 */
final class BleOverride {
    private BleOverride() {}

    static final int MANUFACTURER_ID = 0x7052; // "Pr"
    static final byte PROTO_VER = 0x02;
    static final int MFG_LEN = 14;
    static final UUID SERVICE_UUID = UUID.fromString("70726973-6d00-4f76-8001-000000000001");
    static final UUID CHAR_WRITE_UUID = UUID.fromString("70726973-6d00-4f76-8001-000000000002");
    static final UUID CHAR_NOTIFY_UUID = UUID.fromString("70726973-6d00-4f76-8001-000000000003");
    static final UUID CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    static final String ACTION_BLE_WAKE = "com.oneuibook.prism.ACTION_BLE_WAKE";

    static final class MfgInfo {
        String tagHex;
        String devHashHex;
        boolean playing;
        boolean wakeReq;
        boolean gattReady;
        String formFactor;
    }

    interface BlePeerCb {
        void onFound(String bleAddress, MfgInfo info);
    }

    static byte[] encodeMfgPayload(String tagHex, String deviceId, boolean playing, boolean wakeReq, boolean gattReady, String formFactor) {
        byte[] out = new byte[MFG_LEN];
        if (tagHex != null && tagHex.length() >= 16) {
            for (int i = 0; i < 8; i++) {
                try {
                    out[i] = (byte) Integer.parseInt(tagHex.substring(i * 2, i * 2 + 2), 16);
                } catch (Throwable ignored) {}
            }
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] dh = md.digest((deviceId == null ? "" : deviceId).getBytes(StandardCharsets.UTF_8));
            System.arraycopy(dh, 0, out, 8, 4);
        } catch (Throwable ignored) {}
        int ffCode = 0;
        String ff = formFactor == null ? "" : formFactor.toLowerCase(Locale.US);
        if ("foldable".equals(ff)) ffCode = 1;
        else if ("tablet".equals(ff)) ffCode = 2;
        else if ("pc".equals(ff) || "googlebook".equals(ff) || "desktop".equals(ff)) ffCode = 3;
        else if ("watch".equals(ff) || "wearos".equals(ff)) ffCode = 4;
        int flags = (playing ? 1 : 0) | (wakeReq ? 2 : 0) | (gattReady ? 4 : 0) | ((ffCode & 0x7) << 3);
        out[12] = (byte) flags;
        out[13] = PROTO_VER;
        return out;
    }

    static MfgInfo decodeMfgPayload(byte[] data) {
        if (data == null || data.length < MFG_LEN || data[13] != PROTO_VER) return null;
        MfgInfo info = new MfgInfo();
        StringBuilder th = new StringBuilder(16);
        for (int i = 0; i < 8; i++) th.append(String.format(Locale.US, "%02x", data[i] & 0xff));
        info.tagHex = th.toString();
        StringBuilder dh = new StringBuilder(8);
        for (int i = 8; i < 12; i++) dh.append(String.format(Locale.US, "%02x", data[i] & 0xff));
        info.devHashHex = dh.toString();
        int flags = data[12] & 0xff;
        info.playing = (flags & 1) != 0;
        info.wakeReq = (flags & 2) != 0;
        info.gattReady = (flags & 4) != 0;
        int ffCode = (flags >> 3) & 0x7;
        info.formFactor = ffCode == 1 ? "foldable" : (ffCode == 2 ? "tablet" : (ffCode == 3 ? "pc" : (ffCode == 4 ? "watch" : "phone")));
        return info;
    }

    static List<byte[]> splitChunks(byte[] data, int maxPayloadBytes) {
        if (data == null) return Collections.emptyList();
        int chunkMax = Math.max(14, Math.min(240, maxPayloadBytes));
        int total = data.length;
        int count = Math.max(1, (total + chunkMax - 1) / chunkMax);
        List<byte[]> out = new ArrayList<>(count);
        for (int seq = 0; seq < count; seq++) {
            int off = seq * chunkMax;
            int len = Math.min(chunkMax, total - off);
            byte[] pkt = new byte[6 + len];
            pkt[0] = 0x50; // 'P'
            pkt[1] = 0x52; // 'R'
            pkt[2] = (byte) (seq & 0xff);
            pkt[3] = (byte) ((seq >> 8) & 0xff);
            pkt[4] = (byte) (total & 0xff);
            pkt[5] = (byte) ((total >> 8) & 0xff);
            if (len > 0) System.arraycopy(data, off, pkt, 6, len);
            out.add(pkt);
        }
        return out;
    }

    static final class ChunkAssembler {
        private byte[] buf;
        private int totalLen = -1;
        private int received = 0;
        private int expectedSeq = 0;

        synchronized String feed(byte[] pkt) {
            if (pkt == null || pkt.length < 6 || pkt[0] != 0x50 || pkt[1] != 0x52) {
                reset();
                return null;
            }
            int seq = (pkt[2] & 0xff) | ((pkt[3] & 0xff) << 8);
            int total = (pkt[4] & 0xff) | ((pkt[5] & 0xff) << 8);
            if (total <= 0 || total > 262_144) { reset(); return null; }
            if (seq == 0) {
                buf = new byte[total];
                totalLen = total;
                received = 0;
                expectedSeq = 0;
            }
            if (buf == null || seq != expectedSeq || total != totalLen) { reset(); return null; }
            int payLen = pkt.length - 6;
            if (received + payLen > totalLen) { reset(); return null; }
            System.arraycopy(pkt, 6, buf, received, payLen);
            received += payLen;
            expectedSeq++;
            if (received == totalLen) {
                String res = new String(buf, StandardCharsets.UTF_8);
                reset();
                return res;
            }
            return null;
        }

        synchronized void reset() {
            buf = null;
            totalLen = -1;
            received = 0;
            expectedSeq = 0;
        }
    }

    private static BluetoothGattServer gattServer;
    private static final Map<String, Integer> MTUS = new ConcurrentHashMap<>();
    private static final Map<String, java.util.Queue<byte[]>> OUTBOX = new ConcurrentHashMap<>();

    @SuppressWarnings("deprecation")
    private static void sendNextNotify(BluetoothDevice device) {
        java.util.Queue<byte[]> q = OUTBOX.get(device.getAddress());
        BluetoothGattServer gs = gattServer;
        if (q == null || gs == null) return;
        byte[] next = q.poll();
        if (next == null) { OUTBOX.remove(device.getAddress()); return; }
        try {
            BluetoothGattService svc = gs.getService(SERVICE_UUID);
            BluetoothGattCharacteristic nch = svc == null ? null : svc.getCharacteristic(CHAR_NOTIFY_UUID);
            if (nch == null) return;
            if (Build.VERSION.SDK_INT >= 33) {
                gs.notifyCharacteristicChanged(device, nch, false, next);
            } else {
                nch.setValue(next);
                gs.notifyCharacteristicChanged(device, nch, false);
            }
        } catch (Throwable ignored) {}
    }
    private static BluetoothLeAdvertiser advertiser;
    private static AdvertiseCallback activeAdvCb;
    private static final Map<String, ChunkAssembler> ASSEMBLERS = new ConcurrentHashMap<>();
    private static boolean passiveScanRegistered;

    static boolean hasScanPerm(Context c) {
        if (c == null) return false;
        if (Build.VERSION.SDK_INT >= 31) {
            return c.checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    static boolean hasAdvPerm(Context c) {
        if (c == null) return false;
        if (Build.VERSION.SDK_INT >= 31) {
            return c.checkSelfPermission(android.Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    static boolean hasConnPerm(Context c) {
        if (c == null) return false;
        if (Build.VERSION.SDK_INT >= 31) {
            return c.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    private static BluetoothAdapter adapter(Context c) {
        try {
            BluetoothManager bm = (BluetoothManager) c.getApplicationContext().getSystemService(Context.BLUETOOTH_SERVICE);
            return bm == null ? null : bm.getAdapter();
        } catch (Throwable ignored) { return null; }
    }

    /** Registers a zero-notification OS hardware BLE filter that wakes PrismWakeReceiver even if app is killed. */
    static synchronized void registerPassiveWake(Context c) {
        if (c == null || "robolectric".equals(Build.FINGERPRINT)) return;
        if (!OverrideService.enabled(c) || !hasScanPerm(c)) return;
        BluetoothAdapter ad = adapter(c);
        if (ad == null || !ad.isEnabled()) return;
        BluetoothLeScanner sc = ad.getBluetoothLeScanner();
        if (sc == null || passiveScanRegistered) return;
        try {
            // B1A5: match ONLY wake requests (flag bit 2) of our protocol version, in the Bluetooth chip. Matching every
            // Prism advertisement woke the phone once a second whenever another Prism was nearby.
            byte[] fData = new byte[MFG_LEN], fMask = new byte[MFG_LEN];
            fData[12] = 0x02; fMask[12] = 0x02;
            fData[13] = PROTO_VER; fMask[13] = (byte) 0xff;
            List<ScanFilter> filters = Collections.singletonList(
                    new ScanFilter.Builder().setManufacturerData(MANUFACTURER_ID, fData, fMask).build()
            );
            ScanSettings settings = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
                    .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                    .build();
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            PendingIntent pi = PendingIntent.getBroadcast(c.getApplicationContext(), 7052,
                    new Intent(c.getApplicationContext(), PrismWakeReceiver.class).setAction(ACTION_BLE_WAKE), flags);
            try { sc.stopScan(pi); } catch (Throwable ignored) {} // replace a filter registered by an older version
            sc.startScan(filters, settings, pi);
            passiveScanRegistered = true;
        } catch (Throwable ignored) {}
    }

    static synchronized void unregisterPassiveWake(Context c) {
        if (c == null || "robolectric".equals(Build.FINGERPRINT) || !passiveScanRegistered) return;
        try {
            BluetoothAdapter ad = adapter(c);
            BluetoothLeScanner sc = ad == null ? null : ad.getBluetoothLeScanner();
            if (sc != null && hasScanPerm(c)) {
                int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                PendingIntent pi = PendingIntent.getBroadcast(c.getApplicationContext(), 7052,
                        new Intent(c.getApplicationContext(), PrismWakeReceiver.class).setAction(ACTION_BLE_WAKE), flags);
                sc.stopScan(pi);
            }
        } catch (Throwable ignored) {}
        passiveScanRegistered = false;
    }

    static synchronized void startServerAndAdvertise(Context c, String primaryTagHex, String deviceId, boolean playing, String formFactor) {
        if (c == null || "robolectric".equals(Build.FINGERPRINT)) return;
        final Context app = c.getApplicationContext();
        if (gattServer == null && hasConnPerm(app)) {
            try {
                BluetoothManager bm = (BluetoothManager) app.getSystemService(Context.BLUETOOTH_SERVICE);
                if (bm != null) {
                    gattServer = bm.openGattServer(app, new BluetoothGattServerCallback() {
                        @Override public void onConnectionStateChange(BluetoothDevice device, int status, int newState) {
                            if (device != null && newState == BluetoothProfile.STATE_DISCONNECTED) {
                                ASSEMBLERS.remove(device.getAddress());
                                MTUS.remove(device.getAddress());
                                OUTBOX.remove(device.getAddress());
                            }
                        }

                        @Override public void onMtuChanged(BluetoothDevice device, int mtu) {
                            if (device != null) MTUS.put(device.getAddress(), mtu);
                        }

                        @Override public void onNotificationSent(BluetoothDevice device, int status) {
                            if (device != null) sendNextNotify(device);
                        }

                        @Override public void onCharacteristicWriteRequest(BluetoothDevice device, int requestId,
                                BluetoothGattCharacteristic ch, boolean preparedWrite, boolean responseNeeded, int offset, byte[] value) {
                            if (device == null || ch == null || !CHAR_WRITE_UUID.equals(ch.getUuid())) {
                                if (responseNeeded && gattServer != null) gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, 0, null);
                                return;
                            }
                            if (responseNeeded && gattServer != null) {
                                gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null);
                            }
                            ChunkAssembler asm = ASSEMBLERS.computeIfAbsent(device.getAddress(), k -> new ChunkAssembler());
                            String completed = asm.feed(value);
                            if (completed != null) {
                                String respEnv = OverrideService.handleExternalEnvelope(completed, device.getAddress());
                                if (respEnv != null && gattServer != null) {
                                    Integer mtu = MTUS.get(device.getAddress());
                                    int room = (mtu == null ? 23 : mtu) - 3 - 6;
                                    // one notification at a time: the next goes out from onNotificationSent
                                    OUTBOX.put(device.getAddress(), new java.util.concurrent.ConcurrentLinkedQueue<>(
                                            splitChunks(respEnv.getBytes(StandardCharsets.UTF_8), room)));
                                    sendNextNotify(device);
                                }
                            }
                        }

                        @Override public void onDescriptorWriteRequest(BluetoothDevice device, int requestId,
                                BluetoothGattDescriptor descriptor, boolean preparedWrite, boolean responseNeeded, int offset, byte[] value) {
                            if (responseNeeded && gattServer != null) {
                                gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null);
                            }
                        }
                    });
                    if (gattServer != null) {
                        BluetoothGattService svc = new BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY);
                        BluetoothGattCharacteristic wr = new BluetoothGattCharacteristic(CHAR_WRITE_UUID,
                                BluetoothGattCharacteristic.PROPERTY_WRITE | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                                BluetoothGattCharacteristic.PERMISSION_WRITE);
                        BluetoothGattCharacteristic nt = new BluetoothGattCharacteristic(CHAR_NOTIFY_UUID,
                                BluetoothGattCharacteristic.PROPERTY_NOTIFY | BluetoothGattCharacteristic.PROPERTY_READ,
                                BluetoothGattCharacteristic.PERMISSION_READ);
                        nt.addDescriptor(new BluetoothGattDescriptor(CCCD_UUID,
                                BluetoothGattDescriptor.PERMISSION_READ | BluetoothGattDescriptor.PERMISSION_WRITE));
                        svc.addCharacteristic(wr);
                        svc.addCharacteristic(nt);
                        gattServer.addService(svc);
                    }
                }
            } catch (Throwable ignored) {}
        }

        advertiseOnce(app, primaryTagHex, deviceId, playing, false, formFactor);
    }

    // last "always on" advertisement, restored after a short wake burst replaces it
    private static String advTag, advDev, advFf;
    private static boolean advPlaying;

    static synchronized void advertiseOnce(Context c, String tagHex, String deviceId, boolean playing, boolean wakeReq, String formFactor) {
        if (c == null || "robolectric".equals(Build.FINGERPRINT) || !hasAdvPerm(c) || tagHex == null || tagHex.isEmpty()) return;
        if (!wakeReq) { advTag = tagHex; advDev = deviceId; advPlaying = playing; advFf = formFactor; }
        else if (advTag != null) {
            final Context app = c.getApplicationContext();
            Spotify.MAIN.postDelayed(() -> {
                String t, d, f; boolean pl;
                synchronized (BleOverride.class) { t = advTag; d = advDev; f = advFf; pl = advPlaying; }
                if (t != null) advertiseOnce(app, t, d, pl, false, f);
            }, 3200L);
        }
        BluetoothAdapter ad = adapter(c);
        if (ad == null || !ad.isEnabled()) return;
        BluetoothLeAdvertiser adv = ad.getBluetoothLeAdvertiser();
        if (adv == null) return;
        try {
            if (activeAdvCb != null) adv.stopAdvertising(activeAdvCb);
        } catch (Throwable ignored) {}
        try {
            byte[] mfg = encodeMfgPayload(tagHex, deviceId, playing, wakeReq, gattServer != null, formFactor);
            AdvertiseSettings settings = new AdvertiseSettings.Builder()
                    .setAdvertiseMode(wakeReq ? AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY : AdvertiseSettings.ADVERTISE_MODE_LOW_POWER)
                    .setTxPowerLevel(wakeReq ? AdvertiseSettings.ADVERTISE_TX_POWER_HIGH : AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                    .setConnectable(true)
                    // B1A5: stay visible while Override is on (it used to stop after 12 s, so nearby phones on
                    // another network never saw us). LOW_POWER advertising is about one packet a second.
                    .setTimeout(wakeReq ? 2800 : 0)
                    .build();
            AdvertiseData data = new AdvertiseData.Builder()
                    .setIncludeDeviceName(false)
                    .addManufacturerData(MANUFACTURER_ID, mfg)
                    .build();
            AdvertiseData scanResp = new AdvertiseData.Builder()
                    .addServiceUuid(new ParcelUuid(SERVICE_UUID))
                    .build();
            activeAdvCb = new AdvertiseCallback() {};
            advertiser = adv;
            adv.startAdvertising(settings, data, scanResp, activeAdvCb);
        } catch (Throwable ignored) {}
    }

    /**
     * Idle (screen off, nothing playing): stop the always-on advertisement. A device that wants us sends a wake burst,
     * the chip-level filter above wakes us, and we advertise again. Not idle: make sure we are advertising.
     */
    static synchronized void setIdle(Context c, boolean idle) {
        if (c == null || "robolectric".equals(Build.FINGERPRINT)) return;
        if (idle) {
            if (activeAdvCb == null) return;
            try { if (advertiser != null && hasAdvPerm(c)) advertiser.stopAdvertising(activeAdvCb); } catch (Throwable ignored) {}
            activeAdvCb = null;
        } else if (activeAdvCb == null && advTag != null) {
            advertiseOnce(c, advTag, advDev, advPlaying, false, advFf);
        }
    }

    static synchronized boolean advertising() { return activeAdvCb != null; }

    static void emitWakeBurst(Context c, String tagHex, String deviceId, String formFactor) {
        advertiseOnce(c, tagHex, deviceId, false, true, formFactor);
    }

    static void scanNearby(Context c, Set<String> allowedTags, BlePeerCb cb) {
        if (c == null || "robolectric".equals(Build.FINGERPRINT) || !hasScanPerm(c) || allowedTags == null || allowedTags.isEmpty()) return;
        BluetoothAdapter ad = adapter(c);
        BluetoothLeScanner sc = (ad != null && ad.isEnabled()) ? ad.getBluetoothLeScanner() : null;
        if (sc == null) return;
        try {
            ScanFilter filter = new ScanFilter.Builder().setManufacturerData(MANUFACTURER_ID, new byte[0], new byte[0]).build();
            ScanSettings settings = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build();
            ScanCallback callback = new ScanCallback() {
                @Override public void onScanResult(int callbackType, ScanResult result) {
                    if (result == null || result.getDevice() == null) return;
                    ScanRecord rec = result.getScanRecord();
                    byte[] raw = rec == null ? null : rec.getManufacturerSpecificData(MANUFACTURER_ID);
                    MfgInfo info = decodeMfgPayload(raw);
                    if (info != null && allowedTags.contains(info.tagHex) && cb != null) {
                        cb.onFound(result.getDevice().getAddress(), info);
                    }
                }
            };
            sc.startScan(Collections.singletonList(filter), settings, callback);
            Spotify.MAIN.postDelayed(() -> {
                try { if (hasScanPerm(c)) sc.stopScan(callback); } catch (Throwable ignored) {}
            }, 3500L);
        } catch (Throwable ignored) {}
    }

    /** Sends an encrypted Override envelope directly via BLE GATT without requiring shared Wi-Fi. */
    static String sendGattEnvelopeBlocking(Context c, String bleAddress, String rawEnvJson) {
        if (c == null || bleAddress == null || bleAddress.isEmpty() || rawEnvJson == null
                || "robolectric".equals(Build.FINGERPRINT) || !hasConnPerm(c)) return null;
        BluetoothAdapter ad = adapter(c);
        if (ad == null || !ad.isEnabled()) return null;
        final String[] respHolder = new String[1];
        final CountDownLatch latch = new CountDownLatch(1);
        final ChunkAssembler rxAsm = new ChunkAssembler();
        final BluetoothGatt[] gattRef = new BluetoothGatt[1];
        try {
            BluetoothDevice dev = ad.getRemoteDevice(bleAddress);
            byte[] payload = rawEnvJson.getBytes(StandardCharsets.UTF_8);
            gattRef[0] = dev.connectGatt(c.getApplicationContext(), false, new BluetoothGattCallback() {
                int mtuPayload = 14;
                List<byte[]> chunks;
                int sendIdx = 0;

                @Override public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        g.requestMtu(247);
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        latch.countDown();
                    }
                }

                @Override public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
                    if (status == BluetoothGatt.GATT_SUCCESS && mtu > 30) mtuPayload = Math.min(232, mtu - 3 - 6);
                    else mtuPayload = 14;
                    g.discoverServices();
                }

                @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
                    BluetoothGattService svc = status == BluetoothGatt.GATT_SUCCESS ? g.getService(SERVICE_UUID) : null;
                    BluetoothGattCharacteristic wr = svc == null ? null : svc.getCharacteristic(CHAR_WRITE_UUID);
                    BluetoothGattCharacteristic nt = svc == null ? null : svc.getCharacteristic(CHAR_NOTIFY_UUID);
                    if (wr == null) { latch.countDown(); return; }
                    chunks = splitChunks(payload, mtuPayload);
                    writer = wr;
                    if (nt != null) {
                        g.setCharacteristicNotification(nt, true);
                        BluetoothGattDescriptor cccd = nt.getDescriptor(CCCD_UUID);
                        if (cccd != null) {
                            cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                            // Android runs one GATT operation at a time: send the data only after this write lands
                            if (g.writeDescriptor(cccd)) return;
                        }
                    }
                    sendNext(g, wr);
                }

                BluetoothGattCharacteristic writer;

                @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
                    if (writer != null && sendIdx == 0) sendNext(g, writer);
                }

                private void sendNext(BluetoothGatt g, BluetoothGattCharacteristic wr) {
                    if (sendIdx >= chunks.size()) return;
                    wr.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                    wr.setValue(chunks.get(sendIdx++));
                    g.writeCharacteristic(wr);
                }

                @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic ch, int status) {
                    if (status != BluetoothGatt.GATT_SUCCESS) { latch.countDown(); return; }
                    if (sendIdx < chunks.size()) sendNext(g, ch);
                }

                @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) {
                    if (CHAR_NOTIFY_UUID.equals(ch.getUuid())) {
                        String done = rxAsm.feed(ch.getValue());
                        if (done != null) {
                            respHolder[0] = done;
                            latch.countDown();
                        }
                    }
                }
            }, BluetoothDevice.TRANSPORT_LE);
            latch.await(9000, TimeUnit.MILLISECONDS);
        } catch (Throwable ignored) {
        } finally {
            try { if (gattRef[0] != null) { gattRef[0].disconnect(); gattRef[0].close(); } } catch (Throwable ignored) {}
        }
        return respHolder[0];
    }

    static synchronized void stop() {
        try {
            if (advertiser != null && activeAdvCb != null) advertiser.stopAdvertising(activeAdvCb);
        } catch (Throwable ignored) {}
        activeAdvCb = null;
        try { if (gattServer != null) gattServer.close(); } catch (Throwable ignored) {}
        gattServer = null;
        ASSEMBLERS.clear();
    }
}

package com.oneuibook.prism;

import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioProfile;
import android.os.Build;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;

/**
 * Inspects active Bluetooth A2DP/LE Audio (including Samsung SSC / SSC-UHQ) or direct USB DAC output
 * using Android 12+ public AudioProfile API, BluetoothA2dp proxy, BluetoothDevice names, and HAL/vendor
 * detection. Evaluates the 4-tier Hi-Res playback visual tier:
 *   - TIER_NONE   (0): 0 conditions
 *   - TIER_GOLD   (1): 1 condition  (Bit-Perfect Assist OR bit > 16 OR kHz >= 96) -> Gold glow
 *   - TIER_BLUE   (2): 2 conditions -> Luminous Blue glow
 *   - TIER_MASTER (3): all 3 conditions OR active USB Bit-Perfect playback -> Rainbow glow + luxury backdrop
 */
final class AudioInfo {
    private AudioInfo() {}

    static final int TIER_NONE = 0;
    static final int TIER_GOLD = 1;
    static final int TIER_BLUE = 2;
    static final int TIER_MASTER = 3;

    static final class OutputSpec {
        String deviceName = "";
        String codec = "";
        int bits = 16;
        float khz = 48f;
        boolean external; // true for Bluetooth or USB DAC
        boolean isBt;
        boolean isUsbDac;
        boolean isWired;
        boolean isBitPerfect;

        String khzText() {
            if (khz <= 0) return "";
            if (Math.abs(khz - Math.round(khz)) < 0.05f) return Math.round(khz) + "kHz";
            return String.format(Locale.US, "%.1fkHz", khz);
        }

        /** Compact format string, e.g. "SSC-UHQ · 24bit / 96kHz" or "USB Bit-Perfect · 24bit / 192kHz". */
        String formatLine() {
            if (!external && bits <= 16 && khz < 96f) return "";
            StringBuilder sb = new StringBuilder();
            if (codec != null && !codec.isEmpty()) sb.append(codec);
            if (bits > 0) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(bits).append("bit");
            }
            if (khz > 0) {
                if (sb.length() > 0) sb.append(bits > 0 ? " / " : " · ");
                sb.append(khzText());
            }
            return sb.toString();
        }
    }

    /** Test seam for UI verification only (null in production). */
    static OutputSpec testSpec;

    private static BluetoothA2dp a2dpProxy;
    private static boolean proxyRequested;

    static void init(Context c) { init(c, false); }

    static void init(Context c, boolean force) {
        if ((proxyRequested && !force) || c == null) return;
        proxyRequested = true;
        try {
            BluetoothManager bm = (BluetoothManager) c.getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = bm != null ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();
            if (adapter == null || !adapter.isEnabled()) return;
            adapter.getProfileProxy(c.getApplicationContext(), new BluetoothProfile.ServiceListener() {
                @Override public void onServiceConnected(int profile, BluetoothProfile proxy) {
                    if (profile == BluetoothProfile.A2DP && proxy instanceof BluetoothA2dp) {
                        a2dpProxy = (BluetoothA2dp) proxy;
                        NpuAudio.syncPerDevice(c.getApplicationContext());
                        NpuAudio.apply(c.getApplicationContext(), true);
                        Player.notifyAll0();
                    }
                }
                @Override public void onServiceDisconnected(int profile) {
                    if (profile == BluetoothProfile.A2DP) a2dpProxy = null;
                }
            }, BluetoothProfile.A2DP);
        } catch (Throwable ignored) {}
    }

    static int evaluateHiResTier(boolean assistOn, int bits, float khz, boolean isBitPerfect) {
        if (isBitPerfect) return TIER_MASTER;
        int count = (assistOn ? 1 : 0) + (bits > 16 ? 1 : 0) + (khz >= 96f ? 1 : 0);
        if (count >= 3) return TIER_MASTER;
        if (count == 2) return TIER_BLUE;
        if (count == 1) return TIER_GOLD;
        return TIER_NONE;
    }

    /** B1E5: the song itself has lost sound (MP3, AAC, Opus…): no output and no effect makes it Hi-Res. */
    static boolean lossy(Player.Track t) {
        if (t == null || Tidal.isTidal(t) || LocalShare.isSharedTrack(t)) return false;
        return !LocalMusic.isLocal(t) || !t.lossless;
    }

    /** The words on the player's badge. */
    static String badge(int tier, String format, boolean lossy, boolean assist, boolean external) {
        if (tier == TIER_NONE) return external ? format : "";
        String name = lossy ? (assist ? "NPU" : "")
                : tier == TIER_MASTER ? (format.isEmpty() ? "HI-RES ULTRA" : "ULTRA")
                : (tier == TIER_BLUE ? "HI-RES+" : "HI-RES") + (format.isEmpty() ? " · NPU" : "");
        return name.isEmpty() || format.isEmpty() ? name + format : name + " · " + format;
    }

    static int hiResTier(Context c, OutputSpec spec) {
        if (spec == null) spec = current(c);
        boolean assist = NpuAudio.enabled(c);
        boolean bp = spec.isBitPerfect || BitPerfect.activeRate > 0;
        return evaluateHiResTier(assist, spec.bits, spec.khz, bp);
    }

    static int deviceIcon(OutputSpec spec) {
        if (spec == null) return Icons.DEVICE;
        return deviceIconForName(spec.deviceName, spec.isBt, spec.isUsbDac, spec.isWired);
    }

    static int deviceIconForName(String name, boolean isBt, boolean isUsbDac, boolean isWired) {
        String n = name == null ? "" : name.toLowerCase(Locale.US);

        // Desktop DACs & Monitors & Speakers (Image-1 hardware catalog)
        int wired = wiredModelIcon(n);
        if (wired != -1) return wired;

        // Apple AirPods series (including AirPods 5 / Max 2)
        int apple = appleOrBeatsIcon(n);
        if (apple != -1) return apple;

        // Sony WH & WF & LinkBuds series
        int sony = sonyJblAkgBangIcon(n);
        if (sony != -1) return sony;

        // Bowers & Wilkins Pi / Px series
        int bowers = bowersToHuaweiIcon(n);
        if (bowers != -1) return bowers;

        // Nothing & CMF series
        int nothing = nothingToMarshallIcon(n);
        if (nothing != -1) return nothing;

        // Samsung Galaxy Buds series
        int galaxy = galaxyBudsIcon(n);
        if (galaxy != -1) return galaxy;
        int generic = genericAudioIcon(n);
        if (generic != -1) return generic;
        if (isUsbDac) return Icons.DAC;
        if (isWired) return Icons.HEADPHONES;
        if (isBt) return Icons.EARBUDS;
        return Icons.DEVICE;
    }

    private static int wiredModelIcon(String name) {
        if (name.contains("fiio k11") || (name.contains("fiio") && name.contains("k11"))) return Icons.FIIO_K11;
        if (name.contains("fiio k7") || (name.contains("fiio") && name.contains("k7"))) return Icons.FIIO_K7;
        if (name.contains("zen dac") || name.contains("ifi ") || name.contains("ifi-")) return Icons.IFI_ZEN_DAC;
        if (name.contains("dx3") || name.contains("topping")) return Icons.TOPPING_DX3;
        if (name.contains("pebble nova")) return Icons.CREATIVE_PEBBLE_NOVA;
        if (name.contains("pebble se") || name.contains("pebble pro") || name.contains("pebble x")) return Icons.CREATIVE_PEBBLE_RGB;
        if (name.contains("pebble")) return Icons.CREATIVE_PEBBLE;
        if (name.contains("g2000")) return Icons.EDIFIER_G2000;
        if (name.contains("r1700") || name.contains("r1850") || name.contains("r2000")) return Icons.EDIFIER_ANGLED;
        if (name.contains("mr3") || name.contains("mr4") || name.contains("mr5") || name.contains("m60")) return Icons.EDIFIER_MONITOR;
        if (name.contains("r1280") || name.contains("edifier")) return Icons.EDIFIER_CLASSIC;
        if (name.contains("display audio") || name.contains("displayport") || name.contains("hdmi")) return Icons.DISPLAY_AUDIO;
        return -1;
    }

    private static int appleOrBeatsIcon(String name) {
        if (name.contains("airpods max") || name.contains("에어팟 맥스")) return Icons.AIRPODS_MAX;
        if (name.contains("airpods pro") || name.contains("에어팟 프로")) return Icons.AIRPODS_PRO;
        if (name.contains("airpods 3") || name.contains("airpods 4") || name.contains("airpods 5")
                || name.contains("airpods (3") || name.contains("airpods (4") || name.contains("airpods (5")
                || name.contains("에어팟 3") || name.contains("에어팟 4") || name.contains("에어팟 5")) {
            return Icons.AIRPODS_GEN3;
        }
        if (name.contains("airpods") || name.contains("에어팟")) return Icons.AIRPODS_CLASSIC;

        // Beats series
        if (name.contains("powerbeats") || name.contains("파워비츠")) return Icons.BEATS_POWERBEATS;
        if (name.contains("beats fit") || name.contains("비츠 핏")) return Icons.BEATS_FIT;
        if (name.contains("beats studio buds") || name.contains("beats solo buds") || name.contains("studio buds") || name.contains("solo buds")) {
            return Icons.BEATS_STUDIO_BUDS;
        }
        if (name.contains("beats studio") || name.contains("beats solo") || name.contains("studio3") || name.contains("solo3") || name.contains("solo4")) {
            return Icons.BEATS_OVER;
        }
        return -1;
    }

    private static int sonyJblAkgBangIcon(String name) {
        if (name.contains("linkbuds fit") || name.contains("링크버즈 핏") || name.contains("wf-ls910")) {
            return Icons.SONY_LINKBUDS_FIT;
        }
        if (name.contains("linkbuds") || name.contains("링크버즈")) return Icons.SONY_LINKBUDS;
        if (name.contains("wh-1000xm6") || name.contains("wh1000xm6")) return Icons.SONY_WH_XM6;
        if (name.contains("wh-1000xm5") || name.contains("wh1000xm5") || name.contains("ult wear")) {
            return Icons.SONY_WH_XM5;
        }
        if (name.contains("wh-1000xm") || name.contains("wh1000xm") || name.contains("wh-ch") || name.contains("wh-xb") || name.contains("wh-")) {
            return Icons.SONY_WH_XM4;
        }
        if (name.contains("wf-1000xm6") || name.contains("wf1000xm6")) return Icons.SONY_WF_XM6;
        if (name.contains("wf-1000") || name.contains("wf1000") || name.contains("wf-c") || name.contains("wf-")) {
            return Icons.SONY_WF;
        }

        // JBL Tour series
        if (name.contains("tour pro") || name.contains("투어 프로")) return Icons.JBL_TOUR_PRO;
        if (name.contains("tour one") || name.contains("투어 원")) return Icons.JBL_TOUR_ONE;

        // AKG N series
        if (name.contains("akg n5") || name.contains("n5 hybrid") || name.contains("n400")) return Icons.AKG_N_BUDS;
        if (name.contains("akg n9") || name.contains("akg n700") || name.contains("n9 hybrid") || name.contains("n700") || name.contains("akg n")
                || (name.contains("akg") && !name.contains("galaxy"))) {
            return Icons.AKG_N_OVER;
        }

        // Bang & Olufsen Beoplay series
        if (name.contains("beoplay ex") || name.contains("beoplay eleven")) return Icons.BO_EX;
        if (name.contains("beoplay eq") || name.contains("beoplay e8") || name.contains("e8 sport")) return Icons.BO_EQ;
        if (name.contains("beoplay h") || name.contains("beoplay portal") || name.contains("beoplay") || name.contains("b&o") || name.contains("bang & olufsen")) {
            return Icons.BO_OVER;
        }
        return -1;
    }

    private static int bowersToHuaweiIcon(String name) {
        if (name.contains("b&w pi") || name.contains("pi8") || name.contains("pi7") || name.contains("pi6") || name.contains("pi5")
                || (name.contains("bowers") && name.contains("pi"))) {
            return Icons.BW_PI;
        }
        if (name.contains("b&w px") || name.contains("px8") || name.contains("px7") || name.contains("bowers")) {
            return Icons.BW_PX;
        }

        // OnePlus Buds series
        if (name.contains("nord buds") || name.contains("원플러스 노드")) return Icons.ONEPLUS_NORD_BUDS;
        if (name.contains("oneplus buds") || name.contains("원플러스 버즈")) return Icons.ONEPLUS_BUDS_PRO;

        // Oppo Enco series
        if (name.contains("enco air") || name.contains("엔코 에어")) return Icons.OPPO_ENCO_AIR;
        if (name.contains("enco") || name.contains("oppo buds") || name.contains("엔코")) return Icons.OPPO_ENCO_X;

        // Vivo TWS series
        if (name.contains("vivo tws") || name.contains("tws 3") || name.contains("tws 4") || name.contains("tws 5")
                || name.contains("tws air") || name.contains("iqoo tws")) {
            return Icons.VIVO_TWS;
        }

        // Huawei FreeBuds / FreeClip / FreeArc series
        if (name.contains("freearc") || name.contains("프리아크")) return Icons.HUAWEI_FREEARC;
        if (name.contains("freeclip") || name.contains("프리클립")) return Icons.HUAWEI_FREECLIP;
        if (name.contains("freebuds studio")) return Icons.HUAWEI_STUDIO;
        if (name.contains("freebuds pro") || name.contains("프리버즈 프로")) return Icons.HUAWEI_FREEBUDS_PRO;
        if (name.contains("freebuds 4i") || name.contains("freebuds 5i") || name.contains("freebuds 6i")
                || name.contains("freebuds se") || name.contains("프리버즈 6i") || name.contains("프리버즈 5i")
                || name.contains("프리버즈 se")) {
            return Icons.HUAWEI_FREEBUDS_I;
        }
        if (name.contains("freebuds 5") || name.contains("freebuds 6") || name.contains("프리버즈 5") || name.contains("프리버즈 6")) {
            return Icons.HUAWEI_FREEBUDS_DROP;
        }
        if (name.contains("freebuds") || name.contains("프리버즈")) return Icons.HUAWEI_FREEBUDS_PRO;
        return -1;
    }

    private static int nothingToMarshallIcon(String name) {
        if (name.contains("nothing headphone") || name.contains("headphone (1)") || name.contains("headphone 1")) {
            return Icons.NOTHING_HEADPHONE;
        }
        if (name.contains("ear (open)") || name.contains("ear open")) return Icons.NOTHING_EAR_OPEN;
        if (name.contains("nothing ear") || name.contains("ear (a)") || name.contains("ear (2)") || name.contains("ear (3)")
                || name.contains("ear (1)") || name.contains("cmf buds") || name.contains("낫싱 이어")) {
            return Icons.NOTHING_EAR;
        }

        // Bose QuietComfort / Ultra series
        if (name.contains("quietcomfort earbuds") || name.contains("quietcomfort ultra earbuds")
                || name.contains("qc ultra earbuds") || name.contains("qc earbuds") || name.contains("bose ultra open")) {
            return Icons.BOSE_QC_EARBUDS;
        }
        if (name.contains("quietcomfort") || name.contains("bose qc") || name.contains("qc ultra")
                || name.contains("bose quiet") || name.contains("bose nc") || name.contains("bose 700")
                || name.contains("qc45") || name.contains("qc35") || name.contains("보스")) {
            return Icons.BOSE_QC_OVER;
        }

        // Sennheiser Momentum / Accentum / MTW series
        if (name.contains("momentum true wireless") || name.contains("momentum tw") || name.contains("mtw")
                || name.contains("cx plus") || name.contains("cx true wireless")) {
            return Icons.SENNHEISER_MTW4;
        }
        if (name.contains("momentum") || name.contains("accentum") || name.contains("젠하이저")) {
            return Icons.SENNHEISER_MOMENTUM;
        }

        // Google Pixel Buds & Marshall series
        if (name.contains("pixel buds") || name.contains("픽셀 버즈")) return Icons.PIXEL_BUDS;
        if (name.contains("marshall") && !name.contains("motif")) return Icons.MARSHALL_OVER;
        return -1;
    }

    private static int galaxyBudsIcon(String name) {
        if (name.contains("buds on") || name.contains("budson") || name.contains("buds able")
                || name.contains("budsable") || name.contains("버즈 온") || name.contains("버즈온")
                || name.contains("버즈 에이블") || name.contains("버즈에이블")) {
            return Icons.BUDS_ON;
        }
        if (name.contains("buds4") || name.contains("buds 4") || name.contains("버즈4") || name.contains("버즈 4")
                || name.contains("sm-r640") || name.contains("sm-r540")) {
            return Icons.BUDS4;
        }
        if (name.contains("buds3") || name.contains("buds 3") || name.contains("버즈3") || name.contains("버즈 3")
                || name.contains("sm-r630") || name.contains("sm-r530")) {
            return Icons.BUDS;
        }
        if (name.contains("buds live") || name.contains("budslive") || name.contains("버즈 라이브") || name.contains("버즈라이브")
                || name.contains("sm-r180")) {
            return Icons.BUDS_LIVE;
        }
        if (name.contains("buds2") || name.contains("buds 2") || name.contains("버즈2") || name.contains("버즈 2")
                || name.contains("buds pro") || name.contains("버즈 프로") || name.contains("buds fe") || name.contains("버즈 fe")
                || name.contains("buds+") || name.contains("buds plus") || name.contains("버즈+") || name.contains("버즈 플러스")
                || name.contains("buds core") || name.contains("버즈 코어")
                || name.contains("sm-r170") || name.contains("sm-r175") || name.contains("sm-r177")
                || name.contains("sm-r190") || name.contains("sm-r400") || name.contains("sm-r510")
                || name.contains("galaxy buds") || name.contains("갤럭시 버즈") || name.contains("sm-r")) {
            return Icons.BUDS2;
        }

        if (name.contains("버즈")) return Icons.BUDS2;
        return -1;
    }

    private static int genericAudioIcon(String name) {
        if (name.contains("headphone") || name.contains("quietcomfort")
                || (name.contains("momentum") && !name.contains("tw") && !name.contains("true wireless"))
                || name.contains("hd 6") || name.contains("hd 8") || name.contains("hd 5")
                || name.contains("dt 7") || name.contains("dt 9") || name.contains("dt 19")
                || name.contains("ath-") || name.contains("bose nc") || name.contains("bose 700")
                || name.contains("marshall")
                || name.contains("space one") || name.contains("space q") || name.contains("q30") || name.contains("q45")
                || name.contains("xm4") || name.contains("xm5") || name.contains("meze")
                || name.contains("focal") || name.contains("hifiman") || name.contains("sundara")
                || name.contains("헤드폰") || name.contains("헤드셋")) {
            return Icons.HEADPHONES;
        }
        if (name.contains("earphone") || name.contains("iem") || name.contains("이어폰")) {
            return Icons.EARPHONES;
        }
        if (name.contains("earbuds") || name.contains("pixel buds") || name.contains("nothing ear")
                || name.contains("ear (") || name.contains("jabra") || name.contains("az80") || name.contains("az60")
                || name.contains("liberty") || name.contains("pods")
                || name.contains("buds") || name.contains("tws") || name.contains("이어버드")) {
            return Icons.EARBUDS;
        }
        if (name.contains("speaker") || name.contains("스피커")) return Icons.SPEAKERS;
        return -1;
    }

    /** Picks a distinct bar phone, unfolded foldable, tablet, or desktop PC icon before audio accessories. */
    static int connectDeviceIcon(String name, String type, String formFactor) {
        String ff = formFactor == null ? "" : formFactor.trim().toLowerCase(Locale.US);
        if ("watch".equals(ff) || "wear".equals(ff) || "wearos".equals(ff)) return Icons.DEVICE_WATCH;
        if ("tv".equals(ff)) return Icons.DEVICE_TV;
        if ("foldable".equals(ff)) return Icons.DEVICE_FOLDABLE;
        if ("tablet".equals(ff)) return Icons.DEVICE_TABLET;
        if ("pc".equals(ff) || "computer".equals(ff) || "desktop".equals(ff)) return Icons.DEVICE_PC;
        if ("phone".equals(ff) || "smartphone".equals(ff)) return Icons.DEVICE_PHONE;

        String n = DeviceNames.resolve(null, name, "").toLowerCase(Locale.US);
        String t = type == null ? "" : type.toLowerCase(Locale.US);
        int byName = connectIconFromName(t, n);
        if (byName != -1) return byName;
        return deviceIconForName(name, false, false, false);
    }

    private static int connectIconFromName(String t, String name) {
        if ("wearos".equals(t) || "watch".equals(t) || name.contains("galaxy watch") || name.contains("pixel watch")
                || name.contains("갤럭시 워치") || name.contains("wear os") || name.contains("watch")) {
            return Icons.DEVICE_WATCH;
        }
        if (name.contains("z fold") || name.contains("z flip") || name.contains("fold") || name.contains("flip")
                || name.contains("sm-f9") || name.contains("sm-f7") || name.contains("sm-w9")
                || name.contains("find n") || name.contains("mate x") || name.contains("magic v")
                || name.contains("mix fold") || name.contains("razr") || name.contains("phantom v")
                || name.contains("폴드") || name.contains("플립")) {
            return Icons.DEVICE_FOLDABLE;
        }
        if ("tablet".equals(t) || name.contains("ipad") || name.contains("galaxy tab") || name.contains("갤럭시 탭")
                || name.contains("tab s") || name.contains("tab a") || name.contains("sm-x") || name.contains("sm-t")
                || name.contains("xiaomi pad") || name.contains("샤오미 패드") || name.contains("legion tab") || name.contains("y700")
                || name.contains("magicpad") || name.contains("매직패드") || name.contains("oppo pad") || name.contains("oneplus pad")
                || name.contains("vivo pad") || name.contains("iqoo pad") || name.contains("matepad") || name.contains("tablet") || name.contains("태블릿")) {
            return Icons.DEVICE_TABLET;
        }
        if ("computer".equals(t) || "windows".equals(t) || "linux".equals(t) || "googlebook".equals(t) || name.contains("prism pc") || name.contains("windows") || name.contains("googlebook") || name.contains("구글북")
                || name.contains("macbook") || name.contains("imac") || name.contains("desktop") || name.contains("laptop")
                || name.contains("galaxy book") || name.contains("갤럭시 북") || name.contains("lg gram") || name.contains("lg 그램")
                || name.contains("thinkpad") || name.contains("spectre") || name.contains("omnibook") || name.contains("zenbook")
                || name.contains("rog ") || name.contains("swift ") || name.contains(" pc")
                || name.startsWith("pc ") || "pc".equals(name) || name.contains("web player")) {
            return Icons.DEVICE_PC;
        }
        if ("smartphone".equals(t) || "android".equals(t) || name.contains("iphone") || name.contains("galaxy s")
                || name.contains("갤럭시 s") || name.contains("galaxy a") || name.contains("pixel") || name.contains("xiaomi")
                || name.contains("샤오미") || name.contains("oneplus") || name.contains("원플러스") || name.contains("oppo")
                || name.contains("오포") || name.contains("vivo") || name.contains("비보") || name.contains("iqoo")
                || name.contains("honor") || name.contains("아너") || name.contains("motorola") || name.contains("모토로라")
                || name.contains("sm-s") || name.contains("sm-a") || name.contains("sm-g")
                || name.contains("prism android") || name.contains("android") || name.contains("phone") || name.contains("휴대전화")) {
            return Icons.DEVICE_PHONE;
        }
        return -1;
    }

    static OutputSpec current(Context c) {
        if (testSpec != null) return testSpec;
        OutputSpec spec = new OutputSpec();
        if (c == null) return spec;
        init(c);
        try {
            AudioManager audio = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            if (audio == null) return spec;
            AudioDeviceInfo usb = null, bt = null, wired = null;
            for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                int t = d.getType();
                if (t == AudioDeviceInfo.TYPE_USB_DEVICE || t == AudioDeviceInfo.TYPE_USB_HEADSET) {
                    if (usb == null) usb = d;
                } else if (t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == AudioDeviceInfo.TYPE_BLE_HEADSET) {
                    if (bt == null) bt = d;
                } else if (t == AudioDeviceInfo.TYPE_WIRED_HEADSET || t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES) {
                    if (wired == null) wired = d;
                }
            }
            if (usb != null) {
                fillUsb(spec, usb);
                return spec;
            }
            if (bt != null) {
                fillBluetooth(c, spec, bt, audio);
                return spec;
            }
            if (wired != null) {
                spec.isWired = true;
                CharSequence pn = wired.getProductName();
                spec.deviceName = (pn == null || pn.length() == 0) ? "Wired" : pn.toString();
            }
        } catch (Throwable ignored) {}
        return spec;
    }

    private static void fillUsb(OutputSpec spec, AudioDeviceInfo device) {
        spec.external = true;
        spec.isUsbDac = true;
        CharSequence pn = device.getProductName();
        spec.deviceName = (pn == null || pn.length() == 0) ? "USB DAC" : pn.toString();
        if (BitPerfect.activeRate > 0 && BitPerfect.activeBits > 0) {
            spec.isBitPerfect = true;
            spec.codec = BitPerfect.activeBitPerfect ? "USB Bit-Perfect" : "USB Direct";
            spec.bits = BitPerfect.activeBits;
            spec.khz = BitPerfect.activeRate / 1000f;
            return;
        }
        spec.codec = "USB PCM";
        spec.bits = maxBitsFromEncodings(device.getEncodings(), 0);
        spec.khz = maxKhzFromRates(device.getSampleRates(), 0f);
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                List<AudioProfile> profs = device.getAudioProfiles();
                if (profs != null) {
                    for (AudioProfile ap : profs) {
                        int b = bitsFromEncoding(ap.getFormat());
                        if (b > spec.bits) spec.bits = b;
                        float r = maxKhzFromRates(ap.getSampleRates(), 0f);
                        if (r > spec.khz) spec.khz = r;
                    }
                }
            } catch (Throwable ignored) {}
        }
        if (spec.bits <= 0) spec.bits = 24;
        if (spec.khz <= 0f) spec.khz = 48f;
    }

    private static void fillBluetooth(Context c, OutputSpec spec, AudioDeviceInfo device, AudioManager audio) {
        spec.external = true;
        spec.isBt = true;
        CharSequence pn = device.getProductName();
        String productName = (pn == null || pn.length() == 0) ? "" : pn.toString().trim();
        spec.deviceName = productName.isEmpty() ? "Bluetooth" : productName;
        boolean ble = device.getType() == AudioDeviceInfo.TYPE_BLE_HEADSET;
        spec.codec = ble ? "LC3" : "";
        spec.bits = maxBitsFromEncodings(device.getEncodings(), 16);
        spec.khz = maxKhzFromRates(device.getSampleRates(), 48f);

        // 1) Always prefer the real BluetoothDevice name/alias from BluetoothA2dp / BluetoothManager
        BluetoothDevice activeDev = findConnectedA2dpDevice(c);
        String btRawName = "";
        boolean samsungBudsUuid = false;
        if (activeDev != null) {
            btRawName = readDeviceNames(activeDev, spec);
            samsungBudsUuid = hasSamsungBudsUuid(activeDev);
        }

        // 2) Public API 31+ AudioDeviceInfo.getAudioProfiles():
        //    Read sample rates & bit depths (and LC3 for BLE), NEVER lock codec to AAC here because
        //    Android reports ENCODING_AAC_LC as a generic supported profile even while SSC-UHQ / LDAC is active!
        readAudioProfiles(device, ble, spec);

        // 3) Live A2DP codec status via BluetoothA2dp proxy reflection (standard + Samsung semGetCodecStatus)
        boolean resolvedVendor = readVendorCodec(activeDev, spec, false);

        // 4) Always probe AudioManager vendor HAL parameters unless a high-res vendor codec was already confirmed
        readCodecFromParameters(resolvedVendor, audio, spec);

        // 5) Samsung One UI + Galaxy Buds vs third-party LDAC / aptX / LHDC resolution
        String allNames = (spec.deviceName + " " + btRawName + " " + productName).toLowerCase(Locale.US);
        boolean buds = samsungBudsUuid || isGalaxyBuds(allNames);
        resolveBluetoothCodec(spec, isSamsungDevice(), allNames, buds, ble);
    }

    /** The device's own name; its alias (the name the user gave it) wins as the shown name. */
    private static String readDeviceNames(BluetoothDevice activeDev, OutputSpec spec) {
        String btRawName = "";
        try {
            String dn = activeDev.getName();
            if (dn != null && !dn.trim().isEmpty()) {
                btRawName = dn.trim();
                spec.deviceName = btRawName;
            }
        } catch (Throwable ignored) {}
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                String al = activeDev.getAlias();
                if (al != null && !al.trim().isEmpty()) {
                    spec.deviceName = al.trim();
                }
            }
        } catch (Throwable ignored) {}
        return btRawName;
    }

    private static void readAudioProfiles(AudioDeviceInfo device, boolean ble, AudioInfo.OutputSpec spec) {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                List<AudioProfile> profs = device.getAudioProfiles();
                if (profs != null) {
                    for (AudioProfile ap : profs) {
                        int fmt = ap.getFormat();
                        String cName = encodingToCodec(fmt);
                        if ("LC3".equals(cName) && ble) spec.codec = "LC3";
                        float maxR = maxKhzFromRates(ap.getSampleRates(), 0f);
                        if (maxR > spec.khz) spec.khz = maxR;
                        int b = bitsFromEncoding(fmt);
                        if (b > spec.bits) spec.bits = b;
                    }
                }
            } catch (Throwable ignored) {}
        }
    }

    private static boolean readVendorCodec(BluetoothDevice activeDev, AudioInfo.OutputSpec spec, boolean resolvedVendor) {
        if (a2dpProxy != null && activeDev != null) {
            for (String mName : new String[]{"getCodecStatus", "semGetCodecStatus"}) {
                try {
                    Method getStatus = a2dpProxy.getClass().getMethod(mName, BluetoothDevice.class);
                    Object status = getStatus.invoke(a2dpProxy, activeDev);
                    if (status != null) {
                        Method getCfg = status.getClass().getMethod("getCodecConfig");
                        Object cfg = getCfg.invoke(status);
                        if (cfg != null && applyCodecConfig(spec, cfg)) {
                            resolvedVendor = codecPriority(spec.codec) >= 8;
                            break;
                        }
                    }
                } catch (Throwable ignored) {}
            }
        }
        return resolvedVendor;
    }

    private static void readCodecFromParameters(boolean resolvedVendor, AudioManager audio, AudioInfo.OutputSpec spec) {
        if (!resolvedVendor && audio != null) {
            try {
                String p = audio.getParameters("g_bt_codec;bt_codec;a2dp_codec;bt_a2dp_codec;l_bt_codec;sem_bt_codec");
                if (p != null && !p.isEmpty()) {
                    String mapped = codecTypeName(-1, p, spec.bits, spec.khz);
                    if (!mapped.isEmpty() && codecPriority(mapped) > codecPriority(spec.codec)) {
                        spec.codec = mapped;
                        if (codecPriority(mapped) >= 8) resolvedVendor = true;
                    }
                }
            } catch (Throwable ignored) {}
        }
    }

    /** Resolves final BT codec without ever mislabeling non-Buds LDAC/LHDC/L2HC/aptX devices as SSC-UHQ. */
    static void resolveBluetoothCodec(OutputSpec s, boolean samsungHost, String allNames, boolean buds, boolean ble) {
        String n = allNames == null ? "" : allNames.toLowerCase(Locale.US);
        if (!buds && ("SSC".equals(s.codec) || "SSC-UHQ".equals(s.codec))) {
            // Non-Galaxy-Buds Bluetooth earphones (e.g. Huawei FreeBuds, Sony, etc.) must never inherit SSC labels
            s.codec = "";
        }
        if (resolveGalaxyCodec(samsungHost, buds, n, s)) return;
        guessCodecFromName(s, n, ble);
    }

    private static boolean resolveGalaxyCodec(boolean samsungHost, boolean buds, String name, AudioInfo.OutputSpec spec) {
        if (samsungHost && buds) {
            boolean uhqModel = isSamsungUhqModel(name);
            boolean hiRes24Model = uhqModel || name.contains("buds2 pro") || name.contains("buds 2 pro")
                    || name.contains("버즈2 프로") || name.contains("버즈 2 프로") || name.contains("sm-r510");
            if (spec.codec.isEmpty() || "SBC".equals(spec.codec) || "AAC".equals(spec.codec) || "LC3".equals(spec.codec)) {
                if (uhqModel || (spec.bits >= 24 && spec.khz >= 96f)) {
                    spec.codec = "SSC-UHQ";
                    if (spec.bits < 24) spec.bits = 24;
                    if (spec.khz < 96f) spec.khz = 96f;
                } else {
                    spec.codec = "SSC";
                    if (hiRes24Model && spec.bits < 24) spec.bits = 24;
                }
            } else if ("SSC".equals(spec.codec) && (uhqModel || (spec.bits >= 24 && spec.khz >= 96f))) {
                spec.codec = "SSC-UHQ";
                if (spec.bits < 24) spec.bits = 24;
                if (spec.khz < 96f) spec.khz = 96f;
            }
            return true;
        }
        return false;
    }

    private static void guessCodecFromName(AudioInfo.OutputSpec spec, String name, boolean ble) {
        if (spec.codec == null || spec.codec.isEmpty()) {
            if (name.contains("airpods") || name.contains("beats")) {
                spec.codec = "AAC";
            } else if (spec.khz >= 96f || spec.bits >= 24) {
                if (name.contains("aptx") || name.contains("sennheiser") || name.contains("momentum")
                        || name.contains("bose") || name.contains("bowers") || name.contains("denon")) {
                    spec.codec = "aptX Adaptive";
                } else if (name.contains("huawei") || name.contains("freebuds") || name.contains("freeclip")
                        || name.contains("freearc") || name.contains("프리버즈") || name.contains("프리클립")) {
                    spec.codec = "LDAC";
                } else if (name.contains("lhdc") || name.contains("nothing") || name.contains("oneplus")
                        || name.contains("xiaomi") || name.contains("redmi")) {
                    spec.codec = "LHDC";
                } else {
                    spec.codec = "LDAC";
                }
            } else if (ble) {
                spec.codec = "LC3";
            } else {
                spec.codec = "AAC";
            }
        }
    }

    private static boolean hasSamsungBudsUuid(BluetoothDevice dev) {
        try {
            android.os.ParcelUuid[] uuids = dev.getUuids();
            if (uuids == null) return false;
            for (android.os.ParcelUuid u : uuids) {
                if (u == null) continue;
                String s = u.toString().toLowerCase(Locale.US);
                // Samsung Galaxy Buds Wearable SPP / Continuity service UUID prefixes
                if (s.startsWith("a23d00bc-") || s.startsWith("f8620674-") || s.startsWith("2e73a4ad-") || s.startsWith("0000fd69-")) {
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean isSamsungUhqModel(String lowerName) {
        if (lowerName == null) return false;
        return lowerName.contains("buds3") || lowerName.contains("buds 3")
                || lowerName.contains("buds4") || lowerName.contains("buds 4")
                || lowerName.contains("버즈3") || lowerName.contains("버즈 3")
                || lowerName.contains("버즈4") || lowerName.contains("버즈 4")
                || lowerName.contains("sm-r630") || lowerName.contains("sm-r530")
                || lowerName.contains("sm-r640") || lowerName.contains("sm-r540");
    }

    private static BluetoothDevice findConnectedA2dpDevice(Context c) {
        if (a2dpProxy != null) {
            try {
                try {
                    Method getActive = a2dpProxy.getClass().getMethod("getActiveDevice");
                    Object r = getActive.invoke(a2dpProxy);
                    if (r instanceof BluetoothDevice) return (BluetoothDevice) r;
                } catch (Throwable ignored) {}
                List<BluetoothDevice> list = a2dpProxy.getConnectedDevices();
                if (list != null && !list.isEmpty()) return list.get(0);
            } catch (Throwable ignored) {}
        }
        try {
            BluetoothManager bm = (BluetoothManager) c.getSystemService(Context.BLUETOOTH_SERVICE);
            if (bm != null) {
                List<BluetoothDevice> list = bm.getConnectedDevices(BluetoothProfile.A2DP);
                if (list != null && !list.isEmpty()) return list.get(0);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static String encodingToCodec(int enc) {
        switch (enc) {
            case AudioFormat.ENCODING_AAC_LC:
            case AudioFormat.ENCODING_AAC_HE_V1:
            case AudioFormat.ENCODING_AAC_HE_V2:
            case AudioFormat.ENCODING_AAC_ELD:
            case AudioFormat.ENCODING_AAC_XHE: return "AAC";
            case AudioFormat.ENCODING_OPUS: return "Opus";
            default:
                // API 33+ Bluetooth encodings (checked by int constants for compatibility)
                if (enc == 24) return "LC3"; // ENCODING_LC3
                return "";
        }
    }

    private static int codecPriority(String c) {
        if (c == null || c.isEmpty()) return 0;
        if ("SSC-UHQ".equals(c) || "LDAC".equals(c) || "L2HC".equals(c) || "aptX Lossless".equals(c)) return 10;
        if ("SSC".equals(c) || "aptX Adaptive".equals(c) || "aptX HD".equals(c) || "LHDC".equals(c)) return 8;
        if ("aptX".equals(c) || "LC3".equals(c) || "Opus".equals(c)) return 6;
        if ("AAC".equals(c)) return 4;
        return 2;
    }

    private static int bitsFromEncoding(int e) {
        if (e == AudioFormat.ENCODING_PCM_32BIT || e == AudioFormat.ENCODING_PCM_FLOAT) return 32;
        if (e == AudioFormat.ENCODING_PCM_24BIT_PACKED) return 24;
        if (e == AudioFormat.ENCODING_PCM_16BIT) return 16;
        return 0;
    }

    private static boolean isSamsungDevice() {
        String m = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.toLowerCase(Locale.US);
        return m.contains("samsung");
    }

    private static boolean isGalaxyBuds(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.US);
        return n.contains("galaxy buds") || n.contains("buds3") || n.contains("buds 3")
                || n.contains("buds2") || n.contains("buds 2") || n.contains("buds pro")
                || n.contains("buds fe") || n.contains("buds live") || n.contains("buds+")
                || n.contains("sm-r") || n.contains("갤럭시 버즈") || n.contains("버즈");
    }

    private static boolean applyCodecConfig(OutputSpec spec, Object cfg) {
        boolean gotCodec = false;
        try {
            try {
                Method mRate = cfg.getClass().getMethod("getSampleRate");
                Object r = mRate.invoke(cfg);
                if (r instanceof Integer) {
                    float khz = sampleRateMaskToKhz((Integer) r);
                    if (khz > 0) spec.khz = khz;
                }
            } catch (Throwable ignored) {}
            try {
                Method mBits = cfg.getClass().getMethod("getBitsPerSample");
                Object b = mBits.invoke(cfg);
                if (b instanceof Integer) {
                    int bits = bitsMaskToInt((Integer) b);
                    if (bits > 0) spec.bits = bits;
                }
            } catch (Throwable ignored) {}

            String name = codecNameOf(cfg);
            int type = codecTypeOf(cfg);
            long spec1 = codecSpecOf(cfg);

            String mapped = codecTypeName(type, name, spec.bits, spec.khz);
            if (mapped.isEmpty() && isSamsungDevice() && isGalaxyBuds(spec.deviceName) && type >= 7) {
                mapped = (spec.khz >= 96f || (spec1 & 0xFF) == 96) ? "SSC-UHQ" : "SSC";
            }
            if (!mapped.isEmpty()) {
                spec.codec = mapped;
                gotCodec = true;
            }
        } catch (Throwable ignored) {}
        return gotCodec;
    }

    private static String codecNameOf(Object cfg) {
        String name = null;
        try {
            Method mName = cfg.getClass().getMethod("getCodecName");
            Object n = mName.invoke(cfg);
            if (n instanceof String && !((String) n).isEmpty()) name = (String) n;
        } catch (Throwable ignored) {}
        return name;
    }

    private static int codecTypeOf(Object cfg) {
        int type = -1;
        try {
            Method mType = cfg.getClass().getMethod("getCodecType");
            Object t = mType.invoke(cfg);
            if (t instanceof Integer) type = (Integer) t;
        } catch (Throwable ignored) {}
        return type;
    }

    private static long codecSpecOf(Object cfg) {
        long spec1 = 0;
        try {
            Method mS1 = cfg.getClass().getMethod("getCodecSpecific1");
            Object v1 = mS1.invoke(cfg);
            if (v1 instanceof Long) spec1 = (Long) v1;
        } catch (Throwable ignored) {}
        return spec1;
    }

    static String codecTypeName(int type, String rawName, int bits, float khz) {
        if (rawName != null && !rawName.isEmpty() && !rawName.startsWith("UNKNOWN")) {
            String u = rawName.toUpperCase(Locale.US);
            if (u.contains("L2HC")) return "L2HC";
            if (u.contains("SSC") || u.contains("SCALABLE") || (u.contains("SAMSUNG") && u.contains("SEAMLESS"))) {
                if (u.contains("UHQ") || u.contains("96") || (bits >= 24 && khz >= 96f)) return "SSC-UHQ";
                return "SSC";
            }
            if (u.contains("LDAC")) return "LDAC";
            if (u.contains("LHDC")) return "LHDC";
            if (u.contains("APTX") && u.contains("LOSSLESS")) return "aptX Lossless";
            if (u.contains("APTX") && u.contains("ADAPTIVE")) return "aptX Adaptive";
            if (u.contains("APTX") && u.contains("HD")) return "aptX HD";
            if (u.contains("APTX")) return "aptX";
            if (u.contains("LC3")) return "LC3";
            if (u.contains("OPUS")) return "Opus";
            if (u.contains("AAC")) return "AAC";
            if (u.contains("SBC")) return "SBC";
        }
        switch (type) {
            case 0: return "SBC";
            case 1: return "AAC";
            case 2: return "aptX";
            case 3: return "aptX HD";
            case 4: return "LDAC";
            case 5: return "LC3";
            case 6: return "Opus";
            default: return "";
        }
    }

    private static float sampleRateMaskToKhz(int mask) {
        if ((mask & 0x20) != 0) return 192f;
        if ((mask & 0x10) != 0) return 176.4f;
        if ((mask & 0x08) != 0) return 96f;
        if ((mask & 0x04) != 0) return 88.2f;
        if ((mask & 0x02) != 0) return 48f;
        if ((mask & 0x01) != 0) return 44.1f;
        return 0f;
    }

    private static int bitsMaskToInt(int mask) {
        if ((mask & 0x04) != 0) return 32;
        if ((mask & 0x02) != 0) return 24;
        if ((mask & 0x01) != 0) return 16;
        return 0;
    }

    private static int maxBitsFromEncodings(int[] encs, int fallback) {
        if (encs == null || encs.length == 0) return fallback;
        int best = 0;
        for (int e : encs) {
            int b = bitsFromEncoding(e);
            if (b > best) best = b;
        }
        return best > 0 ? best : fallback;
    }

    private static float maxKhzFromRates(int[] rates, float fallback) {
        if (rates == null || rates.length == 0) return fallback;
        int best = 0;
        for (int r : rates) if (r > best && r <= 384000) best = r;
        return best > 0 ? best / 1000f : fallback;
    }
}

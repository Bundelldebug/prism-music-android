package com.oneuibook.prism;

import android.content.Context;
import android.os.Build;
import android.provider.Settings;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves hardware model codes (e.g. SM-S948N, 24129PN74G, XT2451-3, CPH2653, NT960XGL, 16Z90S)
 * to official product names for Samsung, Xiaomi, Lenovo, Motorola, Honor, Oppo, OnePlus, Vivo, iQOO,
 * and LG/HP/ASUS/MSI/Acer laptops, and identifies Prism Spotify Connect shadow devices.
 */
final class DeviceNames {
    private DeviceNames() {}

    private static final class Rule {
        final String prefix;
        final String en;
        final String ko;
        Rule(String prefix, String en, String ko) {
            this.prefix = prefix;
            this.en = en;
            this.ko = ko;
        }
    }

    private static final Rule[] RULES = {
        // ---- Samsung Galaxy S series ----
        new Rule("SM-S948", "Galaxy S26 Ultra", "갤럭시 S26 울트라"),
        new Rule("SM-S946", "Galaxy S26+", "갤럭시 S26+"),
        new Rule("SM-S941", "Galaxy S26", "갤럭시 S26"),
        new Rule("SM-S938", "Galaxy S25 Ultra", "갤럭시 S25 울트라"),
        new Rule("SM-S937", "Galaxy S25 Edge", "갤럭시 S25 엣지"),
        new Rule("SM-S936", "Galaxy S25+", "갤럭시 S25+"),
        new Rule("SM-S931", "Galaxy S25", "갤럭시 S25"),
        new Rule("SM-S928", "Galaxy S24 Ultra", "갤럭시 S24 울트라"),
        new Rule("SM-S926", "Galaxy S24+", "갤럭시 S24+"),
        new Rule("SM-S921", "Galaxy S24", "갤럭시 S24"),
        new Rule("SM-S721", "Galaxy S24 FE", "갤럭시 S24 FE"),
        new Rule("SM-S918", "Galaxy S23 Ultra", "갤럭시 S23 울트라"),
        new Rule("SM-S916", "Galaxy S23+", "갤럭시 S23+"),
        new Rule("SM-S911", "Galaxy S23", "갤럭시 S23"),
        new Rule("SM-S711", "Galaxy S23 FE", "갤럭시 S23 FE"),
        new Rule("SM-S908", "Galaxy S22 Ultra", "갤럭시 S22 울트라"),
        new Rule("SM-S906", "Galaxy S22+", "갤럭시 S22+"),
        new Rule("SM-S901", "Galaxy S22", "갤럭시 S22"),
        new Rule("SM-G998", "Galaxy S21 Ultra", "갤럭시 S21 울트라"),
        new Rule("SM-G996", "Galaxy S21+", "갤럭시 S21+"),
        new Rule("SM-G991", "Galaxy S21", "갤럭시 S21"),
        new Rule("SM-G990", "Galaxy S21 FE", "갤럭시 S21 FE"),
        new Rule("SM-G988", "Galaxy S20 Ultra", "갤럭시 S20 울트라"),
        new Rule("SM-G986", "Galaxy S20+", "갤럭시 S20+"),
        new Rule("SM-G981", "Galaxy S20", "갤럭시 S20"),

        // ---- Samsung Galaxy Z Fold / Flip / Note / A ----
        new Rule("SM-F966", "Galaxy Z Fold7", "갤럭시 Z 폴드7"),
        new Rule("SM-F958", "Galaxy Z Fold Special Edition", "갤럭시 Z 폴드 스페셜 에디션"),
        new Rule("SM-F956", "Galaxy Z Fold6", "갤럭시 Z 폴드6"),
        new Rule("SM-F946", "Galaxy Z Fold5", "갤럭시 Z 폴드5"),
        new Rule("SM-F936", "Galaxy Z Fold4", "갤럭시 Z 폴드4"),
        new Rule("SM-F926", "Galaxy Z Fold3", "갤럭시 Z 폴드3"),
        new Rule("SM-F916", "Galaxy Z Fold2", "갤럭시 Z 폴드2"),
        new Rule("SM-F766", "Galaxy Z Flip7", "갤럭시 Z 플립7"),
        new Rule("SM-F741", "Galaxy Z Flip6", "갤럭시 Z 플립6"),
        new Rule("SM-F731", "Galaxy Z Flip5", "갤럭시 Z 플립5"),
        new Rule("SM-F721", "Galaxy Z Flip4", "갤럭시 Z 플립4"),
        new Rule("SM-F711", "Galaxy Z Flip3", "갤럭시 Z 플립3"),
        new Rule("SM-N986", "Galaxy Note20 Ultra", "갤럭시 노트20 울트라"),
        new Rule("SM-N981", "Galaxy Note20", "갤럭시 노트20"),
        new Rule("SM-A566", "Galaxy A56 5G", "갤럭시 A56 5G"),
        new Rule("SM-A556", "Galaxy A55 5G", "갤럭시 A55 5G"),
        new Rule("SM-A546", "Galaxy A54 5G", "갤럭시 A54 5G"),
        new Rule("SM-A366", "Galaxy A36 5G", "갤럭시 A36 5G"),
        new Rule("SM-A356", "Galaxy A35 5G", "갤럭시 A35 5G"),
        new Rule("SM-A346", "Galaxy A34 5G", "갤럭시 A34 5G"),
        new Rule("SM-A256", "Galaxy A25 5G", "갤럭시 A25 5G"),
        new Rule("SM-A165", "Galaxy A16", "갤럭시 A16"),
        new Rule("SM-A155", "Galaxy A15", "갤럭시 A15"),

        // ---- Samsung Galaxy Tab ----
        new Rule("SM-X93", "Galaxy Tab S11 Ultra", "갤럭시 탭 S11 울트라"),
        new Rule("SM-X83", "Galaxy Tab S11+", "갤럭시 탭 S11+"),
        new Rule("SM-X73", "Galaxy Tab S11", "갤럭시 탭 S11"),
        new Rule("SM-X92", "Galaxy Tab S10 Ultra", "갤럭시 탭 S10 울트라"),
        new Rule("SM-X82", "Galaxy Tab S10+", "갤럭시 탭 S10+"),
        new Rule("SM-X62", "Galaxy Tab S10 FE+", "갤럭시 탭 S10 FE+"),
        new Rule("SM-X52", "Galaxy Tab S10 FE", "갤럭시 탭 S10 FE"),
        new Rule("SM-X91", "Galaxy Tab S9 Ultra", "갤럭시 탭 S9 울트라"),
        new Rule("SM-X81", "Galaxy Tab S9+", "갤럭시 탭 S9+"),
        new Rule("SM-X71", "Galaxy Tab S9", "갤럭시 탭 S9"),
        new Rule("SM-X61", "Galaxy Tab S9 FE+", "갤럭시 탭 S9 FE+"),
        new Rule("SM-X51", "Galaxy Tab S9 FE", "갤럭시 탭 S9 FE"),
        new Rule("SM-X90", "Galaxy Tab S8 Ultra", "갤럭시 탭 S8 울트라"),
        new Rule("SM-X80", "Galaxy Tab S8+", "갤럭시 탭 S8+"),
        new Rule("SM-X70", "Galaxy Tab S8", "갤럭시 탭 S8"),
        new Rule("SM-X21", "Galaxy Tab A9+", "갤럭시 탭 A9+"),
        new Rule("SM-X11", "Galaxy Tab A9", "갤럭시 탭 A9"),

        // ---- Googlebook / Aluminium OS ----
        new Rule("GOOGLEBOOK", "Googlebook", "구글북"),

        // ---- Samsung Galaxy Book ----
        new Rule("NT960", "Galaxy Book Ultra/Pro 16", "갤럭시 북 울트라/프로 16"),
        new Rule("NP960", "Galaxy Book Ultra/Pro 16", "갤럭시 북 울트라/프로 16"),
        new Rule("960X", "Galaxy Book Ultra/Pro 16", "갤럭시 북 울트라/프로 16"),
        new Rule("NT950", "Galaxy Book Pro 360", "갤럭시 북 프로 360"),
        new Rule("NP950", "Galaxy Book Pro 360", "갤럭시 북 프로 360"),
        new Rule("950X", "Galaxy Book Pro 360", "갤럭시 북 프로 360"),
        new Rule("NT940", "Galaxy Book Pro 14", "갤럭시 북 프로 14"),
        new Rule("NP940", "Galaxy Book Pro 14", "갤럭시 북 프로 14"),
        new Rule("940X", "Galaxy Book Pro 14", "갤럭시 북 프로 14"),
        new Rule("NT750", "Galaxy Book", "갤럭시 북"),
        new Rule("NP750", "Galaxy Book", "갤럭시 북"),
        new Rule("750X", "Galaxy Book", "갤럭시 북"),

        // ---- Xiaomi / Redmi / POCO phones & tablets ----
        new Rule("25010PN30", "Xiaomi 15 Ultra", "샤오미 15 울트라"),
        new Rule("24129PN74", "Xiaomi 15", "샤오미 15"),
        new Rule("24116PN5B", "Xiaomi 15 Pro", "샤오미 15 프로"),
        new Rule("24030PN60", "Xiaomi 14 Ultra", "샤오미 14 울트라"),
        new Rule("23116PN5B", "Xiaomi 14 Pro", "샤오미 14 프로"),
        new Rule("23127PN0C", "Xiaomi 14", "샤오미 14"),
        new Rule("2407FPN8E", "Xiaomi 14T Pro", "샤오미 14T 프로"),
        new Rule("2406APNFAG", "Xiaomi 14T", "샤오미 14T"),
        new Rule("2210132", "Xiaomi 13 Pro", "샤오미 13 프로"),
        new Rule("2211133", "Xiaomi 13", "샤오미 13"),
        new Rule("2405CPX3D", "Xiaomi MIX Flip", "샤오미 MIX 플립"),
        new Rule("24072PX77C", "Xiaomi MIX Fold 4", "샤오미 MIX 폴드 4"),
        new Rule("24090RA29", "Redmi Note 14 Pro+", "레드미 노트 14 프로+"),
        new Rule("24115RA8E", "Redmi Note 14 Pro", "레드미 노트 14 프로"),
        new Rule("2312DRA50", "Redmi Note 13 Pro", "레드미 노트 13 프로"),
        new Rule("24069PC21", "POCO F6", "POCO F6"),
        new Rule("2409FPCC4", "POCO X7", "POCO X7"),
        new Rule("2410CRP4C", "Xiaomi Pad 7 Pro", "샤오미 패드 7 프로"),
        new Rule("24091RPAD", "Xiaomi Pad 7", "샤오미 패드 7"),
        new Rule("24018RPAC", "Xiaomi Pad 6S Pro", "샤오미 패드 6S 프로"),
        new Rule("23043RP34", "Xiaomi Pad 6", "샤오미 패드 6"),
        new Rule("2405CRPFD", "Redmi Pad Pro", "레드미 패드 프로"),

        // ---- Lenovo phones & tablets ----
        new Rule("TB321FU", "Lenovo Legion Tab (Y700)", "레노버 리전 탭 (Y700)"),
        new Rule("TB320FC", "Lenovo Legion Y700", "레노버 리전 Y700"),
        new Rule("TB373FU", "Lenovo Idea Tab Pro", "레노버 아이디어 탭 프로"),
        new Rule("TB371FC", "Lenovo Xiaoxin Pad Pro 12.7", "레노버 샤오신 패드 프로 12.7"),
        new Rule("TB351FU", "Lenovo Tab M11", "레노버 탭 M11"),
        new Rule("TB350FU", "Lenovo Tab P12", "레노버 탭 P12"),
        new Rule("TB570FU", "Lenovo Tab Extreme", "레노버 탭 익스트림"),

        // ---- Motorola phones & tablets ----
        new Rule("XT2551", "Motorola Razr 60 Ultra", "모토로라 레이저 60 울트라"),
        new Rule("XT2553", "Motorola Razr 60", "모토로라 레이저 60"),
        new Rule("XT2451", "Motorola Razr 50 Ultra", "모토로라 레이저 50 울트라"),
        new Rule("XT2453", "Motorola Razr 50", "모토로라 레이저 50"),
        new Rule("XT2321", "Motorola Razr 40 Ultra", "모토로라 레이저 40 울트라"),
        new Rule("XT2401", "Motorola Edge 50 Ultra", "모토로라 엣지 50 울트라"),
        new Rule("XT2403", "Motorola Edge 50 Pro", "모토로라 엣지 50 프로"),
        new Rule("XT2427", "Motorola Edge 50 Neo", "모토로라 엣지 50 네오"),
        new Rule("XT2405", "Motorola Edge 50 Fusion", "모토로라 엣지 50 퓨전"),
        new Rule("XT2431", "Motorola Moto G85", "모토로라 모토 G85"),
        new Rule("XT2417", "Motorola Moto G55", "모토로라 모토 G55"),
        new Rule("XT2415", "Motorola Moto G35", "모토로라 모토 G35"),
        new Rule("XT2175", "Motorola Moto Tab G70", "모토로라 모토 탭 G70"),

        // ---- Honor phones & tablets ----
        new Rule("PTP-N49", "HONOR Magic7 Pro", "아너 매직7 프로"),
        new Rule("PTP-AN10", "HONOR Magic7 Pro", "아너 매직7 프로"),
        new Rule("BVL-N49", "HONOR Magic6 Pro", "아너 매직6 프로"),
        new Rule("BVL-AN16", "HONOR Magic6 Pro", "아너 매직6 프로"),
        new Rule("FCP-N49", "HONOR Magic V3", "아너 매직 V3"),
        new Rule("FCP-AN10", "HONOR Magic V3", "아너 매직 V3"),
        new Rule("VER-N49", "HONOR Magic V2", "아너 매직 V2"),
        new Rule("VER-AN10", "HONOR Magic V2", "아너 매직 V2"),
        new Rule("FRI-AN00", "HONOR Magic Vs3", "아너 매직 Vs3"),
        new Rule("ELP-NX9", "HONOR 200 Pro", "아너 200 프로"),
        new Rule("ELI-NX9", "HONOR 200", "아너 200"),
        new Rule("AMP-AN00", "HONOR 300 Pro", "아너 300 프로"),
        new Rule("ROD2-W09", "HONOR MagicPad 2", "아너 매직패드 2"),
        new Rule("HEY2-W09", "HONOR Pad 9", "아너 패드 9"),

        // ---- Oppo phones & tablets ----
        new Rule("PKC110", "OPPO Find X8 Pro", "오포 파인드 X8 프로"),
        new Rule("CPH2659", "OPPO Find X8 Pro", "오포 파인드 X8 프로"),
        new Rule("PKB110", "OPPO Find X8", "오포 파인드 X8"),
        new Rule("CPH2651", "OPPO Find X8", "오포 파인드 X8"),
        new Rule("PHY110", "OPPO Find X7 Ultra", "오포 파인드 X7 울트라"),
        new Rule("PHZ110", "OPPO Find X7", "오포 파인드 X7"),
        new Rule("PKH110", "OPPO Find N5", "오포 파인드 N5"),
        new Rule("CPH2671", "OPPO Find N5", "오포 파인드 N5"),
        new Rule("CPH2499", "OPPO Find N3", "오포 파인드 N3"),
        new Rule("CPH2519", "OPPO Find N3 Flip", "오포 파인드 N3 플립"),
        new Rule("CPH2639", "OPPO Reno12 Pro", "오포 리노12 프로"),
        new Rule("CPH2625", "OPPO Reno12", "오포 리노12"),
        new Rule("PKM110", "OPPO Reno13 Pro", "오포 리노13 프로"),
        new Rule("OPD2404", "OPPO Pad 3 Pro", "오포 패드 3 프로"),
        new Rule("OPD2401", "OPPO Pad 3", "오포 패드 3"),
        new Rule("OPD2201", "OPPO Pad 2", "오포 패드 2"),

        // ---- OnePlus phones & tablets ----
        new Rule("CPH2653", "OnePlus 13", "원플러스 13"),
        new Rule("CPH2655", "OnePlus 13", "원플러스 13"),
        new Rule("PJZ110", "OnePlus 13", "원플러스 13"),
        new Rule("CPH2645", "OnePlus 13R", "원플러스 13R"),
        new Rule("CPH2691", "OnePlus 13R", "원플러스 13R"),
        new Rule("CPH2581", "OnePlus 12", "원플러스 12"),
        new Rule("CPH2583", "OnePlus 12", "원플러스 12"),
        new Rule("PJD110", "OnePlus 12", "원플러스 12"),
        new Rule("CPH2611", "OnePlus 12R", "원플러스 12R"),
        new Rule("CPH2609", "OnePlus 12R", "원플러스 12R"),
        new Rule("CPH2449", "OnePlus 11", "원플러스 11"),
        new Rule("CPH2551", "OnePlus Open", "원플러스 오픈"),
        new Rule("CPH2663", "OnePlus Nord 4", "원플러스 노드 4"),
        new Rule("OPD2403", "OnePlus Pad 2", "원플러스 패드 2"),
        new Rule("OPD2203", "OnePlus Pad", "원플러스 패드"),

        // ---- Vivo & iQOO phones & tablets ----
        new Rule("V2413", "vivo X200 Pro", "비보 X200 프로"),
        new Rule("V2415", "vivo X200 Pro mini", "비보 X200 프로 미니"),
        new Rule("V2405", "vivo X200", "비보 X200"),
        new Rule("V2366", "vivo X100 Ultra", "비보 X100 울트라"),
        new Rule("V2324", "vivo X100 Pro", "비보 X100 프로"),
        new Rule("V2309", "vivo X100", "비보 X100"),
        new Rule("V2337", "vivo X Fold3 Pro", "비보 X 폴드3 프로"),
        new Rule("V2303", "vivo X Fold3", "비보 X 폴드3"),
        new Rule("PA2473", "vivo Pad3 Pro", "비보 패드3 프로"),
        new Rule("V2408", "iQOO 13", "iQOO 13"),
        new Rule("I2401", "iQOO 13", "iQOO 13"),
        new Rule("V2307", "iQOO 12", "iQOO 12"),
        new Rule("I2220", "iQOO 12", "iQOO 12"),
        new Rule("V2425", "iQOO Neo10", "iQOO Neo10"),
        new Rule("V2338", "iQOO Neo9", "iQOO Neo9"),
        new Rule("V2361", "iQOO Z9", "iQOO Z9"),
        new Rule("PA2475", "iQOO Pad2 Pro", "iQOO 패드2 프로"),
    };

    private static final Pattern CODE_ONLY = Pattern.compile(
            "\\b(SM-[A-Z0-9-]+|NT[0-9]{3}[A-Z0-9-]*|NP[0-9]{3}[A-Z0-9-]*|XT[0-9]{4}[A-Z0-9-]*|"
                    + "CPH[0-9]{4}|OPD[0-9]{4}|TB[0-9]{3}[A-Z0-9]*|PA[0-9]{4}|V[0-9]{4}[A-Z0-9]*|"
                    + "PK[A-Z0-9]{4,}|PH[YZ][0-9]{3}|PJ[A-Z0-9]{4,}|I[0-9]{4}|"
                    + "(?:2[2-6][0-9]{3}[A-Z0-9]{3,})|(?:1[4-7][ZTU][0-9]{2}[A-Z0-9-]*))\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern LG_GRAM = Pattern.compile("\\b(14|15|16|17)(Z9[0-9][A-Z0-9-]*|T9[0-9][A-Z0-9-]*|U7[0-9][A-Z0-9-]*)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern ASUS_ROG = Pattern.compile("\\b(GA40[0-9][A-Z0-9-]*|GU60[0-9][A-Z0-9-]*|G614[A-Z0-9-]*|G634[A-Z0-9-]*|G814[A-Z0-9-]*|GV[0-9]{3}[A-Z0-9-]*|GZ[0-9]{3}[A-Z0-9-]*)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern ASUS_ZEN = Pattern.compile("\\b(UX[0-9]{4}[A-Z0-9-]*|UM[0-9]{4}[A-Z0-9-]*|S5[0-9]{3}[A-Z0-9-]*|M1[0-9]{3}[A-Z0-9-]*|X1[0-9]{3}[A-Z0-9-]*|FA[0-9]{3}[A-Z0-9-]*|FX[0-9]{3}[A-Z0-9-]*)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern ACER_MODEL = Pattern.compile("\\b(SFG[0-9-]+|SFX[0-9-]+|SFE[0-9-]+|PHN[0-9-]+|PH[0-9]{2,3}[A-Z0-9-]*|ANV?[0-9]{2,3}[A-Z0-9-]*)\\b", Pattern.CASE_INSENSITIVE);

    private static boolean isKorean(Context c) {
        Locale loc = c != null ? c.getResources().getConfiguration().getLocales().get(0) : Locale.getDefault();
        return loc != null && "ko".equalsIgnoreCase(loc.getLanguage());
    }

    /** True for Prism's internal Spotify Web Playback SDK device names ("Prism (...)", "Prism PC (...)"). */
    static boolean isPrismConnectName(String name) {
        if (name == null) return false;
        String s = name.trim().toLowerCase(Locale.US);
        return "prism".equals(s) || s.startsWith("prism (") || s.startsWith("prism pc (") || "prism pc".equals(s);
    }

    /** Strips generic vendor noise and resolves raw hardware product codes to official names. */
    static String resolve(Context c, String rawName, String manufacturer) {
        if (rawName == null) return "";
        String s = rawName.replaceAll("[\\r\\n\\t]+", " ").trim();
        if (s.isEmpty() || "unknown".equalsIgnoreCase(s)) return "";
        boolean ko = isKorean(c);

        // Preserve non-Prism prefix/suffix around an embedded code if needed, or replace known codes directly
        String upper = s.toUpperCase(Locale.US);
        String mfr = manufacturer == null ? "" : manufacturer.trim().toLowerCase(Locale.US);

        // If the entire string (after optional brand prefix like "Samsung SM-S948N") is a known rule prefix, map cleanly
        String stripped = upper.replaceFirst("^(SAMSUNG|XIAOMI|REDMI|POCO|LENOVO|MOTOROLA|MOTO|HONOR|OPPO|ONEPLUS|VIVO|IQOO|LG|HP|ASUS|MSI|ACER)\\s+", "");
        for (Rule r : RULES) {
            if (stripped.startsWith(r.prefix) || upper.contains(r.prefix)) {
                return ko ? r.ko : r.en;
            }
        }

        String family = gamingOrLaptopFamily(upper, ko);
        if (family != null) return family;

        // Friendly manufacturer/family cleanup for laptops reporting raw internal strings (e.g. "Galaxy Book6 Ultra - PVAL")
        s = s.replaceAll("\\s+-\\s+(PVAL|EVT|DVT|PVT|MP).*$", "").trim();
        String brand = laptopBrandName(upper, ko, s, mfr);
        if (brand != null) return brand;

        // If caller supplied a raw model code not yet listed and we know manufacturer, avoid ugly duplicate prefixes
        if (CODE_ONLY.matcher(s).matches() && !mfr.isEmpty() && !s.toLowerCase(Locale.US).startsWith(mfr)) {
            return Character.toUpperCase(mfr.charAt(0)) + mfr.substring(1) + " " + s;
        }
        return s;
    }

    private static String gamingOrLaptopFamily(String upper, boolean ko) {
        Matcher lm = LG_GRAM.matcher(upper);
        if (lm.find()) {
            String sz = lm.group(1);
            String series = lm.group(2);
            if (series.startsWith("U")) return (ko ? "LG 울트라PC " : "LG UltraPC ") + sz;
            if (series.startsWith("T")) return (ko ? "LG 그램 360 " : "LG gram 360 ") + sz;
            return (ko ? "LG 그램 " : "LG gram ") + sz;
        }
        Matcher rm = ASUS_ROG.matcher(upper);
        if (rm.find()) {
            String code = rm.group(1);
            if (code.startsWith("GA") || code.startsWith("GU")) return "ASUS ROG Zephyrus";
            if (code.startsWith("GV") || code.startsWith("GZ")) return "ASUS ROG Flow";
            return "ASUS ROG Strix";
        }
        Matcher zm = ASUS_ZEN.matcher(upper);
        if (zm.find()) {
            String code = zm.group(1);
            if (code.startsWith("UX") || code.startsWith("UM")) return "ASUS Zenbook";
            if (code.startsWith("FA") || code.startsWith("FX")) return "ASUS TUF Gaming";
            return "ASUS Vivobook";
        }
        Matcher am = ACER_MODEL.matcher(upper);
        if (am.find()) {
            String code = am.group(1);
            if (code.startsWith("SF")) return "Acer Swift";
            if (code.startsWith("PH")) return "Acer Predator Helios";
            return "Acer Nitro";
        }
        return null;
    }

    private static String laptopBrandName(String upper, boolean ko, String s, String mfr) {
        if (upper.contains("GALAXY BOOK")) {
            return ko ? s.replaceFirst("(?i)^Samsung\\s+", "").replaceFirst("(?i)Galaxy Book", "갤럭시 북").replaceFirst("(?i)\\bUltra\\b", "울트라").replaceFirst("(?i)\\bPro\\b", "프로") : s;
        }
        if (upper.contains("LENOVO") || mfr.contains("lenovo") || upper.contains("THINKPAD") || upper.contains("LEGION") || upper.contains("YOGA") || upper.contains("IDEAPAD")) {
            if (upper.contains("THINKPAD")) return s.replaceFirst("(?i)^Lenovo\\s+", "Lenovo ").trim();
            if (upper.contains("LEGION")) return s;
            if (upper.contains("YOGA")) return s;
            if (upper.contains("IDEAPAD")) return s;
        }
        if ((upper.contains("HP ") || mfr.contains("hp") || mfr.contains("hewlett"))
                && (upper.contains("SPECTRE") || upper.contains("OMNIBOOK") || upper.contains("ENVY") || upper.contains("ELITEBOOK") || upper.contains("PROBOOK") || upper.contains("OMEN") || upper.contains("VICTUS") || upper.contains("PAVILION"))) {
            return s;
        }
        if ((upper.contains("MSI") || mfr.contains("micro-star") || mfr.contains("msi"))
                && (upper.contains("STEALTH") || upper.contains("RAIDER") || upper.contains("TITAN") || upper.contains("VECTOR") || upper.contains("KATANA") || upper.contains("PRESTIGE") || upper.contains("SUMMIT") || upper.contains("MODERN") || upper.contains("CLAW"))) {
            return s;
        }
        return null;
    }

    private static volatile String cachedLocalName;
    private static volatile String cachedLocalLang = "";

    /** Official local device name for Android (cached per language to avoid main-thread Settings IPC). */
    /** The automatic name (system device name / model), ignoring a name the user set for Override. */
    static String localDeviceNameAuto(Context c) {
        return autoName(c);
    }

    static String localDeviceName(Context c) {
        // B1A3: a name the user gave this device for Override wins over everything else
        if (c != null) {
            try {
                String own = MainActivity.prefs(c).getString(OverrideService.PREF_OWN_NAME, "");
                if (own != null && !own.trim().isEmpty()) return own.trim();
            } catch (Throwable ignored) {}
        }
        return autoName(c);
    }

    private static String autoName(Context c) {
        String lang = Locale.getDefault().getLanguage();
        if (cachedLocalName != null && lang.equals(cachedLocalLang)) return cachedLocalName;
        String custom = null;
        if (c != null) {
            try { custom = Settings.Global.getString(c.getContentResolver(), Settings.Global.DEVICE_NAME); } catch (Throwable ignored) {}
            if (custom == null || custom.trim().isEmpty()) {
                try { custom = Settings.Secure.getString(c.getContentResolver(), "bluetooth_name"); } catch (Throwable ignored) {}
            }
        }
        String mfr = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim();
        String model = Build.MODEL == null ? "" : Build.MODEL.trim();
        String result = "Prism Android";
        if (custom != null && !custom.trim().isEmpty() && !"unknown".equalsIgnoreCase(custom.trim())) {
            String resolvedCustom = resolve(c, custom, mfr);
            if (!resolvedCustom.isEmpty()) result = resolvedCustom;
        } else if (!model.isEmpty() && !"robolectric".equalsIgnoreCase(model)) {
            String resolvedModel = resolve(c, model, mfr);
            if (!resolvedModel.isEmpty()) result = resolvedModel;
        }
        cachedLocalLang = lang;
        cachedLocalName = result;
        return result;
    }
}

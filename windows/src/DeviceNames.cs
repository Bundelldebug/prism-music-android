using System;
using System.Collections.Generic;
using System.Globalization;
using System.Text.RegularExpressions;
using Microsoft.Win32;

namespace PrismPC
{
    /// <summary>
    /// Resolves raw Windows BIOS/SMBIOS product strings and mobile hardware codes (Samsung, Xiaomi, Lenovo,
    /// Motorola, Honor, Oppo, OnePlus, Vivo, iQOO, LG, HP, ASUS, MSI, Acer) into official marketing names.
    /// </summary>
    public static class DeviceNames
    {
        struct PrefixRule
        {
            public string Prefix;
            public string En;
            public string Ko;
            public PrefixRule(string prefix, string en, string ko) { Prefix = prefix; En = en; Ko = ko; }
        }

        static readonly PrefixRule[] Rules = new[]
        {
            // Samsung Galaxy S series
            new PrefixRule("SM-S948", "Galaxy S26 Ultra", "갤럭시 S26 울트라"),
            new PrefixRule("SM-S946", "Galaxy S26+", "갤럭시 S26+"),
            new PrefixRule("SM-S941", "Galaxy S26", "갤럭시 S26"),
            new PrefixRule("SM-S938", "Galaxy S25 Ultra", "갤럭시 S25 울트라"),
            new PrefixRule("SM-S937", "Galaxy S25 Edge", "갤럭시 S25 엣지"),
            new PrefixRule("SM-S936", "Galaxy S25+", "갤럭시 S25+"),
            new PrefixRule("SM-S931", "Galaxy S25", "갤럭시 S25"),
            new PrefixRule("SM-S928", "Galaxy S24 Ultra", "갤럭시 S24 울트라"),
            new PrefixRule("SM-S926", "Galaxy S24+", "갤럭시 S24+"),
            new PrefixRule("SM-S921", "Galaxy S24", "갤럭시 S24"),
            new PrefixRule("SM-S721", "Galaxy S24 FE", "갤럭시 S24 FE"),
            new PrefixRule("SM-S918", "Galaxy S23 Ultra", "갤럭시 S23 울트라"),
            new PrefixRule("SM-S916", "Galaxy S23+", "갤럭시 S23+"),
            new PrefixRule("SM-S911", "Galaxy S23", "갤럭시 S23"),
            new PrefixRule("SM-S711", "Galaxy S23 FE", "갤럭시 S23 FE"),
            new PrefixRule("SM-S908", "Galaxy S22 Ultra", "갤럭시 S22 울트라"),
            new PrefixRule("SM-S906", "Galaxy S22+", "갤럭시 S22+"),
            new PrefixRule("SM-S901", "Galaxy S22", "갤럭시 S22"),
            new PrefixRule("SM-G998", "Galaxy S21 Ultra", "갤럭시 S21 울트라"),
            new PrefixRule("SM-G996", "Galaxy S21+", "갤럭시 S21+"),
            new PrefixRule("SM-G991", "Galaxy S21", "갤럭시 S21"),
            new PrefixRule("SM-G990", "Galaxy S21 FE", "갤럭시 S21 FE"),
            new PrefixRule("SM-G988", "Galaxy S20 Ultra", "갤럭시 S20 울트라"),
            new PrefixRule("SM-G986", "Galaxy S20+", "갤럭시 S20+"),
            new PrefixRule("SM-G981", "Galaxy S20", "갤럭시 S20"),

            // Samsung Galaxy Z / Note / A
            new PrefixRule("SM-F966", "Galaxy Z Fold7", "갤럭시 Z 폴드7"),
            new PrefixRule("SM-F958", "Galaxy Z Fold Special Edition", "갤럭시 Z 폴드 스페셜 에디션"),
            new PrefixRule("SM-F956", "Galaxy Z Fold6", "갤럭시 Z 폴드6"),
            new PrefixRule("SM-F946", "Galaxy Z Fold5", "갤럭시 Z 폴드5"),
            new PrefixRule("SM-F936", "Galaxy Z Fold4", "갤럭시 Z 폴드4"),
            new PrefixRule("SM-F926", "Galaxy Z Fold3", "갤럭시 Z 폴드3"),
            new PrefixRule("SM-F916", "Galaxy Z Fold2", "갤럭시 Z 폴드2"),
            new PrefixRule("SM-F766", "Galaxy Z Flip7", "갤럭시 Z 플립7"),
            new PrefixRule("SM-F741", "Galaxy Z Flip6", "갤럭시 Z 플립6"),
            new PrefixRule("SM-F731", "Galaxy Z Flip5", "갤럭시 Z 플립5"),
            new PrefixRule("SM-F721", "Galaxy Z Flip4", "갤럭시 Z 플립4"),
            new PrefixRule("SM-F711", "Galaxy Z Flip3", "갤럭시 Z 플립3"),
            new PrefixRule("SM-N986", "Galaxy Note20 Ultra", "갤럭시 노트20 울트라"),
            new PrefixRule("SM-N981", "Galaxy Note20", "갤럭시 노트20"),
            new PrefixRule("SM-A566", "Galaxy A56 5G", "갤럭시 A56 5G"),
            new PrefixRule("SM-A556", "Galaxy A55 5G", "갤럭시 A55 5G"),
            new PrefixRule("SM-A546", "Galaxy A54 5G", "갤럭시 A54 5G"),
            new PrefixRule("SM-A366", "Galaxy A36 5G", "갤럭시 A36 5G"),
            new PrefixRule("SM-A356", "Galaxy A35 5G", "갤럭시 A35 5G"),
            new PrefixRule("SM-A346", "Galaxy A34 5G", "갤럭시 A34 5G"),
            new PrefixRule("SM-A256", "Galaxy A25 5G", "갤럭시 A25 5G"),

            // Samsung Galaxy Tab
            new PrefixRule("SM-X93", "Galaxy Tab S11 Ultra", "갤럭시 탭 S11 울트라"),
            new PrefixRule("SM-X83", "Galaxy Tab S11+", "갤럭시 탭 S11+"),
            new PrefixRule("SM-X73", "Galaxy Tab S11", "갤럭시 탭 S11"),
            new PrefixRule("SM-X92", "Galaxy Tab S10 Ultra", "갤럭시 탭 S10 울트라"),
            new PrefixRule("SM-X82", "Galaxy Tab S10+", "갤럭시 탭 S10+"),
            new PrefixRule("SM-X62", "Galaxy Tab S10 FE+", "갤럭시 탭 S10 FE+"),
            new PrefixRule("SM-X52", "Galaxy Tab S10 FE", "갤럭시 탭 S10 FE"),
            new PrefixRule("SM-X91", "Galaxy Tab S9 Ultra", "갤럭시 탭 S9 울트라"),
            new PrefixRule("SM-X81", "Galaxy Tab S9+", "갤럭시 탭 S9+"),
            new PrefixRule("SM-X71", "Galaxy Tab S9", "갤럭시 탭 S9"),
            new PrefixRule("SM-X61", "Galaxy Tab S9 FE+", "갤럭시 탭 S9 FE+"),
            new PrefixRule("SM-X51", "Galaxy Tab S9 FE", "갤럭시 탭 S9 FE"),
            new PrefixRule("SM-X90", "Galaxy Tab S8 Ultra", "갤럭시 탭 S8 울트라"),
            new PrefixRule("SM-X80", "Galaxy Tab S8+", "갤럭시 탭 S8+"),
            new PrefixRule("SM-X70", "Galaxy Tab S8", "갤럭시 탭 S8"),
            new PrefixRule("SM-X21", "Galaxy Tab A9+", "갤럭시 탭 A9+"),
            new PrefixRule("SM-X11", "Galaxy Tab A9", "갤럭시 탭 A9"),

            // Samsung Galaxy Book
            new PrefixRule("NT960", "Galaxy Book Ultra/Pro 16", "갤럭시 북 울트라/프로 16"),
            new PrefixRule("NP960", "Galaxy Book Ultra/Pro 16", "갤럭시 북 울트라/프로 16"),
            new PrefixRule("960X", "Galaxy Book Ultra/Pro 16", "갤럭시 북 울트라/프로 16"),
            new PrefixRule("NT950", "Galaxy Book Pro 360", "갤럭시 북 프로 360"),
            new PrefixRule("NP950", "Galaxy Book Pro 360", "갤럭시 북 프로 360"),
            new PrefixRule("950X", "Galaxy Book Pro 360", "갤럭시 북 프로 360"),
            new PrefixRule("NT940", "Galaxy Book Pro 14", "갤럭시 북 프로 14"),
            new PrefixRule("NP940", "Galaxy Book Pro 14", "갤럭시 북 프로 14"),
            new PrefixRule("940X", "Galaxy Book Pro 14", "갤럭시 북 프로 14"),
            new PrefixRule("NT750", "Galaxy Book", "갤럭시 북"),
            new PrefixRule("NP750", "Galaxy Book", "갤럭시 북"),
            new PrefixRule("750X", "Galaxy Book", "갤럭시 북"),

            // Xiaomi / Redmi / POCO
            new PrefixRule("25010PN30", "Xiaomi 15 Ultra", "샤오미 15 울트라"),
            new PrefixRule("24129PN74", "Xiaomi 15", "샤오미 15"),
            new PrefixRule("24116PN5B", "Xiaomi 15 Pro", "샤오미 15 프로"),
            new PrefixRule("24030PN60", "Xiaomi 14 Ultra", "샤오미 14 울트라"),
            new PrefixRule("23116PN5B", "Xiaomi 14 Pro", "샤오미 14 프로"),
            new PrefixRule("23127PN0C", "Xiaomi 14", "샤오미 14"),
            new PrefixRule("2407FPN8E", "Xiaomi 14T Pro", "샤오미 14T 프로"),
            new PrefixRule("2406APNFAG", "Xiaomi 14T", "샤오미 14T"),
            new PrefixRule("2210132", "Xiaomi 13 Pro", "샤오미 13 프로"),
            new PrefixRule("2211133", "Xiaomi 13", "샤오미 13"),
            new PrefixRule("2405CPX3D", "Xiaomi MIX Flip", "샤오미 MIX 플립"),
            new PrefixRule("24072PX77C", "Xiaomi MIX Fold 4", "샤오미 MIX 폴드 4"),
            new PrefixRule("24090RA29", "Redmi Note 14 Pro+", "레드미 노트 14 프로+"),
            new PrefixRule("24115RA8E", "Redmi Note 14 Pro", "레드미 노트 14 프로"),
            new PrefixRule("2312DRA50", "Redmi Note 13 Pro", "레드미 노트 13 프로"),
            new PrefixRule("24069PC21", "POCO F6", "POCO F6"),
            new PrefixRule("2409FPCC4", "POCO X7", "POCO X7"),
            new PrefixRule("2410CRP4C", "Xiaomi Pad 7 Pro", "샤오미 패드 7 프로"),
            new PrefixRule("24091RPAD", "Xiaomi Pad 7", "샤오미 패드 7"),
            new PrefixRule("24018RPAC", "Xiaomi Pad 6S Pro", "샤오미 패드 6S 프로"),
            new PrefixRule("23043RP34", "Xiaomi Pad 6", "샤오미 패드 6"),
            new PrefixRule("2405CRPFD", "Redmi Pad Pro", "레드미 패드 프로"),

            // Lenovo phones & tablets
            new PrefixRule("TB321FU", "Lenovo Legion Tab (Y700)", "레노버 리전 탭 (Y700)"),
            new PrefixRule("TB320FC", "Lenovo Legion Y700", "레노버 리전 Y700"),
            new PrefixRule("TB373FU", "Lenovo Idea Tab Pro", "레노버 아이디어 탭 프로"),
            new PrefixRule("TB371FC", "Lenovo Xiaoxin Pad Pro 12.7", "레노버 샤오신 패드 프로 12.7"),
            new PrefixRule("TB351FU", "Lenovo Tab M11", "레노버 탭 M11"),
            new PrefixRule("TB350FU", "Lenovo Tab P12", "레노버 탭 P12"),
            new PrefixRule("TB570FU", "Lenovo Tab Extreme", "레노버 탭 익스트림"),

            // Motorola
            new PrefixRule("XT2551", "Motorola Razr 60 Ultra", "모토로라 레이저 60 울트라"),
            new PrefixRule("XT2553", "Motorola Razr 60", "모토로라 레이저 60"),
            new PrefixRule("XT2451", "Motorola Razr 50 Ultra", "모토로라 레이저 50 울트라"),
            new PrefixRule("XT2453", "Motorola Razr 50", "모토로라 레이저 50"),
            new PrefixRule("XT2321", "Motorola Razr 40 Ultra", "모토로라 레이저 40 울트라"),
            new PrefixRule("XT2401", "Motorola Edge 50 Ultra", "모토로라 엣지 50 울트라"),
            new PrefixRule("XT2403", "Motorola Edge 50 Pro", "모토로라 엣지 50 프로"),
            new PrefixRule("XT2427", "Motorola Edge 50 Neo", "모토로라 엣지 50 네오"),
            new PrefixRule("XT2405", "Motorola Edge 50 Fusion", "모토로라 엣지 50 퓨전"),
            new PrefixRule("XT2431", "Motorola Moto G85", "모토로라 모토 G85"),
            new PrefixRule("XT2417", "Motorola Moto G55", "모토로라 모토 G55"),
            new PrefixRule("XT2415", "Motorola Moto G35", "모토로라 모토 G35"),
            new PrefixRule("XT2175", "Motorola Moto Tab G70", "모토로라 모토 탭 G70"),

            // Honor
            new PrefixRule("PTP-N49", "HONOR Magic7 Pro", "아너 매직7 프로"),
            new PrefixRule("PTP-AN10", "HONOR Magic7 Pro", "아너 매직7 프로"),
            new PrefixRule("BVL-N49", "HONOR Magic6 Pro", "아너 매직6 프로"),
            new PrefixRule("BVL-AN16", "HONOR Magic6 Pro", "아너 매직6 프로"),
            new PrefixRule("FCP-N49", "HONOR Magic V3", "아너 매직 V3"),
            new PrefixRule("FCP-AN10", "HONOR Magic V3", "아너 매직 V3"),
            new PrefixRule("VER-N49", "HONOR Magic V2", "아너 매직 V2"),
            new PrefixRule("VER-AN10", "HONOR Magic V2", "아너 매직 V2"),
            new PrefixRule("FRI-AN00", "HONOR Magic Vs3", "아너 매직 Vs3"),
            new PrefixRule("ELP-NX9", "HONOR 200 Pro", "아너 200 프로"),
            new PrefixRule("ELI-NX9", "HONOR 200", "아너 200"),
            new PrefixRule("AMP-AN00", "HONOR 300 Pro", "아너 300 프로"),
            new PrefixRule("ROD2-W09", "HONOR MagicPad 2", "아너 매직패드 2"),
            new PrefixRule("HEY2-W09", "HONOR Pad 9", "아너 패드 9"),

            // Oppo
            new PrefixRule("PKC110", "OPPO Find X8 Pro", "오포 파인드 X8 프로"),
            new PrefixRule("CPH2659", "OPPO Find X8 Pro", "오포 파인드 X8 프로"),
            new PrefixRule("PKB110", "OPPO Find X8", "오포 파인드 X8"),
            new PrefixRule("CPH2651", "OPPO Find X8", "오포 파인드 X8"),
            new PrefixRule("PHY110", "OPPO Find X7 Ultra", "오포 파인드 X7 울트라"),
            new PrefixRule("PHZ110", "OPPO Find X7", "오포 파인드 X7"),
            new PrefixRule("PKH110", "OPPO Find N5", "오포 파인드 N5"),
            new PrefixRule("CPH2671", "OPPO Find N5", "오포 파인드 N5"),
            new PrefixRule("CPH2499", "OPPO Find N3", "오포 파인드 N3"),
            new PrefixRule("CPH2519", "OPPO Find N3 Flip", "오포 파인드 N3 플립"),
            new PrefixRule("CPH2639", "OPPO Reno12 Pro", "오포 리노12 프로"),
            new PrefixRule("CPH2625", "OPPO Reno12", "오포 리노12"),
            new PrefixRule("PKM110", "OPPO Reno13 Pro", "오포 리노13 프로"),
            new PrefixRule("OPD2404", "OPPO Pad 3 Pro", "오포 패드 3 프로"),
            new PrefixRule("OPD2401", "OPPO Pad 3", "오포 패드 3"),
            new PrefixRule("OPD2201", "OPPO Pad 2", "오포 패드 2"),

            // OnePlus
            new PrefixRule("CPH2653", "OnePlus 13", "원플러스 13"),
            new PrefixRule("CPH2655", "OnePlus 13", "원플러스 13"),
            new PrefixRule("PJZ110", "OnePlus 13", "원플러스 13"),
            new PrefixRule("CPH2645", "OnePlus 13R", "원플러스 13R"),
            new PrefixRule("CPH2691", "OnePlus 13R", "원플러스 13R"),
            new PrefixRule("CPH2581", "OnePlus 12", "원플러스 12"),
            new PrefixRule("CPH2583", "OnePlus 12", "원플러스 12"),
            new PrefixRule("PJD110", "OnePlus 12", "원플러스 12"),
            new PrefixRule("CPH2611", "OnePlus 12R", "원플러스 12R"),
            new PrefixRule("CPH2609", "OnePlus 12R", "원플러스 12R"),
            new PrefixRule("CPH2449", "OnePlus 11", "원플러스 11"),
            new PrefixRule("CPH2551", "OnePlus Open", "원플러스 오픈"),
            new PrefixRule("CPH2663", "OnePlus Nord 4", "원플러스 노드 4"),
            new PrefixRule("OPD2403", "OnePlus Pad 2", "원플러스 패드 2"),
            new PrefixRule("OPD2203", "OnePlus Pad", "원플러스 패드"),

            // Vivo & iQOO
            new PrefixRule("V2413", "vivo X200 Pro", "비보 X200 프로"),
            new PrefixRule("V2415", "vivo X200 Pro mini", "비보 X200 프로 미니"),
            new PrefixRule("V2405", "vivo X200", "비보 X200"),
            new PrefixRule("V2366", "vivo X100 Ultra", "비보 X100 울트라"),
            new PrefixRule("V2324", "vivo X100 Pro", "비보 X100 프로"),
            new PrefixRule("V2309", "vivo X100", "비보 X100"),
            new PrefixRule("V2337", "vivo X Fold3 Pro", "비보 X 폴드3 프로"),
            new PrefixRule("V2303", "vivo X Fold3", "비보 X 폴드3"),
            new PrefixRule("PA2473", "vivo Pad3 Pro", "비보 패드3 프로"),
            new PrefixRule("V2408", "iQOO 13", "iQOO 13"),
            new PrefixRule("I2401", "iQOO 13", "iQOO 13"),
            new PrefixRule("V2307", "iQOO 12", "iQOO 12"),
            new PrefixRule("I2220", "iQOO 12", "iQOO 12"),
            new PrefixRule("V2425", "iQOO Neo10", "iQOO Neo10"),
            new PrefixRule("V2338", "iQOO Neo9", "iQOO Neo9"),
            new PrefixRule("V2361", "iQOO Z9", "iQOO Z9"),
            new PrefixRule("PA2475", "iQOO Pad2 Pro", "iQOO 패드2 프로"),
        };

        static readonly Regex RxLgGram = new Regex(@"\b(14|15|16|17)(Z9[0-9][A-Z0-9-]*|T9[0-9][A-Z0-9-]*|U7[0-9][A-Z0-9-]*)\b", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        static readonly Regex RxAsusRog = new Regex(@"\b(GA40[0-9][A-Z0-9-]*|GU60[0-9][A-Z0-9-]*|G614[A-Z0-9-]*|G634[A-Z0-9-]*|G814[A-Z0-9-]*|GV[0-9]{3}[A-Z0-9-]*|GZ[0-9]{3}[A-Z0-9-]*)\b", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        static readonly Regex RxAsusZen = new Regex(@"\b(UX[0-9]{4}[A-Z0-9-]*|UM[0-9]{4}[A-Z0-9-]*|S5[0-9]{3}[A-Z0-9-]*|M1[0-9]{3}[A-Z0-9-]*|X1[0-9]{3}[A-Z0-9-]*|FA[0-9]{3}[A-Z0-9-]*|FX[0-9]{3}[A-Z0-9-]*)\b", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        static readonly Regex RxAcer = new Regex(@"\b(SFG[0-9-]+|SFX[0-9-]+|SFE[0-9-]+|PHN[0-9-]+|PH[0-9]{2,3}[A-Z0-9-]*|ANV?[0-9]{2,3}[A-Z0-9-]*)\b", RegexOptions.IgnoreCase | RegexOptions.Compiled);

        static string cachedLocal;

        public static bool IsKoreanLocale()
        {
            try
            {
                return string.Equals(CultureInfo.CurrentUICulture.TwoLetterISOLanguageName, "ko", StringComparison.OrdinalIgnoreCase);
            }
            catch { return true; }
        }

        public static string ResolveFriendlyName(string rawName, string manufacturer = "")
        {
            if (string.IsNullOrWhiteSpace(rawName)) return "";
            string s = Regex.Replace(rawName, @"[\r\n\t]+", " ").Trim();
            s = Regex.Replace(s, @"\s+-\s+(PVAL|EVT|DVT|PVT|MP).*$", "", RegexOptions.IgnoreCase).Trim();
            if (string.IsNullOrEmpty(s)) return "";
            bool ko = IsKoreanLocale();
            string upper = s.ToUpperInvariant();
            string stripped = Regex.Replace(upper, @"^(SAMSUNG|XIAOMI|REDMI|POCO|LENOVO|MOTOROLA|MOTO|HONOR|OPPO|ONEPLUS|VIVO|IQOO|LG|HP|ASUS|MSI|ACER)\s+", "");

            foreach (PrefixRule r in Rules)
            {
                if (stripped.StartsWith(r.Prefix, StringComparison.Ordinal) || upper.Contains(r.Prefix))
                    return ko ? r.Ko : r.En;
            }

            Match lm = RxLgGram.Match(upper);
            if (lm.Success)
            {
                string sz = lm.Groups[1].Value, ser = lm.Groups[2].Value;
                if (ser.StartsWith("U")) return (ko ? "LG 울트라PC " : "LG UltraPC ") + sz;
                if (ser.StartsWith("T")) return (ko ? "LG 그램 360 " : "LG gram 360 ") + sz;
                return (ko ? "LG 그램 " : "LG gram ") + sz;
            }
            Match rm = RxAsusRog.Match(upper);
            if (rm.Success)
            {
                string c = rm.Groups[1].Value;
                if (c.StartsWith("GA") || c.StartsWith("GU")) return "ASUS ROG Zephyrus";
                if (c.StartsWith("GV") || c.StartsWith("GZ")) return "ASUS ROG Flow";
                return "ASUS ROG Strix";
            }
            Match zm = RxAsusZen.Match(upper);
            if (zm.Success)
            {
                string c = zm.Groups[1].Value;
                if (c.StartsWith("UX") || c.StartsWith("UM")) return "ASUS Zenbook";
                if (c.StartsWith("FA") || c.StartsWith("FX")) return "ASUS TUF Gaming";
                return "ASUS Vivobook";
            }
            Match am = RxAcer.Match(upper);
            if (am.Success)
            {
                string c = am.Groups[1].Value;
                if (c.StartsWith("SF")) return "Acer Swift";
                if (c.StartsWith("PH")) return "Acer Predator Helios";
                return "Acer Nitro";
            }

            if (upper.Contains("GALAXY BOOK"))
            {
                if (!ko) return s;
                string k = Regex.Replace(s, @"^Samsung\s+", "", RegexOptions.IgnoreCase);
                k = Regex.Replace(k, @"\bGalaxy Book", "갤럭시 북", RegexOptions.IgnoreCase);
                k = Regex.Replace(k, @"\bUltra\b", "울트라", RegexOptions.IgnoreCase);
                k = Regex.Replace(k, @"\bPro\b", "프로", RegexOptions.IgnoreCase);
                return k.Trim();
            }
            return s;
        }

        public static string GetLocalOfficialName()
        {
            if (!string.IsNullOrEmpty(cachedLocal)) return cachedLocal;
            try
            {
                using (RegistryKey key = Registry.LocalMachine.OpenSubKey(@"HARDWARE\DESCRIPTION\System\BIOS"))
                {
                    if (key != null)
                    {
                        string mfr = Convert.ToString(key.GetValue("SystemManufacturer") ?? "").Trim();
                        string prod = Convert.ToString(key.GetValue("SystemProductName") ?? "").Trim();
                        string fam = Convert.ToString(key.GetValue("SystemFamily") ?? "").Trim();
                        string ver = Convert.ToString(key.GetValue("SystemVersion") ?? "").Trim();
                        string board = Convert.ToString(key.GetValue("BaseBoardProduct") ?? "").Trim();

                        string mLow = mfr.ToLowerInvariant();
                        // Lenovo puts marketing name (e.g. "ThinkPad X1 Carbon Gen 12" / "Yoga Pro 9") in SystemVersion / SystemFamily
                        string raw = prod;
                        if (mLow.Contains("lenovo") && !string.IsNullOrEmpty(ver) && !ver.Equals("Lenovo Product", StringComparison.OrdinalIgnoreCase))
                            raw = ver;
                        else if (IsPlaceholder(prod) && !IsPlaceholder(fam))
                            raw = fam;
                        else if (IsPlaceholder(prod) && !IsPlaceholder(board))
                            raw = board;

                        if (!IsPlaceholder(raw))
                        {
                            string resolved = ResolveFriendlyName(raw, mfr);
                            if (!string.IsNullOrEmpty(resolved))
                            {
                                // Ensure laptop brand prefix if friendly name lacks it
                                string rl = resolved.ToLowerInvariant();
                                if (mLow.Contains("lg electronics") && !rl.Contains("lg")) resolved = "LG " + resolved;
                                else if ((mLow.Contains("hp") || mLow.Contains("hewlett")) && !rl.StartsWith("hp")) resolved = "HP " + resolved;
                                else if (mLow.Contains("lenovo") && !rl.Contains("lenovo")) resolved = "Lenovo " + resolved;
                                else if (mLow.Contains("asus") && !rl.Contains("asus")) resolved = "ASUS " + resolved;
                                else if ((mLow.Contains("micro-star") || mLow.Contains("msi")) && !rl.Contains("msi")) resolved = "MSI " + resolved;
                                else if (mLow.Contains("acer") && !rl.Contains("acer")) resolved = "Acer " + resolved;
                                cachedLocal = resolved;
                                return cachedLocal;
                            }
                        }
                    }
                }
            }
            catch { }
            cachedLocal = Environment.MachineName;
            return cachedLocal;
        }

        static bool IsPlaceholder(string s)
        {
            if (string.IsNullOrWhiteSpace(s)) return true;
            string l = s.Trim().ToLowerInvariant();
            return l.Contains("to be filled") || l.Contains("default string") || l == "system product name" || l == "none";
        }
    }
}

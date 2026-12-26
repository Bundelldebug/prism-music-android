using System;
using System.Collections;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Web.Script.Serialization;

namespace PrismPC
{
    public sealed class ApiException : Exception
    {
        public ApiException(string msg) : base(msg) { }
    }

    public static class Json
    {
        static readonly JavaScriptSerializer js = Make();
        static JavaScriptSerializer Make()
        {
            JavaScriptSerializer j = new JavaScriptSerializer();
            j.MaxJsonLength = int.MaxValue;
            j.RecursionLimit = 256;
            return j;
        }

        public static string Stringify(object o) { return js.Serialize(o); }

        public static Dictionary<string, object> Parse(string s)
        {
            if (string.IsNullOrEmpty(s)) return new Dictionary<string, object>();
            return js.Deserialize<Dictionary<string, object>>(s) ?? new Dictionary<string, object>();
        }

        public static object ParseAny(string s)
        {
            if (string.IsNullOrEmpty(s)) return null;
            return js.DeserializeObject(s);
        }

        public static string Str(Dictionary<string, object> m, string k, string defVal = "")
        {
            object v;
            if (m != null && m.TryGetValue(k, out v) && v != null)
                return Convert.ToString(v, CultureInfo.InvariantCulture);
            return defVal;
        }

        public static int Int(Dictionary<string, object> m, string k, int defVal = 0)
        {
            object v;
            if (m != null && m.TryGetValue(k, out v) && v != null)
            {
                try { return Convert.ToInt32(v, CultureInfo.InvariantCulture); } catch { }
            }
            return defVal;
        }

        public static long Long(Dictionary<string, object> m, string k, long defVal = 0)
        {
            object v;
            if (m != null && m.TryGetValue(k, out v) && v != null)
            {
                try { return Convert.ToInt64(v, CultureInfo.InvariantCulture); } catch { }
            }
            return defVal;
        }

        public static double Num(Dictionary<string, object> m, string k, double defVal = 0)
        {
            object v;
            if (m != null && m.TryGetValue(k, out v) && v != null)
            {
                try { return Convert.ToDouble(v, CultureInfo.InvariantCulture); } catch { }
            }
            return defVal;
        }

        public static bool Bool(Dictionary<string, object> m, string k, bool defVal = false)
        {
            object v;
            if (m != null && m.TryGetValue(k, out v) && v is bool) return (bool)v;
            return defVal;
        }

        public static Dictionary<string, object> Obj(Dictionary<string, object> m, string k)
        {
            object v;
            if (m != null && m.TryGetValue(k, out v)) return v as Dictionary<string, object>;
            return null;
        }

        public static ArrayList Arr(Dictionary<string, object> m, string k)
        {
            object v;
            if (m != null && m.TryGetValue(k, out v))
            {
                ArrayList a = v as ArrayList;
                if (a != null) return a;
                object[] arr = v as object[];
                if (arr != null) return new ArrayList(arr);
            }
            return new ArrayList();
        }
    }

    /// <summary>
    /// Windows DPAPI encrypted credential vault + persistent JSON state store.
    /// </summary>
    public static class Vault
    {
        static readonly byte[] Entropy = Encoding.UTF8.GetBytes("PrismPC_DPAPI_v9529_OneUIBook");
        static readonly object Sync = new object();
        static Dictionary<string, string> secrets;

        static string VaultFile { get { return Path.Combine(Program.DataDir, "vault.dat"); } }

        static void EnsureLoaded()
        {
            if (secrets != null) return;
            secrets = new Dictionary<string, string>(StringComparer.Ordinal);
            try
            {
                if (!File.Exists(VaultFile)) return;
                byte[] encrypted = File.ReadAllBytes(VaultFile);
                byte[] dec = ProtectedData.Unprotect(encrypted, Entropy, DataProtectionScope.CurrentUser);
                Dictionary<string, object> raw = Json.Parse(Encoding.UTF8.GetString(dec));
                foreach (KeyValuePair<string, object> entry in raw)
                {
                    if (entry.Value != null) secrets[entry.Key] = Convert.ToString(entry.Value, CultureInfo.InvariantCulture);
                }
            }
            catch
            {
                secrets = new Dictionary<string, string>(StringComparer.Ordinal);
            }
        }

        static void SaveSecrets()
        {
            try
            {
                Directory.CreateDirectory(Program.DataDir);
                byte[] plain = Encoding.UTF8.GetBytes(Json.Stringify(secrets));
                byte[] encrypted = ProtectedData.Protect(plain, Entropy, DataProtectionScope.CurrentUser);
                string tempFile = VaultFile + ".tmp";
                File.WriteAllBytes(tempFile, encrypted);
                ReplaceFile(tempFile, VaultFile);
            }
            catch { }
        }

        public static string GetSecret(string key)
        {
            if (string.IsNullOrEmpty(key)) return "";
            lock (Sync)
            {
                EnsureLoaded();
                string v;
                return secrets.TryGetValue(key, out v) ? (v ?? "") : "";
            }
        }

        public static void SetSecret(string key, string val)
        {
            if (string.IsNullOrEmpty(key)) return;
            lock (Sync)
            {
                EnsureLoaded();
                if (string.IsNullOrEmpty(val)) secrets.Remove(key);
                else secrets[key] = val;
                SaveSecrets();
            }
        }

        public static bool HasSecret(string key)
        {
            return !string.IsNullOrEmpty(GetSecret(key));
        }

        static readonly object StoreSync = new object();

        /// <summary>Puts the finished file in place in one step: there is no moment without the old or the new one.</summary>
        static void ReplaceFile(string finished, string path)
        {
            if (!File.Exists(path)) { File.Move(finished, path); return; }
            try { File.Replace(finished, path, null); }
            catch (IOException) { File.Copy(finished, path, true); File.Delete(finished); }
        }

        public static string ReadStoreFile(string name, string fallback)
        {
            try
            {
                string safe = SanitizeName(name);
                string path = Path.Combine(Program.DataDir, safe + ".json");
                if (!File.Exists(path)) return fallback;
                string text = null;
                for (int tries = 0; text == null; tries++)
                {
                    // B1E1: a virus scanner or backup program may hold the file for a moment; "nothing here" would be saved over it
                    try { text = File.ReadAllText(path, Encoding.UTF8); }
                    catch (IOException) { if (tries >= 20) throw; System.Threading.Thread.Sleep(50); }
                }
                if (Unreadable(text)) File.Copy(path, path + ".damaged-" + DateTime.Now.ToString("yyyyMMddHHmmss"), true);
                return text;
            }
            catch { return fallback; }
        }

        /// <summary>The app starts such a store empty and saves over it, so what is left of it is kept beside it.</summary>
        static bool Unreadable(string text)
        {
            string t = text.Trim('\uFEFF', '\0', ' ', '\r', '\n', '\t');
            return text.Length > 0 && !(t.StartsWith("{") && t.EndsWith("}") || t.StartsWith("[") && t.EndsWith("]"));
        }

        public static bool WriteStoreFile(string name, string content)
        {
            try
            {
                Directory.CreateDirectory(Program.DataDir);
                string safe = SanitizeName(name);
                string path = Path.Combine(Program.DataDir, safe + ".json");
                string tempFile = path + ".tmp";
                lock (StoreSync)
                {
                    File.WriteAllText(tempFile, content ?? "{}", new UTF8Encoding(false));
                    ReplaceFile(tempFile, path);
                }
                return true;
            }
            catch { return false; }
        }

        static string SanitizeName(string name)
        {
            StringBuilder sb = new StringBuilder();
            foreach (char ch in (name ?? "store"))
            {
                if (char.IsLetterOrDigit(ch) || ch == '_' || ch == '-') sb.Append(ch);
            }
            return sb.Length > 0 ? sb.ToString() : "store";
        }
    }
}

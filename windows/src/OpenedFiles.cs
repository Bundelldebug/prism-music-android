using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text;
using Microsoft.Win32;

namespace PrismPC
{
    /// <summary>
    /// 9.5 B1E7: music files opened with Prism. Explorer starts one program per selected file, so each one leaves its paths
    /// in a folder and the running window collects them all.
    /// </summary>
    public static class OpenedFiles
    {
        const string ProgId = "OneUIBookPrism.Audio";
        const string Capabilities = @"Software\OneUIBook\Prism\Capabilities";
        static readonly TimeSpan KeptFor = TimeSpan.FromMinutes(1);

        static string Inbox { get { return Path.Combine(Program.DataDir, "opened"); } }

        public static bool IsMusic(string path)
        {
            try { return Directory.Exists(path) || (File.Exists(path) && Library.IsAudioFile(path)); }
            catch { return false; }
        }

        public static void Leave(IList<string> paths)
        {
            if (paths.Count == 0) return;
            try
            {
                Directory.CreateDirectory(Inbox);
                string name = Path.Combine(Inbox, DateTime.UtcNow.Ticks + "-" + System.Diagnostics.Process.GetCurrentProcess().Id);
                File.WriteAllLines(name + ".tmp", paths, new UTF8Encoding(false));
                File.Move(name + ".tmp", name + ".txt");
            }
            catch { }
        }

        /// <summary>Everything left so far, in the order of the file names as Explorer shows them.</summary>
        public static string[] Collect()
        {
            List<string> paths = new List<string>();
            if (!Directory.Exists(Inbox)) return new string[0];
            foreach (string note in Directory.GetFiles(Inbox, "*.txt"))
            {
                try
                {
                    if (DateTime.UtcNow - File.GetLastWriteTimeUtc(note) < KeptFor) paths.AddRange(File.ReadAllLines(note, Encoding.UTF8));
                    File.Delete(note);
                }
                catch { }
            }
            string[] found = paths.Distinct(StringComparer.OrdinalIgnoreCase).Where(IsMusic).ToArray();
            Array.Sort(found, StrCmpLogicalW);
            return found;
        }

        [DllImport("shlwapi.dll", CharSet = CharSet.Unicode)]
        static extern int StrCmpLogicalW(string a, string b);

        [DllImport("shell32.dll")]
        static extern void SHChangeNotify(int what, uint flags, IntPtr a, IntPtr b);

        /// <summary>Puts Prism on the "Open with" list of music files. Which program opens them by default stays the user's choice.</summary>
        public static void Register(string appName)
        {
            try
            {
                string exe = System.Windows.Forms.Application.ExecutablePath;
                if (!File.Exists(Path.Combine(Path.GetDirectoryName(exe), "Uninstall.exe"))) return;   // only the installed copy
                string command = "\"" + exe + "\" \"%1\"";
                using (RegistryKey now = Registry.CurrentUser.OpenSubKey(@"Software\Classes\" + ProgId + @"\shell\open\command"))
                    if (now != null && command.Equals(now.GetValue("") as string, StringComparison.OrdinalIgnoreCase)) return;
                Describe(@"Software\Classes\" + ProgId, exe, command);
                Describe(@"Software\Classes\Applications\Prism.exe", exe, command);
                using (RegistryKey app = Registry.CurrentUser.CreateSubKey(@"Software\Classes\Applications\Prism.exe")) app.SetValue("FriendlyAppName", appName);
                using (RegistryKey about = Registry.CurrentUser.CreateSubKey(Capabilities))
                {
                    about.SetValue("ApplicationName", appName);
                    about.SetValue("ApplicationDescription", appName);
                }
                foreach (string ext in Library.AudioExtensions)
                {
                    SetEmpty(@"Software\Classes\" + ext + @"\OpenWithProgids", ProgId);
                    SetEmpty(@"Software\Classes\Applications\Prism.exe\SupportedTypes", ext);
                    using (RegistryKey types = Registry.CurrentUser.CreateSubKey(Capabilities + @"\FileAssociations")) types.SetValue(ext, ProgId);
                }
                using (RegistryKey apps = Registry.CurrentUser.CreateSubKey(@"Software\RegisteredApplications")) apps.SetValue("OneUIBookPrism", Capabilities);
                SHChangeNotify(0x08000000 /* SHCNE_ASSOCCHANGED */, 0, IntPtr.Zero, IntPtr.Zero);
            }
            catch { }
        }

        static void Describe(string key, string exe, string command)
        {
            using (RegistryKey icon = Registry.CurrentUser.CreateSubKey(key + @"\DefaultIcon")) icon.SetValue("", "\"" + exe + "\",0");
            using (RegistryKey open = Registry.CurrentUser.CreateSubKey(key + @"\shell\open\command")) open.SetValue("", command);
        }

        static void SetEmpty(string key, string name)
        {
            using (RegistryKey k = Registry.CurrentUser.CreateSubKey(key)) k.SetValue(name, "");
        }
    }
}

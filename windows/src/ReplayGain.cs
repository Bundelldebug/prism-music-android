using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Text;

namespace PrismPC
{
    /// <summary>
    /// B1B8: the loudness values taggers write into music files (ID3v2 TXXX, APEv2, Vorbis comments in FLAC / Ogg / Opus,
    /// iTunes atoms in MP4). The Windows counterpart of Android's ReplayGain.java; local.js turns them into a volume.
    /// </summary>
    public static class ReplayGain
    {
        const int MaxBlock = 4 * 1024 * 1024;

        public sealed class Tags
        {
            public double? Track, Album;
            public bool Any { get { return Track.HasValue || Album.HasValue; } }
        }

        public static Tags Read(string path)
        {
            Tags tags = new Tags();
            double? rt, ra;
            if (NativeRust.TryReadReplayGain(path, out rt, out ra))
            {
                tags.Track = rt;
                tags.Album = ra;
                return tags;
            }
            try
            {
                using (FileStream f = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite)) Read(f, tags);
            }
            catch { }
            return tags;
        }

        static void Read(Stream f, Tags tags)
        {
            long start = 0;
            byte[] h = Bytes(f, 0, 12);
            if (h.Length < 12) return;
            if (Starts(h, 0, "ID3"))
            {
                int size = Syncsafe(h, 6);
                Id3(Bytes(f, 0, Math.Min(size + 10, MaxBlock)), tags);
                start = size + 10L + ((h[5] & 0x10) != 0 ? 10 : 0);
                h = Bytes(f, start, 12);
            }
            if (Starts(h, 0, "fLaC")) Flac(f, start + 4, tags);
            else if (Starts(h, 0, "OggS")) Ogg(f, start, tags);
            else if (Starts(h, 4, "ftyp")) Mp4(f, 0, f.Length, 0, tags);
            if (!tags.Any) Ape(f, tags);
        }

        static void Take(string name, string value, Tags tags)
        {
            string n = name.Trim().ToLowerInvariant();
            bool album = n.EndsWith("album_gain");
            if (!album && !n.EndsWith("track_gain")) return;
            double db;
            string v = value.ToLowerInvariant().Replace("db", "").Replace(',', '.').Trim();
            if (!double.TryParse(v, NumberStyles.Float, CultureInfo.InvariantCulture, out db)) return;
            // Opus: 1/256 dB towards -23 LUFS; ReplayGain aims at -18
            if (n.StartsWith("r128_")) db = db / 256 + 5;
            else if (!n.StartsWith("replaygain_")) return;
            if (!(Math.Abs(db) <= 60)) return;
            if (album) { if (!tags.Album.HasValue) tags.Album = db; }
            else if (!tags.Track.HasValue) tags.Track = db;
        }

        static void Id3(byte[] b, Tags tags)
        {
            int ver = b[3], p = 10;
            if (ver < 2 || ver > 4) return;
            if ((b[5] & 0x80) != 0 && ver < 4) b = Unsync(b);
            if ((b[5] & 0x40) != 0 && ver > 2 && p + 4 <= b.Length) p += ver == 4 ? Syncsafe(b, p) : 4 + Be32(b, p);
            int head = ver == 2 ? 6 : 10;
            while (p >= 10 && p + head <= b.Length && b[p] != 0)
            {
                int size = ver == 2 ? b[p + 3] << 16 | b[p + 4] << 8 | b[p + 5] : ver == 4 ? Syncsafe(b, p + 4) : Be32(b, p + 4);
                int body = p + head;
                if (size <= 0 || size > b.Length - body) return;
                if (Starts(b, p, ver == 2 ? "TXX" : "TXXX"))
                {
                    int skip = ver == 4 && (b[p + 9] & 1) != 0 && size > 4 ? 4 : 0;
                    UserText(b, body + skip, size - skip, tags);
                }
                p = body + size;
            }
        }

        /// <summary>encoding, description, 0, value</summary>
        static void UserText(byte[] b, int at, int size, Tags tags)
        {
            if (size < 3) return;
            int enc = b[at], end = at + size, wide = enc == 1 || enc == 2 ? 2 : 1, z = at + 1;
            while (z + wide <= end && (b[z] != 0 || wide == 2 && b[z + 1] != 0)) z += wide;
            if (z + wide > end) return;
            Take(Text(b, at + 1, z - at - 1, enc), Text(b, z + wide, end - z - wide, enc).Split('\0')[0], tags);
        }

        static string Text(byte[] b, int at, int size, int enc)
        {
            if (enc == 1 && size >= 2 && b[at] == 0xFE && b[at + 1] == 0xFF) return Encoding.BigEndianUnicode.GetString(b, at + 2, size - 2);
            if (enc == 1 && size >= 2 && b[at] == 0xFF && b[at + 1] == 0xFE) return Encoding.Unicode.GetString(b, at + 2, size - 2);
            Encoding e = enc == 1 ? Encoding.Unicode : enc == 2 ? Encoding.BigEndianUnicode : Encoding.UTF8;
            return e.GetString(b, at, size);
        }

        static byte[] Unsync(byte[] b)
        {
            MemoryStream o = new MemoryStream(b.Length);
            o.Write(b, 0, 10);
            for (int i = 10; i < b.Length; i++)
            {
                o.WriteByte(b[i]);
                if (b[i] == 0xFF && i + 1 < b.Length && b[i + 1] == 0) i++;
            }
            return o.ToArray();
        }

        static void Flac(Stream f, long p, Tags tags)
        {
            for (int blocks = 0; blocks < 128; blocks++)
            {
                byte[] h = Bytes(f, p, 4);
                if (h.Length < 4) return;
                int size = h[1] << 16 | h[2] << 8 | h[3];
                if ((h[0] & 0x7F) == 4) { Comments(Bytes(f, p + 4, Math.Min(size, MaxBlock)), 0, tags); return; }
                if ((h[0] & 0x80) != 0) return;
                p += 4L + size;
            }
        }

        /// <summary>Vorbis comment block: vendor, count, then "NAME=value" with little-endian lengths.</summary>
        static void Comments(byte[] b, int p, Tags tags)
        {
            if (p + 4 > b.Length) return;
            long at = p + 4L + BitConverter.ToUInt32(b, p);
            if (at + 4 > b.Length) return;
            long n = BitConverter.ToUInt32(b, (int)at);
            at += 4;
            for (long i = 0; i < n && at + 4 <= b.Length; i++)
            {
                long len = BitConverter.ToUInt32(b, (int)at);
                at += 4;
                if (at + len > b.Length) return;
                if (len < 256)
                {
                    string s = Encoding.UTF8.GetString(b, (int)at, (int)len);
                    int eq = s.IndexOf('=');
                    if (eq > 0) Take(s.Substring(0, eq), s.Substring(eq + 1), tags);
                }
                at += len;
            }
        }

        /// <summary>The second packet of the first stream holds the comments; it may span many pages when it carries a cover.</summary>
        static void Ogg(Stream f, long p, Tags tags)
        {
            MemoryStream packet = new MemoryStream();
            int number = 0;
            for (int pages = 0; pages < 2000 && packet.Length < MaxBlock; pages++)
            {
                byte[] h = Bytes(f, p, 27);
                if (h.Length < 27 || !Starts(h, 0, "OggS")) return;
                byte[] lace = Bytes(f, p + 27, h[26]);
                int total = 0, at = 0;
                foreach (byte s in lace) total += s;
                byte[] body = Bytes(f, p + 27 + lace.Length, total);
                foreach (byte s in lace)
                {
                    if (at + s > body.Length) return;
                    if (number == 1) packet.Write(body, at, s);
                    at += s;
                    if (s == 255) continue;
                    if (number++ == 1)
                    {
                        byte[] c = packet.ToArray();
                        if (Starts(c, 0, "OpusTags")) Comments(c, 8, tags);
                        else if (Starts(c, 1, "vorbis")) Comments(c, 7, tags);
                        return;
                    }
                }
                p += 27L + lace.Length + total;
            }
        }

        static readonly string[] Mp4Path = { "moov", "udta", "meta", "ilst" };

        /// <summary>moov / udta / meta / ilst / ---- : a "name" and a "data" atom side by side.</summary>
        static void Mp4(Stream f, long p, long end, int depth, Tags tags)
        {
            for (int n = 0; p + 8 <= end && n < 4000; n++)
            {
                byte[] h = Bytes(f, p, 16);
                if (h.Length < 8) return;
                long size = (uint)Be32(h, 0);
                int head = 8;
                if (size == 1 && h.Length == 16) { size = (long)(uint)Be32(h, 8) << 32 | (uint)Be32(h, 12); head = 16; }
                else if (size == 0) size = end - p;
                if (size < head || size > end - p) return;
                if (depth < 4 && Starts(h, 4, Mp4Path[depth]))
                {
                    Mp4(f, p + head + (depth == 2 ? 4 : 0), p + size, depth + 1, tags);
                    if (depth == 0) return;
                }
                else if (depth == 4 && Starts(h, 4, "----") && size < 4096) Freeform(Bytes(f, p + head, (int)size - head), tags);
                p += size;
            }
        }

        static void Freeform(byte[] b, Tags tags)
        {
            string name = null, value = null;
            for (int p = 0; p + 8 <= b.Length; )
            {
                int size = Be32(b, p);
                if (size < 12 || size > b.Length - p) return;
                if (Starts(b, p + 4, "name")) name = Encoding.UTF8.GetString(b, p + 12, size - 12);
                else if (Starts(b, p + 4, "data") && size > 16) value = Encoding.UTF8.GetString(b, p + 16, size - 16);
                p += size;
            }
            if (name != null && value != null) Take(name, value, tags);
        }

        /// <summary>APEv2 at the end of the file (mp3gain and others), possibly in front of an ID3v1 tag.</summary>
        static void Ape(Stream f, Tags tags)
        {
            long end = f.Length;
            byte[] foot = Bytes(f, end - 32, 32);
            if (!Starts(foot, 0, "APETAGEX"))
            {
                if (!Starts(Bytes(f, end - 128, 3), 0, "TAG")) return;
                end -= 128;
                foot = Bytes(f, end - 32, 32);
                if (!Starts(foot, 0, "APETAGEX")) return;
            }
            long size = BitConverter.ToUInt32(foot, 12);
            if (size < 32 || size > MaxBlock || size > end) return;
            byte[] b = Bytes(f, end - size, (int)size - 32);
            for (int p = 0; p + 9 < b.Length; )
            {
                long len = BitConverter.ToUInt32(b, p);
                int z = p + 8;
                while (z < b.Length && b[z] != 0) z++;
                if (z + 1 + len > b.Length) return;
                if (len < 64) Take(Encoding.ASCII.GetString(b, p + 8, z - p - 8), Encoding.UTF8.GetString(b, z + 1, (int)len), tags);
                p = z + 1 + (int)len;
            }
        }

        /// <summary>Up to n bytes at a place in the file; shorter at its end.</summary>
        static byte[] Bytes(Stream f, long at, int n)
        {
            if (at < 0 || n <= 0 || at >= f.Length) return new byte[0];
            byte[] b = new byte[(int)Math.Min(n, f.Length - at)];
            f.Position = at;
            int got = 0;
            for (int r; got < b.Length && (r = f.Read(b, got, b.Length - got)) > 0; ) got += r;
            if (got < b.Length) Array.Resize(ref b, got);
            return b;
        }

        static bool Starts(byte[] b, int at, string s)
        {
            if (at + s.Length > b.Length) return false;
            for (int i = 0; i < s.Length; i++) if (b[at + i] != (byte)s[i]) return false;
            return true;
        }

        static int Be32(byte[] b, int p) { return b[p] << 24 | b[p + 1] << 16 | b[p + 2] << 8 | b[p + 3]; }
        static int Syncsafe(byte[] b, int p) { return (b[p] & 127) << 21 | (b[p + 1] & 127) << 14 | (b[p + 2] & 127) << 7 | b[p + 3] & 127; }
    }
}

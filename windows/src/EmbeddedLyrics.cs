using System;
using System.Collections.Generic;
using System.IO;
using System.Text;

namespace PrismPC
{
    /// <summary>
    /// B1C1: reads sidecar .lrc files next to an audio file and embedded lyrics tags
    /// (ID3v2 USLT/SYLT, FLAC/Ogg/Opus Vorbis comments LYRICS/UNSYNCEDLYRICS/SYNCEDLYRICS, MP4 ©lyr).
    /// </summary>
    public static class EmbeddedLyrics
    {
        const int MaxBytes = 512 * 1024;
        const int MaxTagBlock = 4 * 1024 * 1024;

        public static object ReadByIdRaw(string id)
        {
            string path = null;
            if (!string.IsNullOrEmpty(id)) Library.Paths.TryGetValue(id, out path);
            if (string.IsNullOrEmpty(path) || !File.Exists(path))
                return new Dictionary<string, object> { { "ok", false } };
            string rustJson = NativeRust.ReadEmbeddedLyricsJson(path);
            if (!string.IsNullOrEmpty(rustJson)) return new RawJsonResult(rustJson);
            return ReadFile(path);
        }

        public static Dictionary<string, object> ReadById(string id)
        {
            string path = null;
            if (!string.IsNullOrEmpty(id)) Library.Paths.TryGetValue(id, out path);
            if (string.IsNullOrEmpty(path) || !File.Exists(path))
                return new Dictionary<string, object> { { "ok", false } };
            return ReadFile(path);
        }

        public static Dictionary<string, object> ReadFile(string path)
        {
            try
            {
                string side = ReadSidecar(path);
                if (!string.IsNullOrWhiteSpace(side))
                    return new Dictionary<string, object> { { "ok", true }, { "text", side }, { "kind", "sidecar" } };

                using (FileStream fs = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite))
                {
                    string emb = ReadStream(fs);
                    if (!string.IsNullOrWhiteSpace(emb))
                        return new Dictionary<string, object> { { "ok", true }, { "text", emb }, { "kind", "embedded" } };
                }
            }
            catch { }
            return new Dictionary<string, object> { { "ok", false } };
        }

        static string ReadSidecar(string audioPath)
        {
            string dir = Path.GetDirectoryName(audioPath) ?? "";
            string stem = Path.GetFileNameWithoutExtension(audioPath);
            string[] candidates = { Path.Combine(dir, stem + ".lrc"), Path.Combine(dir, stem + ".LRC") };
            foreach (string c in candidates)
            {
                if (!File.Exists(c)) continue;
                FileInfo fi = new FileInfo(c);
                if (fi.Length == 0 || fi.Length > MaxBytes) continue;
                return DecodeText(File.ReadAllBytes(c));
            }
            return null;
        }

        static string DecodeText(byte[] data)
        {
            if (data.Length >= 2 && data[0] == 0xFF && data[1] == 0xFE)
                return Encoding.Unicode.GetString(data, 2, data.Length - 2);
            if (data.Length >= 2 && data[0] == 0xFE && data[1] == 0xFF)
                return Encoding.BigEndianUnicode.GetString(data, 2, data.Length - 2);
            try { return new UTF8Encoding(false, true).GetString(data).TrimStart('\uFEFF'); }
            catch { return Encoding.GetEncoding(949).GetString(data); }
        }

        static string ReadStream(Stream f)
        {
            if (f.Length < 12) return null;
            long start = 0;
            byte[] h = Bytes(f, 0, 12);
            if (h.Length < 12) return null;
            if (Starts(h, 0, "ID3"))
            {
                int size = Syncsafe(h, 6);
                string res = Id3(Bytes(f, 0, Math.Min(size + 10, MaxTagBlock)));
                if (!string.IsNullOrWhiteSpace(res)) return res;
                start = size + 10L + ((h[5] & 0x10) != 0 ? 10 : 0);
                h = Bytes(f, start, 12);
            }
            if (Starts(h, 0, "fLaC")) return Flac(f, start + 4);
            if (Starts(h, 0, "OggS")) return Ogg(f, start);
            if (Starts(h, 4, "ftyp")) return Mp4(f, 0, f.Length, 0);
            return null;
        }

        static string Id3(byte[] b)
        {
            if (b.Length < 10) return null;
            int ver = b[3], p = 10;
            if (ver < 2 || ver > 4) return null;
            if ((b[5] & 0x80) != 0 && ver < 4) b = Unsync(b);
            if ((b[5] & 0x40) != 0 && ver > 2 && p + 4 <= b.Length) p += ver == 4 ? Syncsafe(b, p) : 4 + Be32(b, p);
            int head = ver == 2 ? 6 : 10;
            string unsynced = null;
            while (p >= 10 && p + head <= b.Length && b[p] != 0)
            {
                int size = ver == 2 ? b[p + 3] << 16 | b[p + 4] << 8 | b[p + 5]
                    : ver == 4 ? Syncsafe(b, p + 4) : Be32(b, p + 4);
                int body = p + head;
                if (size <= 0 || size > b.Length - body) break;
                bool isSylt = Starts(b, p, ver == 2 ? "SLT" : "SYLT");
                bool isUslt = Starts(b, p, ver == 2 ? "ULT" : "USLT");
                if (isSylt || isUslt)
                {
                    byte[] frame;
                    int fAt, fSize;
                    bool frameUnsync = ver == 4 && (b[p + 9] & 0x02) != 0;
                    int dataLenSkip = ver == 4 && (b[p + 9] & 1) != 0 && size > 4 ? 4 : 0;
                    if (frameUnsync)
                    {
                        byte[] raw = UnsyncBytes(b, body, size);
                        frame = raw;
                        fAt = Math.Min(dataLenSkip, raw.Length);
                        fSize = Math.Max(0, raw.Length - fAt);
                    }
                    else
                    {
                        frame = b;
                        fAt = body + dataLenSkip;
                        fSize = size - dataLenSkip;
                    }
                    if (isSylt)
                    {
                        string s = ParseSylt(frame, fAt, fSize);
                        if (!string.IsNullOrWhiteSpace(s)) return s;
                    }
                    else if (unsynced == null)
                    {
                        unsynced = ParseUslt(frame, fAt, fSize);
                    }
                }
                p = body + size;
            }
            return unsynced;
        }

        static string ParseUslt(byte[] b, int at, int size)
        {
            if (size < 5) return null;
            int enc = b[at], end = at + size, wide = (enc == 1 || enc == 2) ? 2 : 1;
            int z = at + 4;
            while (z + wide <= end && !IsZero(b, z, wide)) z += wide;
            int start = z + wide;
            if (start >= end) return null;
            return Text(b, start, end - start, enc).Trim();
        }

        static string ParseSylt(byte[] b, int at, int size)
        {
            if (size < 8) return null;
            int enc = b[at], timeFmt = b[at + 4], end = at + size;
            if (timeFmt != 2) return null;
            int wide = (enc == 1 || enc == 2) ? 2 : 1;
            int p = at + 6;
            int utf16Endian = enc == 2 ? 2 : 0; // 0 = undecided, 1 = LE, 2 = BE
            if (enc == 1 && p + 2 <= end)
            {
                if (b[p] == 0xFE && b[p + 1] == 0xFF) utf16Endian = 2;
                else if (b[p] == 0xFF && b[p + 1] == 0xFE) utf16Endian = 1;
            }
            while (p + wide <= end && !IsZero(b, p, wide)) p += wide;
            p += wide;
            StringBuilder sb = new StringBuilder();
            StringBuilder line = new StringBuilder();
            while (p + wide + 4 <= end)
            {
                int start = p;
                while (p + wide <= end && !IsZero(b, p, wide)) p += wide;
                if (p + wide + 4 > end) break;
                int tokLen = p - start;
                if (enc == 1 && tokLen >= 2)
                {
                    if (b[start] == 0xFE && b[start + 1] == 0xFF) utf16Endian = 2;
                    else if (b[start] == 0xFF && b[start + 1] == 0xFE) utf16Endian = 1;
                }
                int useEnc = enc == 1 ? (utf16Endian == 2 ? 2 : 1) : enc;
                int tokStart = start;
                if (enc == 1 && tokLen >= 2 && ((b[start] == 0xFE && b[start + 1] == 0xFF) || (b[start] == 0xFF && b[start + 1] == 0xFE)))
                {
                    tokStart += 2;
                    tokLen -= 2;
                }
                string tok = Text(b, tokStart, tokLen, useEnc);
                p += wide;
                uint ms = (uint)Be32(b, p);
                p += 4;
                if (tok.StartsWith("\n") || tok.StartsWith("\r"))
                {
                    if (line.Length > 0) { sb.Append(line).Append('\n'); line.Length = 0; }
                    tok = tok.Replace("\r", "").Replace("\n", "");
                }
                if (line.Length == 0)
                {
                    line.AppendFormat("[{0:00}:{1:00}.{2:00}]", ms / 60000, (ms / 1000) % 60, (ms % 1000) / 10);
                }
                line.Append(tok);
                if (tok.EndsWith("\n") || tok.EndsWith("\r"))
                {
                    sb.Append(line.ToString().Replace("\r", "").Replace("\n", "")).Append('\n');
                    line.Length = 0;
                }
            }
            if (line.Length > 0) sb.Append(line);
            return sb.ToString().Trim();
        }

        static string Flac(Stream f, long p)
        {
            for (int blocks = 0; blocks < 128; blocks++)
            {
                byte[] h = Bytes(f, p, 4);
                if (h.Length < 4) return null;
                int size = h[1] << 16 | h[2] << 8 | h[3];
                if ((h[0] & 0x7F) == 4) return Comments(Bytes(f, p + 4, Math.Min(size, MaxTagBlock)), 0);
                if ((h[0] & 0x80) != 0) return null;
                p += 4L + size;
            }
            return null;
        }

        static string Comments(byte[] b, int p)
        {
            if (p + 4 > b.Length) return null;
            long at = p + 4L + BitConverter.ToUInt32(b, p);
            if (at + 4 > b.Length) return null;
            long n = BitConverter.ToUInt32(b, (int)at);
            at += 4;
            string fallback = null;
            for (long i = 0; i < n && at + 4 <= b.Length; i++)
            {
                long len = BitConverter.ToUInt32(b, (int)at);
                at += 4;
                if (at + len > b.Length) return fallback;
                if (len > 0 && len <= MaxBytes)
                {
                    string s = Encoding.UTF8.GetString(b, (int)at, (int)len);
                    int eq = s.IndexOf('=');
                    if (eq > 0)
                    {
                        string k = s.Substring(0, eq).Trim().ToLowerInvariant();
                        string v = s.Substring(eq + 1).Trim();
                        if (k == "syncedlyrics") return v;
                        if (k == "lyrics" || k == "unsyncedlyrics")
                        {
                            if (v.IndexOf('[') >= 0 && v.IndexOf(':') > v.IndexOf('[')) return v;
                            if (fallback == null && v.Length > 0) fallback = v;
                        }
                    }
                }
                at += len;
            }
            return fallback;
        }

        static string Ogg(Stream f, long p)
        {
            MemoryStream packet = new MemoryStream();
            int number = 0;
            for (int pages = 0; pages < 2000 && packet.Length < MaxTagBlock; pages++)
            {
                byte[] h = Bytes(f, p, 27);
                if (h.Length < 27 || !Starts(h, 0, "OggS")) return null;
                byte[] lace = Bytes(f, p + 27, h[26]);
                int total = 0, at = 0;
                foreach (byte s in lace) total += s;
                byte[] body = Bytes(f, p + 27 + lace.Length, total);
                foreach (byte s in lace)
                {
                    if (at + s > body.Length) return null;
                    if (number == 1) packet.Write(body, at, s);
                    at += s;
                    if (s == 255) continue;
                    if (number++ == 1)
                    {
                        byte[] c = packet.ToArray();
                        if (Starts(c, 0, "OpusTags")) return Comments(c, 8);
                        if (Starts(c, 1, "vorbis")) return Comments(c, 7);
                        return null;
                    }
                }
                p += 27L + lace.Length + total;
            }
            return null;
        }

        static readonly string[] Mp4Path = { "moov", "udta", "meta", "ilst" };

        static string Mp4(Stream f, long p, long end, int depth)
        {
            for (int n = 0; p + 8 <= end && n < 4000; n++)
            {
                byte[] h = Bytes(f, p, 16);
                if (h.Length < 8) return null;
                long size = (uint)Be32(h, 0);
                int head = 8;
                if (size == 1 && h.Length == 16) { size = (long)(uint)Be32(h, 8) << 32 | (uint)Be32(h, 12); head = 16; }
                else if (size == 0) size = end - p;
                if (size < head || size > end - p) return null;
                if (depth < 4 && Starts(h, 4, Mp4Path[depth]))
                {
                    string res = Mp4(f, p + head + (depth == 2 ? 4 : 0), p + size, depth + 1);
                    if (res != null) return res;
                    if (depth == 0) return null;
                }
                else if (depth == 4 && h[4] == 0xA9 && h[5] == 'l' && h[6] == 'y' && h[7] == 'r' && size < MaxBytes)
                {
                    byte[] b = Bytes(f, p + head, (int)size - head);
                    for (int q = 0; q + 8 <= b.Length; )
                    {
                        int ds = Be32(b, q);
                        if (ds < 16 || ds > b.Length - q) break;
                        if (Starts(b, q + 4, "data"))
                        {
                            string text = Encoding.UTF8.GetString(b, q + 16, ds - 16).Trim();
                            if (text.Length > 0) return text;
                        }
                        q += ds;
                    }
                }
                p += size;
            }
            return null;
        }

        static bool IsZero(byte[] b, int p, int wide) { return wide == 2 ? (b[p] == 0 && b[p + 1] == 0) : (b[p] == 0); }

        static string Text(byte[] b, int at, int size, int enc)
        {
            if (enc == 1 && size >= 2 && b[at] == 0xFE && b[at + 1] == 0xFF) return Encoding.BigEndianUnicode.GetString(b, at + 2, size - 2);
            if (enc == 1 && size >= 2 && b[at] == 0xFF && b[at + 1] == 0xFE) return Encoding.Unicode.GetString(b, at + 2, size - 2);
            if (enc != 1 && enc != 2 && enc != 3) return Legacy(b, at, size);
            Encoding e = enc == 1 ? Encoding.Unicode : enc == 2 ? Encoding.BigEndianUnicode : Encoding.UTF8;
            return e.GetString(b, at, size);
        }

        /// <summary>B1E1: text that calls itself Latin-1; the same rules as decode_legacy in the Rust scanner.</summary>
        static string Legacy(byte[] b, int at, int size)
        {
            int end = at + size;
            while (end > at && b[end - 1] == 0) end--;
            int pairs = 0, hangul = 0, i = at;
            bool letters = false;
            while (i < end)
            {
                byte c = b[i];
                if (c < 0x80) { letters |= c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z'; i++; continue; }
                pairs++;
                if (c >= 0xB0 && c <= 0xC8 && i + 1 < end && b[i + 1] >= 0xA1) hangul++;
                i += 2;
            }
            if (pairs > 0)
            {
                try { return new UTF8Encoding(false, true).GetString(b, at, end - at); } catch (ArgumentException) { }
                if (hangul * 2 >= pairs && (hangul >= 2 || hangul == 1 && !letters))
                    try { return Encoding.GetEncoding(949, EncoderFallback.ExceptionFallback, DecoderFallback.ExceptionFallback).GetString(b, at, end - at - (i > end ? 1 : 0)); }
                    catch (ArgumentException) { }
            }
            return Encoding.GetEncoding("ISO-8859-1").GetString(b, at, end - at);
        }

        static byte[] UnsyncBytes(byte[] b, int at, int size)
        {
            MemoryStream o = new MemoryStream(size);
            int end = Math.Min(b.Length, at + size);
            for (int i = at; i < end; i++)
            {
                o.WriteByte(b[i]);
                if (b[i] == 0xFF && i + 1 < end && b[i + 1] == 0) i++;
            }
            return o.ToArray();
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

        static byte[] Bytes(Stream f, long at, int n)
        {
            if (at < 0 || n <= 0 || at >= f.Length) return new byte[0];
            f.Position = at;
            byte[] buf = new byte[(int)Math.Min(n, f.Length - at)];
            int got = 0;
            while (got < buf.Length) { int r = f.Read(buf, got, buf.Length - got); if (r <= 0) break; got += r; }
            return buf;
        }

        static bool Starts(byte[] b, int at, string s)
        {
            if (at < 0 || at + s.Length > b.Length) return false;
            for (int i = 0; i < s.Length; i++) if (b[at + i] != (byte)s[i]) return false;
            return true;
        }

        static int Be32(byte[] b, int p) { return b[p] << 24 | b[p + 1] << 16 | b[p + 2] << 8 | b[p + 3]; }
        static int Syncsafe(byte[] b, int p) { return (b[p] & 127) << 21 | (b[p + 1] & 127) << 14 | (b[p + 2] & 127) << 7 | b[p + 3] & 127; }
    }
}

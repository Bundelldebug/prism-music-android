//! Zero-dependency pure-Rust multi-threaded audio scanner for Prism PC.
//! Produces track JSON 100% compatible with Library.cs (same SHA-1 ID, Windows FILETIME mtime ticks,
//! exact FLAC/WAV/MP3/M4A/Ogg/Opus format & ReplayGain & embedded JPEG cover extraction).

mod extra;

use std::fs::{self, File};
use std::io::{Read, Seek, SeekFrom};
use std::path::{Path, PathBuf};
use std::slice;
use std::thread;
use std::time::UNIX_EPOCH;

// Windows .NET DateTime.UtcNow.Ticks epoch difference from Unix epoch (1970-01-01) in 100ns ticks.
const DOTNET_UNIX_EPOCH_TICKS: i64 = 621_355_968_000_000_000;
const MAX_TAG_BLOCK: usize = 4 * 1024 * 1024;
const MAX_ART_BYTES: usize = 16 * 1024 * 1024;
const FOLDER_COVERS: &[&str] = &[
    "cover.jpg", "folder.jpg", "front.jpg", "album.jpg", "artwork.jpg",
];

// ------------------------------------------------------------------ SHA-1 (matches Library.IdOf)
fn sha1_digest(data: &[u8]) -> [u8; 20] {
    let mut h0: u32 = 0x67452301;
    let mut h1: u32 = 0xEFCDAB89;
    let mut h2: u32 = 0x98BADCFE;
    let mut h3: u32 = 0x10325476;
    let mut h4: u32 = 0xC3D2E1F0;

    let bit_len = (data.len() as u64) * 8;
    let mut msg = Vec::with_capacity(data.len() + 72);
    msg.extend_from_slice(data);
    msg.push(0x80);
    while (msg.len() % 64) != 56 {
        msg.push(0);
    }
    msg.extend_from_slice(&bit_len.to_be_bytes());

    let mut w = [0u32; 80];
    for chunk in msg.chunks_exact(64) {
        for i in 0..16 {
            w[i] = u32::from_be_bytes([
                chunk[i * 4],
                chunk[i * 4 + 1],
                chunk[i * 4 + 2],
                chunk[i * 4 + 3],
            ]);
        }
        for i in 16..80 {
            w[i] = (w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16]).rotate_left(1);
        }
        let (mut a, mut b, mut c, mut d, mut e) = (h0, h1, h2, h3, h4);
        for i in 0..80 {
            let (f, k) = match i {
                0..=19 => ((b & c) | ((!b) & d), 0x5A827999u32),
                20..=39 => (b ^ c ^ d, 0x6ED9EBA1u32),
                40..=59 => ((b & c) | (b & d) | (c & d), 0x8F1BBCDCu32),
                _ => (b ^ c ^ d, 0xCA62C1D6u32),
            };
            let temp = a
                .rotate_left(5)
                .wrapping_add(f)
                .wrapping_add(e)
                .wrapping_add(k)
                .wrapping_add(w[i]);
            e = d;
            d = c;
            c = b.rotate_left(30);
            b = a;
            a = temp;
        }
        h0 = h0.wrapping_add(a);
        h1 = h1.wrapping_add(b);
        h2 = h2.wrapping_add(c);
        h3 = h3.wrapping_add(d);
        h4 = h4.wrapping_add(e);
    }

    let mut out = [0u8; 20];
    out[0..4].copy_from_slice(&h0.to_be_bytes());
    out[4..8].copy_from_slice(&h1.to_be_bytes());
    out[8..12].copy_from_slice(&h2.to_be_bytes());
    out[12..16].copy_from_slice(&h3.to_be_bytes());
    out[16..20].copy_from_slice(&h4.to_be_bytes());
    out
}

pub fn id_of(path: &str) -> String {
    let lower = path.to_lowercase();
    let d = sha1_digest(lower.as_bytes());
    let mut s = String::with_capacity(20);
    for &b in &d[..10] {
        const HEX: &[u8; 16] = b"0123456789abcdef";
        s.push(HEX[(b >> 4) as usize] as char);
        s.push(HEX[(b & 0x0F) as usize] as char);
    }
    s
}

// ------------------------------------------------------------------ JSON helpers
fn json_escape(out: &mut String, s: &str) {
    out.push('"');
    for ch in s.chars() {
        match ch {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 => {
                use std::fmt::Write;
                let _ = write!(out, "\\u{:04x}", c as u32);
            }
            c => out.push(c),
        }
    }
    out.push('"');
}

fn json_opt_f64(out: &mut String, v: Option<f64>) {
    match v {
        Some(n) if n.is_finite() => {
            use std::fmt::Write;
            let _ = write!(out, "{:.2}", n);
        }
        _ => out.push_str("null"),
    }
}

// ------------------------------------------------------------------ Binary helpers
fn be16(b: &[u8], p: usize) -> u16 {
    if p + 2 > b.len() { 0 } else { u16::from_be_bytes([b[p], b[p + 1]]) }
}
fn be32(b: &[u8], p: usize) -> u32 {
    if p + 4 > b.len() { 0 } else { u32::from_be_bytes([b[p], b[p + 1], b[p + 2], b[p + 3]]) }
}
fn be64(b: &[u8], p: usize) -> u64 {
    if p + 8 > b.len() { 0 } else {
        u64::from_be_bytes([b[p], b[p + 1], b[p + 2], b[p + 3], b[p + 4], b[p + 5], b[p + 6], b[p + 7]])
    }
}
fn le16(b: &[u8], p: usize) -> u16 {
    if p + 2 > b.len() { 0 } else { u16::from_le_bytes([b[p], b[p + 1]]) }
}
fn le32(b: &[u8], p: usize) -> u32 {
    if p + 4 > b.len() { 0 } else { u32::from_le_bytes([b[p], b[p + 1], b[p + 2], b[p + 3]]) }
}
fn syncsafe(b: &[u8], p: usize) -> usize {
    if p + 4 > b.len() {
        return 0;
    }
    ((b[p] as usize & 0x7F) << 21)
        | ((b[p + 1] as usize & 0x7F) << 14)
        | ((b[p + 2] as usize & 0x7F) << 7)
        | (b[p + 3] as usize & 0x7F)
}

fn read_at(f: &mut File, pos: u64, len: usize) -> Vec<u8> {
    if len == 0 { return Vec::new(); }
    if f.seek(SeekFrom::Start(pos)).is_err() { return Vec::new(); }
    let mut buf = vec![0u8; len];
    let mut got = 0;
    while got < len {
        match f.read(&mut buf[got..]) {
            Ok(0) => break,
            Ok(n) => got += n,
            Err(_) => break,
        }
    }
    buf.truncate(got);
    buf
}

fn is_jpeg(data: &[u8]) -> bool {
    data.len() >= 3 && data[0] == 0xFF && data[1] == 0xD8 && data[2] == 0xFF
}

fn decode_latin1(b: &[u8]) -> String {
    b.iter().map(|&c| c as char).collect()
}

#[cfg(windows)]
#[link(name = "kernel32")]
extern "system" {
    fn MultiByteToWideChar(page: u32, flags: u32, src: *const u8, len: i32, dst: *mut u16, cap: i32) -> i32;
}

/// Bytes of the Korean code page 949, or None when they are no valid text there.
#[cfg(windows)]
pub(crate) fn decode_cp949(b: &[u8]) -> Option<String> {
    if b.is_empty() || b.len() > i32::MAX as usize { return None; }
    let mut wide = vec![0u16; b.len()];
    // 8 = MB_ERR_INVALID_CHARS
    let n = unsafe { MultiByteToWideChar(949, 8, b.as_ptr(), b.len() as i32, wide.as_mut_ptr(), wide.len() as i32) };
    if n <= 0 { None } else { Some(String::from_utf16_lossy(&wide[..n as usize])) }
}

#[cfg(not(windows))]
pub(crate) fn decode_cp949(_: &[u8]) -> Option<String> { None }

/// B1E1: text that calls itself Latin-1. Old Korean programs wrote code page 949 there, others UTF-8.
/// The same rules are in LegacyText (C#, Java) and legacyText (Linux library.js).
pub(crate) fn decode_legacy(b: &[u8]) -> String {
    let b = match b.iter().rposition(|&c| c != 0) { Some(last) => &b[..=last], None => return String::new() };
    if b.is_ascii() { return decode_latin1(b); }
    if let Ok(s) = std::str::from_utf8(b) { return s.to_string(); }
    let (mut pairs, mut hangul, mut letters, mut i) = (0, 0, false, 0);
    while i < b.len() {
        if b[i] < 0x80 { letters |= b[i].is_ascii_alphabetic(); i += 1; continue; }
        pairs += 1;
        if (0xB0..=0xC8).contains(&b[i]) && b.get(i + 1).map_or(false, |&t| t >= 0xA1) { hangul += 1; }
        i += 2;
    }
    // an ID3v1 field ends after 30 bytes, sometimes in the middle of a letter
    let whole = if i > b.len() { &b[..b.len() - 1] } else { b };
    if hangul * 2 >= pairs && (hangul >= 2 || hangul == 1 && !letters) {
        if let Some(s) = decode_cp949(whole) { return s; }
    }
    decode_latin1(b)
}

fn decode_utf16_le(b: &[u8]) -> String {
    let mut u16s = Vec::with_capacity(b.len() / 2);
    for c in b.chunks_exact(2) {
        u16s.push(u16::from_le_bytes([c[0], c[1]]));
    }
    String::from_utf16_lossy(&u16s)
}

fn decode_utf16_be(b: &[u8]) -> String {
    let mut u16s = Vec::with_capacity(b.len() / 2);
    for c in b.chunks_exact(2) {
        u16s.push(u16::from_be_bytes([c[0], c[1]]));
    }
    String::from_utf16_lossy(&u16s)
}

fn decode_id3_text(b: &[u8]) -> String {
    if b.is_empty() { return String::new(); }
    let enc = b[0];
    let raw = &b[1..];
    let s = match enc {
        1 => {
            if raw.len() >= 2 && raw[0] == 0xFF && raw[1] == 0xFE {
                decode_utf16_le(&raw[2..])
            } else if raw.len() >= 2 && raw[0] == 0xFE && raw[1] == 0xFF {
                decode_utf16_be(&raw[2..])
            } else {
                decode_utf16_le(raw)
            }
        }
        2 => decode_utf16_be(raw),
        3 => String::from_utf8_lossy(raw).into_owned(),
        _ => decode_legacy(raw),
    };
    s.trim_matches(|c: char| c == '\0' || c.is_whitespace()).to_string()
}

fn parse_first_int(s: &str) -> i32 {
    let digits: String = s
        .trim()
        .chars()
        .skip_while(|c| !c.is_ascii_digit())
        .take_while(|c| c.is_ascii_digit())
        .collect();
    digits.parse::<i32>().unwrap_or(0)
}

fn parse_year(s: &str) -> i32 {
    let s = s.trim();
    if s.len() >= 4 {
        if let Ok(y) = s[..4].parse::<i32>() {
            if (1000..=2100).contains(&y) { return y; }
        }
    }
    let y = parse_first_int(s);
    if (1000..=2100).contains(&y) { y } else { 0 }
}

fn parse_rg_db(name: &str, value: &str, rg_track: &mut Option<f64>, rg_album: &mut Option<f64>) {
    let n = name.trim().to_lowercase();
    let album = n.ends_with("album_gain");
    if !album && !n.ends_with("track_gain") {
        return;
    }
    let db = if n.starts_with("replaygain_") {
        let clean = value
            .to_lowercase()
            .replace("db", "")
            .replace(',', ".");
        match clean.trim().parse::<f64>() {
            Ok(v) if v.abs() <= 60.0 => v,
            _ => return,
        }
    } else if n.starts_with("r128_") {
        match value.trim().parse::<i32>() {
            Ok(v) => (v as f64) / 256.0 + 5.0,
            Err(_) => return,
        }
    } else {
        return;
    };
    if album {
        if rg_album.is_none() { *rg_album = Some(db); }
    } else if rg_track.is_none() {
        *rg_track = Some(db);
    }
}

fn unsync(b: &[u8], start: usize) -> Vec<u8> {
    let mut o = Vec::with_capacity(b.len());
    o.extend_from_slice(&b[..start.min(b.len())]);
    let mut i = start;
    while i < b.len() {
        o.push(b[i]);
        if b[i] == 0xFF && i + 1 < b.len() && b[i + 1] == 0 {
            i += 1;
        }
        i += 1;
    }
    o
}

// ------------------------------------------------------------------ Parsed track struct
#[derive(Default)]
struct Meta {
    title: String,
    artist: String,
    album: String,
    album_artist: String,
    genre: String,
    track_no: i32,
    disc_no: i32,
    year: i32,
    duration_ms: i64,
    bits: i32,
    sample_rate: i32,
    bitrate: i32,
    lossless: bool,
    has_art: bool,
    non_jpeg_art: bool,
    rg_track: Option<f64>,
    rg_album: Option<f64>,
    need_winrt: bool,
}

impl Meta {
    fn apply_comment(&mut self, k: &str, v: &str) {
        let key = k.trim().to_ascii_lowercase();
        let val = v.trim();
        if val.is_empty() { return; }
        match key.as_str() {
            "title" => if self.title.is_empty() { self.title = val.to_string(); },
            "artist" => if self.artist.is_empty() { self.artist = val.to_string(); },
            "album" => if self.album.is_empty() { self.album = val.to_string(); },
            "albumartist" | "album artist" => if self.album_artist.is_empty() { self.album_artist = val.to_string(); },
            "genre" => if self.genre.is_empty() { self.genre = val.to_string(); },
            "tracknumber" | "track" => if self.track_no == 0 { self.track_no = parse_first_int(val); },
            "discnumber" | "disc" => if self.disc_no == 0 { self.disc_no = parse_first_int(val); },
            "date" | "year" | "originaldate" => if self.year == 0 { self.year = parse_year(val); },
            _ => parse_rg_db(&key, val, &mut self.rg_track, &mut self.rg_album),
        }
    }

    fn save_art(&mut self, art_path: &Path, data: &[u8]) {
        if self.has_art || data.len() < 128 || data.len() > MAX_ART_BYTES { return; }
        if is_jpeg(data) {
            if let Some(parent) = art_path.parent() {
                let _ = fs::create_dir_all(parent);
            }
            if fs::write(art_path, data).is_ok() {
                self.has_art = true;
            }
        } else {
            self.non_jpeg_art = true;
        }
    }
}

// ------------------------------------------------------------------ Format parsers
fn parse_id3v2(f: &mut File, art_path: &Path, m: &mut Meta) -> u64 {
    let h = read_at(f, 0, 10);
    if h.len() < 10 || &h[0..3] != b"ID3" { return 0; }
    let ver = h[3];
    let size = syncsafe(&h, 6);
    let end_off = 10u64 + size as u64 + if (h[5] & 0x10) != 0 { 10 } else { 0 };
    if !(2..=4).contains(&ver) { return end_off; }

    let mut buf = read_at(f, 0, (10 + size).min(MAX_TAG_BLOCK));
    if (h[5] & 0x80) != 0 && ver < 4 {
        buf = unsync(&buf, 10);
    }
    let mut p = 10usize;
    if (h[5] & 0x40) != 0 && ver > 2 && p + 4 <= buf.len() {
        p += if ver == 4 { syncsafe(&buf, p) } else { 4 + be32(&buf, p) as usize };
    }
    let head = if ver == 2 { 6 } else { 10 };
    while p >= 10 && p + head <= buf.len() && buf[p] != 0 {
        let fsize = if ver == 2 {
            ((buf[p + 3] as usize) << 16) | ((buf[p + 4] as usize) << 8) | buf[p + 5] as usize
        } else if ver == 4 {
            syncsafe(&buf, p + 4)
        } else {
            be32(&buf, p + 4) as usize
        };
        let body = p + head;
        if fsize == 0 || fsize > buf.len().saturating_sub(body) { break; }
        let fid = &buf[p..p + if ver == 2 { 3 } else { 4 }];
        let mut frame = &buf[body..body + fsize];
        let owned;
        if ver == 4 && (buf[p + 9] & 0x02) != 0 {
            owned = unsync(frame, 0);
            frame = &owned;
        }
        if ver == 4 && (buf[p + 9] & 0x01) != 0 && frame.len() > 4 {
            frame = &frame[4..];
        }
        match fid {
            b"TIT2" | b"TT2" => if m.title.is_empty() { m.title = decode_id3_text(frame); },
            b"TPE1" | b"TP1" => if m.artist.is_empty() { m.artist = decode_id3_text(frame); },
            b"TALB" | b"TAL" => if m.album.is_empty() { m.album = decode_id3_text(frame); },
            b"TPE2" | b"TP2" => if m.album_artist.is_empty() { m.album_artist = decode_id3_text(frame); },
            b"TRCK" | b"TRK" => if m.track_no == 0 { m.track_no = parse_first_int(&decode_id3_text(frame)); },
            b"TPOS" | b"TPA" => if m.disc_no == 0 { m.disc_no = parse_first_int(&decode_id3_text(frame)); },
            b"TYER" | b"TDRC" | b"TYE" => if m.year == 0 { m.year = parse_year(&decode_id3_text(frame)); },
            b"TCON" | b"TCO" => if m.genre.is_empty() { m.genre = decode_id3_text(frame); },
            b"TXXX" | b"TXX" => parse_id3_txxx(frame, m),
            b"APIC" | b"PIC" => if !m.has_art { parse_id3_apic(frame, ver == 2, art_path, m); },
            _ => {}
        }
        p = body + fsize;
    }
    end_off
}

fn parse_id3_txxx(frame: &[u8], m: &mut Meta) {
    if frame.len() < 3 { return; }
    let enc = frame[0];
    let wide = if enc == 1 || enc == 2 { 2 } else { 1 };
    let mut z = 1usize;
    while z + wide <= frame.len() {
        let zero = if wide == 2 { frame[z] == 0 && frame[z + 1] == 0 } else { frame[z] == 0 };
        if zero { break; }
        z += wide;
    }
    if z + wide >= frame.len() { return; }
    let mut desc_buf = Vec::with_capacity(z);
    desc_buf.push(enc);
    desc_buf.extend_from_slice(&frame[1..z]);
    let mut val_buf = Vec::with_capacity(frame.len() - z - wide + 1);
    val_buf.push(enc);
    val_buf.extend_from_slice(&frame[z + wide..]);
    let desc = decode_id3_text(&desc_buf);
    let val = decode_id3_text(&val_buf);
    parse_rg_db(&desc, &val, &mut m.rg_track, &mut m.rg_album);
}

fn parse_id3_apic(frame: &[u8], v2: bool, art_path: &Path, m: &mut Meta) {
    if frame.len() < 8 { return; }
    let enc = frame[0];
    let mut p = 1usize;
    if v2 {
        p = (p + 3).min(frame.len()); // 3-byte image format ("JPG"/"PNG")
    } else {
        while p < frame.len() && frame[p] != 0 { p += 1; }
        p += 1;
    }
    p += 1; // picture type
    let wide = if enc == 1 || enc == 2 { 2 } else { 1 };
    while p + wide <= frame.len() {
        let zero = if wide == 2 { frame[p] == 0 && frame[p + 1] == 0 } else { frame[p] == 0 };
        if zero { break; }
        p += wide;
    }
    p += wide;
    if p < frame.len() {
        m.save_art(art_path, &frame[p..]);
    }
}

fn parse_id3v1(f: &mut File, file_len: u64, m: &mut Meta) {
    if file_len < 128 { return; }
    let b = read_at(f, file_len - 128, 128);
    if b.len() < 128 || &b[0..3] != b"TAG" { return; }
    if m.title.is_empty() { m.title = decode_legacy(&b[3..33]).trim_matches(|c: char| c == '\0' || c.is_whitespace()).to_string(); }
    if m.artist.is_empty() { m.artist = decode_legacy(&b[33..63]).trim_matches(|c: char| c == '\0' || c.is_whitespace()).to_string(); }
    if m.album.is_empty() { m.album = decode_legacy(&b[63..93]).trim_matches(|c: char| c == '\0' || c.is_whitespace()).to_string(); }
    if m.year == 0 { m.year = parse_year(&decode_latin1(&b[93..97])); }
    if m.track_no == 0 && b[125] == 0 && b[126] > 0 { m.track_no = b[126] as i32; }
}

fn parse_mp3_audio(f: &mut File, start: u64, file_len: u64, m: &mut Meta) {
    let head = read_at(f, start, 16384);
    let mut i = 0usize;
    while i + 4 <= head.len() {
        if head[i] == 0xFF && (head[i + 1] & 0xE0) == 0xE0 {
            let ver = (head[i + 1] >> 3) & 3;
            let layer = (head[i + 1] >> 1) & 3;
            let br_idx = ((head[i + 2] >> 4) & 0x0F) as usize;
            let sr_idx = ((head[i + 2] >> 2) & 3) as usize;
            if ver != 1 && layer != 0 && br_idx > 0 && br_idx < 15 && sr_idx < 3 {
                const SR_TAB: [i32; 3] = [44100, 48000, 32000];
                let mut sr = SR_TAB[sr_idx];
                if ver == 2 { sr /= 2; }
                else if ver == 0 { sr /= 4; }
                m.sample_rate = sr;
                m.bits = 16;

                let br_kbps = match (ver, layer) {
                    (3, 1) => [0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320][br_idx], // MPEG1 L3
                    (_, 1) => [0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160][br_idx],    // MPEG2/2.5 L3
                    (3, 2) => [0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384][br_idx], // MPEG1 L2
                    _ => 128,
                };
                m.bitrate = br_kbps;

                // Xing / Info / VBRI frame count for accurate VBR duration
                let channel_mode = (head[i + 3] >> 6) & 3;
                let xing_off = if ver == 3 {
                    if channel_mode == 3 { 21 } else { 36 }
                } else if channel_mode == 3 { 13 } else { 21 };
                let samples_per_frame = if layer == 3 { 384 } else if layer == 2 || ver == 3 { 1152 } else { 576 };
                let xp = i + xing_off;
                let audio_bytes = file_len.saturating_sub(start + i as u64);
                if xp + 12 <= head.len() && (&head[xp..xp + 4] == b"Xing" || &head[xp..xp + 4] == b"Info") {
                    let flags = be32(&head, xp + 4);
                    if (flags & 1) != 0 {
                        let frames = be32(&head, xp + 8) as u64;
                        if frames > 0 && sr > 0 {
                            m.duration_ms = ((frames * samples_per_frame as u64 * 1000) / sr as u64) as i64;
                            if m.duration_ms > 0 {
                                m.bitrate = ((audio_bytes * 8) / (m.duration_ms as u64)) as i32;
                            }
                        }
                    }
                } else if i + 50 <= head.len() && &head[i + 36..i + 40] == b"VBRI" {
                    let frames = be32(&head, i + 46) as u64;
                    if frames > 0 && sr > 0 {
                        m.duration_ms = ((frames * samples_per_frame as u64 * 1000) / sr as u64) as i64;
                    }
                }
                if m.duration_ms == 0 && br_kbps > 0 {
                    m.duration_ms = ((audio_bytes * 8) / br_kbps as u64) as i64;
                }
                return;
            }
        }
        i += 1;
    }
}

fn parse_vorbis_comments(b: &[u8], start: usize, m: &mut Meta) {
    if start + 4 > b.len() { return; }
    let vendor_len = le32(b, start) as usize;
    let mut at = start + 4 + vendor_len;
    if at + 4 > b.len() { return; }
    let n = le32(b, at) as usize;
    at += 4;
    for _ in 0..n.min(4096) {
        if at + 4 > b.len() { break; }
        let len = le32(b, at) as usize;
        at += 4;
        if len > b.len().saturating_sub(at) { break; }
        if len <= 65536 {
            if let Ok(s) = std::str::from_utf8(&b[at..at + len]) {
                if let Some(eq) = s.find('=') {
                    m.apply_comment(&s[..eq], &s[eq + 1..]);
                }
            }
        }
        at += len;
    }
}

fn parse_flac(f: &mut File, start: u64, file_len: u64, art_path: &Path, m: &mut Meta) {
    m.lossless = true;
    let mut p = start + 4;
    for _ in 0..128 {
        let h = read_at(f, p, 4);
        if h.len() < 4 { break; }
        let last = (h[0] & 0x80) != 0;
        let btype = h[0] & 0x7F;
        let size = ((h[1] as usize) << 16) | ((h[2] as usize) << 8) | h[3] as usize;
        let body_pos = p + 4;
        match btype {
            0 if size >= 34 => {
                // STREAMINFO
                let s = read_at(f, body_pos, 34);
                if s.len() >= 18 {
                    let sr = ((s[10] as i32) << 12) | ((s[11] as i32) << 4) | ((s[12] as i32 >> 4) & 0x0F);
                    let bps = (((s[12] as i32 & 0x01) << 4) | ((s[13] as i32 >> 4) & 0x0F)) + 1;
                    let total_samples = ((s[13] as u64 & 0x0F) << 32)
                        | ((s[14] as u64) << 24)
                        | ((s[15] as u64) << 16)
                        | ((s[16] as u64) << 8)
                        | (s[17] as u64);
                    if (8000..=384000).contains(&sr) { m.sample_rate = sr; }
                    if (8..=32).contains(&bps) { m.bits = bps; }
                    if total_samples > 0 && m.sample_rate > 0 {
                        m.duration_ms = ((total_samples * 1000) / m.sample_rate as u64) as i64;
                        if m.duration_ms > 0 {
                            m.bitrate = ((file_len.saturating_sub(start) * 8) / m.duration_ms as u64) as i32;
                        }
                    }
                }
            }
            4 => {
                let c = read_at(f, body_pos, size.min(MAX_TAG_BLOCK));
                parse_vorbis_comments(&c, 0, m);
            }
            6 if !m.has_art && size <= MAX_ART_BYTES => {
                let pic = read_at(f, body_pos, size);
                if pic.len() >= 32 {
                    let mime_len = be32(&pic, 4) as usize;
                    let desc_off = 8 + mime_len;
                    if desc_off + 4 <= pic.len() {
                        let desc_len = be32(&pic, desc_off) as usize;
                        let data_off = desc_off + 4 + desc_len + 16;
                        if data_off + 4 <= pic.len() {
                            let dlen = be32(&pic, data_off) as usize;
                            let dstart = data_off + 4;
                            if dstart + dlen <= pic.len() {
                                m.save_art(art_path, &pic[dstart..dstart + dlen]);
                            }
                        }
                    }
                }
            }
            _ => {}
        }
        if last { break; }
        p = body_pos + size as u64;
    }
}

fn parse_ogg(f: &mut File, start: u64, file_len: u64, m: &mut Meta) {
    let mut p = start;
    let mut packet = Vec::new();
    let mut num = 0usize;
    let mut opus = false;
    let mut sr = 48000i32;
    for _ in 0..2000 {
        if packet.len() >= MAX_TAG_BLOCK { break; }
        let h = read_at(f, p, 27);
        if h.len() < 27 || &h[0..4] != b"OggS" { break; }
        let segs = h[26] as usize;
        let lace = read_at(f, p + 27, segs);
        if lace.len() < segs { break; }
        let total: usize = lace.iter().map(|&x| x as usize).sum();
        let body = read_at(f, p + 27 + segs as u64, total);
        let mut at = 0usize;
        for &s in &lace {
            let len = s as usize;
            if at + len > body.len() { break; }
            if num == 0 || num == 1 {
                packet.extend_from_slice(&body[at..at + len]);
            }
            at += len;
            if len == 255 { continue; }
            if num == 0 {
                if packet.starts_with(b"OpusHead") && packet.len() >= 16 {
                    opus = true;
                    sr = 48000;
                    m.sample_rate = 48000;
                    m.bits = 16;
                } else if packet.len() >= 16 && &packet[1..7] == b"vorbis" {
                    sr = le32(&packet, 12) as i32;
                    if (8000..=192000).contains(&sr) { m.sample_rate = sr; }
                    m.bits = 16;
                }
                packet.clear();
            } else if num == 1 {
                if packet.starts_with(b"OpusTags") {
                    parse_vorbis_comments(&packet, 8, m);
                } else if packet.len() > 7 && &packet[1..7] == b"vorbis" {
                    parse_vorbis_comments(&packet, 7, m);
                }
                num = 2;
                break;
            }
            num += 1;
        }
        if num >= 2 { break; }
        p += 27 + segs as u64 + total as u64;
    }
    // Scan tail for last OggS granule position -> duration
    let tail_len = file_len.min(65536);
    let tail = read_at(f, file_len.saturating_sub(tail_len), tail_len as usize);
    if let Some(pos) = tail.windows(4).rposition(|w| w == b"OggS") {
        if pos + 14 <= tail.len() && sr > 0 {
            let gran = u64::from_le_bytes([
                tail[pos + 6], tail[pos + 7], tail[pos + 8], tail[pos + 9],
                tail[pos + 10], tail[pos + 11], tail[pos + 12], tail[pos + 13],
            ]);
            if gran > 0 && gran != u64::MAX {
                let div = if opus { 48000 } else { sr as u64 };
                m.duration_ms = ((gran * 1000) / div) as i64;
                if m.duration_ms > 0 {
                    m.bitrate = ((file_len.saturating_sub(start) * 8) / m.duration_ms as u64) as i32;
                }
            }
        }
    }
}

fn parse_wav(f: &mut File, file_len: u64, m: &mut Meta) {
    m.lossless = true;
    let mut p = 12u64;
    let mut byte_rate = 0u32;
    let mut data_size = 0u64;
    for _ in 0..64 {
        if p + 8 > file_len { break; }
        let h = read_at(f, p, 8);
        if h.len() < 8 { break; }
        let size = le32(&h, 4) as u64;
        if &h[0..4] == b"fmt " && size >= 16 {
            let fmt = read_at(f, p + 8, 16);
            if fmt.len() >= 16 {
                let sr = le32(&fmt, 4) as i32;
                byte_rate = le32(&fmt, 8);
                let bps = le16(&fmt, 14) as i32;
                if (8000..=384000).contains(&sr) { m.sample_rate = sr; }
                if (8..=32).contains(&bps) { m.bits = bps; }
                if byte_rate > 0 { m.bitrate = ((byte_rate * 8) / 1000) as i32; }
            }
        } else if &h[0..4] == b"data" {
            data_size = size;
        } else if &h[0..4] == b"LIST" && size > 4 && size <= 65536 {
            let list = read_at(f, p + 8, size as usize);
            if list.len() >= 4 && &list[0..4] == b"INFO" {
                let mut q = 4usize;
                while q + 8 <= list.len() {
                    let s = le32(&list, q + 4) as usize;
                    if q + 8 + s > list.len() { break; }
                    let val = String::from_utf8_lossy(&list[q + 8..q + 8 + s])
                        .trim_matches(|c: char| c == '\0' || c.is_whitespace())
                        .to_string();
                    match &list[q..q + 4] {
                        b"INAM" => if m.title.is_empty() { m.title = val; },
                        b"IART" => if m.artist.is_empty() { m.artist = val; },
                        b"IPRD" => if m.album.is_empty() { m.album = val; },
                        b"IGNR" => if m.genre.is_empty() { m.genre = val; },
                        b"ICRD" => if m.year == 0 { m.year = parse_year(&val); },
                        _ => {}
                    }
                    q += 8 + s + (s & 1);
                }
            }
        }
        p += 8 + size + (size & 1);
    }
    if byte_rate > 0 && data_size > 0 {
        m.duration_ms = ((data_size * 1000) / byte_rate as u64) as i64;
    }
}

fn parse_mp4(f: &mut File, start: u64, end: u64, depth: usize, art_path: &Path, m: &mut Meta) {
    let mut p = start;
    for _ in 0..4000 {
        if p + 8 > end { break; }
        let h = read_at(f, p, 16);
        if h.len() < 8 { break; }
        let mut size = be32(&h, 0) as u64;
        let mut head = 8u64;
        if size == 1 && h.len() >= 16 {
            size = be64(&h, 8);
            head = 16;
        } else if size == 0 {
            size = end - p;
        }
        if size < head || size > end - p { break; }
        let t = &h[4..8];
        if (depth == 0 && t == b"moov")
            || (depth == 1 && (t == b"udta" || t == b"trak"))
            || (depth == 2 && (t == b"meta" || t == b"mdia"))
            || (depth == 3 && t == b"ilst")
        {
            let extra = if t == b"meta" { 4 } else { 0 };
            parse_mp4(f, p + head + extra, p + size, depth + 1, art_path, m);
        } else if t == b"mvhd" && size >= 28 && m.duration_ms == 0 {
            let b = read_at(f, p + head, (size - head).min(40) as usize);
            if b.len() >= 20 {
                if b[0] == 1 && b.len() >= 32 {
                    let ts = be32(&b, 20) as u64;
                    let dur = be64(&b, 24);
                    if ts > 0 && dur > 0 { m.duration_ms = ((dur * 1000) / ts) as i64; }
                } else {
                    let ts = be32(&b, 12) as u64;
                    let dur = be32(&b, 16) as u64;
                    if ts > 0 && dur > 0 { m.duration_ms = ((dur * 1000) / ts) as i64; }
                }
            }
        } else if t == b"mdhd" && size >= 24 && m.sample_rate == 0 {
            let b = read_at(f, p + head, (size - head).min(32) as usize);
            if b.len() >= 16 {
                let ts = if b[0] == 1 && b.len() >= 24 { be32(&b, 20) } else { be32(&b, 12) } as i32;
                if (8000..=192000).contains(&ts) { m.sample_rate = ts; }
            }
        } else if depth == 4 && size > head + 8 && size < MAX_ART_BYTES as u64 {
            let b = read_at(f, p + head, (size - head) as usize);
            match t {
                b"\xa9nam" => if let Some(s) = mp4_data_utf8(&b) { if m.title.is_empty() { m.title = s; } },
                b"\xa9ART" => if let Some(s) = mp4_data_utf8(&b) { if m.artist.is_empty() { m.artist = s; } },
                b"\xa9alb" => if let Some(s) = mp4_data_utf8(&b) { if m.album.is_empty() { m.album = s; } },
                b"aART" => if let Some(s) = mp4_data_utf8(&b) { if m.album_artist.is_empty() { m.album_artist = s; } },
                b"\xa9day" => if let Some(s) = mp4_data_utf8(&b) { if m.year == 0 { m.year = parse_year(&s); } },
                b"\xa9gen" => if let Some(s) = mp4_data_utf8(&b) { if m.genre.is_empty() { m.genre = s; } },
                b"trkn" => {
                    if let Some(d) = mp4_data_bytes(&b) {
                        if d.len() >= 4 && m.track_no == 0 { m.track_no = be16(d, 2) as i32; }
                    }
                }
                b"disk" => {
                    if let Some(d) = mp4_data_bytes(&b) {
                        if d.len() >= 4 && m.disc_no == 0 { m.disc_no = be16(d, 2) as i32; }
                    }
                }
                b"covr" => {
                    if !m.has_art {
                        if let Some(d) = mp4_data_bytes(&b) { m.save_art(art_path, d); }
                    }
                }
                b"----" => parse_mp4_freeform(&b, m),
                _ => {}
            }
        }
        p += size;
    }
}

fn mp4_data_bytes(b: &[u8]) -> Option<&[u8]> {
    let mut q = 0usize;
    while q + 8 <= b.len() {
        let ds = be32(b, q) as usize;
        if ds < 16 || ds > b.len() - q { break; }
        if &b[q + 4..q + 8] == b"data" {
            return Some(&b[q + 16..q + ds]);
        }
        q += ds;
    }
    None
}

fn mp4_data_utf8(b: &[u8]) -> Option<String> {
    mp4_data_bytes(b).map(|d| String::from_utf8_lossy(d).trim().to_string()).filter(|s| !s.is_empty())
}

fn parse_mp4_freeform(b: &[u8], m: &mut Meta) {
    let mut name = String::new();
    let mut val = String::new();
    let mut q = 0usize;
    while q + 8 <= b.len() {
        let ds = be32(b, q) as usize;
        if ds < 12 || ds > b.len() - q { break; }
        let kind = &b[q + 4..q + 8];
        if kind == b"name" && ds >= 12 {
            name = String::from_utf8_lossy(&b[q + 12..q + ds]).trim().to_string();
        } else if kind == b"data" && ds >= 16 {
            val = String::from_utf8_lossy(&b[q + 16..q + ds]).trim().to_string();
        }
        q += ds;
    }
    if !name.is_empty() && !val.is_empty() {
        parse_rg_db(&name, &val, &mut m.rg_track, &mut m.rg_album);
    }
}

// ------------------------------------------------------------------ Single file scanner
fn copy_folder_cover(audio_path: &Path, art_path: &Path, m: &mut Meta) {
    if m.has_art { return; }
    let Some(dir) = audio_path.parent() else { return };
    for &name in FOLDER_COVERS {
        let cand = dir.join(name);
        if cand.is_file() {
            if let Some(p) = art_path.parent() {
                let _ = fs::create_dir_all(p);
            }
            if fs::copy(&cand, art_path).is_ok() {
                m.has_art = true;
                return;
            }
        }
    }
}

fn filetime_ticks(time: std::time::SystemTime) -> i64 {
    match time.duration_since(UNIX_EPOCH) {
        Ok(d) => DOTNET_UNIX_EPOCH_TICKS + (d.as_secs() as i64) * 10_000_000 + (d.subsec_nanos() as i64) / 100,
        Err(_) => DOTNET_UNIX_EPOCH_TICKS,
    }
}

fn scan_one_json(path_str: &str, art_dir: &Path) -> Option<String> {
    let path = Path::new(path_str);
    let md = fs::metadata(path).ok()?;
    if !md.is_file() || md.len() < 128 { return None; }
    let file_len = md.len();
    let mtime = md.modified().map(filetime_ticks).unwrap_or(DOTNET_UNIX_EPOCH_TICKS);
    let added = md.created().map(filetime_ticks).unwrap_or(mtime) / 10_000;
    let id = id_of(path_str);
    let art_path = art_dir.join(format!("{}.jpg", id));
    let ext = path
        .extension()
        .and_then(|e| e.to_str())
        .unwrap_or("")
        .to_ascii_uppercase();

    let mut m = Meta {
        bits: 16,
        sample_rate: 44100,
        has_art: art_path.is_file(),
        ..Default::default()
    };

    if let Ok(mut f) = File::open(path) {
        let mut h = read_at(&mut f, 0, 12);
        let mut start = 0u64;
        if h.len() >= 10 && &h[0..3] == b"ID3" {
            start = parse_id3v2(&mut f, &art_path, &mut m);
            h = read_at(&mut f, start, 12);
        }
        if h.len() >= 4 && &h[0..4] == b"fLaC" {
            parse_flac(&mut f, start, file_len, &art_path, &mut m);
        } else if h.len() >= 4 && &h[0..4] == b"OggS" {
            parse_ogg(&mut f, start, file_len, &mut m);
        } else if h.len() >= 12 && &h[0..4] == b"RIFF" && &h[8..12] == b"WAVE" {
            parse_wav(&mut f, file_len, &mut m);
        } else if h.len() >= 8 && &h[4..8] == b"ftyp" {
            parse_mp4(&mut f, 0, file_len, 0, &art_path, &mut m);
            if m.duration_ms > 0 && m.bitrate == 0 {
                m.bitrate = ((file_len * 8) / m.duration_ms as u64) as i32;
            }
        } else if ext == "MP3" {
            parse_mp3_audio(&mut f, start, file_len, &mut m);
            parse_id3v1(&mut f, file_len, &mut m);
        } else if ext == "WMA" {
            m.need_winrt = true;
        }
    }

    if !m.has_art {
        copy_folder_cover(path, &art_path, &mut m);
    }
    if m.non_jpeg_art && !m.has_art {
        m.need_winrt = true;
    }
    if m.duration_ms == 0 && ext != "WAV" {
        m.need_winrt = true;
    }

    if m.title.is_empty() {
        m.title = path.file_stem().and_then(|s| s.to_str()).unwrap_or("").to_string();
    }
    if m.artist.is_empty() {
        m.artist = if m.album_artist.is_empty() {
            "알 수 없는 아티스트".to_string()
        } else {
            m.album_artist.clone()
        };
    }
    if m.album_artist.is_empty() {
        m.album_artist = m.artist.clone();
    }
    if m.album.is_empty() {
        m.album = path
            .parent()
            .and_then(|p| p.file_name())
            .and_then(|s| s.to_str())
            .unwrap_or("알 수 없는 앨범")
            .to_string();
    }

    use std::fmt::Write;
    let mut out = String::with_capacity(256);
    out.push_str("{\"id\":");
    json_escape(&mut out, &id);
    out.push_str(",\"path\":");
    json_escape(&mut out, path_str);
    let _ = write!(out, ",\"mtime\":{},\"added\":{}", mtime, added);
    out.push_str(",\"title\":");
    json_escape(&mut out, &m.title);
    out.push_str(",\"artist\":");
    json_escape(&mut out, &m.artist);
    out.push_str(",\"album\":");
    json_escape(&mut out, &m.album);
    out.push_str(",\"albumArtist\":");
    json_escape(&mut out, &m.album_artist);
    let _ = write!(out, ",\"trackNo\":{},\"disc\":{},\"year\":{}", m.track_no, m.disc_no, m.year);
    out.push_str(",\"genre\":");
    json_escape(&mut out, &m.genre);
    let _ = write!(out, ",\"duration\":{},\"hasArt\":{}", m.duration_ms, m.has_art);
    out.push_str(",\"ext\":");
    json_escape(&mut out, &ext);
    let _ = write!(
        out,
        ",\"bits\":{},\"sampleRate\":{},\"bitrate\":{}",
        m.bits, m.sample_rate, m.bitrate
    );
    out.push_str(",\"codec\":");
    json_escape(&mut out, &ext);
    let _ = write!(out, ",\"lossless\":{}", m.lossless);
    out.push_str(",\"rgTrack\":");
    json_opt_f64(&mut out, m.rg_track);
    out.push_str(",\"rgAlbum\":");
    json_opt_f64(&mut out, m.rg_album);
    let _ = write!(out, ",\"needWinrt\":{}}}", m.need_winrt);
    Some(out)
}

fn scan_batch_parallel(paths: &[&str], art_dir: &Path) -> String {
    if paths.is_empty() {
        return "[]".to_string();
    }
    let workers = thread::available_parallelism()
        .map(|n| n.get().clamp(1, 8))
        .unwrap_or(4)
        .min(paths.len());
    let chunk_size = (paths.len() + workers - 1) / workers;
    let parts: Vec<Vec<String>> = thread::scope(|scope| {
        let handles: Vec<_> = paths
            .chunks(chunk_size)
            .map(|chunk| {
                scope.spawn(move || {
                    let mut local = Vec::with_capacity(chunk.len());
                    for &p in chunk {
                        if let Some(j) = scan_one_json(p, art_dir) {
                            local.push(j);
                        }
                    }
                    local
                })
            })
            .collect();
        handles.into_iter().map(|h| h.join().unwrap_or_default()).collect()
    });
    let mut out = String::with_capacity(paths.len() * 260 + 2);
    out.push('[');
    let mut first = true;
    for part in parts {
        for item in part {
            if !first { out.push(','); }
            first = false;
            out.push_str(&item);
        }
    }
    out.push(']');
    out
}

// ------------------------------------------------------------------ C ABI exports
unsafe fn write_out(data: String, out_ptr: *mut *mut u8, out_len: *mut usize) -> i32 {
    let mut bytes = data.into_bytes().into_boxed_slice();
    let len = bytes.len();
    let ptr = bytes.as_mut_ptr();
    std::mem::forget(bytes);
    *out_ptr = ptr;
    *out_len = len;
    0
}

#[no_mangle]
pub unsafe extern "C" fn prism_scan_batch(
    paths_ptr: *const u8,
    paths_len: usize,
    art_dir_ptr: *const u8,
    art_dir_len: usize,
    out_ptr: *mut *mut u8,
    out_len: *mut usize,
) -> i32 {
    if out_ptr.is_null() || out_len.is_null() {
        return -1;
    }
    let paths_raw = if paths_ptr.is_null() || paths_len == 0 {
        ""
    } else {
        match std::str::from_utf8(slice::from_raw_parts(paths_ptr, paths_len)) {
            Ok(s) => s,
            Err(_) => return -2,
        }
    };
    let art_dir_str = if art_dir_ptr.is_null() || art_dir_len == 0 {
        ""
    } else {
        match std::str::from_utf8(slice::from_raw_parts(art_dir_ptr, art_dir_len)) {
            Ok(s) => s,
            Err(_) => return -3,
        }
    };
    let paths: Vec<&str> = paths_raw
        .lines()
        .map(|l| l.trim())
        .filter(|l| !l.is_empty())
        .collect();
    let art_dir = PathBuf::from(art_dir_str);
    let json = scan_batch_parallel(&paths, &art_dir);
    write_out(json, out_ptr, out_len)
}

#[no_mangle]
pub unsafe extern "C" fn prism_scan_file(
    path_ptr: *const u8,
    path_len: usize,
    art_dir_ptr: *const u8,
    art_dir_len: usize,
    out_ptr: *mut *mut u8,
    out_len: *mut usize,
) -> i32 {
    if path_ptr.is_null() || out_ptr.is_null() || out_len.is_null() {
        return -1;
    }
    let path_str = match std::str::from_utf8(slice::from_raw_parts(path_ptr, path_len)) {
        Ok(s) => s,
        Err(_) => return -2,
    };
    let art_dir_str = if art_dir_ptr.is_null() || art_dir_len == 0 {
        ""
    } else {
        match std::str::from_utf8(slice::from_raw_parts(art_dir_ptr, art_dir_len)) {
            Ok(s) => s,
            Err(_) => return -3,
        }
    };
    match scan_one_json(path_str, Path::new(art_dir_str)) {
        Some(json) => write_out(json, out_ptr, out_len),
        None => 1,
    }
}

#[no_mangle]
pub unsafe extern "C" fn prism_free_buf(ptr: *mut u8, len: usize) {
    if !ptr.is_null() && len > 0 {
        let _ = Box::from_raw(slice::from_raw_parts_mut(ptr, len));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sha1_matches_dotnet_id_of() {
        // Known SHA-1 prefix of "c:\\music\\test.flac" (lowercase UTF-8)
        let id = id_of("C:\\Music\\Test.flac");
        assert_eq!(id.len(), 20);
        assert_eq!(id, id_of("c:\\music\\test.flac"));
        let abc = sha1_digest(b"abc");
        assert_eq!(&abc[0..4], &[0xa9, 0x99, 0x3e, 0x36]);
    }

    #[test]
    fn parses_wav_metadata_and_duration() {
        let mut wav = Vec::new();
        wav.extend_from_slice(b"RIFF");
        wav.extend_from_slice(&0u32.to_le_bytes()); // placeholder
        wav.extend_from_slice(b"WAVE");
        // fmt chunk: PCM stereo 48kHz 24-bit
        wav.extend_from_slice(b"fmt ");
        wav.extend_from_slice(&16u32.to_le_bytes());
        wav.extend_from_slice(&1u16.to_le_bytes()); // PCM
        wav.extend_from_slice(&2u16.to_le_bytes()); // stereo
        wav.extend_from_slice(&48000u32.to_le_bytes());
        wav.extend_from_slice(&288000u32.to_le_bytes()); // byteRate = 48000*2*3
        wav.extend_from_slice(&6u16.to_le_bytes());
        wav.extend_from_slice(&24u16.to_le_bytes());
        // LIST INFO before data chunk so small synthetic file doesn't skip past EOF
        let info = b"INFOINAM\x06\x00\x00\x00Hello\x00IART\x04\x00\x00\x00Bob\x00";
        wav.extend_from_slice(b"LIST");
        wav.extend_from_slice(&(info.len() as u32).to_le_bytes());
        wav.extend_from_slice(info);
        // data chunk: 1 second header + padding to >= 128 bytes
        wav.extend_from_slice(b"data");
        wav.extend_from_slice(&288000u32.to_le_bytes());
        wav.resize(wav.len() + 64, 0);
        let riff_len = (wav.len() - 8) as u32;
        wav[4..8].copy_from_slice(&riff_len.to_le_bytes());

        let dir = std::env::temp_dir().join("prism_scan_test_wav");
        let _ = fs::create_dir_all(&dir);
        let path = dir.join("song.wav");
        fs::write(&path, &wav).unwrap();
        let json = scan_one_json(path.to_str().unwrap(), &dir).unwrap();
        assert!(json.contains("\"sampleRate\":48000"), "{}", json);
        assert!(json.contains("\"bits\":24"), "{}", json);
        assert!(json.contains("\"duration\":1000"), "{}", json);
        assert!(json.contains("\"title\":\"Hello\""), "{}", json);
        assert!(json.contains("\"artist\":\"Bob\""), "{}", json);
        assert!(json.contains("\"lossless\":true"), "{}", json);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn parses_flac_streaminfo_and_vorbis_rg() {
        let mut flac = Vec::new();
        flac.extend_from_slice(b"fLaC");
        // STREAMINFO (34 bytes, not last)
        flac.extend_from_slice(&[0x00, 0x00, 0x00, 34]);
        let mut si = [0u8; 34];
        // sr = 96000 (0x17700), ch=2 (1), bps=24 (23), total_samples=96000*2=192000
        si[10] = 0x17;
        si[11] = 0x70;
        si[12] = 0x02 | 0x01; // sr low nibble 0, ch-1=1 (001), bps-1 high bit 1
        si[13] = 0x70;        // bps-1 low 4 bits 0111 -> 23 (+1=24)
        let ts = 192000u64;
        si[14] = ((ts >> 24) & 0xFF) as u8;
        si[15] = ((ts >> 16) & 0xFF) as u8;
        si[16] = ((ts >> 8) & 0xFF) as u8;
        si[17] = (ts & 0xFF) as u8;
        flac.extend_from_slice(&si);
        // VORBIS_COMMENT (last)
        let mut vc = Vec::new();
        vc.extend_from_slice(&0u32.to_le_bytes()); // vendor len
        vc.extend_from_slice(&4u32.to_le_bytes()); // 4 comments
        for c in ["TITLE=Prism", "ARTIST=IU", "DISCNUMBER=2/3", "REPLAYGAIN_TRACK_GAIN=-5.25 dB"] {
            vc.extend_from_slice(&(c.len() as u32).to_le_bytes());
            vc.extend_from_slice(c.as_bytes());
        }
        let vlen = vc.len();
        flac.extend_from_slice(&[0x84, ((vlen >> 16) & 0xFF) as u8, ((vlen >> 8) & 0xFF) as u8, (vlen & 0xFF) as u8]);
        flac.extend_from_slice(&vc);
        // pad to >= 128 bytes
        flac.resize(200, 0);

        let dir = std::env::temp_dir().join("prism_scan_test_flac");
        let _ = fs::create_dir_all(&dir);
        let path = dir.join("hi.flac");
        fs::write(&path, &flac).unwrap();
        let json = scan_one_json(path.to_str().unwrap(), &dir).unwrap();
        assert!(json.contains("\"sampleRate\":96000"), "{}", json);
        assert!(json.contains("\"bits\":24"), "{}", json);
        assert!(json.contains("\"duration\":2000"), "{}", json);
        assert!(json.contains("\"title\":\"Prism\""), "{}", json);
        assert!(json.contains("\"artist\":\"IU\""), "{}", json);
        assert!(json.contains("\"rgTrack\":-5.25"), "{}", json);
        assert!(json.contains("\"disc\":2"), "{}", json);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn parses_mp3_id3v24_and_rg() {
        let mut mp3 = Vec::new();
        let mut frames = Vec::new();
        let mut add_txt = |id: &[u8; 4], val: &str| {
            let mut body = vec![3u8]; // UTF-8
            body.extend_from_slice(val.as_bytes());
            frames.extend_from_slice(id);
            frames.extend_from_slice(&(body.len() as u32).to_be_bytes());
            frames.extend_from_slice(&[0, 0]);
            frames.extend_from_slice(&body);
        };
        add_txt(b"TIT2", "밤편지");
        add_txt(b"TPE1", "아이유");
        add_txt(b"TPOS", "1/2");
        let mut txxx = vec![3u8];
        txxx.extend_from_slice(b"REPLAYGAIN_TRACK_GAIN\0-6.50 dB");
        frames.extend_from_slice(b"TXXX");
        frames.extend_from_slice(&(txxx.len() as u32).to_be_bytes());
        frames.extend_from_slice(&[0, 0]);
        frames.extend_from_slice(&txxx);

        let fsz = frames.len();
        mp3.extend_from_slice(&[
            b'I', b'D', b'3', 4, 0, 0,
            ((fsz >> 21) & 127) as u8, ((fsz >> 14) & 127) as u8,
            ((fsz >> 7) & 127) as u8, (fsz & 127) as u8,
        ]);
        mp3.extend_from_slice(&frames);
        // MPEG1 Layer3 128kbps 44.1kHz frame header
        mp3.extend_from_slice(&[0xFF, 0xFB, 0x90, 0x00]);
        mp3.resize(16384, 0);

        let dir = std::env::temp_dir().join("prism_scan_test_mp3");
        let _ = fs::create_dir_all(&dir);
        let path = dir.join("song.mp3");
        fs::write(&path, &mp3).unwrap();
        let json = scan_one_json(path.to_str().unwrap(), &dir).unwrap();
        assert!(json.contains("\"title\":\"밤편지\""), "{}", json);
        assert!(json.contains("\"artist\":\"아이유\""), "{}", json);
        assert!(json.contains("\"rgTrack\":-6.50"), "{}", json);
        assert!(json.contains("\"disc\":1"), "{}", json);
        assert!(json.contains("\"sampleRate\":44100"), "{}", json);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn batch_scans_multiple_files() {
        let dir = std::env::temp_dir().join("prism_scan_test_batch");
        let _ = fs::create_dir_all(&dir);
        let p1 = dir.join("a.wav");
        let p2 = dir.join("b.wav");
        let mut buf = vec![0u8; 200];
        buf[0..4].copy_from_slice(b"RIFF");
        buf[8..12].copy_from_slice(b"WAVE");
        fs::write(&p1, &buf).unwrap();
        fs::write(&p2, &buf).unwrap();
        let out = scan_batch_parallel(&[p1.to_str().unwrap(), p2.to_str().unwrap()], &dir);
        assert!(out.starts_with('[') && out.ends_with(']'), "{}", out);
        assert_eq!(out.matches("\"codec\":\"WAV\"").count(), 2, "{}", out);
        let _ = fs::remove_dir_all(&dir);
    }
}

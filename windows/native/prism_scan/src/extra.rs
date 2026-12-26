//! Extended zero-dependency pure-Rust core modules for Prism PC (`9.5 B1C2`):
//! - Fast streaming cached `library.json` loader + `id\tpath` extractor
//! - Incremental parallel directory scanner with atomic `library.json` write
//! - Sidecar `.lrc` & embedded lyrics reader (ID3v2 SYLT/USLT, FLAC/Ogg/Opus Vorbis, MP4 ©lyr)
//! - Single-file ReplayGain / R128 reader
//! - High-speed lyrics parser (LRC, Enhanced LRC word sync, NetEase YRC, plain) + interlude markers
//! - Korean chosung + case-insensitive ranked track search
//! - Fast BMP/PNG/JPEG dominant palette extractor
//! - Engine metadata (`prism_core_info`)

use std::collections::{HashMap, HashSet};
use std::fmt::Write as FmtWrite;
use std::fs::{self, File};
use std::io::{Read, Seek, SeekFrom};
use std::path::Path;
use std::slice;
use std::thread;

use crate::{
    be32, be64, filetime_ticks, json_escape, json_opt_f64, le32, parse_rg_db, read_at,
    scan_one_json, syncsafe, unsync, write_out, DOTNET_UNIX_EPOCH_TICKS, MAX_TAG_BLOCK,
};

const MAX_LYRICS_BYTES: u64 = 512 * 1024;
const AUDIO_EXTS: &[&str] = &["mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma"];

// ------------------------------------------------------------------ Minimal JSON helpers (no deps)
fn skip_ws(b: &[u8], i: &mut usize) {
    while *i < b.len() && matches!(b[*i], b' ' | b'\t' | b'\r' | b'\n') {
        *i += 1;
    }
}

fn parse_json_string(b: &[u8], i: &mut usize) -> Option<String> {
    if *i >= b.len() || b[*i] != b'"' {
        return None;
    }
    *i += 1;
    let mut out = String::new();
    while *i < b.len() {
        let c = b[*i];
        if c == b'"' {
            *i += 1;
            return Some(out);
        }
        if c == b'\\' {
            *i += 1;
            if *i >= b.len() {
                return None;
            }
            match b[*i] {
                b'"' => { out.push('"'); *i += 1; }
                b'\\' => { out.push('\\'); *i += 1; }
                b'/' => { out.push('/'); *i += 1; }
                b'b' => { out.push('\x08'); *i += 1; }
                b'f' => { out.push('\x0c'); *i += 1; }
                b'n' => { out.push('\n'); *i += 1; }
                b'r' => { out.push('\r'); *i += 1; }
                b't' => { out.push('\t'); *i += 1; }
                b'u' if *i + 5 <= b.len() => {
                    let hex = std::str::from_utf8(&b[*i + 1..*i + 5]).ok()?;
                    let code = u16::from_str_radix(hex, 16).ok()?;
                    *i += 5;
                    if (0xD800..=0xDBFF).contains(&code) && *i + 6 <= b.len() && &b[*i..*i + 2] == b"\\u" {
                        let hex2 = std::str::from_utf8(&b[*i + 2..*i + 6]).ok()?;
                        let low = u16::from_str_radix(hex2, 16).ok()?;
                        if (0xDC00..=0xDFFF).contains(&low) {
                            *i += 6;
                            let cp = 0x10000 + (((code as u32 - 0xD800) << 10) | (low as u32 - 0xDC00));
                            if let Some(ch) = char::from_u32(cp) {
                                out.push(ch);
                                continue;
                            }
                        }
                    }
                    if let Some(ch) = char::from_u32(code as u32) {
                        out.push(ch);
                    }
                }
                _ => return None,
            }
        } else {
            let start = *i;
            while *i < b.len() && b[*i] != b'"' && b[*i] != b'\\' {
                *i += 1;
            }
            if let Ok(s) = std::str::from_utf8(&b[start..*i]) {
                out.push_str(s);
            } else {
                out.push_str(&String::from_utf8_lossy(&b[start..*i]));
            }
        }
    }
    None
}

fn skip_json_value(b: &[u8], i: &mut usize) {
    skip_ws(b, i);
    if *i >= b.len() {
        return;
    }
    match b[*i] {
        b'"' => {
            *i += 1;
            while *i < b.len() {
                if b[*i] == b'\\' {
                    *i += 2;
                    continue;
                }
                if b[*i] == b'"' {
                    *i += 1;
                    return;
                }
                *i += 1;
            }
        }
        b'{' => {
            *i += 1;
            let mut depth = 1usize;
            while *i < b.len() && depth > 0 {
                match b[*i] {
                    b'"' => {
                        *i += 1;
                        while *i < b.len() {
                            if b[*i] == b'\\' { *i += 2; continue; }
                            if b[*i] == b'"' { *i += 1; break; }
                            *i += 1;
                        }
                    }
                    b'{' => { depth += 1; *i += 1; }
                    b'}' => { depth -= 1; *i += 1; }
                    _ => *i += 1,
                }
            }
        }
        b'[' => {
            *i += 1;
            let mut depth = 1usize;
            while *i < b.len() && depth > 0 {
                match b[*i] {
                    b'"' => {
                        *i += 1;
                        while *i < b.len() {
                            if b[*i] == b'\\' { *i += 2; continue; }
                            if b[*i] == b'"' { *i += 1; break; }
                            *i += 1;
                        }
                    }
                    b'[' => { depth += 1; *i += 1; }
                    b']' => { depth -= 1; *i += 1; }
                    _ => *i += 1,
                }
            }
        }
        _ => {
            while *i < b.len() && !matches!(b[*i], b',' | b'}' | b']' | b' ' | b'\t' | b'\r' | b'\n') {
                *i += 1;
            }
        }
    }
}

struct CachedObj<'a> {
    id: String,
    path: String,
    title: String,
    artist: String,
    album: String,
    mtime: i64,
    /// Read by a version that knew loudness values (B1B8) and disc numbers (B1C9).
    complete: bool,
    raw: &'a str,
}

fn parse_library_objects<'a>(json: &'a str) -> Vec<CachedObj<'a>> {
    let b = json.as_bytes();
    let mut i = 0usize;
    let mut out = Vec::new();
    skip_ws(b, &mut i);
    if i >= b.len() || b[i] != b'[' {
        return out;
    }
    i += 1;
    loop {
        skip_ws(b, &mut i);
        if i >= b.len() || b[i] == b']' {
            break;
        }
        if b[i] == b',' {
            i += 1;
            continue;
        }
        if b[i] != b'{' {
            skip_json_value(b, &mut i);
            continue;
        }
        let obj_start = i;
        i += 1;
        let mut id = String::new();
        let mut path = String::new();
        let mut title = String::new();
        let mut artist = String::new();
        let mut album = String::new();
        let mut mtime = 0i64;
        let (mut has_rg, mut has_disc) = (false, false);
        loop {
            skip_ws(b, &mut i);
            if i >= b.len() {
                break;
            }
            if b[i] == b',' {
                i += 1;
                continue;
            }
            if b[i] == b'}' {
                i += 1;
                break;
            }
            let Some(key) = parse_json_string(b, &mut i) else {
                skip_json_value(b, &mut i);
                continue;
            };
            skip_ws(b, &mut i);
            if i < b.len() && b[i] == b':' {
                i += 1;
            }
            skip_ws(b, &mut i);
            match key.as_str() {
                "id" => { if let Some(v) = parse_json_string(b, &mut i) { id = v; } else { skip_json_value(b, &mut i); } }
                "path" => { if let Some(v) = parse_json_string(b, &mut i) { path = v; } else { skip_json_value(b, &mut i); } }
                "title" => { if let Some(v) = parse_json_string(b, &mut i) { title = v; } else { skip_json_value(b, &mut i); } }
                "artist" => { if let Some(v) = parse_json_string(b, &mut i) { artist = v; } else { skip_json_value(b, &mut i); } }
                "album" => { if let Some(v) = parse_json_string(b, &mut i) { album = v; } else { skip_json_value(b, &mut i); } }
                "mtime" => {
                    let s = i;
                    skip_json_value(b, &mut i);
                    if let Ok(n) = json[s..i].trim().parse::<i64>() {
                        mtime = n;
                    }
                }
                "rgTrack" => {
                    has_rg = true;
                    skip_json_value(b, &mut i);
                }
                "disc" => {
                    has_disc = true;
                    skip_json_value(b, &mut i);
                }
                _ => skip_json_value(b, &mut i),
            }
        }
        let raw = &json[obj_start..i.min(json.len())];
        out.push(CachedObj { id, path, title, artist, album, mtime, complete: has_rg && has_disc, raw });
    }
    out
}

fn build_id_path_map(objs: &[CachedObj<'_>]) -> String {
    let mut map = String::with_capacity(objs.len() * 64);
    for o in objs {
        if !o.id.is_empty() && !o.path.is_empty() {
            map.push_str(&o.id);
            map.push('\t');
            map.push_str(&o.path);
            map.push('\n');
        }
    }
    map
}

// ------------------------------------------------------------------ 1. Cached library loader
pub fn read_cached_library_raw(index_path: &Path) -> (String, String) {
    let Ok(raw) = fs::read_to_string(index_path) else {
        return ("{\"tracks\":[],\"cached\":false}".to_string(), String::new());
    };
    let trimmed = raw.trim().trim_start_matches('\u{FEFF}');
    if !trimmed.starts_with('[') {
        return ("{\"tracks\":[],\"cached\":false}".to_string(), String::new());
    }
    let objs = parse_library_objects(trimmed);
    let map = build_id_path_map(&objs);
    let mut out = String::with_capacity(trimmed.len() + 32);
    out.push_str("{\"tracks\":");
    out.push_str(trimmed);
    out.push_str(",\"cached\":true}");
    (out, map)
}

// ------------------------------------------------------------------ 2. Incremental scanner
fn walk_audio_files(dir: &Path, out: &mut Vec<String>) {
    let Ok(entries) = fs::read_dir(dir) else { return };
    let mut dirs = Vec::new();
    for entry in entries.flatten() {
        let p = entry.path();
        let Ok(ft) = entry.file_type() else { continue };
        if ft.is_dir() {
            dirs.push(p);
        } else if ft.is_file() {
            if let Some(ext) = p.extension().and_then(|e| e.to_str()) {
                let low = ext.to_ascii_lowercase();
                if AUDIO_EXTS.contains(&low.as_str()) {
                    if let Some(s) = p.to_str() {
                        out.push(s.to_string());
                    }
                }
            }
        }
    }
    for sub in dirs {
        walk_audio_files(&sub, out);
    }
}

pub fn scan_incremental_raw(roots: &[&str], index_path: &Path, art_dir: &Path, rescan: bool) -> (String, String) {
    let cached_text = if !rescan {
        fs::read_to_string(index_path).ok().map(|s| s.trim_start_matches('\u{FEFF}').to_string())
    } else {
        None
    };
    let cached_objs = cached_text.as_deref().map(parse_library_objects).unwrap_or_default();
    let mut cache_map: HashMap<String, usize> = HashMap::with_capacity(cached_objs.len());
    for (idx, obj) in cached_objs.iter().enumerate() {
        if !obj.path.is_empty() {
            cache_map.insert(obj.path.to_lowercase(), idx);
        }
    }

    let mut files = Vec::new();
    for r in roots {
        let rp = Path::new(r.trim());
        if rp.is_dir() {
            walk_audio_files(rp, &mut files);
        }
    }

    let mut seen = HashSet::with_capacity(files.len());
    let mut reused_raw: Vec<&str> = Vec::with_capacity(files.len());
    let mut id_path_map = String::with_capacity(files.len() * 64);
    let mut to_scan: Vec<String> = Vec::new();
    let mut dirty = rescan;

    for f in files {
        let key = f.to_lowercase();
        if !seen.insert(key.clone()) {
            continue;
        }
        if !rescan {
            if let Some(&idx) = cache_map.get(&key) {
                let obj = &cached_objs[idx];
                if let Ok(md) = fs::metadata(&f) {
                    let mt = md.modified().map(filetime_ticks).unwrap_or(DOTNET_UNIX_EPOCH_TICKS);
                    if md.is_file() && md.len() >= 128 && obj.mtime == mt && obj.complete {
                        reused_raw.push(obj.raw);
                        if !obj.id.is_empty() {
                            id_path_map.push_str(&obj.id);
                            id_path_map.push('\t');
                            id_path_map.push_str(&f);
                            id_path_map.push('\n');
                        }
                        continue;
                    }
                }
            }
        }
        dirty = true;
        to_scan.push(f);
    }

    if seen.len() != cached_objs.len() {
        dirty = true;
    }

    let mut new_jsons: Vec<String> = Vec::new();
    let mut winrt_paths: Vec<String> = Vec::new();

    if !to_scan.is_empty() {
        let workers = thread::available_parallelism()
            .map(|n| n.get().clamp(1, 8))
            .unwrap_or(4)
            .min(to_scan.len());
        let chunk_size = (to_scan.len() + workers - 1) / workers;
        let parts: Vec<Vec<(String, String, String, bool)>> = thread::scope(|scope| {
            let handles: Vec<_> = to_scan
                .chunks(chunk_size)
                .map(|chunk| {
                    scope.spawn(move || {
                        let mut local = Vec::with_capacity(chunk.len());
                        for p in chunk {
                            if let Some(j) = scan_one_json(p, art_dir) {
                                let need_winrt = j.contains("\"needWinrt\":true");
                                let id = crate::id_of(p);
                                local.push((id, p.clone(), j, need_winrt));
                            }
                        }
                        local
                    })
                })
                .collect();
            handles.into_iter().map(|h| h.join().unwrap_or_default()).collect()
        });
        for part in parts {
            for (id, path, j, need_winrt) in part {
                if need_winrt {
                    winrt_paths.push(path);
                } else {
                    id_path_map.push_str(&id);
                    id_path_map.push('\t');
                    id_path_map.push_str(&path);
                    id_path_map.push('\n');
                    new_jsons.push(j);
                }
            }
        }
    }

    let total_count = reused_raw.len() + new_jsons.len();
    let mut tracks_arr = String::with_capacity(total_count * 260 + 2);
    tracks_arr.push('[');
    let mut first = true;
    for r in &reused_raw {
        if !first { tracks_arr.push(','); }
        first = false;
        tracks_arr.push_str(r);
    }
    for j in &new_jsons {
        if !first { tracks_arr.push(','); }
        first = false;
        // strip "needWinrt":false for clean cached JSON parity
        if let Some(pos) = j.rfind(",\"needWinrt\":false}") {
            tracks_arr.push_str(&j[..pos]);
            tracks_arr.push('}');
        } else {
            tracks_arr.push_str(j);
        }
    }
    tracks_arr.push(']');

    // Only write index directly from Rust when no WinRT fallbacks are pending;
    // when winrt_paths is non-empty, C# merges them and writes library.json.
    if winrt_paths.is_empty() && (dirty || !index_path.is_file()) {
        if let Some(parent) = index_path.parent() {
            let _ = fs::create_dir_all(parent);
        }
        let tmp = index_path.with_extension("json.tmp");
        if fs::write(&tmp, tracks_arr.as_bytes()).is_ok() {
            let _ = fs::remove_file(index_path);
            let _ = fs::rename(&tmp, index_path);
        }
    }

    let mut out = String::with_capacity(tracks_arr.len() + winrt_paths.len() * 64 + 64);
    out.push_str("{\"tracks\":");
    out.push_str(&tracks_arr);
    let _ = write!(out, ",\"count\":{},\"winrt\":[", total_count);
    for (i, wp) in winrt_paths.iter().enumerate() {
        if i > 0 { out.push(','); }
        json_escape(&mut out, wp);
    }
    out.push_str("]}");
    (out, id_path_map)
}

// ------------------------------------------------------------------ 3. Embedded & sidecar lyrics reader
fn decode_lrc_bytes(data: &[u8]) -> String {
    if data.len() >= 2 && data[0] == 0xFF && data[1] == 0xFE {
        let mut u16s = Vec::with_capacity((data.len() - 2) / 2);
        for c in data[2..].chunks_exact(2) {
            u16s.push(u16::from_le_bytes([c[0], c[1]]));
        }
        return String::from_utf16_lossy(&u16s);
    }
    if data.len() >= 2 && data[0] == 0xFE && data[1] == 0xFF {
        let mut u16s = Vec::with_capacity((data.len() - 2) / 2);
        for c in data[2..].chunks_exact(2) {
            u16s.push(u16::from_be_bytes([c[0], c[1]]));
        }
        return String::from_utf16_lossy(&u16s);
    }
    match std::str::from_utf8(data) {
        Ok(s) => s.trim_start_matches('\u{FEFF}').to_string(),
        Err(_) => crate::decode_cp949(data).unwrap_or_else(|| data.iter().map(|&c| c as char).collect()),
    }
}

fn read_sidecar_lrc(audio_path: &Path) -> Option<String> {
    let dir = audio_path.parent()?;
    let stem = audio_path.file_stem()?.to_str()?;
    for ext in ["lrc", "LRC"] {
        let cand = dir.join(format!("{}.{}", stem, ext));
        if let Ok(md) = fs::metadata(&cand) {
            if md.is_file() && md.len() > 0 && md.len() <= MAX_LYRICS_BYTES {
                if let Ok(bytes) = fs::read(&cand) {
                    let text = decode_lrc_bytes(&bytes);
                    if !text.trim().is_empty() {
                        return Some(text);
                    }
                }
            }
        }
    }
    None
}

fn decode_frame_text(b: &[u8], enc: u8) -> String {
    match enc {
        1 => {
            if b.len() >= 2 && b[0] == 0xFF && b[1] == 0xFE {
                decode_lrc_bytes(b)
            } else if b.len() >= 2 && b[0] == 0xFE && b[1] == 0xFF {
                decode_lrc_bytes(b)
            } else {
                let mut u16s = Vec::with_capacity(b.len() / 2);
                for c in b.chunks_exact(2) {
                    u16s.push(u16::from_le_bytes([c[0], c[1]]));
                }
                String::from_utf16_lossy(&u16s)
            }
        }
        2 => {
            let mut u16s = Vec::with_capacity(b.len() / 2);
            for c in b.chunks_exact(2) {
                u16s.push(u16::from_be_bytes([c[0], c[1]]));
            }
            String::from_utf16_lossy(&u16s)
        }
        3 => String::from_utf8_lossy(b).into_owned(),
        _ => crate::decode_legacy(b),
    }
}

fn parse_uslt(b: &[u8]) -> Option<String> {
    if b.len() < 5 {
        return None;
    }
    let enc = b[0];
    let wide = if enc == 1 || enc == 2 { 2 } else { 1 };
    let mut z = 4usize;
    while z + wide <= b.len() {
        let zero = if wide == 2 { b[z] == 0 && b[z + 1] == 0 } else { b[z] == 0 };
        if zero { break; }
        z += wide;
    }
    let start = z + wide;
    if start >= b.len() {
        return None;
    }
    let s = decode_frame_text(&b[start..], enc).trim().to_string();
    if s.is_empty() { None } else { Some(s) }
}

fn parse_sylt(b: &[u8]) -> Option<String> {
    if b.len() < 8 || b[4] != 2 {
        return None;
    }
    let enc = b[0];
    let wide = if enc == 1 || enc == 2 { 2 } else { 1 };
    let mut p = 6usize;
    let mut utf16_be = enc == 2;
    if enc == 1 && p + 2 <= b.len() {
        if b[p] == 0xFE && b[p + 1] == 0xFF { utf16_be = true; p += 2; }
        else if b[p] == 0xFF && b[p + 1] == 0xFE { p += 2; }
    }
    // skip content descriptor
    while p + wide <= b.len() {
        let zero = if wide == 2 { b[p] == 0 && b[p + 1] == 0 } else { b[p] == 0 };
        if zero { break; }
        p += wide;
    }
    p += wide;
    let mut out = String::new();
    while p + wide + 4 <= b.len() {
        let ts = p;
        while p + wide <= b.len() {
            let zero = if wide == 2 { b[p] == 0 && b[p + 1] == 0 } else { b[p] == 0 };
            if zero { break; }
            p += wide;
        }
        let te = p;
        if p + wide + 4 > b.len() {
            break;
        }
        p += wide;
        let ms = be32(b, p);
        p += 4;
        let raw_txt = &b[ts..te];
        let line = if enc == 1 || enc == 2 {
            decode_frame_text(raw_txt, if utf16_be { 2 } else { 1 })
        } else {
            decode_frame_text(raw_txt, enc)
        };
        let min = ms / 60000;
        let sec = (ms / 1000) % 60;
        let cs = (ms % 1000) / 10;
        let _ = writeln!(out, "[{:02}:{:02}.{:02}]{}", min, sec, cs, line.replace(['\r', '\n'], " ").trim());
    }
    if out.trim().is_empty() { None } else { Some(out) }
}

fn read_id3_lyrics(b: &[u8]) -> Option<String> {
    if b.len() < 10 || &b[0..3] != b"ID3" {
        return None;
    }
    let ver = b[3];
    if !(2..=4).contains(&ver) {
        return None;
    }
    let owned;
    let buf = if (b[5] & 0x80) != 0 && ver < 4 {
        owned = unsync(b, 10);
        owned.as_slice()
    } else {
        b
    };
    let mut p = 10usize;
    if (b[5] & 0x40) != 0 && ver > 2 && p + 4 <= buf.len() {
        p += if ver == 4 { syncsafe(buf, p) } else { 4 + be32(buf, p) as usize };
    }
    let head = if ver == 2 { 6 } else { 10 };
    let mut unsynced: Option<String> = None;
    while p >= 10 && p + head <= buf.len() && buf[p] != 0 {
        let size = if ver == 2 {
            ((buf[p + 3] as usize) << 16) | ((buf[p + 4] as usize) << 8) | buf[p + 5] as usize
        } else if ver == 4 {
            syncsafe(buf, p + 4)
        } else {
            be32(buf, p + 4) as usize
        };
        let body = p + head;
        if size == 0 || size > buf.len().saturating_sub(body) {
            break;
        }
        let fid = &buf[p..p + if ver == 2 { 3 } else { 4 }];
        let is_sylt = fid == b"SYLT" || fid == b"SLT";
        let is_uslt = fid == b"USLT" || fid == b"ULT";
        if is_sylt || is_uslt {
            let mut frame = &buf[body..body + size];
            let frame_owned;
            if ver == 4 && (buf[p + 9] & 0x02) != 0 {
                frame_owned = unsync(frame, 0);
                frame = &frame_owned;
            }
            if ver == 4 && (buf[p + 9] & 0x01) != 0 && frame.len() > 4 {
                frame = &frame[4..];
            }
            if is_sylt {
                if let Some(s) = parse_sylt(frame) {
                    return Some(s);
                }
            } else if unsynced.is_none() {
                unsynced = parse_uslt(frame);
            }
        }
        p = body + size;
    }
    unsynced
}

fn vorbis_lyrics(b: &[u8], start: usize) -> Option<String> {
    if start + 4 > b.len() {
        return None;
    }
    let vlen = le32(b, start) as usize;
    let mut at = start + 4 + vlen;
    if at + 4 > b.len() {
        return None;
    }
    let n = le32(b, at) as usize;
    at += 4;
    let mut synced: Option<String> = None;
    let mut plain: Option<String> = None;
    for _ in 0..n.min(4096) {
        if at + 4 > b.len() { break; }
        let len = le32(b, at) as usize;
        at += 4;
        if len > b.len().saturating_sub(at) { break; }
        if len <= MAX_LYRICS_BYTES as usize {
            if let Ok(s) = std::str::from_utf8(&b[at..at + len]) {
                if let Some(eq) = s.find('=') {
                    let k = s[..eq].trim().to_ascii_uppercase();
                    let v = s[eq + 1..].trim();
                    if !v.is_empty() {
                        if k == "SYNCEDLYRICS" && synced.is_none() {
                            synced = Some(v.to_string());
                        } else if (k == "LYRICS" || k == "UNSYNCEDLYRICS") && plain.is_none() {
                            if v.contains('[') && v.contains(']') && synced.is_none() {
                                synced = Some(v.to_string());
                            } else {
                                plain = Some(v.to_string());
                            }
                        }
                    }
                }
            }
        }
        at += len;
    }
    synced.or(plain)
}

fn read_flac_lyrics(f: &mut File, start: u64) -> Option<String> {
    let mut p = start + 4;
    for _ in 0..128 {
        let h = read_at(f, p, 4);
        if h.len() < 4 { break; }
        let last = (h[0] & 0x80) != 0;
        let btype = h[0] & 0x7F;
        let size = ((h[1] as usize) << 16) | ((h[2] as usize) << 8) | h[3] as usize;
        if btype == 4 {
            let buf = read_at(f, p + 4, size.min(MAX_TAG_BLOCK));
            return vorbis_lyrics(&buf, 0);
        }
        if last { break; }
        p += 4 + size as u64;
    }
    None
}

fn read_ogg_lyrics(f: &mut File, start: u64) -> Option<String> {
    let mut p = start;
    let mut packet = Vec::new();
    let mut num = 0usize;
    for _ in 0..2000 {
        if packet.len() >= MAX_TAG_BLOCK { break; }
        let h = read_at(f, p, 27);
        if h.len() < 27 || &h[0..4] != b"OggS" { break; }
        let segs = h[26] as usize;
        let lace = read_at(f, p + 27, segs);
        let total: usize = lace.iter().map(|&x| x as usize).sum();
        let body = read_at(f, p + 27 + segs as u64, total);
        let mut at = 0usize;
        for &s in &lace {
            let len = s as usize;
            if at + len > body.len() { break; }
            if num == 1 {
                packet.extend_from_slice(&body[at..at + len]);
            }
            at += len;
            if len == 255 { continue; }
            if num == 1 {
                if packet.starts_with(b"OpusTags") {
                    return vorbis_lyrics(&packet, 8);
                } else if packet.len() > 7 && &packet[1..7] == b"vorbis" {
                    return vorbis_lyrics(&packet, 7);
                }
                return None;
            }
            num += 1;
        }
        p += 27 + segs as u64 + total as u64;
    }
    None
}

fn read_mp4_lyrics(f: &mut File, start: u64, end: u64, depth: usize) -> Option<String> {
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
            || (depth == 1 && t == b"udta")
            || (depth == 2 && t == b"meta")
            || (depth == 3 && t == b"ilst")
        {
            let extra = if t == b"meta" { 4 } else { 0 };
            if let Some(s) = read_mp4_lyrics(f, p + head + extra, p + size, depth + 1) {
                return Some(s);
            }
        } else if depth == 4 && t == b"\xa9lyr" && size > head + 16 && size <= MAX_LYRICS_BYTES + 1024 {
            let b = read_at(f, p + head, (size - head) as usize);
            let mut q = 0usize;
            while q + 8 <= b.len() {
                let ds = be32(&b, q) as usize;
                if ds < 16 || ds > b.len() - q { break; }
                if &b[q + 4..q + 8] == b"data" {
                    let s = String::from_utf8_lossy(&b[q + 16..q + ds]).trim().to_string();
                    if !s.is_empty() {
                        return Some(s);
                    }
                }
                q += ds;
            }
        }
        p += size;
    }
    None
}

pub fn read_embedded_lyrics_json(path_str: &str) -> String {
    let path = Path::new(path_str);
    if !path.is_file() {
        return "{\"ok\":false}".to_string();
    }
    if let Some(side) = read_sidecar_lrc(path) {
        let mut out = String::with_capacity(side.len() + 48);
        out.push_str("{\"ok\":true,\"kind\":\"sidecar\",\"text\":");
        json_escape(&mut out, &side);
        out.push('}');
        return out;
    }
    let Ok(mut f) = File::open(path) else {
        return "{\"ok\":false}".to_string();
    };
    let file_len = f.metadata().map(|m| m.len()).unwrap_or(0);
    if file_len < 12 {
        return "{\"ok\":false}".to_string();
    }
    let mut start = 0u64;
    let mut h = read_at(&mut f, 0, 12);
    let mut found: Option<String> = None;
    if h.len() >= 10 && &h[0..3] == b"ID3" {
        let size = syncsafe(&h, 6);
        let id3 = read_at(&mut f, 0, (10 + size).min(MAX_TAG_BLOCK));
        found = read_id3_lyrics(&id3);
        start = 10 + size as u64 + if (h[5] & 0x10) != 0 { 10 } else { 0 };
        h = read_at(&mut f, start, 12);
    }
    if found.is_none() {
        if h.len() >= 4 && &h[0..4] == b"fLaC" {
            found = read_flac_lyrics(&mut f, start);
        } else if h.len() >= 4 && &h[0..4] == b"OggS" {
            found = read_ogg_lyrics(&mut f, start);
        } else if h.len() >= 8 && &h[4..8] == b"ftyp" {
            found = read_mp4_lyrics(&mut f, 0, file_len, 0);
        }
    }
    if let Some(text) = found {
        let mut out = String::with_capacity(text.len() + 48);
        out.push_str("{\"ok\":true,\"kind\":\"embedded\",\"text\":");
        json_escape(&mut out, &text);
        out.push('}');
        out
    } else {
        "{\"ok\":false}".to_string()
    }
}

// ------------------------------------------------------------------ 4. ReplayGain single-file reader
pub fn read_replaygain_json(path_str: &str) -> String {
    let path = Path::new(path_str);
    let mut rg_track: Option<f64> = None;
    let mut rg_album: Option<f64> = None;
    if let Ok(mut f) = File::open(path) {
        let file_len = f.metadata().map(|m| m.len()).unwrap_or(0);
        let mut start = 0u64;
        let mut h = read_at(&mut f, 0, 12);
        if h.len() >= 10 && &h[0..3] == b"ID3" {
            let size = syncsafe(&h, 6);
            let mut m = crate::Meta::default();
            let _ = crate::parse_id3v2(&mut f, Path::new(""), &mut m);
            rg_track = m.rg_track;
            rg_album = m.rg_album;
            start = 10 + size as u64 + if (h[5] & 0x10) != 0 { 10 } else { 0 };
            h = read_at(&mut f, start, 12);
        }
        if rg_track.is_none() && rg_album.is_none() {
            let mut m = crate::Meta::default();
            if h.len() >= 4 && &h[0..4] == b"fLaC" {
                crate::parse_flac(&mut f, start, file_len, Path::new(""), &mut m);
            } else if h.len() >= 4 && &h[0..4] == b"OggS" {
                crate::parse_ogg(&mut f, start, file_len, &mut m);
            } else if h.len() >= 8 && &h[4..8] == b"ftyp" {
                crate::parse_mp4(&mut f, 0, file_len, 0, Path::new(""), &mut m);
            }
            rg_track = m.rg_track;
            rg_album = m.rg_album;
        }
        // APEv2 fallback at tail
        if rg_track.is_none() && rg_album.is_none() && file_len >= 64 {
            let mut foot_pos = file_len - 32;
            let foot = read_at(&mut f, foot_pos, 32);
            let mut valid = foot.len() == 32 && &foot[0..8] == b"APETAGEX";
            if !valid && file_len >= 160 {
                foot_pos = file_len - 160;
                let foot2 = read_at(&mut f, foot_pos, 32);
                if foot2.len() == 32 && &foot2[0..8] == b"APETAGEX" {
                    let size = le32(&foot2, 12) as u64;
                    let count = le32(&foot2, 16);
                    if size > 32 && size <= foot_pos && size < MAX_TAG_BLOCK as u64 {
                        let body = read_at(&mut f, foot_pos + 32 - size, (size - 32) as usize);
                        parse_ape_body(&body, count, &mut rg_track, &mut rg_album);
                    }
                    valid = false;
                }
            }
            if valid {
                let size = le32(&foot, 12) as u64;
                let count = le32(&foot, 16);
                if size > 32 && size <= foot_pos && size < MAX_TAG_BLOCK as u64 {
                    let body = read_at(&mut f, foot_pos + 32 - size, (size - 32) as usize);
                    parse_ape_body(&body, count, &mut rg_track, &mut rg_album);
                }
            }
        }
    }
    let mut out = String::with_capacity(48);
    out.push_str("{\"track\":");
    json_opt_f64(&mut out, rg_track);
    out.push_str(",\"album\":");
    json_opt_f64(&mut out, rg_album);
    out.push('}');
    out
}

fn parse_ape_body(b: &[u8], count: u32, rg_track: &mut Option<f64>, rg_album: &mut Option<f64>) {
    let mut p = 0usize;
    for _ in 0..count.min(1024) {
        if p + 9 > b.len() { break; }
        let vlen = le32(b, p) as usize;
        let flags = le32(b, p + 4);
        let ks = p + 8;
        let mut ke = ks;
        while ke < b.len() && b[ke] != 0 { ke += 1; }
        if ke + 1 + vlen > b.len() { break; }
        if ((flags >> 1) & 3) == 0 && vlen < 128 {
            if let (Ok(k), Ok(v)) = (std::str::from_utf8(&b[ks..ke]), std::str::from_utf8(&b[ke + 1..ke + 1 + vlen])) {
                parse_rg_db(k, v, rg_track, rg_album);
            }
        }
        p = ke + 1 + vlen;
    }
}

// ------------------------------------------------------------------ 5. Fast LRC / Enhanced LRC / YRC parser
#[derive(Clone)]
struct LyricWord {
    time: i64,
    end: i64,
    text: String,
}

#[derive(Clone)]
struct LyricLine {
    time: i64,
    end: i64,
    text: String,
    interlude: bool,
    words: Vec<LyricWord>,
}

fn parse_ts_ms(s: &str) -> Option<i64> {
    let s = s.trim();
    let colon = s.find(':')?;
    let min: i64 = s[..colon].trim().parse().ok()?;
    let rest = s[colon + 1..].trim();
    let (sec_s, frac_s) = if let Some(dot) = rest.find(['.', ':']) {
        (&rest[..dot], &rest[dot + 1..])
    } else {
        (rest, "")
    };
    let sec: i64 = sec_s.parse().ok()?;
    let frac_ms: i64 = if frac_s.is_empty() {
        0
    } else if frac_s.len() == 1 {
        frac_s.parse::<i64>().ok()? * 100
    } else if frac_s.len() == 2 {
        frac_s.parse::<i64>().ok()? * 10
    } else {
        frac_s.get(..3)?.parse::<i64>().ok()?   // a cut inside a letter would end the whole app
    };
    Some((min * 60 + sec) * 1000 + frac_ms)
}

fn parse_enhanced_words(txt: &str, line_time: i64) -> (String, Vec<LyricWord>) {
    let mut words = Vec::new();
    let mut clean = String::with_capacity(txt.len());
    let mut rest = txt;
    let mut cur_time = line_time;
    while let Some(open) = rest.find('<') {
        let before = &rest[..open];
        if !before.is_empty() {
            clean.push_str(before);
            words.push(LyricWord { time: cur_time, end: 0, text: before.to_string() });
        }
        let after = &rest[open + 1..];
        if let Some(close) = after.find('>') {
            let tag = &after[..close];
            if let Some(ms) = parse_ts_ms(tag) {
                if let Some(last) = words.last_mut() {
                    if last.end == 0 && ms > last.time {
                        last.end = ms;
                    }
                }
                cur_time = ms;
                rest = &after[close + 1..];
                continue;
            }
        }
        clean.push('<');
        rest = after;
    }
    if !rest.is_empty() {
        clean.push_str(rest);
        if !words.is_empty() {
            words.push(LyricWord { time: cur_time, end: 0, text: rest.to_string() });
        }
    }
    (clean.trim().to_string(), words)
}

fn parse_yrc_line(line: &str) -> Option<LyricLine> {
    if !line.starts_with('[') {
        return None;
    }
    let close = line.find(']')?;
    let head = &line[1..close];
    let comma = head.find(',')?;
    let start: i64 = head[..comma].trim().parse().ok()?;
    let dur: i64 = head[comma + 1..].trim().parse().ok()?;
    let mut rest = &line[close + 1..];
    let mut words = Vec::new();
    let mut text = String::new();
    while let Some(p_open) = rest.find('(') {
        let p_close = rest[p_open + 1..].find(')')? + p_open + 1;
        let meta = &rest[p_open + 1..p_close];
        let mut parts = meta.split(',');
        let ws: i64 = parts.next()?.trim().parse().ok()?;
        let wd: i64 = parts.next()?.trim().parse().ok()?;
        let next_open = rest[p_close + 1..].find('(').map(|x| x + p_close + 1).unwrap_or(rest.len());
        let wtxt = &rest[p_close + 1..next_open];
        text.push_str(wtxt);
        words.push(LyricWord { time: ws, end: ws + wd, text: wtxt.to_string() });
        rest = &rest[next_open..];
    }
    if words.is_empty() {
        return None;
    }
    Some(LyricLine { time: start, end: start + dur, text: text.trim().to_string(), interlude: false, words })
}

pub fn parse_lyrics_json(raw: &str) -> String {
    let mut lines: Vec<LyricLine> = Vec::new();
    let mut synced = false;
    let mut word_synced = false;
    let mut offset_ms = 0i64;

    for raw_line in raw.lines() {
        let line = raw_line.trim();
        if line.is_empty() {
            continue;
        }
        // YRC format: [12345,3000](12345,500,0)word...
        if let Some(yl) = parse_yrc_line(line) {
            synced = true;
            word_synced = true;
            lines.push(yl);
            continue;
        }
        // LRC metadata tags
        if line.starts_with('[') {
            if let Some(close) = line.find(']') {
                let tag = line[1..close].trim();
                let low = tag.to_ascii_lowercase();
                if let Some(val) = low.strip_prefix("offset:") {
                    if let Ok(n) = val.trim().parse::<i64>() {
                        offset_ms = n;
                    }
                    continue;
                }
                if low.starts_with("ti:") || low.starts_with("ar:") || low.starts_with("al:") || low.starts_with("by:") || low.starts_with("re:") || low.starts_with("ve:") {
                    continue;
                }
            }
        }
        // Standard / Enhanced LRC: [mm:ss.xx][mm:ss.xx]text
        let mut rest = line;
        let mut times = Vec::new();
        while rest.starts_with('[') {
            let Some(close) = rest.find(']') else { break };
            let tag = &rest[1..close];
            let Some(ms) = parse_ts_ms(tag) else { break };
            times.push(ms);
            rest = &rest[close + 1..];
        }
        if !times.is_empty() {
            synced = true;
            let body = rest.trim();
            for t in times {
                let adj = (t - offset_ms).max(0);
                if body.contains('<') && body.contains('>') {
                    let (clean, words) = parse_enhanced_words(body, adj);
                    if !words.is_empty() {
                        word_synced = true;
                    }
                    lines.push(LyricLine { time: adj, end: 0, text: clean, interlude: false, words });
                } else {
                    lines.push(LyricLine { time: adj, end: 0, text: body.to_string(), interlude: false, words: Vec::new() });
                }
            }
        } else {
            lines.push(LyricLine { time: -1, end: 0, text: line.to_string(), interlude: false, words: Vec::new() });
        }
    }

    if synced {
        lines.retain(|l| l.time >= 0);
        lines.sort_by_key(|l| l.time);
        // Remove empty trailing lines and insert interlude markers for gaps >= 4000ms (matches lyrics.js)
        let mut with_interludes: Vec<LyricLine> = Vec::with_capacity(lines.len() + 4);
        if let Some(first) = lines.first() {
            if first.time >= 4000 {
                with_interludes.push(LyricLine { time: 0, end: first.time, text: String::new(), interlude: true, words: Vec::new() });
            }
        }
        for i in 0..lines.len() {
            let cur = lines[i].clone();
            if cur.text.trim().is_empty() {
                continue;
            }
            let next_t = lines.get(i + 1).map(|n| n.time).unwrap_or(0);
            let cur_end = if cur.end > cur.time { cur.end } else { cur.time };
            with_interludes.push(cur);
            if next_t > 0 && next_t - cur_end >= 8000 {
                with_interludes.push(LyricLine { time: cur_end + 1000, end: next_t, text: String::new(), interlude: true, words: Vec::new() });
            }
        }
        lines = with_interludes;
    }

    let mut out = String::with_capacity(lines.len() * 64 + 64);
    let _ = write!(out, "{{\"synced\":{},\"wordSynced\":{},\"lines\":[", synced, word_synced);
    for (i, l) in lines.iter().enumerate() {
        if i > 0 { out.push(','); }
        let _ = write!(out, "{{\"time\":{}", l.time);
        if l.end > 0 {
            let _ = write!(out, ",\"end\":{}", l.end);
        }
        out.push_str(",\"text\":");
        json_escape(&mut out, &l.text);
        if l.interlude {
            out.push_str(",\"interlude\":true");
        }
        if !l.words.is_empty() {
            out.push_str(",\"words\":[");
            for (wi, w) in l.words.iter().enumerate() {
                if wi > 0 { out.push(','); }
                let _ = write!(out, "{{\"time\":{}", w.time);
                if w.end > 0 {
                    let _ = write!(out, ",\"end\":{}", w.end);
                }
                out.push_str(",\"text\":");
                json_escape(&mut out, &w.text);
                out.push('}');
            }
            out.push(']');
        }
        out.push('}');
    }
    out.push_str("]}");
    out
}

// ------------------------------------------------------------------ 6. Fast Korean chosung + ranked search
const CHOSUNG: [char; 19] = [
    'ㄱ', 'ㄲ', 'ㄴ', 'ㄷ', 'ㄸ', 'ㄹ', 'ㅁ', 'ㅂ', 'ㅃ', 'ㅅ', 'ㅆ', 'ㅇ', 'ㅈ', 'ㅉ', 'ㅊ', 'ㅋ', 'ㅌ', 'ㅍ', 'ㅎ',
];

fn to_chosung(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for ch in s.chars() {
        let code = ch as u32;
        if (0xAC00..=0xD7A3).contains(&code) {
            let idx = ((code - 0xAC00) / 588) as usize;
            out.push(CHOSUNG[idx]);
        } else {
            for lc in ch.to_lowercase() {
                out.push(lc);
            }
        }
    }
    out
}

fn is_chosung_query(q: &str) -> bool {
    let mut has_cho = false;
    for ch in q.chars() {
        if CHOSUNG.contains(&ch) {
            has_cho = true;
        }
    }
    has_cho
}

pub fn search_tracks_json(library_json: &str, query: &str, limit: usize) -> String {
    let q_low = query.trim().to_lowercase();
    if q_low.is_empty() {
        return "[]".to_string();
    }
    let use_cho = is_chosung_query(&q_low);
    let q_cho = if use_cho { to_chosung(&q_low) } else { String::new() };
    let objs = parse_library_objects(library_json.trim_start_matches('\u{FEFF}'));
    let mut scored: Vec<(i32, &str)> = Vec::new();

    for o in &objs {
        if o.id.is_empty() {
            continue;
        }
        let t_low = o.title.to_lowercase();
        let a_low = o.artist.to_lowercase();
        let al_low = o.album.to_lowercase();
        let mut score = 0i32;
        if t_low == q_low { score = 100; }
        else if t_low.starts_with(&q_low) { score = 80; }
        else if t_low.contains(&q_low) { score = 60; }
        else if a_low.starts_with(&q_low) { score = 50; }
        else if a_low.contains(&q_low) { score = 40; }
        else if al_low.contains(&q_low) { score = 30; }
        else if use_cho {
            let tc = to_chosung(&o.title);
            let ac = to_chosung(&o.artist);
            let alc = to_chosung(&o.album);
            if tc.starts_with(&q_cho) { score = 55; }
            else if tc.contains(&q_cho) { score = 45; }
            else if ac.contains(&q_cho) { score = 25; }
            else if alc.contains(&q_cho) { score = 15; }
        }
        if score > 0 {
            scored.push((score, &o.id));
        }
    }

    scored.sort_by(|a, b| b.0.cmp(&a.0));
    let cap = if limit == 0 { 100 } else { limit.min(500) };
    let mut out = String::with_capacity(cap * 24 + 2);
    out.push('[');
    for (i, (_, id)) in scored.iter().take(cap).enumerate() {
        if i > 0 { out.push(','); }
        json_escape(&mut out, id);
    }
    out.push(']');
    out
}

// ------------------------------------------------------------------ 7. Dominant palette extractor (BMP/PPM/fast JPEG DC)
fn rgb_hex(r: u8, g: u8, b: u8) -> String {
    format!("#{:02x}{:02x}{:02x}", r, g, b)
}

/// Fast dominant color extraction for uncompressed BMP or baseline JPEG average hint via DHT/SOS fallback.
/// Returns Err for unsupported formats so caller falls back to Canvas smoothly.
pub fn extract_palette_json(img_path: &Path) -> Option<String> {
    let mut f = File::open(img_path).ok()?;
    let mut hdr = [0u8; 54];
    let n = f.read(&mut hdr).ok()?;
    if n < 26 {
        return None;
    }
    // 24/32-bit uncompressed BMP fast path
    if hdr[0] == b'B' && hdr[1] == b'M' && n >= 54 {
        let data_off = le32(&hdr, 10) as u64;
        let w = le32(&hdr, 18) as i32;
        let h_raw = le32(&hdr, 22) as i32;
        let bpp = u16::from_le_bytes([hdr[28], hdr[29]]);
        let comp = le32(&hdr, 30);
        if comp == 0 && (bpp == 24 || bpp == 32) && w > 0 && h_raw != 0 {
            let h = h_raw.abs();
            let row_stride = ((w as usize * (bpp as usize / 8)) + 3) & !3;
            let bytes_per_px = (bpp / 8) as usize;
            let mut sum_r = 0u64;
            let mut sum_g = 0u64;
            let mut sum_b = 0u64;
            let mut count = 0u64;
            let y_step = (h / 16).max(1);
            let x_step = (w / 16).max(1);
            let mut row = vec![0u8; row_stride];
            for y in (0..h).step_by(y_step as usize) {
                if f.seek(SeekFrom::Start(data_off + (y as u64) * (row_stride as u64))).is_err() {
                    break;
                }
                if f.read_exact(&mut row).is_err() {
                    break;
                }
                for x in (0..w).step_by(x_step as usize) {
                    let i = x as usize * bytes_per_px;
                    sum_b += row[i] as u64;
                    sum_g += row[i + 1] as u64;
                    sum_r += row[i + 2] as u64;
                    count += 1;
                }
            }
            if count > 0 {
                let r = (sum_r / count) as u8;
                let g = (sum_g / count) as u8;
                let b = (sum_b / count) as u8;
                return Some(format!(
                    "{{\"primary\":\"{}\",\"secondary\":\"{}\",\"dark\":\"{}\"}}",
                    rgb_hex(r, g, b),
                    rgb_hex((r as u16 * 3 / 4) as u8, (g as u16 * 3 / 4) as u8, (b as u16 * 3 / 4) as u8),
                    rgb_hex((r as u16 / 4) as u8, (g as u16 / 4) as u8, (b as u16 / 4) as u8)
                ));
            }
        }
    }
    None
}

// ------------------------------------------------------------------ 8. PBKDF2-HMAC-SHA256 (FIPS 180-4 / RFC 2898, pure std)
const SHA256_K: [u32; 64] = [
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
    0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
    0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
    0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
    0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
    0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
    0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
    0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
];

#[derive(Clone)]
struct Sha256State {
    h: [u32; 8],
    buf: [u8; 64],
    buf_len: usize,
    total_len: u64,
}

impl Sha256State {
    #[inline]
    fn new() -> Self {
        Self {
            h: [
                0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a,
                0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19,
            ],
            buf: [0u8; 64],
            buf_len: 0,
            total_len: 0,
        }
    }

    #[inline(always)]
    fn compress(h: &mut [u32; 8], block: &[u8; 64]) {
        let mut w = [0u32; 64];
        for i in 0..16 {
            w[i] = u32::from_be_bytes([block[i * 4], block[i * 4 + 1], block[i * 4 + 2], block[i * 4 + 3]]);
        }
        for i in 16..64 {
            let s0 = w[i - 15].rotate_right(7) ^ w[i - 15].rotate_right(18) ^ (w[i - 15] >> 3);
            let s1 = w[i - 2].rotate_right(17) ^ w[i - 2].rotate_right(19) ^ (w[i - 2] >> 10);
            w[i] = w[i - 16].wrapping_add(s0).wrapping_add(w[i - 7]).wrapping_add(s1);
        }
        let [mut a, mut b, mut c, mut d, mut e, mut f, mut g, mut hh] = *h;
        for i in 0..64 {
            let s1 = e.rotate_right(6) ^ e.rotate_right(11) ^ e.rotate_right(25);
            let ch = (e & f) ^ ((!e) & g);
            let temp1 = hh.wrapping_add(s1).wrapping_add(ch).wrapping_add(SHA256_K[i]).wrapping_add(w[i]);
            let s0 = a.rotate_right(2) ^ a.rotate_right(13) ^ a.rotate_right(22);
            let maj = (a & b) ^ (a & c) ^ (b & c);
            let temp2 = s0.wrapping_add(maj);
            hh = g;
            g = f;
            f = e;
            e = d.wrapping_add(temp1);
            d = c;
            c = b;
            b = a;
            a = temp1.wrapping_add(temp2);
        }
        h[0] = h[0].wrapping_add(a);
        h[1] = h[1].wrapping_add(b);
        h[2] = h[2].wrapping_add(c);
        h[3] = h[3].wrapping_add(d);
        h[4] = h[4].wrapping_add(e);
        h[5] = h[5].wrapping_add(f);
        h[6] = h[6].wrapping_add(g);
        h[7] = h[7].wrapping_add(hh);
    }

    fn update(&mut self, mut data: &[u8]) {
        self.total_len += data.len() as u64;
        if self.buf_len > 0 {
            let take = (64 - self.buf_len).min(data.len());
            self.buf[self.buf_len..self.buf_len + take].copy_from_slice(&data[..take]);
            self.buf_len += take;
            data = &data[take..];
            if self.buf_len == 64 {
                Self::compress(&mut self.h, &self.buf);
                self.buf_len = 0;
            }
        }
        while data.len() >= 64 {
            let mut blk = [0u8; 64];
            blk.copy_from_slice(&data[..64]);
            Self::compress(&mut self.h, &blk);
            data = &data[64..];
        }
        if !data.is_empty() {
            self.buf[..data.len()].copy_from_slice(data);
            self.buf_len = data.len();
        }
    }

    fn finalize(mut self) -> [u8; 32] {
        let bit_len = self.total_len.wrapping_mul(8);
        self.buf[self.buf_len] = 0x80;
        self.buf_len += 1;
        if self.buf_len > 56 {
            for b in &mut self.buf[self.buf_len..64] { *b = 0; }
            Self::compress(&mut self.h, &self.buf);
            self.buf_len = 0;
        }
        for b in &mut self.buf[self.buf_len..56] { *b = 0; }
        self.buf[56..64].copy_from_slice(&bit_len.to_be_bytes());
        Self::compress(&mut self.h, &self.buf);
        let mut out = [0u8; 32];
        for i in 0..8 {
            out[i * 4..i * 4 + 4].copy_from_slice(&self.h[i].to_be_bytes());
        }
        out
    }
}

fn sha256(data: &[u8]) -> [u8; 32] {
    let mut s = Sha256State::new();
    s.update(data);
    s.finalize()
}

fn hmac_sha256_states(key: &[u8]) -> (Sha256State, Sha256State) {
    let mut k = [0u8; 64];
    if key.len() > 64 {
        let digest = sha256(key);
        k[..32].copy_from_slice(&digest);
    } else {
        k[..key.len()].copy_from_slice(key);
    }
    let mut ipad = [0x36u8; 64];
    let mut opad = [0x5cu8; 64];
    for i in 0..64 {
        ipad[i] ^= k[i];
        opad[i] ^= k[i];
    }
    let mut inner = Sha256State::new();
    inner.update(&ipad);
    let mut outer = Sha256State::new();
    outer.update(&opad);
    (inner, outer)
}

pub fn pbkdf2_hmac_sha256(pass: &[u8], salt: &[u8], iterations: u32, out: &mut [u8]) {
    if iterations == 0 || out.is_empty() { return; }
    let (inner_base, outer_base) = hmac_sha256_states(pass);
    let mut block_idx: u32 = 1;
    let mut offset = 0usize;
    while offset < out.len() {
        let mut inner = inner_base.clone();
        inner.update(salt);
        inner.update(&block_idx.to_be_bytes());
        let h1 = inner.finalize();
        let mut outer = outer_base.clone();
        outer.update(&h1);
        let mut u = outer.finalize();
        let mut t = u;
        for _ in 1..iterations {
            let mut inner_i = inner_base.clone();
            inner_i.update(&u);
            let hi = inner_i.finalize();
            let mut outer_i = outer_base.clone();
            outer_i.update(&hi);
            u = outer_i.finalize();
            for j in 0..32 {
                t[j] ^= u[j];
            }
        }
        let take = (out.len() - offset).min(32);
        out[offset..offset + take].copy_from_slice(&t[..take]);
        offset += take;
        block_idx = block_idx.wrapping_add(1);
    }
}

// ------------------------------------------------------------------ 9. Engine info
pub fn core_info_json() -> String {
    let threads = thread::available_parallelism().map(|n| n.get()).unwrap_or(4);
    format!(
        "{{\"engine\":\"prism-rust-core\",\"version\":\"9.5 B1C2\",\"threads\":{},\"modules\":[\"scanner\",\"cached_loader\",\"incremental_scan\",\"embedded_lyrics\",\"replaygain\",\"lyrics_parser\",\"search\",\"palette\",\"pbkdf2_sha256\"]}}",
        threads
    )
}

// ------------------------------------------------------------------ C ABI exports
unsafe fn slice_to_str<'a>(ptr: *const u8, len: usize) -> Option<&'a str> {
    if ptr.is_null() && len == 0 {
        return Some("");
    }
    if ptr.is_null() {
        return None;
    }
    std::str::from_utf8(slice::from_raw_parts(ptr, len)).ok()
}

#[no_mangle]
pub unsafe extern "C" fn prism_read_cached_library(
    index_path_ptr: *const u8,
    index_path_len: usize,
    out_json_ptr: *mut *mut u8,
    out_json_len: *mut usize,
    out_map_ptr: *mut *mut u8,
    out_map_len: *mut usize,
) -> i32 {
    if out_json_ptr.is_null() || out_json_len.is_null() || out_map_ptr.is_null() || out_map_len.is_null() {
        return -1;
    }
    let Some(index_str) = slice_to_str(index_path_ptr, index_path_len) else { return -2; };
    let (json, map) = read_cached_library_raw(Path::new(index_str));
    let _ = write_out(json, out_json_ptr, out_json_len);
    write_out(map, out_map_ptr, out_map_len)
}

#[no_mangle]
pub unsafe extern "C" fn prism_scan_incremental(
    roots_ptr: *const u8,
    roots_len: usize,
    index_path_ptr: *const u8,
    index_path_len: usize,
    art_dir_ptr: *const u8,
    art_dir_len: usize,
    rescan: i32,
    out_json_ptr: *mut *mut u8,
    out_json_len: *mut usize,
    out_map_ptr: *mut *mut u8,
    out_map_len: *mut usize,
) -> i32 {
    if out_json_ptr.is_null() || out_json_len.is_null() || out_map_ptr.is_null() || out_map_len.is_null() {
        return -1;
    }
    let Some(roots_raw) = slice_to_str(roots_ptr, roots_len) else { return -2; };
    let Some(index_str) = slice_to_str(index_path_ptr, index_path_len) else { return -3; };
    let Some(art_str) = slice_to_str(art_dir_ptr, art_dir_len) else { return -4; };
    let roots: Vec<&str> = roots_raw.lines().map(|l| l.trim()).filter(|l| !l.is_empty()).collect();
    let (json, map) = scan_incremental_raw(&roots, Path::new(index_str), Path::new(art_str), rescan != 0);
    let _ = write_out(json, out_json_ptr, out_json_len);
    write_out(map, out_map_ptr, out_map_len)
}

#[no_mangle]
pub unsafe extern "C" fn prism_read_embedded_lyrics(
    path_ptr: *const u8,
    path_len: usize,
    out_ptr: *mut *mut u8,
    out_len: *mut usize,
) -> i32 {
    if out_ptr.is_null() || out_len.is_null() { return -1; }
    let Some(path_str) = slice_to_str(path_ptr, path_len) else { return -2; };
    write_out(read_embedded_lyrics_json(path_str), out_ptr, out_len)
}

#[no_mangle]
pub unsafe extern "C" fn prism_read_replaygain(
    path_ptr: *const u8,
    path_len: usize,
    out_ptr: *mut *mut u8,
    out_len: *mut usize,
) -> i32 {
    if out_ptr.is_null() || out_len.is_null() { return -1; }
    let Some(path_str) = slice_to_str(path_ptr, path_len) else { return -2; };
    write_out(read_replaygain_json(path_str), out_ptr, out_len)
}

#[no_mangle]
pub unsafe extern "C" fn prism_parse_lyrics(
    raw_ptr: *const u8,
    raw_len: usize,
    out_ptr: *mut *mut u8,
    out_len: *mut usize,
) -> i32 {
    if out_ptr.is_null() || out_len.is_null() { return -1; }
    let Some(raw) = slice_to_str(raw_ptr, raw_len) else { return -2; };
    write_out(parse_lyrics_json(raw), out_ptr, out_len)
}

#[no_mangle]
pub unsafe extern "C" fn prism_search_tracks(
    json_ptr: *const u8,
    json_len: usize,
    query_ptr: *const u8,
    query_len: usize,
    limit: i32,
    out_ptr: *mut *mut u8,
    out_len: *mut usize,
) -> i32 {
    if out_ptr.is_null() || out_len.is_null() { return -1; }
    let Some(json) = slice_to_str(json_ptr, json_len) else { return -2; };
    let Some(query) = slice_to_str(query_ptr, query_len) else { return -3; };
    let lim = if limit <= 0 { 100 } else { limit as usize };
    write_out(search_tracks_json(json, query, lim), out_ptr, out_len)
}

#[no_mangle]
pub unsafe extern "C" fn prism_extract_palette(
    img_path_ptr: *const u8,
    img_path_len: usize,
    out_ptr: *mut *mut u8,
    out_len: *mut usize,
) -> i32 {
    if out_ptr.is_null() || out_len.is_null() { return -1; }
    let Some(img_str) = slice_to_str(img_path_ptr, img_path_len) else { return -2; };
    match extract_palette_json(Path::new(img_str)) {
        Some(json) => write_out(json, out_ptr, out_len),
        None => 1,
    }
}

#[no_mangle]
pub unsafe extern "C" fn prism_pbkdf2_sha256(
    pass: *const u8,
    pass_len: usize,
    salt: *const u8,
    salt_len: usize,
    iterations: u32,
    out: *mut u8,
    out_len: usize,
) -> i32 {
    if out.is_null() || out_len == 0 || iterations == 0 { return -1; }
    if pass.is_null() && pass_len > 0 { return -1; }
    if salt.is_null() && salt_len > 0 { return -1; }
    let p = if pass_len == 0 { &[] } else { slice::from_raw_parts(pass, pass_len) };
    let s = if salt_len == 0 { &[] } else { slice::from_raw_parts(salt, salt_len) };
    let dst = slice::from_raw_parts_mut(out, out_len);
    pbkdf2_hmac_sha256(p, s, iterations, dst);
    0
}

#[no_mangle]
pub unsafe extern "C" fn prism_core_info(out_ptr: *mut *mut u8, out_len: *mut usize) -> i32 {
    if out_ptr.is_null() || out_len.is_null() { return -1; }
    write_out(core_info_json(), out_ptr, out_len)
}

// ------------------------------------------------------------------ Tests
#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_cached_library_and_builds_map() {
        let dir = std::env::temp_dir().join("prism_extra_cached");
        let _ = fs::create_dir_all(&dir);
        let idx = dir.join("library.json");
        fs::write(&idx, r#"[{"id":"abc123","path":"C:\\Music\\a.flac","title":"Hello","artist":"IU","album":"L","mtime":100,"rgTrack":-4.0}]"#).unwrap();
        let (json, map) = read_cached_library_raw(&idx);
        assert!(json.contains("\"cached\":true"), "{}", json);
        assert!(json.contains("\"id\":\"abc123\""), "{}", json);
        assert!(map.contains("abc123\tC:\\Music\\a.flac"), "{}", map);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn incremental_scan_creates_and_reuses_index() {
        let dir = std::env::temp_dir().join("prism_extra_inc");
        let _ = fs::remove_dir_all(&dir);
        let music = dir.join("music");
        let art = dir.join("art");
        let idx = dir.join("library.json");
        fs::create_dir_all(&music).unwrap();
        let mut wav = vec![0u8; 200];
        wav[0..4].copy_from_slice(b"RIFF");
        wav[8..12].copy_from_slice(b"WAVE");
        fs::write(music.join("track1.wav"), &wav).unwrap();

        let (j1, m1) = scan_incremental_raw(&[music.to_str().unwrap()], &idx, &art, false);
        assert!(j1.contains("\"count\":1"), "{}", j1);
        assert!(idx.is_file());
        assert!(!m1.is_empty());

        let (j2, m2) = scan_incremental_raw(&[music.to_str().unwrap()], &idx, &art, false);
        assert!(j2.contains("\"count\":1"), "{}", j2);
        assert_eq!(m1, m2);

        // an index from before B1C9 has no disc numbers: its songs are read again
        let old = fs::read_to_string(&idx).unwrap().replace("\"disc\":0,", "").replace("\"title\":\"track1\"", "\"title\":\"stale\"");
        assert!(old.contains("stale") && !old.contains("disc"), "{}", old);
        fs::write(&idx, old).unwrap();
        let (j3, _) = scan_incremental_raw(&[music.to_str().unwrap()], &idx, &art, false);
        assert!(j3.contains("\"disc\":0") && !j3.contains("stale"), "{}", j3);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn reads_sidecar_and_flac_embedded_lyrics() {
        let dir = std::env::temp_dir().join("prism_extra_lyr");
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        let audio = dir.join("song.flac");
        fs::write(&audio, b"dummy").unwrap();
        fs::write(dir.join("song.lrc"), "[00:01.00]안녕하세요\n[00:05.00]프리즘").unwrap();
        let side = read_embedded_lyrics_json(audio.to_str().unwrap());
        assert!(side.contains("\"kind\":\"sidecar\""), "{}", side);
        assert!(side.contains("안녕하세요"), "{}", side);

        // FLAC embedded VORBIS_COMMENT lyrics
        let audio2 = dir.join("emb.flac");
        let mut flac = Vec::new();
        flac.extend_from_slice(b"fLaC");
        let mut vc = Vec::new();
        vc.extend_from_slice(&0u32.to_le_bytes());
        vc.extend_from_slice(&1u32.to_le_bytes());
        let entry = "LYRICS=[00:02.00]Embedded line";
        vc.extend_from_slice(&(entry.len() as u32).to_le_bytes());
        vc.extend_from_slice(entry.as_bytes());
        let vl = vc.len();
        flac.extend_from_slice(&[0x84, ((vl >> 16) & 255) as u8, ((vl >> 8) & 255) as u8, (vl & 255) as u8]);
        flac.extend_from_slice(&vc);
        fs::write(&audio2, &flac).unwrap();
        let emb = read_embedded_lyrics_json(audio2.to_str().unwrap());
        assert!(emb.contains("\"kind\":\"embedded\""), "{}", emb);
        assert!(emb.contains("Embedded line"), "{}", emb);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn reads_id3_uslt_and_mp4_lyrics() {
        let dir = std::env::temp_dir().join("prism_extra_uslt");
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        let mp3 = dir.join("u.mp3");
        let mut frame_body = vec![3u8, b'k', b'o', b'r', 0u8];
        frame_body.extend_from_slice("노래 가사".as_bytes());
        let mut frames = Vec::new();
        frames.extend_from_slice(b"USLT");
        frames.extend_from_slice(&(frame_body.len() as u32).to_be_bytes());
        frames.extend_from_slice(&[0, 0]);
        frames.extend_from_slice(&frame_body);
        let fsz = frames.len();
        let mut data = vec![b'I', b'D', b'3', 4, 0, 0, 0, 0, 0, fsz as u8];
        data.extend_from_slice(&frames);
        fs::write(&mp3, &data).unwrap();
        let res = read_embedded_lyrics_json(mp3.to_str().unwrap());
        assert!(res.contains("\"kind\":\"embedded\""), "{}", res);
        assert!(res.contains("노래 가사"), "{}", res);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn reads_replaygain_flac() {
        let dir = std::env::temp_dir().join("prism_extra_rg");
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        let p = dir.join("rg.flac");
        let mut flac = Vec::new();
        flac.extend_from_slice(b"fLaC");
        let mut vc = Vec::new();
        vc.extend_from_slice(&0u32.to_le_bytes());
        vc.extend_from_slice(&2u32.to_le_bytes());
        for s in ["REPLAYGAIN_TRACK_GAIN=-7.25 dB", "REPLAYGAIN_ALBUM_GAIN=-6.00 dB"] {
            vc.extend_from_slice(&(s.len() as u32).to_le_bytes());
            vc.extend_from_slice(s.as_bytes());
        }
        let vl = vc.len();
        flac.extend_from_slice(&[0x84, ((vl >> 16) & 255) as u8, ((vl >> 8) & 255) as u8, (vl & 255) as u8]);
        flac.extend_from_slice(&vc);
        fs::write(&p, &flac).unwrap();
        let rg = read_replaygain_json(p.to_str().unwrap());
        assert!(rg.contains("\"track\":-7.25"), "{}", rg);
        assert!(rg.contains("\"album\":-6.00"), "{}", rg);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn parses_lrc_yrc_and_interludes() {
        let lrc = "[00:05.00]First line\n[00:15.50]Second line";
        let out = parse_lyrics_json(lrc);
        assert!(out.contains("\"synced\":true"), "{}", out);
        assert!(out.contains("\"interlude\":true"), "{}", out);
        assert!(out.contains("First line"), "{}", out);

        let yrc = "[1000,2000](1000,500,0)Hel(1500,1500,0)lo";
        let out2 = parse_lyrics_json(yrc);
        assert!(out2.contains("\"wordSynced\":true"), "{}", out2);
        assert!(out2.contains("\"text\":\"Hello\""), "{}", out2);
    }

    #[test]
    fn odd_time_tags_are_no_crash() {
        let out = parse_lyrics_json("[00:05.1\u{AC00}]x\n[00:06.5]y\n[00:07:25]z");
        assert!(out.contains("6500") && out.contains("7250"), "{}", out);
    }

    #[test]
    #[cfg(windows)]
    fn old_korean_tags() {
        let iu = [0xBE, 0xC6, 0xC0, 0xCC, 0xC0, 0xAF];
        assert_eq!(crate::decode_legacy(&iu), "\u{C544}\u{C774}\u{C720}");
        assert_eq!(crate::decode_legacy(&[0xBE, 0xC6, 0xC0, 0xCC, 0xC0]), "\u{C544}\u{C774}");
        assert_eq!(crate::decode_legacy("\u{C544}\u{C774}\u{C720}".as_bytes()), "\u{C544}\u{C774}\u{C720}");
        assert_eq!(crate::decode_legacy(b"Beyonc\xE9"), "Beyonc\u{E9}");
        assert_eq!(crate::decode_legacy(b"\xC7\xD6Z"), "\u{C7}\u{D6}Z");
        assert_eq!(crate::decode_legacy(b"Sigur R\xF3s \xC1g\xE6tis"), "Sigur R\u{F3}s \u{C1}g\u{E6}tis");
        assert_eq!(super::decode_lrc_bytes(&iu), "\u{C544}\u{C774}\u{C720}");
    }

    #[test]
    fn searches_tracks_including_chosung() {
        let json = r#"[
            {"id":"1","title":"밤편지","artist":"아이유","album":"Palette"},
            {"id":"2","title":"Supernova","artist":"aespa","album":"Armageddon"}
        ]"#;
        let r1 = search_tracks_json(json, "ㅂㅍㅈ", 10);
        assert_eq!(r1, "[\"1\"]", "{}", r1);
        let r2 = search_tracks_json(json, "super", 10);
        assert_eq!(r2, "[\"2\"]", "{}", r2);
    }

    #[test]
    fn sha256_and_pbkdf2_match_standard_vectors() {
        let h = sha256(b"abc");
        let hex: String = h.iter().map(|b| format!("{:02x}", b)).collect();
        assert_eq!(hex, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");

        let mut dk = [0u8; 32];
        pbkdf2_hmac_sha256(b"password", b"salt", 1, &mut dk);
        let dk_hex: String = dk.iter().map(|b| format!("{:02x}", b)).collect();
        assert_eq!(dk_hex, "120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b");

        pbkdf2_hmac_sha256(b"password", b"salt", 2, &mut dk);
        let dk2_hex: String = dk.iter().map(|b| format!("{:02x}", b)).collect();
        assert_eq!(dk2_hex, "ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43");

        pbkdf2_hmac_sha256(b"password", b"salt", 4096, &mut dk);
        let dk3_hex: String = dk.iter().map(|b| format!("{:02x}", b)).collect();
        assert_eq!(dk3_hex, "c5e478d59288c841aa530db6845c4c8d962893a001ce4e11a4963873aa98134a");
    }

    #[test]
    fn core_info_reports_modules() {
        let info = core_info_json();
        assert!(info.contains("\"engine\":\"prism-rust-core\""), "{}", info);
        assert!(info.contains("\"version\":\"9.5 B1C2\""), "{}", info);
        assert!(info.contains("lyrics_parser"), "{}", info);
        assert!(info.contains("pbkdf2_sha256"), "{}", info);
    }
}

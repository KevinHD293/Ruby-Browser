//! Sec-MS-GEC v2 request token and small protocol helpers for Edge Read Aloud.
//!
//! The token algorithm is ported from edge-tts-rust (MIT, Copyright (c) 2026 initsnow):
//! https://github.com/Initsnow/edge-tts-rust

use std::time::{Duration, SystemTime, UNIX_EPOCH};

const WINDOWS_EPOCH_OFFSET_SECONDS: u64 = 11_644_473_600;
const COPYRIGHT_PREFIX: &[u8] = b"Copyright (C) Microsoft Corporation. All rights reserved.";

const CS64_COEFFICIENTS: [(u32, u32); 14] = [
    (0xE82E91B1, 0xB32700D0),
    (0x44DE24C6, 0x88DFF51D),
    (0x3BEB65BC, 0x29514038),
    (0xC89C5933, 0xB328CBDF),
    (0x8D1EC211, 0xD405B4D5),
    (0x314EF5D5, 0x26E55F3C),
    (0xE92491B1, 0x607801C6),
    (0xF0A5B9D5, 0x82B2C1FB),
    (0x06064CF3, 0xFA51A3DA),
    (0xDA79FA60, 0x207CC464),
    (0xBED20560, 0x3C3C74F3),
    (0x89F9C9F8, 0xD2D14B61),
    (0x35FA38C6, 0xBB04A2C1),
    (0xCB49E3C6, 0xC5626167),
];
const CS64_FACTOR: u32 = 0x82893933;
const CS64_ADJUSTMENT0: u32 = 0xF2F90B1A;
const CS64_ADJUSTMENT1: u32 = 0x0B1A0000;

#[inline]
fn rol16(v: u32) -> u32 {
    v.rotate_left(16)
}

fn words_le4_even(data: &[u8]) -> Vec<u32> {
    if data.is_empty() {
        return Vec::new();
    }
    let full_len = data.len() - (data.len() % 4);
    let mut words = Vec::with_capacity(data.len() / 4 + 2);
    for chunk in data[..full_len].chunks_exact(4) {
        words.push(u32::from_le_bytes([chunk[0], chunk[1], chunk[2], chunk[3]]));
    }
    if full_len < data.len() {
        let mut tail = [0u8; 4];
        tail[..data.len() - full_len].copy_from_slice(&data[full_len..]);
        words.push(u32::from_le_bytes(tail));
    }
    if words.len() % 2 != 0 {
        words.push(0);
    }
    words
}

fn le_u32(b: &[u8]) -> u32 {
    u32::from_le_bytes([b[0], b[1], b[2], b[3]])
}

fn cs64_digest(data: &[u8], digest: &[u8; 32]) -> (u32, u32) {
    let key_a = le_u32(&digest[0..4]) | 1;
    let key_b = le_u32(&digest[4..8]) | 1;
    let factors = [key_a.wrapping_mul(CS64_FACTOR), key_b.wrapping_mul(CS64_FACTOR)];

    let mut terms = Vec::with_capacity(14 + (data.len() + 8) / 4);
    let mut offsets = Vec::with_capacity(14 + (data.len() + 8) / 4);
    for (index, &(coefficient, offset)) in CS64_COEFFICIENTS.iter().enumerate() {
        terms.push(coefficient.wrapping_mul(factors[index % 2]));
        offsets.push(offset);
    }

    let mut prepended = Vec::with_capacity(1 + data.len());
    prepended.push(0u8);
    prepended.extend_from_slice(data);
    for (index, word) in words_le4_even(&prepended).into_iter().enumerate() {
        let key = if index % 2 == 0 { key_a } else { key_b };
        let mut term = word.wrapping_mul(key);
        let mul = if index % 2 == 0 { 0xEF0569FB } else { 0xC31713DB };
        let mut offset = rol16(word).wrapping_mul(mul);
        if index == 0 {
            term = term.wrapping_add(CS64_ADJUSTMENT0.wrapping_mul(factors[0]));
            offset = offset.wrapping_add(CS64_ADJUSTMENT1);
        }
        terms.push(term);
        offsets.push(offset);
    }

    let mut swap_acc: u32 = 0;
    let mut swap_last: u32 = 0;
    let mut state: u32 = 0;
    let mut acc: u32 = 0;
    for i in (0..terms.len()).step_by(2) {
        let x = terms[i];
        let y = terms[i + 1];

        let t = rol16(offsets[i].wrapping_add(x));
        let q = t.wrapping_mul(0x76F50F34);
        swap_acc = swap_acc.wrapping_add(rol16(q).wrapping_mul(0xC3EFEA97).wrapping_add(q));

        let t = rol16(offsets[i + 1].wrapping_add(y));
        let q = t.wrapping_mul(0x1881CE3C);
        swap_last = rol16(q).wrapping_mul(0x35BD1EC9).wrapping_add(q);
        swap_acc = swap_acc.wrapping_add(swap_last);

        state = state.wrapping_mul(key_a).wrapping_add(x);
        state = rol16(state).wrapping_mul(0xCF98B111);
        state = rol16(state).wrapping_mul(0x87085B9F);
        state = rol16(state).wrapping_mul(0x12CEB96D);
        state = rol16(state).wrapping_mul(0x257E1D83);
        acc = acc.wrapping_add(state);

        let t = state.wrapping_mul(key_b).wrapping_add(y);
        let t = rol16(t).wrapping_mul(0xA27416F5);
        let t = rol16(t).wrapping_mul(0xD38396FF);
        state = rol16(rol16(t).wrapping_mul(0x7C932B89)).wrapping_mul(0xBFA49F69);
        acc = acc.wrapping_add(state);
    }
    (swap_last ^ state, swap_acc ^ acc)
}

pub(crate) fn hex_upper(bytes: &[u8]) -> String {
    const HEX: &[u8; 16] = b"0123456789ABCDEF";
    let mut s = String::with_capacity(bytes.len() * 2);
    for &b in bytes {
        s.push(HEX[(b >> 4) as usize] as char);
        s.push(HEX[(b & 0xf) as usize] as char);
    }
    s
}

fn sha256(parts: &[&[u8]]) -> [u8; 32] {
    let mut ctx = ring::digest::Context::new(&ring::digest::SHA256);
    for p in parts {
        ctx.update(p);
    }
    let d = ctx.finish();
    let mut out = [0u8; 32];
    out.copy_from_slice(d.as_ref());
    out
}

pub fn sec_ms_gec_from_ticks(ticks: u64, token: &str) -> String {
    let to_hash = format!("{ticks}{token}");
    let digest = sha256(&[COPYRIGHT_PREFIX, to_hash.as_bytes()]);
    let (w0, w1) = cs64_digest(to_hash.as_bytes(), &digest);
    let mut cs64 = [0u8; 8];
    cs64[0..4].copy_from_slice(&w0.to_le_bytes());
    cs64[4..8].copy_from_slice(&w1.to_le_bytes());
    format!("{}-{}", hex_upper(&cs64), hex_upper(&digest))
}

/// Token for "now", valid for the current 5-minute window.
pub fn sec_ms_gec(now: SystemTime, token: &str) -> String {
    let unix = now.duration_since(UNIX_EPOCH).unwrap_or(Duration::ZERO).as_secs();
    let rounded = (unix + WINDOWS_EPOCH_OFFSET_SECONDS) / 300 * 300;
    sec_ms_gec_from_ticks(rounded * 10_000_000, token)
}

pub fn random_bytes<const N: usize>() -> [u8; N] {
    let mut b = [0u8; N];
    if getrandom::getrandom(&mut b).is_err() {
        // Extremely unlikely; fall back to the clock so ids still differ between calls.
        let n = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or(Duration::ZERO).as_nanos();
        for (i, x) in b.iter_mut().enumerate() {
            *x = (n >> ((i % 16) * 8)) as u8 ^ (i as u8).wrapping_mul(31);
        }
    }
    b
}

pub fn random_hex32() -> String {
    hex_upper(&random_bytes::<16>())
}

pub fn base64(data: &[u8]) -> String {
    const T: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity((data.len() + 2) / 3 * 4);
    for c in data.chunks(3) {
        let n = (c[0] as u32) << 16 | (*c.get(1).unwrap_or(&0) as u32) << 8 | *c.get(2).unwrap_or(&0) as u32;
        out.push(T[(n >> 18) as usize & 63] as char);
        out.push(T[(n >> 12) as usize & 63] as char);
        out.push(if c.len() > 1 { T[(n >> 6) as usize & 63] as char } else { '=' });
        out.push(if c.len() > 2 { T[n as usize & 63] as char } else { '=' });
    }
    out
}

/// `Date.prototype.toString()`-style UTC timestamp the service expects in X-Timestamp.
pub fn js_timestamp(now: SystemTime) -> String {
    const DAYS: [&str; 7] = ["Thu", "Fri", "Sat", "Sun", "Mon", "Tue", "Wed"];
    const MONTHS: [&str; 12] = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
    let secs = now.duration_since(UNIX_EPOCH).unwrap_or(Duration::ZERO).as_secs() as i64;
    let days = secs.div_euclid(86_400);
    let sod = secs.rem_euclid(86_400);
    // Civil-from-days (Howard Hinnant).
    let z = days + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z - era * 146_097;
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let y = yoe + era * 400 + if m <= 2 { 1 } else { 0 };
    format!(
        "{} {} {:02} {} {:02}:{:02}:{:02} GMT+0000 (Coordinated Universal Time)",
        DAYS[days.rem_euclid(7) as usize],
        MONTHS[(m - 1) as usize],
        d,
        y,
        sod / 3600,
        sod / 60 % 60,
        sod % 60
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn timestamp_matches_js_format() {
        // 2026-12-13 14:05:09 UTC is a Sunday.
        let t = UNIX_EPOCH + Duration::from_secs(1_797_170_709);
        assert_eq!(js_timestamp(t), "Sun Dec 13 2026 14:05:09 GMT+0000 (Coordinated Universal Time)");
    }

    #[test]
    fn base64_pads() {
        assert_eq!(base64(b"f"), "Zg==");
        assert_eq!(base64(b"fo"), "Zm8=");
        assert_eq!(base64(b"foo"), "Zm9v");
    }

    #[test]
    fn token_matches_reference_implementation() {
        // Golden values produced by edge-tts-rust 0.1.7's generate_sec_ms_gec_v2_from_ticks.
        let tok = "6A5AA1D4EAFF4E9FB37E23D68491D6F4";
        assert_eq!(
            sec_ms_gec_from_ticks(133_000_000_000_000_000, tok),
            "5BD0947A8162F1B3-DB68788A027F164C2A83875D4847D557278FA576018396943F1D28019433D6E7"
        );
        assert_eq!(
            sec_ms_gec_from_ticks(134_105_000_000_000_000, tok),
            "C7146143FC980BF3-BAAD0CE1BBC67B498EA4750BE33A94BFF23E3181D921F016F6304F6A153FE1C6"
        );
    }
}

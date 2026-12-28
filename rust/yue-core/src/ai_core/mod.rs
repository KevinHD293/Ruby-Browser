//! Native AI Core for A Yue:
//! - AEAD API-key sealing/unsealing via `ring::aead` (ChaCha20-Poly1305)
//! - Fast SSE delta parsing & `thought` chunk filtering for Gemini and OpenAI-compatible streams
//! - Markdown speech cleaning, web context compression, and ecosystem/math matching

use once_cell::sync::Lazy;
use regex::Regex;
use ring::aead::{Aad, LessSafeKey, Nonce, UnboundKey, CHACHA20_POLY1305};
use ring::hkdf::{Salt, HKDF_SHA256};
use ring::pbkdf2;
use std::num::NonZeroU32;

const BACKUP_MAGIC: &[u8; 5] = b"YUEB1";
const BACKUP_ITERS: u32 = 210_000;
const BACKUP_HEADER_LEN: usize = 5 + 4 + 16; // magic + iters + salt
const BACKUP_NONCE_LEN: usize = 12;
const BACKUP_TAG_LEN: usize = 16;
const BACKUP_MAX_BYTES: usize = 32 * 1024 * 1024;

static CODE_BLOCK_RE: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?s)```.*?```").unwrap());
static MD_LINK_RE: Lazy<Regex> = Lazy::new(|| Regex::new(r"\[([^\]]+)\]\([^)]+\)").unwrap());
static MD_SYNTAX_RE: Lazy<Regex> = Lazy::new(|| Regex::new(r"[*_`#>~]+").unwrap());
static MULTI_WS_RE: Lazy<Regex> = Lazy::new(|| Regex::new(r"\s+").unwrap());
static HTML_NOISE_RE: Lazy<Regex> = Lazy::new(|| {
    Regex::new(r"(?is)<!--.*?-->|<(script|style|noscript|svg|head)\b[^>]*>.*?</(script|style|noscript|svg|head)\s*>").unwrap()
});
static HTML_CHROME_RE: Lazy<Regex> = Lazy::new(|| {
    Regex::new(r"(?is)<(nav|header|footer|aside|button|select)\b[^>]*>.*?</(nav|header|footer|aside|button|select)\s*>").unwrap()
});
static ARTICLE_OPEN_RE: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?i)<article\b").unwrap());
static ARTICLE_CLOSE_RE: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?i)</article\s*>").unwrap());
static STORY_BLOCK_RE: Lazy<Regex> = Lazy::new(|| {
    Regex::new(r"(?is)<p\b[^>]*>.*?</p\s*>|<table\b[^>]*>.*?</table\s*>|<h1\b[^>]*>.*?</h1\s*>").unwrap()
});
static NUMERIC_ENTITY_RE: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?i)&#(?:x([0-9a-f]{1,6})|([0-9]{1,7}));").unwrap());
static HTML_TAG_RE: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?s)<[^>]+>").unwrap());
static ECOSYSTEM_RE: Lazy<Regex> = Lazy::new(|| {
    Regex::new(
        r"(?i)\b(yue|tịch phong|tich phong|nhạc quán|nhac quan|tp power|theme extractor|tịch phong share|yue eq|yue voice|ayue|yueui|bạn là ai|ban la ai|em là ai|em la ai|who are you|trình duyệt này|trinh duyet nay|app này|app nay|ứng dụng này|ung dung nay)\b|\.yth\b|\.user\.js\b|\b(frosted glass|yue shields)\b",
    )
    .unwrap()
});
static MATH_RE: Lazy<Regex> = Lazy::new(|| {
    Regex::new(r"^\s*(-?\d+(?:\.\d+)?)\s*([+\-*/×÷])\s*(-?\d+(?:\.\d+)?)\s*=*\s*$").unwrap()
});
static XML_TOOL_RE: Lazy<Regex> = Lazy::new(|| {
    Regex::new(r"(?s)<tool_call>\s*(\{.*?\})\s*</tool_call>").unwrap()
});
static PCT_RE: Lazy<Regex> = Lazy::new(|| {
    Regex::new(r"(?i)^\s*(-?\d+(?:\.\d+)?)\s*%\s*(?:của|cua|of)\s*(-?\d+(?:\.\d+)?)\s*\??\s*$").unwrap()
});
static UNIT_RE: Lazy<Regex> = Lazy::new(|| {
    Regex::new(r"(?i)^\s*(?:đổi|doi|convert)?\s*(-?\d+(?:\.\d+)?)\s*(km|m|cm|mile|mi|kg|g|lb|lbs|gb|mb|c|°c|f|°f)\s*(?:sang|ra|to|in|=|->)\s*(km|m|cm|mile|mi|kg|g|lb|lbs|gb|mb|c|°c|f|°f)\s*\??\s*$").unwrap()
});

const KEY_DOMAIN_INFO: &[u8] = b"yue-browser-ai-key-seal-v1";

struct HkdfLen(usize);
impl ring::hkdf::KeyType for HkdfLen {
    fn len(&self) -> usize {
        self.0
    }
}

fn derive_aead_key(install_salt: &str) -> Option<LessSafeKey> {
    let salt = Salt::new(HKDF_SHA256, b"vn.tp.yue.ai.keystore.salt");
    let prk = salt.extract(install_salt.as_bytes());
    let okm = prk.expand(&[KEY_DOMAIN_INFO], HkdfLen(32)).ok()?;
    let mut raw = [0u8; 32];
    okm.fill(&mut raw).ok()?;
    let unbound = UnboundKey::new(&CHACHA20_POLY1305, &raw).ok()?;
    Some(LessSafeKey::new(unbound))
}

fn hex_encode(bytes: &[u8]) -> String {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(bytes.len() * 2);
    for &b in bytes {
        out.push(HEX[(b >> 4) as usize] as char);
        out.push(HEX[(b & 0x0f) as usize] as char);
    }
    out
}

fn hex_decode(s: &str) -> Option<Vec<u8>> {
    let bytes = s.as_bytes();
    if bytes.len() % 2 != 0 {
        return None;
    }
    let mut out = Vec::with_capacity(bytes.len() / 2);
    for pair in bytes.chunks_exact(2) {
        let hi = hex_nibble(pair[0])?;
        let lo = hex_nibble(pair[1])?;
        out.push((hi << 4) | lo);
    }
    Some(out)
}

fn hex_nibble(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

pub fn seal_secret(plain: &str, install_salt: &str) -> String {
    if plain.is_empty() {
        return String::new();
    }
    let Some(key) = derive_aead_key(install_salt) else {
        return String::new();
    };
    let mut nonce_bytes = [0u8; 12];
    if getrandom::getrandom(&mut nonce_bytes).is_err() {
        return String::new();
    }
    let nonce = Nonce::assume_unique_for_key(nonce_bytes);
    let mut buf = plain.as_bytes().to_vec();
    if key.seal_in_place_append_tag(nonce, Aad::empty(), &mut buf).is_err() {
        return String::new();
    }
    let mut combined = Vec::with_capacity(12 + buf.len());
    combined.extend_from_slice(&nonce_bytes);
    combined.extend_from_slice(&buf);
    format!("v1:{}", hex_encode(&combined))
}

pub fn unseal_secret(sealed: &str, install_salt: &str) -> String {
    let Some(hex_part) = sealed.strip_prefix("v1:") else {
        return String::new();
    };
    let Some(mut data) = hex_decode(hex_part) else {
        return String::new();
    };
    if data.len() < 12 + 16 {
        return String::new();
    }
    let Some(key) = derive_aead_key(install_salt) else {
        return String::new();
    };
    let mut nonce_bytes = [0u8; 12];
    nonce_bytes.copy_from_slice(&data[..12]);
    let nonce = Nonce::assume_unique_for_key(nonce_bytes);
    let cipher = &mut data[12..];
    let Ok(plain) = key.open_in_place(nonce, Aad::empty(), cipher) else {
        return String::new();
    };
    String::from_utf8_lossy(plain).into_owned()
}

fn derive_password_key(password: &str, salt: &[u8], iters: u32) -> Option<LessSafeKey> {
    let nz = NonZeroU32::new(iters)?;
    let mut key_bytes = [0u8; 32];
    pbkdf2::derive(
        pbkdf2::PBKDF2_HMAC_SHA256,
        nz,
        salt,
        password.as_bytes(),
        &mut key_bytes,
    );
    let unbound = UnboundKey::new(&CHACHA20_POLY1305, &key_bytes).ok()?;
    Some(LessSafeKey::new(unbound))
}

/// Encrypts a backup blob with PBKDF2-HMAC-SHA256 + ChaCha20-Poly1305 (`YUEB1`).
/// Format: `magic(5) || iters_be(4) || salt(16) || nonce(12) || ciphertext+tag`.
pub fn encrypt_backup(plain: &[u8], password: &str) -> Vec<u8> {
    if plain.is_empty() || plain.len() > BACKUP_MAX_BYTES || password.is_empty() {
        return Vec::new();
    }
    let mut salt = [0u8; 16];
    let mut nonce_bytes = [0u8; BACKUP_NONCE_LEN];
    if getrandom::getrandom(&mut salt).is_err() || getrandom::getrandom(&mut nonce_bytes).is_err() {
        return Vec::new();
    }
    let Some(key) = derive_password_key(password, &salt, BACKUP_ITERS) else {
        return Vec::new();
    };
    let mut header = [0u8; BACKUP_HEADER_LEN];
    header[..5].copy_from_slice(BACKUP_MAGIC);
    header[5..9].copy_from_slice(&BACKUP_ITERS.to_be_bytes());
    header[9..25].copy_from_slice(&salt);
    let mut buf = plain.to_vec();
    let nonce = Nonce::assume_unique_for_key(nonce_bytes);
    if key.seal_in_place_append_tag(nonce, Aad::from(&header[..]), &mut buf).is_err() {
        return Vec::new();
    }
    let mut out = Vec::with_capacity(BACKUP_HEADER_LEN + BACKUP_NONCE_LEN + buf.len());
    out.extend_from_slice(&header);
    out.extend_from_slice(&nonce_bytes);
    out.extend_from_slice(&buf);
    out
}

/// Decrypts a `YUEB1` backup blob. Returns empty `Vec` on wrong password, tampered data, or bad header.
pub fn decrypt_backup(blob: &[u8], password: &str) -> Vec<u8> {
    if password.is_empty()
        || blob.len() < BACKUP_HEADER_LEN + BACKUP_NONCE_LEN + BACKUP_TAG_LEN
        || blob.len() > BACKUP_MAX_BYTES + 1024
        || &blob[..5] != BACKUP_MAGIC
    {
        return Vec::new();
    }
    let iters = u32::from_be_bytes([blob[5], blob[6], blob[7], blob[8]]);
    if !(10_000..=1_000_000).contains(&iters) {
        return Vec::new();
    }
    let header = &blob[..BACKUP_HEADER_LEN];
    let salt = &blob[9..25];
    let mut nonce_bytes = [0u8; BACKUP_NONCE_LEN];
    nonce_bytes.copy_from_slice(&blob[BACKUP_HEADER_LEN..BACKUP_HEADER_LEN + BACKUP_NONCE_LEN]);
    let Some(key) = derive_password_key(password, salt, iters) else {
        return Vec::new();
    };
    let mut cipher = blob[BACKUP_HEADER_LEN + BACKUP_NONCE_LEN..].to_vec();
    let nonce = Nonce::assume_unique_for_key(nonce_bytes);
    let Ok(plain) = key.open_in_place(nonce, Aad::from(header), &mut cipher) else {
        return Vec::new();
    };
    plain.to_vec()
}

/// Parses a single SSE JSON payload for either `"gemini"` (filtering `thought: true` parts)
/// or OpenAI-compatible providers (`choices[0].delta.content`).
pub fn parse_sse_delta(provider: &str, json_str: &str) -> String {
    let trimmed = json_str.trim();
    if trimmed.is_empty() || trimmed == "[DONE]" {
        return String::new();
    }
    let Ok(val) = serde_json::from_str::<serde_json::Value>(trimmed) else {
        return String::new();
    };
    if provider.eq_ignore_ascii_case("gemini") {
        let Some(parts) = val
            .get("candidates")
            .and_then(|c| c.get(0))
            .and_then(|c| c.get("content"))
            .and_then(|c| c.get("parts"))
            .and_then(|p| p.as_array())
        else {
            return String::new();
        };
        let mut out = String::new();
        for part in parts {
            if part.get("thought").and_then(|t| t.as_bool()).unwrap_or(false) {
                continue;
            }
            if let Some(txt) = part.get("text").and_then(|t| t.as_str()) {
                out.push_str(txt);
            }
        }
        out
    } else {
        val.get("choices")
            .and_then(|c| c.get(0))
            .and_then(|c| c.get("delta"))
            .and_then(|d| d.get("content"))
            .and_then(|s| s.as_str())
            .unwrap_or("")
            .to_string()
    }
}

/// Parses a single SSE JSON payload into a unified `{"events":[...]}` JSON:
/// Each event is either:
/// - `{"type":"text","text":"..."}`
/// - `{"type":"tool_call","index":0,"id":"...","name":"...","args_chunk":"...","thought_sig":"...","complete":true|false}`
/// Accepts both JSON integers and numeric strings (providers disagree on `error.code`).
fn json_int(v: &serde_json::Value) -> Option<i64> {
    v.as_i64().or_else(|| v.as_str().and_then(|s| s.parse().ok()))
}

pub fn parse_sse_event(provider: &str, json_str: &str) -> String {
    let trimmed = json_str.trim();
    if trimmed.is_empty() || trimmed == "[DONE]" {
        return String::new();
    }
    let Ok(val) = serde_json::from_str::<serde_json::Value>(trimmed) else {
        return String::new();
    };
    let mut events: Vec<serde_json::Value> = Vec::new();
    // Providers may report a failure inside an HTTP 200 stream (OpenRouter, Gemini overload).
    if let Some(err) = val.get("error").filter(|e| !e.is_null()) {
        let code = err.get("code").and_then(json_int).unwrap_or(500);
        let message = err.get("message").and_then(|m| m.as_str()).unwrap_or("stream error");
        events.push(serde_json::json!({ "type": "error", "code": code, "message": message }));
        return serde_json::json!({ "events": events }).to_string();
    }
    if provider.eq_ignore_ascii_case("gemini") {
        let candidate = val.get("candidates").and_then(|c| c.get(0));
        let empty: Vec<serde_json::Value> = Vec::new();
        let parts = candidate
            .and_then(|c| c.get("content"))
            .and_then(|c| c.get("parts"))
            .and_then(|p| p.as_array())
            .unwrap_or(&empty);
        let mut text_out = String::new();
        for (idx, part) in parts.iter().enumerate() {
            if part.get("thought").and_then(|t| t.as_bool()).unwrap_or(false) {
                continue;
            }
            if let Some(fc) = part.get("functionCall") {
                let name = fc.get("name").and_then(|n| n.as_str()).unwrap_or("");
                if !name.is_empty() {
                    if !text_out.is_empty() {
                        events.push(serde_json::json!({ "type": "text", "text": text_out }));
                        text_out.clear();
                    }
                    let args_str = fc
                        .get("args")
                        .map(|a| a.to_string())
                        .unwrap_or_else(|| "{}".to_string());
                    let id = fc.get("id").and_then(|i| i.as_str()).unwrap_or("");
                    let thought_sig = part
                        .get("thoughtSignature")
                        .and_then(|s| s.as_str())
                        .unwrap_or("");
                    events.push(serde_json::json!({
                        "type": "tool_call",
                        "index": idx,
                        "id": id,
                        "name": name,
                        "args_chunk": args_str,
                        "thought_sig": thought_sig,
                        "complete": true
                    }));
                    continue;
                }
            }
            if let Some(txt) = part.get("text").and_then(|t| t.as_str()) {
                text_out.push_str(txt);
            }
        }
        if !text_out.is_empty() {
            events.push(serde_json::json!({ "type": "text", "text": text_out }));
        }
        let finish = candidate
            .and_then(|c| c.get("finishReason"))
            .and_then(|r| r.as_str())
            .unwrap_or("");
        if !finish.is_empty() {
            events.push(serde_json::json!({ "type": "finish", "reason": finish }));
        } else if val.pointer("/promptFeedback/blockReason").is_some() {
            events.push(serde_json::json!({ "type": "finish", "reason": "BLOCKED" }));
        }
        if let Some(u) = val.get("usageMetadata") {
            let n = |k: &str| u.get(k).and_then(json_int).unwrap_or(0);
            events.push(serde_json::json!({
                "type": "usage",
                "in": n("promptTokenCount"),
                "out": n("candidatesTokenCount") + n("thoughtsTokenCount")
            }));
        }
    } else {
        let choice = val.get("choices").and_then(|c| c.get(0));
        let null = serde_json::Value::Null;
        let delta = choice.and_then(|c| c.get("delta")).unwrap_or(&null);
        if let Some(tcs) = delta.get("tool_calls").and_then(|t| t.as_array()) {
            for tc in tcs {
                let index = tc.get("index").and_then(|i| i.as_u64()).unwrap_or(0);
                let id = tc.get("id").and_then(|i| i.as_str()).unwrap_or("");
                let func = tc.get("function");
                let name = func.and_then(|f| f.get("name")).and_then(|n| n.as_str()).unwrap_or("");
                let args_chunk = func
                    .and_then(|f| f.get("arguments"))
                    .and_then(|a| a.as_str())
                    .unwrap_or("");
                events.push(serde_json::json!({
                    "type": "tool_call",
                    "index": index,
                    "id": id,
                    "name": name,
                    "args_chunk": args_chunk,
                    "thought_sig": "",
                    "complete": false
                }));
            }
        }
        let text = delta.get("content").and_then(|s| s.as_str()).unwrap_or("");
        if !text.is_empty() {
            events.push(serde_json::json!({ "type": "text", "text": text }));
        }
        let finish = choice
            .and_then(|c| c.get("finish_reason"))
            .and_then(|r| r.as_str())
            .unwrap_or("");
        if !finish.is_empty() {
            events.push(serde_json::json!({ "type": "finish", "reason": finish }));
        }
        let usage = val
            .get("usage")
            .filter(|u| u.is_object())
            .or_else(|| val.pointer("/x_groq/usage"));
        if let Some(u) = usage {
            let n = |k: &str| u.get(k).and_then(json_int).unwrap_or(0);
            events.push(serde_json::json!({
                "type": "usage",
                "in": n("prompt_tokens"),
                "out": n("completion_tokens")
            }));
        }
    }
    if events.is_empty() {
        String::new()
    } else {
        serde_json::json!({ "events": events }).to_string()
    }
}

pub fn html_to_clean_text(html: &str, max_chars: usize) -> String {
    let text = story_text(html).unwrap_or_else(|| strip_markup(html));
    compress_web_context(&text, max_chars)
}

/// The main story without menus and teasers, or None when the page has no clear story.
fn story_text(html: &str) -> Option<String> {
    // Related-news cards are often <article> too, so only the longest single one counts.
    let opens: Vec<usize> = ARTICLE_OPEN_RE.find_iter(html).map(|m| m.start()).collect();
    let longest = opens
        .iter()
        .enumerate()
        .map(|(i, &start)| {
            let rest = &html[start..opens.get(i + 1).copied().unwrap_or(html.len())];
            let end = ARTICLE_CLOSE_RE.find(rest).map_or(rest.len(), |m| m.start());
            strip_markup(&rest[..end])
        })
        .max_by_key(|t| t.len());
    if let Some(t) = longest {
        if MULTI_WS_RE.replace_all(&t, " ").chars().count() >= 1_000 {
            return Some(t);
        }
    }
    // Otherwise real sentences and tables; link lists and cards are short fragments.
    let clean = HTML_NOISE_RE.replace_all(html, " ");
    let clean = HTML_CHROME_RE.replace_all(&clean, " ");
    let mut out = String::new();
    for m in STORY_BLOCK_RE.find_iter(&clean) {
        let raw = m.as_str();
        let text = strip_markup(raw);
        let text = text.trim();
        let is_p = raw[1..].starts_with(['p', 'P']);
        if !text.is_empty() && (!is_p || text.chars().count() >= 60) {
            out.push_str(text);
            out.push(' ');
        }
    }
    (out.chars().count() >= 1_000).then_some(out)
}

fn strip_markup(html: &str) -> String {
    let no_noise = HTML_NOISE_RE.replace_all(html, " ");
    let no_chrome = HTML_CHROME_RE.replace_all(&no_noise, " ");
    let no_tags = HTML_TAG_RE.replace_all(&no_chrome, " ");
    let numeric = NUMERIC_ENTITY_RE.replace_all(&no_tags, |c: &regex::Captures| {
        let code = match c.get(1) {
            Some(hex) => u32::from_str_radix(hex.as_str(), 16).ok(),
            None => c[2].parse::<u32>().ok(),
        };
        match code.and_then(char::from_u32) {
            Some(ch) if !ch.is_control() => ch.to_string(),
            _ => " ".to_string(),
        }
    });
    numeric
        .replace("&nbsp;", " ")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&amp;", "&")
}

#[cfg(test)]
mod html_text_tests {
    use super::*;

    #[test]
    fn keeps_article_and_decodes_entities() {
        let story = "Gi&#xE1; v&#224;ng SJC ".repeat(100);
        let html = format!("<nav>Trang chủ</nav><header>Menu</header><article><p>{story}&amp; hết</p></article><footer>Liên hệ</footer>");
        let out = html_to_clean_text(&html, 10_000);
        assert!(out.starts_with("Giá vàng SJC"), "{out}");
        assert!(out.ends_with("& hết"));
        let cards = "<article>Giá vàng hôm qua 16/12 giảm</article>".repeat(8);
        let mixed = format!("{cards}<div><p>{story}</p><table><tr><td>Mua 131,5</td></tr></table></div>{cards}");
        let out = html_to_clean_text(&mixed, 10_000);
        assert!(out.contains("Mua 131,5") && !out.contains("hôm qua"), "{out}");
        let short = html_to_clean_text("<nav>Menu</nav><p>Trang ngắn &#39;ok&#39;</p>", 500);
        assert_eq!(short, "Trang ngắn 'ok'");
    }
}

pub fn clean_for_speech(raw: &str) -> String {
    let no_code = CODE_BLOCK_RE.replace_all(raw, " đoạn mã. ");
    let no_links = MD_LINK_RE.replace_all(&no_code, "$1");
    let no_syntax = MD_SYNTAX_RE.replace_all(&no_links, "");
    MULTI_WS_RE.replace_all(&no_syntax, " ").trim().to_string()
}

pub fn compress_web_context(raw: &str, max_chars: usize) -> String {
    let normalized = MULTI_WS_RE.replace_all(raw.trim(), " ");
    if max_chars == 0 || normalized.chars().count() <= max_chars {
        return normalized.into_owned();
    }
    let mut out = String::with_capacity(max_chars + 4);
    for (i, ch) in normalized.chars().enumerate() {
        if i >= max_chars {
            break;
        }
        out.push(ch);
    }
    if let Some(last_space) = out.rfind(' ') {
        if last_space > max_chars / 2 {
            out.truncate(last_space);
        }
    }
    out.push_str("...");
    out
}

pub fn matches_ecosystem_query(query: &str) -> bool {
    ECOSYSTEM_RE.is_match(query)
}

pub fn eval_math_expr(input: &str) -> String {
    if let Some(caps) = PCT_RE.captures(input) {
        if let (Ok(pct), Ok(base)) = (caps[1].parse::<f64>(), caps[2].parse::<f64>()) {
            return format_clean_number((pct / 100.0) * base);
        }
    }
    if let Some(caps) = UNIT_RE.captures(input) {
        if let Ok(val) = caps[1].parse::<f64>() {
            let from = caps[2].trim_start_matches('°').to_ascii_lowercase();
            let to = caps[3].trim_start_matches('°').to_ascii_lowercase();
            if let Some(converted) = convert_unit(val, &from, &to) {
                return format!("{} {}", format_clean_number(converted), to);
            }
        }
    }
    let Some(caps) = MATH_RE.captures(input) else {
        return String::new();
    };
    let Ok(a) = caps[1].parse::<f64>() else {
        return String::new();
    };
    let Ok(b) = caps[3].parse::<f64>() else {
        return String::new();
    };
    let res = match &caps[2] {
        "+" => a + b,
        "-" => a - b,
        "*" | "×" => a * b,
        "/" | "÷" => {
            if b == 0.0 {
                return String::new();
            }
            a / b
        }
        _ => return String::new(),
    };
    if !res.is_finite() {
        return String::new();
    }
    format_clean_number(res)
}

fn format_clean_number(res: f64) -> String {
    if !res.is_finite() {
        return String::new();
    }
    if res.fract() == 0.0 && res.abs() < 1e15 {
        format!("{}", res as i64)
    } else {
        let s = format!("{:.4}", res);
        s.trim_end_matches('0').trim_end_matches('.').to_string()
    }
}

fn convert_unit(val: f64, from: &str, to: &str) -> Option<f64> {
    if from == to {
        return Some(val);
    }
    let len_factor = |u: &str| -> Option<f64> {
        match u {
            "cm" => Some(0.01),
            "m" => Some(1.0),
            "km" => Some(1000.0),
            "mi" | "mile" => Some(1609.344),
            _ => None,
        }
    };
    if let (Some(f), Some(t)) = (len_factor(from), len_factor(to)) {
        return Some((val * f) / t);
    }
    let mass_factor = |u: &str| -> Option<f64> {
        match u {
            "g" => Some(1.0),
            "kg" => Some(1000.0),
            "lb" | "lbs" => Some(453.59237),
            _ => None,
        }
    };
    if let (Some(f), Some(t)) = (mass_factor(from), mass_factor(to)) {
        return Some((val * f) / t);
    }
    match (from, to) {
        ("c", "f") => Some(val * 9.0 / 5.0 + 32.0),
        ("f", "c") => Some((val - 32.0) * 5.0 / 9.0),
        ("gb", "mb") => Some(val * 1024.0),
        ("mb", "gb") => Some(val / 1024.0),
        _ => None,
    }
}

/// Extracts Hermes-style `<tool_call>{"name":...,"args":...}</tool_call>` blocks
/// from plain-text model output (for open-weight models without native JSON tool calling).
pub fn extract_xml_tool_calls(text: &str) -> String {
    if !text.contains("<tool_call>") {
        return String::new();
    }
    let mut calls: Vec<serde_json::Value> = Vec::new();
    for caps in XML_TOOL_RE.captures_iter(text) {
        if let Ok(obj) = serde_json::from_str::<serde_json::Value>(&caps[1]) {
            let name = obj.get("name").and_then(|v| v.as_str()).unwrap_or("").trim();
            if name.is_empty() {
                continue;
            }
            let args_val = obj
                .get("args")
                .or_else(|| obj.get("arguments"))
                .cloned()
                .unwrap_or_else(|| serde_json::json!({}));
            let args_json = if let Some(s) = args_val.as_str() {
                s.to_string()
            } else {
                args_val.to_string()
            };
            calls.push(serde_json::json!({
                "name": name,
                "args_json": args_json
            }));
        }
    }
    if calls.is_empty() {
        return String::new();
    }
    let clean_text = XML_TOOL_RE.replace_all(text, "").trim().to_string();
    serde_json::json!({
        "clean_text": clean_text,
        "calls": calls
    })
    .to_string()
}

/// Folds Vietnamese Unicode characters (and Latin diacritics) into lowercase ASCII for hybrid search.
fn fold_vi_ascii(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    for ch in input.chars() {
        let mapped = match ch {
            'à' | 'á' | 'ạ' | 'ả' | 'ã' | 'â' | 'ầ' | 'ấ' | 'ậ' | 'ẩ' | 'ẫ' | 'ă' | 'ằ' | 'ắ' | 'ặ' | 'ẳ' | 'ẵ'
            | 'À' | 'Á' | 'Ạ' | 'Ả' | 'Ã' | 'Â' | 'Ầ' | 'Ấ' | 'Ậ' | 'Ẩ' | 'Ẫ' | 'Ă' | 'Ằ' | 'Ắ' | 'Ặ' | 'Ẳ' | 'Ẵ' => 'a',
            'đ' | 'Đ' => 'd',
            'è' | 'é' | 'ẹ' | 'ẻ' | 'ẽ' | 'ê' | 'ề' | 'ế' | 'ệ' | 'ể' | 'ễ'
            | 'È' | 'É' | 'Ẹ' | 'Ẻ' | 'Ẽ' | 'Ê' | 'Ề' | 'Ế' | 'Ệ' | 'Ể' | 'Ễ' => 'e',
            'ì' | 'í' | 'ị' | 'ỉ' | 'ĩ' | 'Ì' | 'Í' | 'Ị' | 'Ỉ' | 'Ĩ' => 'i',
            'ò' | 'ó' | 'ọ' | 'ỏ' | 'õ' | 'ô' | 'ồ' | 'ố' | 'ộ' | 'ổ' | 'ỗ' | 'ơ' | 'ờ' | 'ớ' | 'ợ' | 'ở' | 'ỡ'
            | 'Ò' | 'Ó' | 'Ọ' | 'Ỏ' | 'Õ' | 'Ô' | 'Ồ' | 'Ố' | 'Ộ' | 'Ổ' | 'Ỗ' | 'Ơ' | 'Ờ' | 'Ớ' | 'Ợ' | 'Ở' | 'Ỡ' => 'o',
            'ù' | 'ú' | 'ụ' | 'ủ' | 'ũ' | 'ư' | 'ừ' | 'ứ' | 'ự' | 'ử' | 'ữ'
            | 'Ù' | 'Ú' | 'Ụ' | 'Ủ' | 'Ũ' | 'Ư' | 'Ừ' | 'Ứ' | 'Ự' | 'Ử' | 'Ữ' => 'u',
            'ỳ' | 'ý' | 'ỵ' | 'ỷ' | 'ỹ' | 'Ỳ' | 'Ý' | 'Ỵ' | 'Ỷ' | 'Ỹ' => 'y',
            c if c.is_ascii_alphanumeric() => c.to_ascii_lowercase(),
            _ => ' ',
        };
        out.push(mapped);
    }
    out
}

/// Ranks candidate entries (`[{"i":0,"t":"title","b":"body"}]`) using accent-insensitive token + phrase BM25-like scoring.
/// Returns a JSON array of winning integer indices `i` sorted by relevance.
pub fn rank_candidates(query: &str, candidates_json: &str, limit: usize) -> String {
    if limit == 0 || query.trim().is_empty() || candidates_json.trim().is_empty() {
        return "[]".to_string();
    }
    let Ok(items) = serde_json::from_str::<Vec<serde_json::Value>>(candidates_json) else {
        return "[]".to_string();
    };
    let q_folded = fold_vi_ascii(query);
    let q_tokens: Vec<&str> = q_folded
        .split_whitespace()
        .filter(|w| w.len() >= 2)
        .take(12)
        .collect();
    let q_phrase = q_tokens.join(" ");
    if q_tokens.is_empty() {
        return "[]".to_string();
    }

    let mut scored: Vec<(f32, usize, i64)> = Vec::new();
    for (pos, item) in items.iter().enumerate() {
        let idx = item.get("i").and_then(|v| v.as_i64()).unwrap_or(pos as i64);
        let t_raw = item.get("t").and_then(|v| v.as_str()).unwrap_or("");
        let b_raw = item.get("b").and_then(|v| v.as_str()).unwrap_or("");
        let t_fold = fold_vi_ascii(t_raw);
        let b_fold = fold_vi_ascii(b_raw);

        let mut score = 0.0_f32;
        if q_phrase.len() >= 4 {
            if t_fold.contains(&q_phrase) {
                score += 8.0;
            }
            if b_fold.contains(&q_phrase) {
                score += 5.0;
            }
        }
        let mut matched_count = 0usize;
        for tok in &q_tokens {
            let in_t = t_fold.contains(tok);
            let in_b = b_fold.contains(tok);
            if in_t || in_b {
                matched_count += 1;
                if in_t {
                    score += 3.2;
                }
                if in_b {
                    score += 1.8;
                }
            }
        }
        if matched_count > 0 {
            score += (matched_count as f32 / q_tokens.len() as f32) * 4.0;
            scored.push((score, pos, idx));
        }
    }

    scored.sort_by(|a, b| {
        b.0.partial_cmp(&a.0)
            .unwrap_or(std::cmp::Ordering::Equal)
            .then_with(|| a.1.cmp(&b.1))
    });
    let top: Vec<i64> = scored.into_iter().take(limit).map(|x| x.2).collect();
    serde_json::to_string(&top).unwrap_or_else(|_| "[]".to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn seal_and_unseal_roundtrip_and_rejects_wrong_salt() {
        let secret = "AIzaSyExampleUserKey12345";
        let salt = "vn.tp.yue.install.abc";
        let sealed = seal_secret(secret, salt);
        assert!(sealed.starts_with("v1:"));
        assert_eq!(unseal_secret(&sealed, salt), secret);
        assert_eq!(unseal_secret(&sealed, "wrong.salt"), "");
    }

    #[test]
    fn backup_encrypt_decrypt_roundtrip_and_tamper_checks() {
        let payload = br#"{"format":"yue_backup_v2","ok":true}"#;
        let enc = encrypt_backup(payload, "mat-khau-test");
        assert!(enc.starts_with(BACKUP_MAGIC));
        assert_eq!(decrypt_backup(&enc, "mat-khau-test"), payload);
        assert!(decrypt_backup(&enc, "sai-mat-khau").is_empty());

        let mut bad_ct = enc.clone();
        let last = bad_ct.len() - 1;
        bad_ct[last] ^= 0x01;
        assert!(decrypt_backup(&bad_ct, "mat-khau-test").is_empty());

        let mut bad_hdr = enc.clone();
        bad_hdr[10] ^= 0xFF;
        assert!(decrypt_backup(&bad_hdr, "mat-khau-test").is_empty());

        assert!(encrypt_backup(payload, "").is_empty());
        assert!(decrypt_backup(b"NOT_YUEB1", "mat-khau-test").is_empty());
    }

    #[test]
    fn gemini_sse_filters_thought_parts() {
        let payload = r#"{"candidates":[{"content":{"parts":[{"thought":true,"text":"internal reasoning"},{"text":"Xin chào!"}]}}]}"#;
        assert_eq!(parse_sse_delta("gemini", payload), "Xin chào!");
    }

    #[test]
    fn openai_sse_extracts_delta_content() {
        let payload = r#"{"choices":[{"delta":{"content":"Hello A Yue"}}]}"#;
        assert_eq!(parse_sse_delta("groq", payload), "Hello A Yue");
        assert_eq!(parse_sse_delta("groq", "[DONE]"), "");
    }

    #[test]
    fn speech_cleaner_and_context_compressor() {
        let cleaned = clean_for_speech("**A Yue** xem [link](https://example.com) ```rust\nfn a(){}\n```");
        assert_eq!(cleaned, "A Yue xem link đoạn mã.");
        let compressed = compress_web_context("  Một   hai   ba   bốn   năm  ", 12);
        assert!(compressed.ends_with("..."));
        assert!(compressed.len() <= 16);
    }

    #[test]
    fn ecosystem_matcher_and_math() {
        assert!(matches_ecosystem_query("Cho hỏi Tịch Phong Nhạc Quán là gì?"));
        assert!(matches_ecosystem_query("Cách cài theme .yth trên Yue"));
        assert!(!matches_ecosystem_query("Hôm nay trời có mưa không?"));
        assert!(!matches_ecosystem_query("blockchain là gì"));
        assert!(!matches_ecosystem_query("cài đặt wifi ở đâu"));
        assert!(!matches_ecosystem_query("trình duyệt Chrome ra đời năm nào"));
        assert_eq!(eval_math_expr("125 * 8"), "1000");
        assert_eq!(eval_math_expr("10 / 4"), "2.5");
        assert_eq!(eval_math_expr("10 / 0"), "");
    }

    #[test]
    fn parse_sse_event_handles_gemini_and_openai_tool_calls() {
        let gem_tc = r#"{"candidates":[{"content":{"parts":[{"text":"Checking..."},{"functionCall":{"name":"set_timer","args":{"seconds":600}},"thoughtSignature":"sig_abc123"}]}}]}"#;
        let parsed = serde_json::from_str::<serde_json::Value>(&parse_sse_event("gemini", gem_tc)).unwrap();
        let events = parsed["events"].as_array().unwrap();
        assert_eq!(events.len(), 2);
        assert_eq!(events[0]["type"], "text");
        assert_eq!(events[1]["type"], "tool_call");
        assert_eq!(events[1]["name"], "set_timer");
        assert_eq!(events[1]["thought_sig"], "sig_abc123");
        assert_eq!(events[1]["complete"], true);

        let oai_tc = r#"{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","function":{"name":"open_app","arguments":"{\"app_name\":"}}]}}]}"#;
        let parsed_oai = serde_json::from_str::<serde_json::Value>(&parse_sse_event("groq", oai_tc)).unwrap();
        let oai_events = parsed_oai["events"].as_array().unwrap();
        assert_eq!(oai_events[0]["type"], "tool_call");
        assert_eq!(oai_events[0]["id"], "call_1");
        assert_eq!(oai_events[0]["name"], "open_app");
        assert_eq!(oai_events[0]["complete"], false);
    }

    #[test]
    fn parse_sse_event_reports_finish_usage_and_stream_errors() {
        let types = |provider: &str, raw: &str| -> Vec<serde_json::Value> {
            let v: serde_json::Value = serde_json::from_str(&parse_sse_event(provider, raw)).unwrap();
            v["events"].as_array().unwrap().clone()
        };
        let g = types("gemini", r#"{"candidates":[{"content":{"parts":[{"text":"a"}]},"finishReason":"MAX_TOKENS"}],"usageMetadata":{"promptTokenCount":10,"candidatesTokenCount":3,"thoughtsTokenCount":4}}"#);
        assert_eq!(g[0]["text"], "a");
        assert_eq!(g[1]["reason"], "MAX_TOKENS");
        assert_eq!(g[2]["in"], 10);
        assert_eq!(g[2]["out"], 7);
        // Final chunk without any parts must still surface the finish reason.
        let g2 = types("gemini", r#"{"candidates":[{"finishReason":"STOP"}]}"#);
        assert_eq!(g2[0]["reason"], "STOP");
        let blocked = types("gemini", r#"{"promptFeedback":{"blockReason":"SAFETY"}}"#);
        assert_eq!(blocked[0]["reason"], "BLOCKED");
        let o = types("openai", r#"{"choices":[{"delta":{},"finish_reason":"length"}],"x_groq":{"usage":{"prompt_tokens":5,"completion_tokens":2}}}"#);
        assert_eq!(o[0]["reason"], "length");
        assert_eq!(o[1]["in"], 5);
        let e = types("openai", r#"{"error":{"code":"429","message":"slow down"},"choices":[{"delta":{"content":""},"finish_reason":"error"}]}"#);
        assert_eq!(e[0]["type"], "error");
        assert_eq!(e[0]["code"], 429);
    }

    #[test]
    fn html_cleaner_strips_scripts_and_tags() {
        let html = "<html><head><title>T</title></head><body><script>evil()</script><p>Xin &amp; chào <b>A Yue</b></p></body></html>";
        assert_eq!(html_to_clean_text(html, 200), "Xin & chào A Yue");
    }

    #[test]
    fn xml_tool_calls_and_unit_percentage_eval() {
        let out = r#"Đợi ta tra nhé <tool_call>{"name":"web_search","args":{"query":"giá vàng hôm nay"}}</tool_call>"#;
        let parsed = serde_json::from_str::<serde_json::Value>(&extract_xml_tool_calls(out)).unwrap();
        assert_eq!(parsed["clean_text"], "Đợi ta tra nhé");
        assert_eq!(parsed["calls"][0]["name"], "web_search");
        assert_eq!(eval_math_expr("15% của 200000"), "30000");
        assert_eq!(eval_math_expr("5 km sang m"), "5000 m");
        assert_eq!(eval_math_expr("100 C sang F"), "212 f");
    }

    #[test]
    fn hybrid_vi_ranker_matches_diacriticless_and_reordered_queries() {
        let items = r#"[
            {"i":10,"t":"Tin bóng đá hôm nay","b":"https://vnexpress.net/the-thao"},
            {"i":25,"t":"Hướng dẫn tối ưu hóa pin Android Doze Mode","b":"https://example.com/android-battery"}
        ]"#;
        let out = rank_candidates("bai viet toi uu pin dien thoai", items, 3);
        let parsed: Vec<i64> = serde_json::from_str(&out).unwrap();
        assert_eq!(parsed, vec![25]);
    }
}

//! Yue Edge TTS engine: Microsoft Edge "Read Aloud" voices over WebSocket, decoded to PCM.
//!
//! This is an unofficial online service with no availability promise. Everything that tends to
//! change when Microsoft updates it (host, client token, Edge version) lives in [`config`].
//! Protocol details follow edge-tts-rust (MIT, Copyright (c) 2026 initsnow).
//! Text sent for synthesis is never logged.

pub mod gec;
mod ws;

use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant, SystemTime};

use once_cell::sync::Lazy;

use ws::{Message, WebSocket};

/// Service parameters. Update these when Microsoft changes the Read Aloud endpoint.
pub mod config {
    pub const HOST: &str = "speech.platform.bing.com";
    pub const PATH: &str = "/consumer/speech/synthesize/readaloud";
    pub const TRUSTED_CLIENT_TOKEN: &str = "6A5AA1D4EAFF4E9FB37E23D68491D6F4";
    pub const EDGE_MAJOR: &str = "143";
    pub const SEC_MS_GEC_VERSION: &str = "2-143.0.3650.75";
    pub const ORIGIN: &str = "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold";
    pub const OUTPUT_FORMAT: &str = "audio-24khz-48kbitrate-mono-mp3";
    /// Max bytes of escaped text per request (service limit is 4096).
    pub const CHUNK_BYTES: usize = 4000;

    pub fn user_agent() -> String {
        format!(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) \
             Chrome/{EDGE_MAJOR}.0.0.0 Safari/537.36 Edg/{EDGE_MAJOR}.0.0.0"
        )
    }
}

#[derive(Debug)]
pub enum EdgeError {
    Cancelled,
    Timeout,
    /// Handshake refused with this HTTP status (403 = token/version no longer accepted).
    Rejected(u16),
    Network(String),
    Protocol(String),
    /// The service ended the turn without sending audio.
    NoAudio,
    BadInput(String),
}

impl EdgeError {
    pub fn code(&self) -> &'static str {
        match self {
            EdgeError::Cancelled => "cancelled",
            EdgeError::Timeout => "timeout",
            EdgeError::Rejected(_) => "rejected",
            EdgeError::Network(_) => "network",
            EdgeError::Protocol(_) => "protocol",
            EdgeError::NoAudio => "no_audio",
            EdgeError::BadInput(_) => "bad_input",
        }
    }

    pub fn detail(&self) -> String {
        match self {
            EdgeError::Rejected(s) => format!("HTTP {s}"),
            EdgeError::Network(m) | EdgeError::Protocol(m) | EdgeError::BadInput(m) => m.clone(),
            _ => String::new(),
        }
    }

    /// Worth trying again on a fresh connection (the service often resets Vietnamese voices).
    fn retryable(&self) -> bool {
        matches!(self, EdgeError::Network(_) | EdgeError::NoAudio | EdgeError::Timeout | EdgeError::Protocol(_))
    }
}

/// Receives decoded audio and word timings while a request runs.
pub trait Sink {
    /// Mono 16-bit PCM at `sample_rate`. Return false to stop.
    fn pcm(&mut self, samples: &[i16], sample_rate: u32) -> bool;
    /// A spoken word, positioned in samples from the start of this request's audio.
    fn word(&mut self, offset_samples: u64, duration_samples: u64, text: &str);
}

pub struct Request<'a> {
    pub text: &'a str,
    pub voice: &'a str,
    /// SSML prosody, e.g. "+0%", "-20%".
    pub rate: &'a str,
    /// SSML prosody, e.g. "+0Hz".
    pub pitch: &'a str,
    pub max_attempts: u32,
}

static CANCEL_FLAGS: Lazy<Mutex<HashMap<i64, Arc<AtomicBool>>>> = Lazy::new(|| Mutex::new(HashMap::new()));

pub fn cancel(task_id: i64) {
    let mut map = CANCEL_FLAGS.lock().unwrap_or_else(|e| e.into_inner());
    // Cancelling before the task registers still stops it as soon as it starts.
    map.entry(task_id).or_insert_with(|| Arc::new(AtomicBool::new(false))).store(true, Ordering::Relaxed);
}

fn cancel_flag(task_id: i64) -> Arc<AtomicBool> {
    let mut map = CANCEL_FLAGS.lock().unwrap_or_else(|e| e.into_inner());
    map.entry(task_id).or_insert_with(|| Arc::new(AtomicBool::new(false))).clone()
}

fn forget(task_id: i64) {
    let mut map = CANCEL_FLAGS.lock().unwrap_or_else(|e| e.into_inner());
    map.remove(&task_id);
}

/// URL and headers for the voice list (fetched by the app's HTTP stack).
pub fn voices_request() -> (String, Vec<(&'static str, String)>) {
    let url = format!(
        "https://{}{}/voices/list?trustedclienttoken={}&Sec-MS-GEC={}&Sec-MS-GEC-Version={}",
        config::HOST,
        config::PATH,
        config::TRUSTED_CLIENT_TOKEN,
        gec::sec_ms_gec(SystemTime::now(), config::TRUSTED_CLIENT_TOKEN),
        config::SEC_MS_GEC_VERSION
    );
    let headers = vec![
        ("Sec-CH-UA", format!("\" Not;A Brand\";v=\"99\", \"Microsoft Edge\";v=\"{0}\", \"Chromium\";v=\"{0}\"", config::EDGE_MAJOR)),
        ("Sec-CH-UA-Mobile", "?0".to_string()),
        ("Accept", "*/*".to_string()),
        ("Sec-Fetch-Site", "none".to_string()),
        ("Sec-Fetch-Mode", "cors".to_string()),
        ("Sec-Fetch-Dest", "empty".to_string()),
        ("User-Agent", config::user_agent()),
        ("Cookie", format!("muid={};", gec::random_hex32())),
    ];
    (url, headers)
}

fn ws_headers() -> Vec<(&'static str, String)> {
    vec![
        ("Pragma", "no-cache".to_string()),
        ("Cache-Control", "no-cache".to_string()),
        ("Origin", config::ORIGIN.to_string()),
        ("Sec-WebSocket-Version", "13".to_string()),
        ("User-Agent", config::user_agent()),
        ("Accept-Language", "en-US,en;q=0.9".to_string()),
        ("Cookie", format!("muid={};", gec::random_hex32())),
    ]
}

pub fn escape_ssml(text: &str) -> String {
    let mut out = String::with_capacity(text.len() + 16);
    for c in text.chars() {
        match c {
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '&' => out.push_str("&amp;"),
            '"' => out.push_str("&quot;"),
            '\'' => out.push_str("&apos;"),
            '\u{0}'..='\u{8}' | '\u{b}' | '\u{c}' | '\u{e}'..='\u{1f}' => out.push(' '),
            _ => out.push(c),
        }
    }
    out
}

/// Splits escaped text into pieces of at most `max_bytes`, preferring line breaks, then sentence
/// ends, then spaces, and never cutting a character or an XML entity in half.
pub fn split_escaped(escaped: &str, max_bytes: usize) -> Vec<String> {
    let mut out = Vec::new();
    let mut rest = escaped.trim();
    while rest.len() > max_bytes {
        let mut cut = max_bytes;
        while !rest.is_char_boundary(cut) {
            cut -= 1;
        }
        let window = &rest[..cut];
        let at = window
            .rfind('\n')
            .or_else(|| window.rfind(|c| matches!(c, '.' | '!' | '?' | '。' | '！' | '？')).map(|i| i + window[i..].chars().next().map_or(1, char::len_utf8)))
            .or_else(|| window.rfind(' '))
            .filter(|&i| i > max_bytes / 4)
            .unwrap_or(cut);
        let mut at = at;
        // Do not split inside "&amp;" etc.
        if let Some(amp) = rest[..at].rfind('&') {
            if !rest[amp..at].contains(';') {
                at = amp;
            }
        }
        if at == 0 {
            at = cut;
        }
        let piece = rest[..at].trim();
        if !piece.is_empty() {
            out.push(piece.to_string());
        }
        rest = rest[at..].trim_start();
    }
    if !rest.trim().is_empty() {
        out.push(rest.trim().to_string());
    }
    out
}

fn valid_prosody(v: &str, unit: &str) -> bool {
    let body = v.strip_suffix(unit).unwrap_or("");
    let digits = body.strip_prefix(['+', '-']).unwrap_or("");
    !digits.is_empty() && digits.len() <= 4 && digits.chars().all(|c| c.is_ascii_digit())
}

fn valid_voice(v: &str) -> bool {
    !v.is_empty() && v.len() <= 80 && v.chars().all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_')
}

fn speech_config() -> String {
    format!(
        "X-Timestamp:{}\r\nContent-Type:application/json; charset=utf-8\r\nPath:speech.config\r\n\r\n\
         {{\"context\":{{\"synthesis\":{{\"audio\":{{\"metadataoptions\":{{\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"true\"}},\"outputFormat\":\"{}\"}}}}}}}}\r\n",
        gec::js_timestamp(SystemTime::now()),
        config::OUTPUT_FORMAT
    )
}

fn ssml_message(voice: &str, rate: &str, pitch: &str, escaped_chunk: &str) -> String {
    format!(
        "X-RequestId:{}\r\nContent-Type:application/ssml+xml\r\nX-Timestamp:{}Z\r\nPath:ssml\r\n\r\n\
         <speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'><voice name='{voice}'>\
         <prosody pitch='{pitch}' rate='{rate}' volume='+0%'>{escaped_chunk}</prosody></voice></speak>",
        gec::random_hex32().to_lowercase(),
        gec::js_timestamp(SystemTime::now())
    )
}

fn connect(cancel: &AtomicBool) -> Result<WebSocket, EdgeError> {
    let path = format!(
        "{}/edge/v1?TrustedClientToken={}&ConnectionId={}&Sec-MS-GEC={}&Sec-MS-GEC-Version={}",
        config::PATH,
        config::TRUSTED_CLIENT_TOKEN,
        gec::random_hex32().to_lowercase(),
        gec::sec_ms_gec(SystemTime::now(), config::TRUSTED_CLIENT_TOKEN),
        config::SEC_MS_GEC_VERSION
    );
    let mut ws = WebSocket::connect(config::HOST, &path, &ws_headers(), cancel, Duration::from_secs(10))?;
    ws.send_text(&speech_config())?;
    Ok(ws)
}

/// Header block of a text message ("Path:turn.end\r\n...\r\n\r\nbody").
fn text_path(msg: &str) -> &str {
    let head = msg.split("\r\n\r\n").next().unwrap_or("");
    head.lines()
        .find_map(|l| l.strip_prefix("Path:"))
        .map(str::trim)
        .unwrap_or("")
}

struct Mp3Stream {
    dec: nanomp3_core::Decoder,
    buf: Vec<u8>,
    pcm: Vec<i16>,
    sample_rate: u32,
}

impl Mp3Stream {
    fn new() -> Self {
        Mp3Stream { dec: nanomp3_core::Decoder::new(), buf: Vec::with_capacity(32 * 1024), pcm: Vec::with_capacity(9600), sample_rate: 24_000 }
    }

    /// Decodes buffered frames, keeping a tail so frames are only parsed once the next one is seen.
    fn decode(&mut self, flush: bool) {
        let keep = if flush { 0 } else { 4096 };
        let mut frame = vec![0i16; nanomp3_core::MAX_SAMPLES_PER_FRAME];
        let mut start = 0;
        while self.buf.len() - start > keep {
            let (used, res) = self.dec.decode(&self.buf[start..], &mut frame);
            if used == 0 {
                break;
            }
            start += used;
            if let Ok(info) = res {
                let n = info.samples_produced;
                self.sample_rate = info.sample_rate;
                if info.channels.num() == 2 {
                    self.pcm.extend((0..n).map(|i| ((frame[2 * i] as i32 + frame[2 * i + 1] as i32) / 2) as i16));
                } else {
                    self.pcm.extend_from_slice(&frame[..n]);
                }
            }
        }
        self.buf.drain(..start);
    }
}

enum ChunkOutcome {
    Done { samples: u64 },
}

/// Synthesises one chunk on `ws`. `base` is the sample position where this chunk starts.
fn run_chunk(
    ws: &mut WebSocket,
    req: &Request,
    escaped_chunk: &str,
    base: u64,
    cancel: &AtomicBool,
    sink: &mut dyn Sink,
    emitted_audio: &mut bool,
) -> Result<ChunkOutcome, EdgeError> {
    ws.send_text(&ssml_message(req.voice, req.rate, req.pitch, escaped_chunk))?;
    let mut mp3 = Mp3Stream::new();
    let mut produced: u64 = 0;
    let mut got_audio = false;
    let mut pending_words: Vec<(u64, u64, String)> = Vec::new();
    loop {
        // Generous per-message timeout: first audio can take a few seconds on a busy service.
        let deadline = Instant::now() + Duration::from_secs(if got_audio { 15 } else { 20 });
        match ws.recv(deadline, cancel)? {
            Message::Text(t) => match text_path(&t) {
                "turn.end" => {
                    mp3.decode(true);
                    flush_pcm(&mut mp3, sink, &mut produced, emitted_audio, true)?;
                    for (o, d, w) in pending_words.drain(..) {
                        sink.word(base + o, d, &w);
                    }
                    if !got_audio {
                        return Err(EdgeError::NoAudio);
                    }
                    return Ok(ChunkOutcome::Done { samples: produced });
                }
                "audio.metadata" => {
                    let body = t.split_once("\r\n\r\n").map(|(_, b)| b).unwrap_or("");
                    for (o, d, w) in parse_words(body, mp3.sample_rate) {
                        pending_words.push((o, d, w));
                    }
                    // Words are reported a little ahead of the audio; release the ones already covered.
                    let covered = produced + mp3.pcm.len() as u64;
                    let mut i = 0;
                    while i < pending_words.len() {
                        if pending_words[i].0 <= covered {
                            let (o, d, w) = pending_words.remove(i);
                            sink.word(base + o, d, &w);
                        } else {
                            i += 1;
                        }
                    }
                }
                _ => {}
            },
            Message::Binary(b) => {
                if b.len() < 2 {
                    continue;
                }
                let hlen = u16::from_be_bytes([b[0], b[1]]) as usize;
                if b.len() < 2 + hlen {
                    return Err(EdgeError::Protocol("short audio frame".into()));
                }
                let headers = String::from_utf8_lossy(&b[2..2 + hlen]);
                if !headers.contains("Path:audio") {
                    continue;
                }
                let payload = &b[2 + hlen..];
                if payload.is_empty() {
                    continue;
                }
                got_audio = true;
                mp3.buf.extend_from_slice(payload);
                mp3.decode(false);
                flush_pcm(&mut mp3, sink, &mut produced, emitted_audio, false)?;
            }
        }
    }
}

fn flush_pcm(mp3: &mut Mp3Stream, sink: &mut dyn Sink, produced: &mut u64, emitted: &mut bool, force: bool) -> Result<(), EdgeError> {
    // Hand audio over in ~100 ms blocks so playback can start right away.
    let min = (mp3.sample_rate / 10) as usize;
    if mp3.pcm.is_empty() || (!force && mp3.pcm.len() < min) {
        return Ok(());
    }
    let block = std::mem::take(&mut mp3.pcm);
    *produced += block.len() as u64;
    *emitted = true;
    if !sink.pcm(&block, mp3.sample_rate) {
        return Err(EdgeError::Cancelled);
    }
    Ok(())
}

fn parse_words(body: &str, sample_rate: u32) -> Vec<(u64, u64, String)> {
    let mut out = Vec::new();
    let Ok(v) = serde_json::from_str::<serde_json::Value>(body) else { return out };
    let Some(items) = v.get("Metadata").and_then(|m| m.as_array()) else { return out };
    for it in items {
        if it.get("Type").and_then(|t| t.as_str()) != Some("WordBoundary") {
            continue;
        }
        let Some(d) = it.get("Data") else { continue };
        let off = d.get("Offset").and_then(|x| x.as_u64()).unwrap_or(0);
        let dur = d.get("Duration").and_then(|x| x.as_u64()).unwrap_or(0);
        let text = d.get("text").and_then(|t| t.get("Text")).and_then(|t| t.as_str()).unwrap_or("");
        let to_samples = |ticks: u64| ticks * sample_rate as u64 / 10_000_000;
        out.push((to_samples(off), to_samples(dur), unescape(text)));
    }
    out
}

fn unescape(s: &str) -> String {
    if !s.contains('&') {
        return s.to_string();
    }
    s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
}

fn sleep_unless_cancelled(d: Duration, cancel: &AtomicBool) -> Result<(), EdgeError> {
    let end = Instant::now() + d;
    while Instant::now() < end {
        if cancel.load(Ordering::Relaxed) {
            return Err(EdgeError::Cancelled);
        }
        std::thread::sleep(Duration::from_millis(50));
    }
    Ok(())
}

/// Synthesises `req.text`, streaming PCM and word timings into `sink`. Blocks until done,
/// cancelled (see [`cancel`]) or failed. A chunk that fails before any of its audio was played
/// is retried on a fresh connection up to `max_attempts` times.
pub fn synthesize(task_id: i64, req: &Request, sink: &mut dyn Sink) -> Result<(), EdgeError> {
    let cancel = cancel_flag(task_id);
    let result = synthesize_inner(req, &cancel, sink);
    forget(task_id);
    result
}

fn synthesize_inner(req: &Request, cancel: &AtomicBool, sink: &mut dyn Sink) -> Result<(), EdgeError> {
    if !valid_voice(req.voice) {
        return Err(EdgeError::BadInput("voice".into()));
    }
    if !valid_prosody(req.rate, "%") || !valid_prosody(req.pitch, "Hz") {
        return Err(EdgeError::BadInput("prosody".into()));
    }
    let chunks = split_escaped(&escape_ssml(req.text), config::CHUNK_BYTES);
    if chunks.is_empty() {
        return Ok(());
    }
    let attempts = req.max_attempts.clamp(1, 10);
    let mut conn: Option<WebSocket> = None;
    let mut base: u64 = 0;
    for chunk in &chunks {
        let mut attempt = 0;
        loop {
            attempt += 1;
            if cancel.load(Ordering::Relaxed) {
                return Err(EdgeError::Cancelled);
            }
            let mut emitted = false;
            let outcome = (|| {
                if conn.is_none() {
                    conn = Some(connect(cancel)?);
                }
                run_chunk(conn.as_mut().unwrap(), req, chunk, base, cancel, sink, &mut emitted)
            })();
            match outcome {
                Ok(ChunkOutcome::Done { samples }) => {
                    base += samples;
                    break;
                }
                Err(e) => {
                    if let Some(c) = conn.take() {
                        c.close();
                    }
                    // Once audio of this chunk reached the player a retry would repeat it.
                    if emitted || !e.retryable() || attempt >= attempts {
                        return Err(e);
                    }
                    sleep_unless_cancelled(Duration::from_millis(250 * attempt as u64), cancel)?;
                }
            }
        }
    }
    if let Some(c) = conn {
        c.close();
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn splits_on_sentences_without_breaking_utf8_or_entities() {
        let text = escape_ssml(&"Trời vừa hửng sáng & gió lặng. ".repeat(40));
        let parts = split_escaped(&text, 200);
        assert!(parts.len() > 1);
        for p in &parts {
            assert!(p.len() <= 200);
            assert!(!p.ends_with("&am") && !p.ends_with('&'));
        }
        let squash = |s: &str| s.split_whitespace().collect::<String>();
        assert_eq!(squash(&parts.join(" ")), squash(&text));
    }

    #[test]
    fn rejects_injection_in_voice_and_prosody() {
        assert!(valid_voice("vi-VN-HoaiMyNeural"));
        assert!(!valid_voice("x'><audio src='"));
        assert!(valid_prosody("+15%", "%"));
        assert!(valid_prosody("-5Hz", "Hz"));
        assert!(!valid_prosody("+15", "%"));
        assert!(!valid_prosody("+1%'", "%"));
    }

    #[test]
    fn reads_turn_path() {
        assert_eq!(text_path("X-RequestId:abc\r\nPath:turn.end\r\n\r\n{}"), "turn.end");
    }
}

/// Live check against the real service: `cargo test --lib edge_tts::live -- --ignored --nocapture`.
/// Optional env: EDGE_LIVE_OUT=<dir> writes a WAV per voice.
#[cfg(test)]
mod live {
    use super::*;

    struct Collect {
        pcm: Vec<i16>,
        rate: u32,
        words: Vec<(u64, String)>,
        first: Option<Duration>,
        t0: Instant,
    }

    impl Sink for Collect {
        fn pcm(&mut self, s: &[i16], r: u32) -> bool {
            self.first.get_or_insert(self.t0.elapsed());
            self.rate = r;
            self.pcm.extend_from_slice(s);
            true
        }
        fn word(&mut self, o: u64, _d: u64, t: &str) {
            self.words.push((o, t.to_string()));
        }
    }

    fn wav(path: &str, pcm: &[i16], rate: u32) {
        let mut b = Vec::new();
        let data = (pcm.len() * 2) as u32;
        b.extend_from_slice(b"RIFF");
        b.extend_from_slice(&(36 + data).to_le_bytes());
        b.extend_from_slice(b"WAVEfmt ");
        b.extend_from_slice(&16u32.to_le_bytes());
        b.extend_from_slice(&1u16.to_le_bytes());
        b.extend_from_slice(&1u16.to_le_bytes());
        b.extend_from_slice(&rate.to_le_bytes());
        b.extend_from_slice(&(rate * 2).to_le_bytes());
        b.extend_from_slice(&2u16.to_le_bytes());
        b.extend_from_slice(&16u16.to_le_bytes());
        b.extend_from_slice(b"data");
        b.extend_from_slice(&data.to_le_bytes());
        for s in pcm {
            b.extend_from_slice(&s.to_le_bytes());
        }
        std::fs::write(path, b).unwrap();
    }

    #[test]
    #[ignore]
    fn speak_live() {
        let cases = [
            ("en-US-JennyNeural", "Hello from Yue Voice. This is the native Edge engine."),
            ("zh-CN-XiaoxiaoNeural", "天刚亮，林风已经站在城门前。"),
            ("vi-VN-HoaiMyNeural", "Chương một. Trời vừa hửng sáng, Lâm Phong đã đứng trước cổng thành."),
            ("vi-VN-NamMinhNeural", "Nàng khẽ cười, ánh mắt như có điều muốn nói nhưng rồi lại thôi."),
        ];
        for (i, (voice, text)) in cases.iter().enumerate() {
            let mut c = Collect { pcm: vec![], rate: 0, words: vec![], first: None, t0: Instant::now() };
            let req = Request { text, voice, rate: "+0%", pitch: "+0Hz", max_attempts: 4 };
            let r = synthesize(1000 + i as i64, &req, &mut c);
            println!(
                "{voice}: {:?} first_pcm={:?} total={:?} secs={:.2} rate={} words={:?}",
                r.as_ref().map_err(|e| e.code()),
                c.first,
                c.t0.elapsed(),
                c.pcm.len() as f64 / c.rate.max(1) as f64,
                c.rate,
                c.words.iter().map(|(o, w)| format!("{w}@{}ms", o * 1000 / c.rate.max(1) as u64)).collect::<Vec<_>>()
            );
            if let (Ok(dir), true) = (std::env::var("EDGE_LIVE_OUT"), !c.pcm.is_empty()) {
                wav(&format!("{dir}/{voice}.wav"), &c.pcm, c.rate);
            }
        }
    }
}
